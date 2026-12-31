package com.peilian.user.api;

import java.time.LocalDate;

/**
 * 某用户某自然日的两类配额快照（GET /users/me 的 quota 字段，docs/04 2.1）。
 * 上限来自配置，已用次数以 MySQL user_quota 为准。
 */
public record QuotaSnapshot(
        LocalDate date,
        int interviewLimit,
        int interviewUsed,
        int interviewRemaining,
        int diagLimit,
        int diagUsed,
        int diagRemaining) {
}
