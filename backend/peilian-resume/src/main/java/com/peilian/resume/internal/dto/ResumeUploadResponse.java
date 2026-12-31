package com.peilian.resume.internal.dto;

/**
 * POST /api/v1/resumes 响应（docs/04 2.2）。
 * 新建返回 202；同用户同文件重复上传返回已有记录（200，duplicated=true）。
 */
public record ResumeUploadResponse(Long id, String parseStatus, String fileName, boolean duplicated) {
}
