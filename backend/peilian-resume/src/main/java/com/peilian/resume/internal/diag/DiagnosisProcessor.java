package com.peilian.resume.internal.diag;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.peilian.ai.api.AiGateway;
import com.peilian.ai.api.AiScene;
import com.peilian.ai.api.ChatCommand;
import com.peilian.ai.api.ChatResult;
import com.peilian.common.BizException;
import com.peilian.common.TraceIdHolder;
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
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.Objects;

/**
 * 简历诊断处理器（W2-05）：
 * PENDING → RUNNING（条件更新抢占，防重复消费）→ 调 AI（RESUME_DIAG）→ 解析校验
 * → 不合规时带修复指令重试一次 → 仍不合规置 FAILED；成功写 score + result_json 置 SUCCEEDED。
 * 业务失败不重试不进死信（用户可重新发起）；基础设施异常（DB 故障等）不 ACK 留 pending，
 * 由 Worker 的 XCLAIM 接管重放（重放对终态诊断幂等跳过）。
 */
@Component
public class DiagnosisProcessor {

    private static final Logger log = LoggerFactory.getLogger(DiagnosisProcessor.class);

    private final ResumeDiagnosisMapper diagnosisMapper;
    private final ResumeMapper resumeMapper;
    private final JobTargetMapper jobTargetMapper;
    private final AiGateway aiGateway;
    private final DiagnosisResultParser resultParser;
    private final DiagnosisProperties properties;
    private final ObjectMapper objectMapper;
    private final QuotaService quotaService;

    @Autowired
    public DiagnosisProcessor(ResumeDiagnosisMapper diagnosisMapper, ResumeMapper resumeMapper,
                              JobTargetMapper jobTargetMapper, AiGateway aiGateway,
                              DiagnosisProperties properties, ObjectMapper objectMapper,
                              QuotaService quotaService) {
        this(diagnosisMapper, resumeMapper, jobTargetMapper, aiGateway, properties, objectMapper,
                new DiagnosisResultParser(objectMapper), quotaService);
    }

    DiagnosisProcessor(ResumeDiagnosisMapper diagnosisMapper, ResumeMapper resumeMapper,
                       JobTargetMapper jobTargetMapper, AiGateway aiGateway,
                       DiagnosisProperties properties, ObjectMapper objectMapper,
                       DiagnosisResultParser resultParser, QuotaService quotaService) {
        this.diagnosisMapper = diagnosisMapper;
        this.resumeMapper = resumeMapper;
        this.jobTargetMapper = jobTargetMapper;
        this.aiGateway = aiGateway;
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.resultParser = resultParser;
        this.quotaService = quotaService;
    }

    /**
     * 处理一条诊断（Worker 与测试手动驱动）。
     *
     * @return true = 已终态或无需处理（调用方可 ACK）；false = 基础设施异常（留 pending 接管重放）
     */
    public boolean process(Long diagnosisId) {
        Objects.requireNonNull(diagnosisId, "diagnosisId");
        ResumeDiagnosis diagnosis = diagnosisMapper.selectById(diagnosisId);
        if (diagnosis == null) {
            log.warn("diagnosis {} not found, skip", diagnosisId);
            return true;
        }
        if (ResumeDiagnosis.STATUS_SUCCEEDED.equals(diagnosis.getStatus())
                || ResumeDiagnosis.STATUS_FAILED.equals(diagnosis.getStatus())) {
            // 接管重放/重复投递：终态幂等跳过
            return true;
        }
        if (ResumeDiagnosis.STATUS_PENDING.equals(diagnosis.getStatus())) {
            // PENDING → RUNNING（条件更新抢占；0 行 = 已被其他消费者认领，跳过）
            int claimed = diagnosisMapper.update(null, claimUpdate(diagnosis.getId()));
            if (claimed == 0) {
                return true;
            }
            diagnosis.setStatus(ResumeDiagnosis.STATUS_RUNNING);
        } else if (!ResumeDiagnosis.STATUS_RUNNING.equals(diagnosis.getStatus())) {
            return true;
        }

        try {
            runWithTrace(diagnosis);
            return true;
        } catch (BizException e) {
            // 业务失败（含 AI 不可用 70001）：置 FAILED 终态，调用方可 ACK
            fail(diagnosis.getId(), diagnosis.getUserId(), abbreviate(e.getMessage(), 200));
            return true;
        } catch (RuntimeException e) {
            // 基础设施异常：不推进，消息留 pending 由接管重放
            log.error("diagnosis {} infra failure, left for reclaim", diagnosisId, e);
            return false;
        }
    }

    /**
     * Worker 线程无 HTTP 上下文（MDC 无 traceId）：为空时生成临时 traceId 并写入 MDC，
     * 保证 llm_call_logs.trace_id（NOT NULL）与本次诊断日志可关联；结束后仅清理自己设置的值。
     */
    private void runWithTrace(ResumeDiagnosis diagnosis) {
        String trace = TraceIdHolder.currentOrEmpty();
        boolean ownsTrace = trace.isEmpty();
        if (ownsTrace) {
            trace = java.util.UUID.randomUUID().toString().replace("-", "");
            TraceIdHolder.set(trace);
        }
        try {
            run(diagnosis);
        } finally {
            if (ownsTrace) {
                TraceIdHolder.clear();
            }
        }
    }

    private void run(ResumeDiagnosis diagnosis) {
        Resume resume = resumeMapper.selectById(diagnosis.getResumeId());
        if (resume == null || resume.getDeletedAt() != null
                || !Resume.STATUS_PARSED.equals(resume.getParseStatus())) {
            fail(diagnosis.getId(), diagnosis.getUserId(), "简历不存在或尚未解析完成");
            return;
        }
        JobTarget target = jobTargetMapper.selectById(diagnosis.getJobTargetId());
        if (target == null || target.getDeletedAt() != null) {
            fail(diagnosis.getId(), diagnosis.getUserId(), "目标岗位不存在或已删除");
            return;
        }

        DiagnosisPromptAssembler.AssembledPrompt prompt = DiagnosisPromptAssembler.assemble(
                target.getTitle(), target.getJdText(), resume.getMaskedText(),
                properties.getJdMaxChars(), properties.getAiMaxChars());
        ChatResult result = chat(diagnosis, prompt);

        DiagnosisResult parsed = resultParser.parse(result.content()).orElse(null);
        if (parsed == null) {
            // docs/06：诊断 Schema 不合规时修复——带修复指令重试一次
            parsed = repairOnce(diagnosis, prompt, result);
        }
        if (parsed == null) {
            fail(diagnosis.getId(), diagnosis.getUserId(), "AI 输出格式异常，修复重试后仍不合规");
            return;
        }
        succeed(diagnosis, parsed, result);
    }

    /** 带修复指令重试（次数受 peilian.resume.diag.max-repair-retries 控制，默认 1）。 */
    private DiagnosisResult repairOnce(ResumeDiagnosis diagnosis,
                                       DiagnosisPromptAssembler.AssembledPrompt prompt,
                                       ChatResult badResult) {
        for (int i = 0; i < Math.max(0, properties.getMaxRepairRetries()); i++) {
            DiagnosisPromptAssembler.AssembledPrompt fixPrompt = DiagnosisPromptAssembler.repair(
                    prompt, badResult.content(), "缺少必需字段或 suggestions 不是 5 条");
            ChatResult fixResult = chat(diagnosis, fixPrompt);
            DiagnosisResult parsed = resultParser.parse(fixResult.content()).orElse(null);
            if (parsed != null) {
                log.info("diagnosis {} repaired after {} retry", diagnosis.getId(), i + 1);
                return parsed;
            }
        }
        return null;
    }

    private ChatResult chat(ResumeDiagnosis diagnosis, DiagnosisPromptAssembler.AssembledPrompt prompt) {
        ChatCommand command = ChatCommand.of(AiScene.RESUME_DIAG, prompt.systemPrompt(), prompt.userPrompt())
                .withTrace(TraceIdHolder.currentOrEmpty(), diagnosis.getUserId());
        return aiGateway.chat(command);
    }

    private void succeed(ResumeDiagnosis diagnosis, DiagnosisResult result, ChatResult ai) {
        String json;
        try {
            json = objectMapper.writeValueAsString(result);
        } catch (Exception e) {
            throw new IllegalStateException("诊断结果序列化失败", e);
        }
        int updated = diagnosisMapper.update(null,
                new LambdaUpdateWrapper<ResumeDiagnosis>()
                        .eq(ResumeDiagnosis::getId, diagnosis.getId())
                        .eq(ResumeDiagnosis::getStatus, ResumeDiagnosis.STATUS_RUNNING)
                        .set(ResumeDiagnosis::getStatus, ResumeDiagnosis.STATUS_SUCCEEDED)
                        .set(ResumeDiagnosis::getScore, result.score())
                        .set(ResumeDiagnosis::getResultJson, json)
                        .set(ResumeDiagnosis::getUpdatedAt, LocalDateTime.now()));
        if (updated > 0) {
            log.info("diagnosis {} succeeded score={} provider={} model={} latencyMs={} suggestions={}",
                    diagnosis.getId(), result.score(), ai.provider(), ai.model(), ai.latencyMs(),
                    result.suggestions().size());
        }
    }

    private void fail(Long diagnosisId, Long userId, String message) {
        diagnosisMapper.update(null,
                new LambdaUpdateWrapper<ResumeDiagnosis>()
                        .eq(ResumeDiagnosis::getId, diagnosisId)
                        .in(ResumeDiagnosis::getStatus,
                                ResumeDiagnosis.STATUS_PENDING, ResumeDiagnosis.STATUS_RUNNING)
                        .set(ResumeDiagnosis::getStatus, ResumeDiagnosis.STATUS_FAILED)
                        .set(ResumeDiagnosis::getErrorMsg, message)
                        .set(ResumeDiagnosis::getUpdatedAt, LocalDateTime.now()));
        // docs/06 第 7 节：失败置 FAILED 并退当日 RESUME_DIAG 配额（幂等，避免用户为失败诊断买单）
        try {
            quotaService.refund(userId, QuotaType.RESUME_DIAG);
        } catch (RuntimeException e) {
            log.error("diagnosis {} quota refund failed", diagnosisId, e);
        }
        log.warn("diagnosis {} failed: {}", diagnosisId, message);
    }

    private LambdaUpdateWrapper<ResumeDiagnosis> claimUpdate(Long diagnosisId) {
        return new LambdaUpdateWrapper<ResumeDiagnosis>()
                .eq(ResumeDiagnosis::getId, diagnosisId)
                .eq(ResumeDiagnosis::getStatus, ResumeDiagnosis.STATUS_PENDING)
                .set(ResumeDiagnosis::getStatus, ResumeDiagnosis.STATUS_RUNNING)
                .set(ResumeDiagnosis::getUpdatedAt, LocalDateTime.now());
    }

    private static String abbreviate(String s, int max) {
        if (s == null) {
            return "";
        }
        return s.length() <= max ? s : s.substring(0, max) + "...";
    }
}
