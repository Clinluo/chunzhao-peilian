package com.peilian.resume.internal.controller;

import com.peilian.common.ApiResponse;
import com.peilian.common.BizException;
import com.peilian.common.ErrorCode;
import com.peilian.common.PageResult;
import com.peilian.resume.internal.dto.ResumeDetailResponse;
import com.peilian.resume.internal.dto.ResumeSummaryResponse;
import com.peilian.resume.internal.dto.ResumeUploadResponse;
import com.peilian.resume.internal.dto.ResumeUploadResult;
import com.peilian.resume.internal.service.ResumeService;
import com.peilian.user.api.CurrentUser;
import com.peilian.user.api.RateLimit;
import com.peilian.user.api.RateLimitScene;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * 简历接口（docs/04 2.2）：
 * POST /resumes（multipart 字段 file；新建 202 / 重复返回已有 200）、GET /resumes（分页）、
 * GET /resumes/{id}（详情）、DELETE /resumes/{id}（软删 204）。
 * 全部要求登录且只能操作本人简历（用户 ID 取自认证上下文）。
 */
@RestController
@RequestMapping("/api/v1/resumes")
public class ResumeController {

    private final ResumeService resumeService;

    public ResumeController(ResumeService resumeService) {
        this.resumeService = resumeService;
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @RateLimit(RateLimitScene.RESUME_UPLOAD)
    public ResponseEntity<ApiResponse<ResumeUploadResponse>> upload(
            @AuthenticationPrincipal CurrentUser currentUser,
            @RequestPart("file") MultipartFile file) {
        ResumeUploadResult result = resumeService.upload(requireUser(currentUser).id(), file);
        ResumeUploadResponse body = new ResumeUploadResponse(
                result.id(), result.parseStatus(), result.fileName(), !result.createdNew());
        HttpStatus status = result.createdNew() ? HttpStatus.ACCEPTED : HttpStatus.OK;
        return ResponseEntity.status(status).body(ApiResponse.ok(body));
    }

    @GetMapping
    public ApiResponse<PageResult<ResumeSummaryResponse>> list(
            @AuthenticationPrincipal CurrentUser currentUser,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.ok(resumeService.list(requireUser(currentUser).id(), page, size));
    }

    @GetMapping("/{id}")
    public ApiResponse<ResumeDetailResponse> detail(
            @AuthenticationPrincipal CurrentUser currentUser,
            @PathVariable("id") Long id) {
        return ApiResponse.ok(resumeService.getDetail(requireUser(currentUser).id(), id));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(
            @AuthenticationPrincipal CurrentUser currentUser,
            @PathVariable("id") Long id) {
        resumeService.softDelete(requireUser(currentUser).id(), id);
        return ResponseEntity.noContent().build();
    }

    private static CurrentUser requireUser(CurrentUser currentUser) {
        if (currentUser == null) {
            // 正常情况下由 SecurityFilterChain 拦截并返回 20001，此处仅防御性兜底
            throw new BizException(ErrorCode.UNAUTHORIZED);
        }
        return currentUser;
    }
}
