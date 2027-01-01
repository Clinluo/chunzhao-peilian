package com.peilian.resume.internal.dto;

/**
 * 发起诊断响应（docs/04 2.2，W2-05，HTTP 202）。
 *
 * @param diagnosisId 诊断 ID
 * @param status      PENDING（异步处理，前端轮询 GET /diagnoses/{id}）
 */
public record DiagnosisCreateResponse(Long diagnosisId,
                                      String status) {
}
