package com.peilian.interview.internal.dto;

/**
 * 创建面试会话响应（docs/04 2.3，W2-04）。
 *
 * @param sessionId     会话 ID
 * @param status        IN_PROGRESS（首题就绪即开始）
 * @param questionCount 计划题量
 * @param firstTurn     首题回合
 */
public record SessionCreatedResponse(Long sessionId,
                                     String status,
                                     Integer questionCount,
                                     FirstTurnResponse firstTurn) {
}
