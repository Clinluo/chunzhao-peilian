package com.peilian.user.internal.security;

import com.peilian.common.HashUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Refresh Token 白名单与轮换（见 docs/02 6.1、docs/06 第 2 节）。
 *
 * <p>令牌格式：{@code {userId}.{jti}.{secret}}，jti=16 字节随机 hex，secret=32 字节随机 base64url（无填充）。
 * Redis 结构（TTL = refresh-ttl，默认 7 天）：
 * <ul>
 *   <li>{@code rt:{jti}} → {@code userId:sha256(secret)}：活跃白名单，仅存 secret 哈希；</li>
 *   <li>{@code rt:used:{jti}} → userId：已轮换（已消费）标记，用于检测旧令牌重放；</li>
 *   <li>{@code rt:user:{userId}} → SET(活跃 jti)：用于复用检测时吊销该用户全部会话。</li>
 * </ul>
 *
 * <p>轮换：{@link #consume(String)} 用 Lua 原子校验并删除旧白名单项（一次性），成功后由调用方签发新对；
 * 若旧 jti 在 used 标记中存在，说明发生重放，立即吊销该用户所有活跃 refresh。
 */
@Service
public class RefreshTokenService {

    private static final Logger log = LoggerFactory.getLogger(RefreshTokenService.class);

    static final String ACTIVE_PREFIX = "rt:";
    static final String USED_PREFIX = "rt:used:";
    static final String USER_SET_PREFIX = "rt:user:";

    private static final int JTI_BYTES = 16;
    private static final int SECRET_BYTES = 32;
    private static final int BASE64URL_SECRET_LENGTH = 43; // ceil(32/3)*4 去掉一个 '='

    private static final Pattern JTI_PATTERN = Pattern.compile("^[0-9a-f]{" + (JTI_BYTES * 2) + "}$");
    private static final Pattern SECRET_PATTERN = Pattern.compile("^[A-Za-z0-9_-]{" + BASE64URL_SECRET_LENGTH + "}$");

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Base64.Encoder BASE64_URL = Base64.getUrlEncoder().withoutPadding();
    private static final HexFormat HEX = HexFormat.of();

    /** 原子校验并消费：0 = 不存在；-1 = 存储值与期望不一致（不删除）；1 = 校验通过并已删除。 */
    private static final DefaultRedisScript<Long> CONSUME_SCRIPT = new DefaultRedisScript<>(
            "local v = redis.call('GET', KEYS[1])\n"
                    + "if not v then return 0 end\n"
                    + "if v ~= ARGV[1] then return -1 end\n"
                    + "redis.call('DEL', KEYS[1])\n"
                    + "return 1",
            Long.class);

    private final StringRedisTemplate redis;
    private final JwtProperties properties;

    public RefreshTokenService(StringRedisTemplate redis, JwtProperties properties) {
        this.redis = redis;
        this.properties = properties;
    }

    /** 签发新的 Refresh Token 并写入白名单与用户会话集合，返回给客户端的原始令牌。 */
    public String issue(Long userId) {
        Objects.requireNonNull(userId, "userId");
        validateRefreshTtl();
        String jti = randomHex(JTI_BYTES);
        String secret = BASE64_URL.encodeToString(randomBytes(SECRET_BYTES));
        Duration ttl = properties.getRefreshTtl();

        redis.opsForValue().set(ACTIVE_PREFIX + jti, storedValue(userId, secret), ttl);
        String userSetKey = USER_SET_PREFIX + userId;
        redis.opsForSet().add(userSetKey, jti);
        redis.expire(userSetKey, ttl);

        return formatToken(userId, jti, secret);
    }

    /**
     * 校验并轮换消费 Refresh Token。
     *
     * @return 令牌合法时返回 userId（调用方随后签发新令牌对）；无效、过期或检测到重放时返回 empty
     */
    public Optional<Long> consume(String rawToken) {
        ParsedRefreshToken parsed = parse(rawToken);
        if (parsed == null) {
            return Optional.empty();
        }
        String expected = storedValue(parsed.userId(), parsed.secret());
        Long result = redis.execute(CONSUME_SCRIPT, List.of(ACTIVE_PREFIX + parsed.jti()), expected);
        long code = result == null ? 0L : result;

        if (code == 1L) {
            Duration ttl = properties.getRefreshTtl();
            redis.opsForSet().remove(USER_SET_PREFIX + parsed.userId(), parsed.jti());
            redis.opsForValue().set(USED_PREFIX + parsed.jti(), Long.toString(parsed.userId()), ttl);
            return Optional.of(parsed.userId());
        }
        if (code == -1L) {
            log.warn("refresh token 凭证不匹配，拒绝并保持原会话 userId={} jti={}", parsed.userId(), parsed.jti());
            return Optional.empty();
        }

        // 白名单不存在：如果属于已轮换的旧令牌，说明被重放，按安全策略吊销该用户全部 refresh
        String usedBy = redis.opsForValue().get(USED_PREFIX + parsed.jti());
        if (usedBy != null && usedBy.equals(Long.toString(parsed.userId()))) {
            log.warn("检测到 refresh token 复用，吊销用户全部会话 userId={} jti={}", parsed.userId(), parsed.jti());
            revokeAll(parsed.userId());
        }
        return Optional.empty();
    }

    /** 登出：仅吊销该令牌对应的会话，幂等（令牌非法/已失效时静默忽略）。 */
    public void revoke(String rawToken) {
        ParsedRefreshToken parsed = parse(rawToken);
        if (parsed == null) {
            return;
        }
        String expected = storedValue(parsed.userId(), parsed.secret());
        redis.execute(CONSUME_SCRIPT, List.of(ACTIVE_PREFIX + parsed.jti()), expected);
        redis.opsForSet().remove(USER_SET_PREFIX + parsed.userId(), parsed.jti());
    }

    /** 吊销某用户全部活跃 Refresh Token（复用检测、禁用账号等场景）。 */
    public void revokeAll(Long userId) {
        if (userId == null) {
            return;
        }
        String userSetKey = USER_SET_PREFIX + userId;
        Set<String> jtis = redis.opsForSet().members(userSetKey);
        if (jtis != null && !jtis.isEmpty()) {
            List<String> activeKeys = new ArrayList<>(jtis.size());
            for (String jti : jtis) {
                activeKeys.add(ACTIVE_PREFIX + jti);
            }
            redis.delete(activeKeys);
        }
        redis.delete(userSetKey);
    }

    // ---------- 令牌编解码（静态纯函数，便于单测） ----------

    static String formatToken(long userId, String jti, String secret) {
        return userId + "." + jti + "." + secret;
    }

    static ParsedRefreshToken parse(String rawToken) {
        if (rawToken == null) {
            return null;
        }
        String[] parts = rawToken.split("\\.", -1);
        if (parts.length != 3) {
            return null;
        }
        String uidPart = parts[0];
        String jti = parts[1];
        String secret = parts[2];
        if (uidPart.isEmpty() || uidPart.length() > 19) {
            return null;
        }
        long userId;
        try {
            userId = Long.parseLong(uidPart);
        } catch (NumberFormatException e) {
            return null;
        }
        if (userId <= 0) {
            return null;
        }
        if (!JTI_PATTERN.matcher(jti).matches() || !SECRET_PATTERN.matcher(secret).matches()) {
            return null;
        }
        return new ParsedRefreshToken(userId, jti, secret);
    }

    private static String storedValue(long userId, String secret) {
        return userId + ":" + HashUtils.sha256Hex(secret);
    }

    private void validateRefreshTtl() {
        if (properties.getRefreshTtl() == null || properties.getRefreshTtl().isNegative()
                || properties.getRefreshTtl().isZero()) {
            throw new IllegalStateException("peilian.security.jwt.refresh-ttl 必须为正数时长");
        }
    }

    private static String randomHex(int byteLength) {
        return HEX.formatHex(randomBytes(byteLength));
    }

    private static byte[] randomBytes(int byteLength) {
        byte[] bytes = new byte[byteLength];
        RANDOM.nextBytes(bytes);
        return bytes;
    }

    record ParsedRefreshToken(long userId, String jti, String secret) {
    }
}
