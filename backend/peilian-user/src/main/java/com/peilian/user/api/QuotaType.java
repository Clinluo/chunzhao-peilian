package com.peilian.user.api;

/**
 * 每日配额类型，对应 {@code user_quota} 表的两个已用计数列（见 docs/03 第 3.1 节）。
 * <ul>
 *   <li>{@link #code()} 用于 Redis 键 {@code quota:{uid}:{yyyyMMdd}:{code}}；</li>
 *   <li>{@link #name()} 用于配额不足响应 {@code data.type}。</li>
 * </ul>
 */
public enum QuotaType {

    /** 模拟面试场次（user_quota.interview_used，默认每日 3 场）。 */
    INTERVIEW("interview"),

    /** 简历诊断次数（user_quota.diag_used，默认每日 5 次）。 */
    RESUME_DIAG("resume_diag");

    private final String code;

    QuotaType(String code) {
        this.code = code;
    }

    public String code() {
        return code;
    }
}
