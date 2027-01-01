package com.peilian.interview.internal.dto;

/**
 * 创建结果（服务层 → 控制器，W2-04）。
 *
 * @param response 会话创建响应
 * @param replayed 是否幂等重放（true 时控制器加响应头 Idempotent-Replayed: true）
 */
public record CreateOutcome(SessionCreatedResponse response,
                            boolean replayed) {
}
