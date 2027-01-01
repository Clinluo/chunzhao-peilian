package com.peilian.resume.internal.controller;

import com.peilian.common.ApiResponse;
import com.peilian.common.BizException;
import com.peilian.common.ErrorCode;
import com.peilian.common.PageResult;
import com.peilian.resume.internal.dto.JobTargetCreatedResponse;
import com.peilian.resume.internal.dto.JobTargetDetailResponse;
import com.peilian.resume.internal.dto.JobTargetRequest;
import com.peilian.resume.internal.dto.JobTargetSummaryResponse;
import com.peilian.resume.internal.service.JobTargetService;
import com.peilian.user.api.CurrentUser;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 目标岗位接口（docs/04 2.2，W2-01）：
 * POST /api/v1/job-targets（新建 201）、GET /api/v1/job-targets（分页）、
 * GET /api/v1/job-targets/{id}（详情）、DELETE /api/v1/job-targets/{id}（软删 204）。
 * 全部要求登录且只能操作本人岗位（用户 ID 取自认证上下文）。
 */
@RestController
@RequestMapping("/api/v1/job-targets")
public class JobTargetController {

    private final JobTargetService jobTargetService;

    public JobTargetController(JobTargetService jobTargetService) {
        this.jobTargetService = jobTargetService;
    }

    @PostMapping
    public ResponseEntity<ApiResponse<JobTargetCreatedResponse>> create(
            @AuthenticationPrincipal CurrentUser currentUser,
            @Valid @RequestBody JobTargetRequest request) {
        Long userId = requireUser(currentUser).id();
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok(jobTargetService.create(userId, request)));
    }

    @GetMapping
    public ApiResponse<PageResult<JobTargetSummaryResponse>> list(
            @AuthenticationPrincipal CurrentUser currentUser,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.ok(jobTargetService.list(requireUser(currentUser).id(), page, size));
    }

    @GetMapping("/{id}")
    public ApiResponse<JobTargetDetailResponse> detail(
            @AuthenticationPrincipal CurrentUser currentUser,
            @PathVariable("id") Long id) {
        return ApiResponse.ok(jobTargetService.get(requireUser(currentUser).id(), id));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(
            @AuthenticationPrincipal CurrentUser currentUser,
            @PathVariable("id") Long id) {
        jobTargetService.softDelete(requireUser(currentUser).id(), id);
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
