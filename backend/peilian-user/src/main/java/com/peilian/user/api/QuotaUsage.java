package com.peilian.user.api;

/**
 * 单类配额的扣减/退回结果（已用与剩余次数）。
 */
public record QuotaUsage(QuotaType type, int limit, int used, int remaining) {
}
