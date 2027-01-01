package com.peilian.resume.internal.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.peilian.common.BizException;
import com.peilian.common.ErrorCode;
import com.peilian.common.HashUtils;
import com.peilian.common.idempotency.IdempotencyService;
import com.peilian.common.task.TaskQueue;
import com.peilian.resume.internal.diag.DiagnosisQueue;
import com.peilian.resume.internal.dto.DiagnosisCreateResponse;
import com.peilian.resume.internal.dto.DiagnosisDetailResponse;
import com.peilian.resume.internal.entity.JobTarget;
import com.peilian.resume.internal.entity.Resume;
import com.peilian.resume.internal.entity.ResumeDiagnosis;
import com.peilian.resume.internal.mapper.JobTargetMapper;
import com.peilian.resume.internal.mapper.ResumeDiagnosisMapper;
import com.peilian.resume.internal.mapper.ResumeMapper;
import com.peilian.user.api.QuotaService;
import com.peilian.user.api.QuotaType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * 简历诊断服务（docs/04 2.2、W2-05）。
 *
 * <p>create：幂等键防重复提交（Redis SETNX EX 600，同 key 重放返回首次结果、
 * 不同请求体 409/10009）→ 事务内校验（简历本人 + PARSED 409、岗位本人 404）→
 * 扣当日 RESUME_DIAG 配额（20029）→ 落库 PENDING → 提交后入队 stream:resume-diag；
 * 入队失败置 FAILED 并退配额（客户端可重新发起）。
 * 处理由 {@code DiagnosisWorker} 异步完成，前端按 docs/04 轮询 GET /diagnoses/{id}。
 */
@Service
public class ResumeDiagnosisService {

    private static final Logger log = LoggerFactory.getLogger(ResumeDiagnosisService.class);

    /** 幂等场景名（Redis 键 idem:{uid}:resume-diag:{key}）。 */
    public static final String IDEM_SCENE = "resume-diag";

    private final ResumeDiagnosisMapper diagnosisMapper;
    private final ResumeMapper resumeMapper;
    private final JobTargetMapper jobTargetMapper;
    private final IdempotencyService idempotencyService;
    private final QuotaService quotaService;
    private final TaskQueue taskQueue;
    private final TransactionTemplate transactionTemplate;
    private final ObjectMapper objectMapper;

    @Autowired
    public ResumeDiagnosisService(ResumeDiagnosisMapper diagnosisMapper, ResumeMapper resumeMapper,
                                  JobTargetMapper jobTargetMapper, IdempotencyService idempotencyService,
                                  QuotaService quotaService, TaskQueue taskQueue,
                                  TransactionTemplate transactionTemplate, ObjectMapper objectMapper) {
        this.diagnosisMapper = diagnosisMapper;
        this.resumeMapper = resumeMapper;
        this.jobTargetMapper = jobTargetMapper;
        this.idempotencyService = idempotencyService;
        this.quotaService = quotaService;
        this.taskQueue = taskQueue;
        this.transactionTemplate = transactionTemplate;
        this.objectMapper = objectMapper;
    }

    /**
     * 发起诊断（202 PENDING）。
     *
     * @param idempotencyKey 幂等键（必填，1-64 字符）
     */
    public DiagnosisCreateOutcome create(Long userId, Long resumeId, Long jobTargetId, String idempotencyKey) {
        Objects.requireNonNull(userId, "userId");
        validateKey(idempotencyKey);
        String requestHash = HashUtils.sha256Hex(resumeId + "|" + jobTargetId);

        // 1. 快路径重放（含同 key 不同请求体的 409 判定）
        Optional<String> stored = idempotencyService.checkReplay(userId, IDEM_SCENE, idempotencyKey, requestHash);
        if (stored.isEmpty()) {
            // 2. 占位（同 key 并发等待期间对方完成 → 直接重放）
            stored = idempotencyService.begin(userId, IDEM_SCENE, idempotencyKey, requestHash);
        }
        if (stored.isPresent()) {
            return new DiagnosisCreateOutcome(readResponse(stored.get()), true);
        }

        String body;
        Long diagnosisId;
        try {
            var result = transactionTemplate.execute(status -> doCreate(userId, resumeId, jobTargetId));
            diagnosisId = result.diagnosisId();
            body = result.bodyJson();
            idempotencyService.complete(userId, IDEM_SCENE, idempotencyKey, requestHash, body);
        } catch (RuntimeException e) {
            idempotencyService.fail(userId, IDEM_SCENE, idempotencyKey);
            throw e;
        }
        // 事务已提交，入队：失败则置 FAILED + 退配额（客户端轮询 GET /diagnoses/{id} 见终态）
        try {
            taskQueue.publish(DiagnosisQueue.STREAM,
                    Map.of(DiagnosisQueue.FIELD_DIAGNOSIS_ID, String.valueOf(diagnosisId)));
        } catch (RuntimeException e) {
            log.error("diagnosis {} enqueue failed, mark FAILED and refund quota", diagnosisId, e);
            markFailedQuietly(diagnosisId, "任务入队失败，请重新发起");
            quotaService.refund(userId, QuotaType.RESUME_DIAG);
        }
        return new DiagnosisCreateOutcome(readResponse(body), false);
    }

    /** 创建结果：response 为响应体；replayed=true 表示幂等重放（响应头 Idempotent-Replayed: true）。 */
    public record DiagnosisCreateOutcome(DiagnosisCreateResponse response, boolean replayed) {
    }

    /** 诊断详情（本人；不存在或不属于该用户一律 404）。 */
    public DiagnosisDetailResponse get(Long userId, Long diagnosisId) {
        Objects.requireNonNull(userId, "userId");
        ResumeDiagnosis diagnosis = diagnosisMapper.selectById(diagnosisId);
        if (diagnosis == null || !userId.equals(diagnosis.getUserId())) {
            throw new BizException(ErrorCode.NOT_FOUND, "诊断不存在");
        }
        return toDetail(diagnosis);
    }

    // ---------- 内部 ----------

    /** 事务内落库结果：诊断 ID + 待写幂等的响应体。 */
    private record CreatedDiagnosis(Long diagnosisId, String bodyJson) {
    }

    private CreatedDiagnosis doCreate(Long userId, Long resumeId, Long jobTargetId) {
        // 1. 简历校验：本人 + 未删除 + PARSED（未完成解析是状态冲突，不是参数错误）
        Resume resume = resumeMapper.selectById(resumeId);
        if (resume == null || resume.getDeletedAt() != null || !userId.equals(resume.getUserId())) {
            throw new BizException(ErrorCode.NOT_FOUND, "简历不存在");
        }
        if (!Resume.STATUS_PARSED.equals(resume.getParseStatus())) {
            throw new BizException(ErrorCode.CONFLICT,
                    "简历尚未解析完成，暂不能发起诊断", Map.of("parseStatus", resume.getParseStatus()));
        }
        // 2. 岗位校验：本人 + 未删除
        JobTarget target = jobTargetMapper.selectById(jobTargetId);
        if (target == null || target.getDeletedAt() != null || !userId.equals(target.getUserId())) {
            throw new BizException(ErrorCode.NOT_FOUND, "目标岗位不存在");
        }
        // 3. 配额（事务内扣减；后续入队失败走 FAILED + refund 补偿）
        quotaService.tryConsume(userId, QuotaType.RESUME_DIAG);
        // 4. 落库 PENDING
        ResumeDiagnosis diagnosis = new ResumeDiagnosis();
        diagnosis.setUserId(userId);
        diagnosis.setResumeId(resumeId);
        diagnosis.setJobTargetId(jobTargetId);
        diagnosis.setStatus(ResumeDiagnosis.STATUS_PENDING);
        diagnosisMapper.insert(diagnosis);
        log.info("diagnosis created userId={} diagnosisId={} resumeId={} jobTargetId={}",
                userId, diagnosis.getId(), resumeId, jobTargetId);

        DiagnosisCreateResponse response = new DiagnosisCreateResponse(
                diagnosis.getId(), ResumeDiagnosis.STATUS_PENDING);
        return new CreatedDiagnosis(diagnosis.getId(), writeJson(response));
    }

    private void markFailedQuietly(Long diagnosisId, String message) {
        try {
            ResumeDiagnosis patch = new ResumeDiagnosis();
            patch.setId(diagnosisId);
            patch.setStatus(ResumeDiagnosis.STATUS_FAILED);
            patch.setErrorMsg(message);
            diagnosisMapper.updateById(patch);
        } catch (RuntimeException e) {
            log.error("mark diagnosis {} FAILED failed", diagnosisId, e);
        }
    }

    private DiagnosisDetailResponse toDetail(ResumeDiagnosis diagnosis) {
        DiagnosisDetailResponse.DiagnosisResultView result = null;
        if (diagnosis.getResultJson() != null && !diagnosis.getResultJson().isBlank()) {
            try {
                result = objectMapper.readValue(diagnosis.getResultJson(),
                        DiagnosisDetailResponse.DiagnosisResultView.class);
            } catch (Exception e) {
                log.warn("diagnosis {} result_json corrupt: {}", diagnosis.getId(), e.getMessage());
            }
        }
        return new DiagnosisDetailResponse(diagnosis.getId(), diagnosis.getResumeId(),
                diagnosis.getJobTargetId(), diagnosis.getStatus(), diagnosis.getScore(),
                result, diagnosis.getErrorMsg(), diagnosis.getCreatedAt(), diagnosis.getUpdatedAt());
    }

    private DiagnosisCreateResponse readResponse(String body) {
        try {
            return objectMapper.readValue(body, DiagnosisCreateResponse.class);
        } catch (Exception e) {
            throw new BizException(ErrorCode.SYSTEM_ERROR, "幂等记录损坏", e);
        }
    }

    private String writeJson(DiagnosisCreateResponse response) {
        try {
            return objectMapper.writeValueAsString(response);
        } catch (Exception e) {
            throw new BizException(ErrorCode.SYSTEM_ERROR, "响应序列化失败", e);
        }
    }

    static void validateKey(String key) {
        if (key == null || key.isBlank() || key.length() > 64) {
            throw new BizException(ErrorCode.VALIDATION_FAILED,
                    "Idempotency-Key 必填且不超过 64 字符", Map.of("header", "Idempotency-Key"));
        }
    }
}
