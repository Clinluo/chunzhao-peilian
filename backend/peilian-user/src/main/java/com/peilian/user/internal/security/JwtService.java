package com.peilian.user.internal.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jws;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.Optional;
import java.util.UUID;

/**
 * Access Token 的签发与校验（JWT HS256，无状态）。
 * claims：sub=userId、role、jti、iss、iat、exp（见 docs/02 6.1）。
 * Refresh Token 不是 JWT，由 {@link RefreshTokenService} 生成不透明随机串并存 Redis 白名单。
 */
@Service
public class JwtService {

    private static final Logger log = LoggerFactory.getLogger(JwtService.class);

    static final int MIN_SECRET_BYTES = 32;
    private static final String CLAIM_ROLE = "role";

    private final SecretKey key;
    private final String issuer;
    private final Duration accessTtl;
    private final Clock clock;

    @Autowired
    public JwtService(JwtProperties properties) {
        this(properties, Clock.systemUTC());
    }

    /** 测试可注入固定时钟；secret 不足 32 字节直接失败（启动期即暴露配置问题）。 */
    JwtService(JwtProperties properties, Clock clock) {
        String secret = properties.getSecret();
        if (secret == null || secret.getBytes(StandardCharsets.UTF_8).length < MIN_SECRET_BYTES) {
            throw new IllegalStateException(
                    "peilian.security.jwt.secret 至少需要 " + MIN_SECRET_BYTES + " 字节（当前 "
                            + (secret == null ? 0 : secret.getBytes(StandardCharsets.UTF_8).length) + " 字节）");
        }
        if (properties.getIssuer() == null || properties.getIssuer().isBlank()) {
            throw new IllegalStateException("peilian.security.jwt.issuer 不能为空");
        }
        if (properties.getAccessTtl() == null) {
            throw new IllegalStateException("peilian.security.jwt.access-ttl 不能为空");
        }
        this.key = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
        this.issuer = properties.getIssuer();
        this.accessTtl = properties.getAccessTtl();
        this.clock = clock;
    }

    /**
     * 签发 Access Token。jti 每次随机生成（便于审计与排障），access 本身不可吊销，靠短 TTL 控制风险。
     */
    public IssuedAccessToken issueAccessToken(long userId, String role) {
        Instant now = clock.instant();
        Instant expiresAt = now.plus(accessTtl);
        String jti = UUID.randomUUID().toString().replace("-", "");
        String token = Jwts.builder()
                .issuer(issuer)
                .subject(Long.toString(userId))
                .claim(CLAIM_ROLE, role)
                .id(jti)
                .issuedAt(Date.from(now))
                .expiration(Date.from(expiresAt))
                .signWith(key, Jwts.SIG.HS256)
                .compact();
        return new IssuedAccessToken(token, Math.max(0L, accessTtl.getSeconds()));
    }

    /**
     * 校验签名、签发方与有效期，并解析 claims。任何异常（过期、篡改、格式错、缺字段）一律返回 empty，
     * 由过滤器统一按 20001 处理，不向客户端泄露具体失败原因。
     */
    public Optional<ParsedAccessToken> parseAccessToken(String token) {
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }
        try {
            io.jsonwebtoken.Clock parserClock = () -> Date.from(clock.instant());
            Jws<Claims> jws = Jwts.parser()
                    .verifyWith(key)
                    .requireIssuer(issuer)
                    .clock(parserClock)
                    .build()
                    .parseSignedClaims(token);
            Claims claims = jws.getPayload();
            String sub = claims.getSubject();
            String role = claims.get(CLAIM_ROLE, String.class);
            String jti = claims.getId();
            Date exp = claims.getExpiration();
            if (sub == null || sub.isBlank() || role == null || role.isBlank()
                    || jti == null || jti.isBlank() || exp == null) {
                return Optional.empty();
            }
            long userId = Long.parseLong(sub);
            if (userId <= 0) {
                return Optional.empty();
            }
            return Optional.of(new ParsedAccessToken(userId, role, jti, exp.toInstant()));
        } catch (JwtException | IllegalArgumentException e) {
            log.debug("access token 校验失败: {}", e.getMessage());
            return Optional.empty();
        }
    }

    public record IssuedAccessToken(String token, long expiresInSeconds) {
    }

    public record ParsedAccessToken(long userId, String role, String jti, Instant expiresAt) {
    }
}
