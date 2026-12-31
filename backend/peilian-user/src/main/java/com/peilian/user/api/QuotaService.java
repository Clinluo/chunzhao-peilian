package com.peilian.user.api;

import java.time.LocalDate;
import java.time.ZoneId;

/**
 * 每日配额服务（docs/02 6.2、docs/06 第 2 节）。
 *
 * <p>扣减以 MySQL 条件更新为准（绝不超发），Redis 仅做快速预检；自然日按 Asia/Shanghai 划分。
 * 配额不足时抛出 {@code BizException(QUOTA_EXCEEDED)}，{@code data} 为
 * {@code {type, limit, resetAt}}（resetAt 为次日零点 +08:00）。
 */
public interface QuotaService {

    /** 业务自然日时区（与数据库存储口径一致）。 */
    ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    /**
     * 尝试扣减一次配额。
     *
     * @return 扣减后的使用情况（limit/used/remaining）
     * @throws com.peilian.common.BizException 配额不足时抛 20029
     */
    QuotaUsage tryConsume(Long userId, QuotaType type, LocalDate usageDate);

    /** 以当前业务自然日扣减一次配额。 */
    default QuotaUsage tryConsume(Long userId, QuotaType type) {
        return tryConsume(userId, type, LocalDate.now(ZONE));
    }

    /** 查询某自然日两类配额快照（以 MySQL 为准）。 */
    QuotaSnapshot remaining(Long userId, LocalDate usageDate);

    /** 退回一次配额（异步任务失败补偿等场景），幂等：已用为 0 时不扣成负数。 */
    QuotaUsage refund(Long userId, QuotaType type, LocalDate usageDate);

    /** 退回当前业务自然日的一次配额。 */
    default QuotaUsage refund(Long userId, QuotaType type) {
        return refund(userId, type, LocalDate.now(ZONE));
    }
}
