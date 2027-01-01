package com.peilian.interview.internal.controller;

import com.peilian.common.ApiResponse;
import com.peilian.common.BizException;
import com.peilian.common.ErrorCode;
import com.peilian.interview.internal.dto.CreateOutcome;
import com.peilian.interview.internal.dto.InterviewCreateRequest;
import com.peilian.interview.internal.dto.SessionCreatedResponse;
import com.peilian.interview.internal.service.InterviewSessionService;
import com.peilian.user.api.CurrentUser;
import com.peilian.user.api.RateLimit;
import com.peilian.user.api.RateLimitScene;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 面试会话接口（docs/04 2.3，W2-04 只做创建）：
 * POST /api/v1/interviews —— 创建会话并同步生成首题（201），要求 Idempotency-Key 请求头；
 * 幂等重放返回首次结果并附 Idempotent-Replayed: true。
 * 列表/详情/答题/报告端点在 W3 陆续接入。
 */
@RestController
@RequestMapping("/api/v1/interviews")
public class InterviewSessionController {

    /** 幂等重放响应头（docs/04 第 4 节）。 */
    public static final String HEADER_IDEMPOTENT_REPLAYED = "Idempotent-Replayed";

    private final InterviewSessionService sessionService;

    public InterviewSessionController(InterviewSessionService sessionService) {
        this.sessionService = sessionService;
    }

    @PostMapping
    @RateLimit(RateLimitScene.INTERVIEW_CREATE)
    public ResponseEntity<ApiResponse<SessionCreatedResponse>> create(
            @AuthenticationPrincipal CurrentUser currentUser,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody InterviewCreateRequest request) {
        Long userId = requireUser(currentUser).id();
        CreateOutcome outcome = sessionService.create(userId, request, idempotencyKey);
        ResponseEntity.BodyBuilder builder = ResponseEntity.status(HttpStatus.CREATED);
        if (outcome.replayed()) {
            builder.header(HEADER_IDEMPOTENT_REPLAYED, "true");
        }
        return builder.body(ApiResponse.ok(outcome.response()));
    }

    private static CurrentUser requireUser(CurrentUser currentUser) {
        if (currentUser == null) {
            // 正常情况下由 SecurityFilterChain 拦截并返回 20001，此处仅防御性兜底
            throw new BizException(ErrorCode.UNAUTHORIZED);
        }
        return currentUser;
    }
}
