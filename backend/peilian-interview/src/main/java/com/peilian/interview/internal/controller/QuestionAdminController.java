package com.peilian.interview.internal.controller;

import com.peilian.common.ApiResponse;
import com.peilian.common.BizException;
import com.peilian.common.ErrorCode;
import com.peilian.common.PageResult;
import com.peilian.interview.internal.dto.QuestionCreatedResponse;
import com.peilian.interview.internal.dto.QuestionDetailResponse;
import com.peilian.interview.internal.dto.QuestionImportResult;
import com.peilian.interview.internal.dto.QuestionReindexResult;
import com.peilian.interview.internal.dto.QuestionStatusRequest;
import com.peilian.interview.internal.dto.QuestionStatusResponse;
import com.peilian.interview.internal.dto.QuestionSummaryResponse;
import com.peilian.interview.internal.dto.QuestionUpsertRequest;
import com.peilian.interview.internal.service.QuestionService;
import com.peilian.interview.internal.vector.VectorIndexService;
import com.peilian.user.api.CurrentUser;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * 管理端题库接口（docs/04 2.5，W2-01）：
 * GET /api/v1/admin/questions（筛选分页）、GET /{id}（详情）、POST（新建）、PUT /{id}（编辑）、
 * PATCH /{id}/status（上下线）、POST /import（JSONL 导入）。
 * 全部要求 ADMIN：SecurityFilterChain 已拦截 /api/v1/admin/**，类上 @PreAuthorize 双重保险，方法内再做防御性校验。
 * 审计（@Audit + 审计切面）在 W5 peilian-admin 模块统一接入。
 */
@RestController
@RequestMapping("/api/v1/admin/questions")
@PreAuthorize("hasRole('ADMIN')")
public class QuestionAdminController {

    private final QuestionService questionService;
    private final VectorIndexService vectorIndexService;

    public QuestionAdminController(QuestionService questionService, VectorIndexService vectorIndexService) {
        this.questionService = questionService;
        this.vectorIndexService = vectorIndexService;
    }

    @GetMapping
    public ApiResponse<PageResult<QuestionSummaryResponse>> list(
            @AuthenticationPrincipal CurrentUser currentUser,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String positionTag,
            @RequestParam(required = false) String category,
            @RequestParam(required = false) String difficulty,
            @RequestParam(required = false) Integer status,
            @RequestParam(required = false) String keyword) {
        requireAdmin(currentUser);
        return ApiResponse.ok(questionService.page(page, size, positionTag, category, difficulty, status, keyword));
    }

    @GetMapping("/{id}")
    public ApiResponse<QuestionDetailResponse> detail(
            @AuthenticationPrincipal CurrentUser currentUser,
            @PathVariable("id") Long id) {
        requireAdmin(currentUser);
        return ApiResponse.ok(questionService.get(id));
    }

    @PostMapping
    public ResponseEntity<ApiResponse<QuestionCreatedResponse>> create(
            @AuthenticationPrincipal CurrentUser currentUser,
            @Valid @RequestBody QuestionUpsertRequest request) {
        requireAdmin(currentUser);
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(questionService.create(request)));
    }

    @PutMapping("/{id}")
    public ApiResponse<QuestionDetailResponse> update(
            @AuthenticationPrincipal CurrentUser currentUser,
            @PathVariable("id") Long id,
            @Valid @RequestBody QuestionUpsertRequest request) {
        requireAdmin(currentUser);
        return ApiResponse.ok(questionService.update(id, request));
    }

    @PatchMapping("/{id}/status")
    public ApiResponse<QuestionStatusResponse> updateStatus(
            @AuthenticationPrincipal CurrentUser currentUser,
            @PathVariable("id") Long id,
            @Valid @RequestBody QuestionStatusRequest request) {
        requireAdmin(currentUser);
        return ApiResponse.ok(questionService.updateStatus(id, request.status()));
    }

    @PostMapping(value = "/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<QuestionImportResult> importJsonl(
            @AuthenticationPrincipal CurrentUser currentUser,
            @RequestPart("file") MultipartFile file) {
        requireAdmin(currentUser);
        if (file == null || file.isEmpty()) {
            throw new BizException(ErrorCode.IMPORT_FORMAT_ERROR, "导入文件为空");
        }
        String content;
        try {
            content = new String(file.getBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new BizException(ErrorCode.IMPORT_FORMAT_ERROR, "读取导入文件失败");
        }
        return ApiResponse.ok(questionService.importJsonl(content));
    }

    /** 全量重建向量索引（换 embedding 模型、大量导入或索引异常后手动触发）。 */
    @PostMapping("/reindex")
    public ApiResponse<QuestionReindexResult> reindex(@AuthenticationPrincipal CurrentUser currentUser) {
        requireAdmin(currentUser);
        return ApiResponse.ok(QuestionReindexResult.of(vectorIndexService.reindexAll()));
    }

    private static void requireAdmin(CurrentUser currentUser) {
        if (currentUser == null) {
            // 正常情况下由 SecurityFilterChain 拦截并返回 20001，此处仅防御性兜底
            throw new BizException(ErrorCode.UNAUTHORIZED);
        }
        if (!currentUser.isAdmin()) {
            throw new BizException(ErrorCode.FORBIDDEN);
        }
    }
}
