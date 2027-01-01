package com.peilian.interview.internal.dto;

/**
 * 首题回合（docs/04 2.3：firstTurn:{id,seq,type,content}，W2-04）。
 *
 * @param id         回合 ID（后续提交回答用）
 * @param seq        会话内序号（首题为 1）
 * @param type       QUESTION
 * @param content    题目文本
 * @param questionId 选题来源题库题目 ID
 * @param degraded   是否降级产出（AI 输出不可解析时直接用检索题干）
 */
public record FirstTurnResponse(Long id,
                                Integer seq,
                                String type,
                                String content,
                                Long questionId,
                                boolean degraded) {
}
