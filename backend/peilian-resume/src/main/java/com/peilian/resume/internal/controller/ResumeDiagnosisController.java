package com.peilian.resume.internal.controller;

import com.peilian.common.ApiResponse;
import com.peilian.common.BizException;
import com.peilian.common.ErrorCode;
import com.peilian.resume.internal.dto.DiagnosisCreateRequest;
import com.peilian.resume.internal.dto.DiagnosisCreateResponse;
import com.peilian.resume.internal.dto.DiagnosisDetailResponse;
import com.peilian.resume.internal.service.ResumeDiagnosisService;
import com.peilian.user.api.CurrentUser;
import com.peilian.user.api.RateLimit;
import com.peilian.user.api.RateLimitScene;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 简历诊断接口（docs/04 2.2，W2-05）：
 * POST /api/v1/resumes/{resumeId}/diagnoses —— 发起诊断（202 PENDING），要求 Idempotency-Key；
 * GET /api/v1/diagnoses/{id} —— 轮询诊断结果（SUCCEEDED 时含 score 与 5 条改写建议）。
 */
@RestController
@RequestMapping("/api/v1")
@Validated
public class ResumeDiagnosisController {

    /** 幂等重放响应头（docs/04 第 4 节）。 */
    public static final String HEADER_IDEMPOTENT_REPLAYED = "Idempotent-Replayed";

    private final ResumeDiagnosisService diagnosisService;

    public ResumeDiagnosisController(ResumeDiagnosisService diagnosisService) {
        this.diagnosisService = diagnosisService;
    }

    @PostMapping("/resumes/{resumeId}/diagnoses")
    @RateLimit(RateLimitScene.DIAGNOSIS_CREATE)
    public ResponseEntity<ApiResponse<DiagnosisCreateResponse>> create(
            @AuthenticationPrincipal CurrentUser currentUser,
            @PathVariable("resumeId") @NotNull Long resumeId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody DiagnosisCreateRequest request) {
        Long userId = requireUser(currentUser).id();
        ResumeDiagnosisService.DiagnosisCreateOutcome outcome =
                diagnosisService.create(userId, resumeId, request.jobTargetId(), idempotencyKey);
        ResponseEntity.BodyBuilder builder = ResponseEntity.status(HttpStatus.ACCEPTED);
        if (outcome.replayed()) {
            builder.header(HEADER_IDEMPOTENT_REPLAYED, "true");
        }
        return builder.body(ApiResponse.ok(outcome.response()));
    }

    @GetMapping("/diagnoses/{id}")
    public ResponseEntity<ApiResponse<DiagnosisDetailResponse>> get(
            @AuthenticationPrincipal CurrentUser currentUser,
            @PathVariable("id") @NotNull Long id) {
        Long userId = requireUser(currentUser).id();
        return ResponseEntity.ok(ApiResponse.ok(diagnosisService.get(userId, id)));
    }

    private static CurrentUser requireUser(CurrentUser currentUser) {
        if (currentUser == null) {
            throw new BizException(ErrorCode.UNAUTHORIZED);
        }
        return currentUser;
    }
}
