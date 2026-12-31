package com.peilian.user.internal.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.peilian.common.BizException;
import com.peilian.common.ErrorCode;
import com.peilian.user.api.QuotaService;
import com.peilian.user.api.QuotaSnapshot;
import com.peilian.user.api.QuotaType;
import com.peilian.user.api.QuotaUsage;
import com.peilian.user.internal.config.QuotaProperties;
import com.peilian.user.internal.entity.UserQuota;
import com.peilian.user.internal.mapper.UserQuotaMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 每日配额实现（docs/02 6.2、docs/06 第 2 节）。
 *
 * <p>扣减流程：
 * <ol>
 *   <li><b>Redis 预检</b>（Lua 原子）：{@code quota:{uid}:{yyyyMMdd}:{type}} 未达上限则 INCR 并返回新值，
 *       已达上限直接返回 -1 快速拒绝（不访问 MySQL）；Redis 异常时降级放行到 MySQL，不阻断业务；</li>
 *   <li><b>MySQL 条件更新</b>（权威）：{@code UPDATE ... SET used = used + 1 WHERE user_id=? AND usage_date=?
 *       AND used < ?}；无当日记录时用 {@code INSERT IGNORE} 抢占，并发插入失败则重试一次条件更新；</li>
 *   <li>MySQL 判定超限（Redis 计数偏低/漂移）时，把 Redis 计数校正到上限后抛 20029；
 *       MySQL 异常时回滚本次 Redis 预增计数，不虚占额度。</li>
 * </ol>
 * Redis 键 TTL 至次日零点（Asia/Shanghai）后自动过期，无需额外清理任务。
 */
@Service
public class QuotaServiceImpl implements QuotaService {

    private static final Logger log = LoggerFactory.getLogger(QuotaServiceImpl.class);

    static final String KEY_PREFIX = "quota:";
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter DATE_KEY = DateTimeFormatter.BASIC_ISO_DATE;

    /** 预检并预增：返回 -1 表示已达上限；否则返回预增后的计数。 */
    private static final DefaultRedisScript<Long> PRECHECK_INCR_SCRIPT = new DefaultRedisScript<>("""
            local current = tonumber(redis.call('GET', KEYS[1]) or '0')
            local limit = tonumber(ARGV[1])
            if current >= limit then
                return -1
            end
            local n = redis.call('INCR', KEYS[1])
            if n == 1 or redis.call('PTTL', KEYS[1]) < 0 then
                redis.call('PEXPIRE', KEYS[1], ARGV[2])
            end
            return n
            """, Long.class);

    /** 回滚一次预增（计数大于 0 才减，避免出现负值）；保留原 TTL。 */
    private static final DefaultRedisScript<Long> ROLLBACK_DECR_SCRIPT = new DefaultRedisScript<>("""
            local current = tonumber(redis.call('GET', KEYS[1]) or '0')
            if current <= 0 then
                return 0
            end
            return redis.call('DECR', KEYS[1])
            """, Long.class);

    /** 把计数校正到上限（仅当当前值低于上限时写入，避免把并发预增值拉低）。 */
    private static final DefaultRedisScript<Long> CLAMP_TO_LIMIT_SCRIPT = new DefaultRedisScript<>("""
            local current = tonumber(redis.call('GET', KEYS[1]) or '0')
            local limit = tonumber(ARGV[1])
            if current < limit then
                redis.call('SET', KEYS[1], limit, 'PX', ARGV[2])
                return limit
            end
            if redis.call('PTTL', KEYS[1]) < 0 then
                redis.call('PEXPIRE', KEYS[1], ARGV[2])
            end
            return current
            """, Long.class);

    private final UserQuotaMapper quotaMapper;
    private final StringRedisTemplate redis;
    private final QuotaProperties properties;
    private final Clock clock;

    @Autowired
    public QuotaServiceImpl(UserQuotaMapper quotaMapper, StringRedisTemplate redis, QuotaProperties properties) {
        this(quotaMapper, redis, properties, Clock.system(ZONE));
    }

    QuotaServiceImpl(UserQuotaMapper quotaMapper, StringRedisTemplate redis, QuotaProperties properties, Clock clock) {
        this.quotaMapper = quotaMapper;
        this.redis = redis;
        this.properties = properties;
        this.clock = clock;
    }

    @Override
    public QuotaUsage tryConsume(Long userId, QuotaType type, LocalDate usageDate) {
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(usageDate, "usageDate");

        int limit = properties.limitOf(type);
        if (limit <= 0) {
            throw quotaExceeded(type, limit, usageDate);
        }

        String key = redisKey(userId, type, usageDate);
        long ttlMillis = ttlMillis(usageDate);
        Long precheck = precheck(key, limit, ttlMillis);
        if (precheck != null && precheck < 0) {
            throw quotaExceeded(type, limit, usageDate);
        }

        int used;
        try {
            used = consumeInDb(userId, type, usageDate, limit);
        } catch (RuntimeException e) {
            if (precheck != null) {
                rollback(key);
            }
            throw e;
        }
        if (used < 0) {
            // MySQL 判定已超限：Redis 计数可能因重启/淘汰偏低，校正到上限，后续请求快速拒绝
            if (precheck != null) {
                clamp(key, limit, ttlMillis);
            }
            throw quotaExceeded(type, limit, usageDate);
        }
        return new QuotaUsage(type, limit, used, Math.max(0, limit - used));
    }

    @Override
    public QuotaSnapshot remaining(Long userId, LocalDate usageDate) {
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(usageDate, "usageDate");

        UserQuota row = quotaMapper.selectOne(new LambdaQueryWrapper<UserQuota>()
                .eq(UserQuota::getUserId, userId)
                .eq(UserQuota::getUsageDate, usageDate));
        int interviewUsed = row == null ? 0 : Math.max(0, nullToZero(row.getInterviewUsed()));
        int diagUsed = row == null ? 0 : Math.max(0, nullToZero(row.getDiagUsed()));
        int interviewLimit = properties.limitOf(QuotaType.INTERVIEW);
        int diagLimit = properties.limitOf(QuotaType.RESUME_DIAG);
        return new QuotaSnapshot(
                usageDate,
                interviewLimit,
                interviewUsed,
                Math.max(0, interviewLimit - interviewUsed),
                diagLimit,
                diagUsed,
                Math.max(0, diagLimit - diagUsed));
    }

    @Override
    public QuotaUsage refund(Long userId, QuotaType type, LocalDate usageDate) {
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(usageDate, "usageDate");

        int limit = properties.limitOf(type);
        LocalDateTime now = LocalDateTime.now(clock);
        int updated = switch (type) {
            case INTERVIEW -> quotaMapper.refundInterview(userId, usageDate, now);
            case RESUME_DIAG -> quotaMapper.refundDiag(userId, usageDate, now);
        };
        if (updated == 1) {
            rollback(redisKey(userId, type, usageDate));
        }
        int used = currentUsed(userId, usageDate, type);
        return new QuotaUsage(type, limit, used, Math.max(0, limit - used));
    }

    // ---------- Redis 预检/补偿（包内可见便于单测直接替换） ----------

    /** 返回预增后的计数；-1 表示已达上限；null 表示 Redis 不可用（降级到 MySQL）。 */
    Long precheck(String key, int limit, long ttlMillis) {
        try {
            return redis.execute(PRECHECK_INCR_SCRIPT, List.of(key),
                    Integer.toString(limit), Long.toString(ttlMillis));
        } catch (RuntimeException e) {
            log.warn("配额预检 Redis 异常，降级为 MySQL 条件扣减 key={} err={}", key, e.toString());
            return null;
        }
    }

    void rollback(String key) {
        try {
            redis.execute(ROLLBACK_DECR_SCRIPT, List.of(key));
        } catch (RuntimeException e) {
            log.warn("配额 Redis 回滚失败 key={} err={}", key, e.toString());
        }
    }

    void clamp(String key, int limit, long ttlMillis) {
        try {
            redis.execute(CLAMP_TO_LIMIT_SCRIPT, List.of(key),
                    Integer.toString(limit), Long.toString(ttlMillis));
        } catch (RuntimeException e) {
            log.warn("配额 Redis 上限校正失败 key={} err={}", key, e.toString());
        }
    }

    // ---------- MySQL 条件扣减 ----------

    /**
     * 以 MySQL 为准扣减一次。
     *
     * @return 扣减后的已用次数（>=1）；-1 表示已达上限
     */
    private int consumeInDb(Long userId, QuotaType type, LocalDate usageDate, int limit) {
        LocalDateTime now = LocalDateTime.now(clock);

        int updated = consumeExisting(userId, type, usageDate, limit, now);
        if (updated == 1) {
            return Math.max(1, currentUsed(userId, usageDate, type));
        }

        // 当日尚无记录：INSERT IGNORE 抢占；并发下被别的请求先插入则返回 0，再重试条件更新
        int inserted = quotaMapper.insertIfAbsent(userId, usageDate,
                type == QuotaType.INTERVIEW ? 1 : 0,
                type == QuotaType.RESUME_DIAG ? 1 : 0,
                now, now);
        if (inserted == 1) {
            return 1;
        }

        updated = consumeExisting(userId, type, usageDate, limit, now);
        if (updated == 1) {
            return Math.max(1, currentUsed(userId, usageDate, type));
        }
        return -1;
    }

    private int consumeExisting(Long userId, QuotaType type, LocalDate usageDate, int limit, LocalDateTime now) {
        return switch (type) {
            case INTERVIEW -> quotaMapper.consumeInterview(userId, usageDate, limit, now);
            case RESUME_DIAG -> quotaMapper.consumeDiag(userId, usageDate, limit, now);
        };
    }

    private int currentUsed(Long userId, LocalDate usageDate, QuotaType type) {
        UserQuota row = quotaMapper.selectOne(new LambdaQueryWrapper<UserQuota>()
                .eq(UserQuota::getUserId, userId)
                .eq(UserQuota::getUsageDate, usageDate));
        if (row == null) {
            return 0;
        }
        return switch (type) {
            case INTERVIEW -> Math.max(0, nullToZero(row.getInterviewUsed()));
            case RESUME_DIAG -> Math.max(0, nullToZero(row.getDiagUsed()));
        };
    }

    // ---------- 辅助 ----------

    private BizException quotaExceeded(QuotaType type, int limit, LocalDate usageDate) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("type", type.name());
        data.put("limit", limit);
        data.put("resetAt", usageDate.plusDays(1).atStartOfDay(ZONE).toOffsetDateTime());
        return new BizException(ErrorCode.QUOTA_EXCEEDED, ErrorCode.QUOTA_EXCEEDED.defaultMessage(), data);
    }

    static String redisKey(Long userId, QuotaType type, LocalDate usageDate) {
        return KEY_PREFIX + userId + ":" + usageDate.format(DATE_KEY) + ":" + type.code();
    }

    private long ttlMillis(LocalDate usageDate) {
        long millis = Duration.between(clock.instant(),
                usageDate.plusDays(1).atStartOfDay(ZONE).toInstant()).toMillis();
        return Math.max(1000L, millis);
    }

    private static int nullToZero(Integer value) {
        return value == null ? 0 : value;
    }
}
