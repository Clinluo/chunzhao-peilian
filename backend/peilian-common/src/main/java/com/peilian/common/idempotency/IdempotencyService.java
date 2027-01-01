package com.peilian.common.idempotency;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.peilian.common.BizException;
import com.peilian.common.ErrorCode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.Objects;
import java.util.Optional;

/**
 * 幂等键服务（docs/02 6.3、docs/04 第 1/4 节，W2-04 引入、W2-05 迁至 common 供多模块复用）。
 *
 * <p>Redis 存储，键 {@code idem:{userId}:{scene}:{key}}，TTL 600 秒（10 分钟内重放返回首次结果）：
 * <ul>
 *   <li>{@link #checkReplay}：已有 DONE 记录且请求哈希一致 → 返回首次响应体（重放）；
 *       哈希不一致 → 409 {@code IDEMPOTENCY_KEY_REUSED}（10009，同 key 不同请求体）；</li>
 *   <li>{@link #begin}：SETNX 占位 PROCESSING；同 key 并发时轮询等待最多 5 秒，
 *       期间对方完成 → 直接返回其响应体，仍无结果 → 409 CONFLICT；</li>
 *   <li>{@link #complete}：业务成功后写入响应体（DONE）；</li>
 *   <li>{@link #fail}：业务失败删除占位（客户端可重试）。</li>
 * </ul>
 * 同 key 并发只做"快路径重放 + 等待"，真正的防重落在业务侧的进行中拦截与唯一约束上；
 * 跨 key 并发由各业务自己的锁收敛（如面试创建的 SessionCreateLock）。
 */
@Service
public class IdempotencyService {

    private static final Logger log = LoggerFactory.getLogger(IdempotencyService.class);

    /** 重放窗口（docs/04：10 分钟内重复提交返回首次结果）。 */
    static final Duration TTL = Duration.ofSeconds(600);
    /** 同 key 并发等待上限（毫秒），包内可调（单测加速）。 */
    static long waitMs = 5_000;
    private static final long POLL_INTERVAL_MS = 100;

    static final String STATE_PROCESSING = "PROCESSING";
    static final String STATE_DONE = "DONE";

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;

    public IdempotencyService(StringRedisTemplate redisTemplate, ObjectMapper objectMapper) {
        this.redisTemplate = Objects.requireNonNull(redisTemplate, "redisTemplate");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
    }

    /** Redis 内的一条幂等记录。 */
    record Entry(String requestHash, String state, String body) {
    }

    /**
     * 快路径重放检查。
     *
     * @return 首次成功的响应体（JSON）；无记录或仍在处理返回 empty
     * @throws BizException IDEMPOTENCY_KEY_REUSED 同 key 但请求体不同
     */
    public Optional<String> checkReplay(Long userId, String scene, String key, String requestHash) {
        String raw = redisTemplate.opsForValue().get(redisKey(userId, scene, key));
        if (raw == null) {
            return Optional.empty();
        }
        Entry entry = parse(raw);
        if (entry == null) {
            return Optional.empty();
        }
        if (!entry.requestHash().equals(requestHash)) {
            throw new BizException(ErrorCode.IDEMPOTENCY_KEY_REUSED,
                    "幂等键已被不同请求使用", java.util.Map.of("scene", scene, "key", key));
        }
        if (STATE_DONE.equals(entry.state())) {
            return Optional.ofNullable(entry.body());
        }
        return Optional.empty();
    }

    /**
     * 占位开始处理（SETNX EX 600）。
     *
     * @return 非空 = 等待期间对方已完成，值为可重放的响应体；empty = 已成功占位，调用方继续业务
     * @throws BizException CONFLICT 等待超时仍无结果；IDEMPOTENCY_KEY_REUSED 哈希不一致
     */
    public Optional<String> begin(Long userId, String scene, String key, String requestHash) {
        String redisKey = redisKey(userId, scene, key);
        String processing = writeJson(new Entry(requestHash, STATE_PROCESSING, null));
        Boolean acquired = redisTemplate.opsForValue().setIfAbsent(redisKey, processing, TTL);
        if (Boolean.TRUE.equals(acquired)) {
            return Optional.empty();
        }
        // 同 key 并发：轮询等待对方出结果
        long deadline = System.currentTimeMillis() + waitMs;
        while (System.currentTimeMillis() < deadline) {
            try {
                Thread.sleep(POLL_INTERVAL_MS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new BizException(ErrorCode.CONFLICT, "请求正在处理中，请稍后重试");
            }
            String raw = redisTemplate.opsForValue().get(redisKey);
            if (raw == null) {
                // 对方失败已删除或键过期：再试占位
                if (Boolean.TRUE.equals(redisTemplate.opsForValue().setIfAbsent(redisKey, processing, TTL))) {
                    return Optional.empty();
                }
                continue;
            }
            Entry entry = parse(raw);
            if (entry == null) {
                // 记录损坏视为无记录：再试占位
                if (Boolean.TRUE.equals(redisTemplate.opsForValue().setIfAbsent(redisKey, processing, TTL))) {
                    return Optional.empty();
                }
                continue;
            }
            if (!entry.requestHash().equals(requestHash)) {
                throw new BizException(ErrorCode.IDEMPOTENCY_KEY_REUSED,
                        "幂等键已被不同请求使用", java.util.Map.of("scene", scene, "key", key));
            }
            if (STATE_DONE.equals(entry.state())) {
                return Optional.ofNullable(entry.body());
            }
        }
        log.warn("idempotency wait timeout userId={} scene={} key={}", userId, scene, key);
        throw new BizException(ErrorCode.CONFLICT, "同幂等键请求正在处理中，请稍后重试");
    }

    /** 业务成功：写入首次响应（重放窗口内直接返回）。 */
    public void complete(Long userId, String scene, String key, String requestHash, String bodyJson) {
        redisTemplate.opsForValue().set(redisKey(userId, scene, key),
                writeJson(new Entry(requestHash, STATE_DONE, bodyJson)), TTL);
    }

    /** 业务失败：删除占位（客户端可携带同一 key 重试）。 */
    public void fail(Long userId, String scene, String key) {
        redisTemplate.delete(redisKey(userId, scene, key));
    }

    static String redisKey(Long userId, String scene, String key) {
        return "idem:" + userId + ":" + scene + ":" + key;
    }

    private String writeJson(Entry entry) {
        try {
            return objectMapper.writeValueAsString(entry);
        } catch (Exception e) {
            throw new IllegalStateException("幂等记录序列化失败", e);
        }
    }

    private Entry parse(String raw) {
        try {
            return objectMapper.readValue(raw, Entry.class);
        } catch (Exception e) {
            // 记录损坏视为无记录（重新占位），不阻断业务
            log.warn("idempotency entry corrupt, treated as absent: {}", abbreviate(raw));
            return null;
        }
    }

    private static String abbreviate(String s) {
        return s == null ? "" : (s.length() <= 60 ? s : s.substring(0, 60) + "...");
    }
}
