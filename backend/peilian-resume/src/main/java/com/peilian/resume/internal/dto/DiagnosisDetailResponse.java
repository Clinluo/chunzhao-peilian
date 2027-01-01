package com.peilian.resume.internal.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 诊断详情响应（docs/04 2.2，W2-05）：未完成时 result 为 null，FAILED 时 errorMsg 有值。
 *
 * @param id          诊断 ID
 * @param resumeId    简历 ID
 * @param jobTargetId 目标岗位 ID
 * @param status      PENDING / RUNNING / SUCCEEDED / FAILED
 * @param score       匹配分 0-100（未完成时 null）
 * @param result      诊断结果（未完成时 null）
 * @param errorMsg    失败原因（未失败时 null）
 */
public record DiagnosisDetailResponse(Long id,
                                      Long resumeId,
                                      Long jobTargetId,
                                      String status,
                                      Integer score,
                                      DiagnosisResultView result,
                                      String errorMsg,
                                      LocalDateTime createdAt,
                                      LocalDateTime updatedAt) {

    /**
     * 诊断结果视图（对应 result_json，schemaVersion=1；反序列化兼容额外字段）。
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record DiagnosisResultView(Integer score,
                                      List<String> matchedSkills,
                                      List<String> missingSkills,
                                      List<SuggestionView> suggestions,
                                      String summary) {
    }

    /** 单条改写建议。 */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record SuggestionView(String before,
                                 String after,
                                 String reason) {
    }
}
