package com.peilian.resume.internal.dto;

import com.fasterxml.jackson.databind.JsonNode;

import java.time.LocalDateTime;

/**
 * GET /api/v1/resumes/{id} 详情：PARSED 时 parsedJson 为结构化档案对象；FAILED 时带 parseError。
 * 不返回 storageKey 等存储细节；fileSize 使用基本类型 long，按数字序列化。
 */
public record ResumeDetailResponse(
        Long id,
        String fileName,
        long fileSize,
        String parseStatus,
        String parseError,
        JsonNode parsedJson,
        LocalDateTime createdAt,
        LocalDateTime updatedAt) {
}
