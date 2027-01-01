package com.peilian.interview.internal.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.peilian.ai.api.AiGateway;
import com.peilian.common.BizException;
import com.peilian.common.ErrorCode;
import com.peilian.common.HashUtils;
import com.peilian.interview.internal.dto.CreateOutcome;
import com.peilian.interview.internal.dto.FirstTurnResponse;
import com.peilian.interview.internal.dto.InterviewCreateRequest;
import com.peilian.interview.internal.dto.SessionCreatedResponse;
import com.peilian.interview.internal.entity.InterviewSession;
import com.peilian.interview.internal.entity.InterviewTurn;
import com.peilian.interview.internal.idempotency.IdempotencyService;
import com.peilian.interview.internal.mapper.InterviewSessionMapper;
import com.peilian.interview.internal.mapper.InterviewTurnMapper;
import com.peilian.interview.internal.model.Difficulty;
import com.peilian.interview.internal.model.InterviewStatus;
import com.peilian.interview.internal.model.TurnStatus;
import com.peilian.interview.internal.model.TurnType;
import com.peilian.interview.internal.session.FirstQuestionGenerator;
import com.peilian.interview.internal.session.GeneratedQuestion;
import com.peilian.interview.internal.session.PromptAssembler;
import com.peilian.interview.internal.session.SessionCreateLock;
import com.peilian.interview.internal.session.SessionStateMachine;
import com.peilian.resume.api.JobTargetQueryService;
import com.peilian.resume.api.JobTargetView;
import com.peilian.resume.api.ResumeProfile;
import com.peilian.resume.api.ResumeQueryService;
import com.peilian.user.api.QuotaService;
import com.peilian.user.api.QuotaType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * 面试会话服务：创建会话 + 首题生成（docs/04 2.3、docs/06 第 5 节步骤 7，W2-04）。
 *
 * <p>创建链路（事务内，失败整体回滚，配额随事务回滚无需手动退还）：
 * 幂等检查/占位 → 用户级创建锁（跨 key 并发串行化）→ 校验简历 PARSED 归属、岗位归属
 * → 进行中拦截（409 40009，data.existingSessionId）→ 扣配额（20029）→ 建会话（CREATED）
 * → 检索 + AI 生成首题（degraded 兜底见 {@link FirstQuestionGenerator}）→ 落首题回合（seq=1 READY）
 * → 状态机 CREATED→IN_PROGRESS（乐观锁 version 0→1）。
 *
 * <p>幂等（docs/04 第 4 节）：{@code Idempotency-Key} 必填（1-64 字符）；同 key 同请求体 10 分钟内
 * 重放返回首次结果（响应头 Idempotent-Replayed: true）；同 key 不同请求体 → 409 10009。
 */
@Service
public class InterviewSessionService {

    private static final Logger log = LoggerFactory.getLogger(InterviewSessionService.class);

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final String IDEM_SCENE = "interview-create";
    private static final int IDEM_KEY_MAX = 64;
    private static final int COMPANY_MAX = 64;

    private final InterviewSessionMapper sessionMapper;
    private final InterviewTurnMapper turnMapper;
    private final SessionStateMachine stateMachine;
    private final ResumeQueryService resumeQueryService;
    private final JobTargetQueryService jobTargetQueryService;
    private final QuotaService quotaService;
    private final FirstQuestionGenerator firstQuestionGenerator;
    private final IdempotencyService idempotencyService;
    private final SessionCreateLock createLock;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final TransactionTemplate transactionTemplate;

    @Autowired
    public InterviewSessionService(InterviewSessionMapper sessionMapper,
                                   InterviewTurnMapper turnMapper,
                                   SessionStateMachine stateMachine,
                                   ResumeQueryService resumeQueryService,
                                   JobTargetQueryService jobTargetQueryService,
                                   QuotaService quotaService,
                                   FirstQuestionGenerator firstQuestionGenerator,
                                   IdempotencyService idempotencyService,
                                   SessionCreateLock createLock,
                                   ObjectMapper objectMapper,
                                   PlatformTransactionManager transactionManager) {
        this(sessionMapper, turnMapper, stateMachine, resumeQueryService, jobTargetQueryService,
                quotaService, firstQuestionGenerator, idempotencyService, createLock, objectMapper,
                Clock.system(ZONE), new TransactionTemplate(Objects.requireNonNull(transactionManager)));
    }

    InterviewSessionService(InterviewSessionMapper sessionMapper,
                            InterviewTurnMapper turnMapper,
                            SessionStateMachine stateMachine,
                            ResumeQueryService resumeQueryService,
                            JobTargetQueryService jobTargetQueryService,
                            QuotaService quotaService,
                            FirstQuestionGenerator firstQuestionGenerator,
                            IdempotencyService idempotencyService,
                            SessionCreateLock createLock,
                            ObjectMapper objectMapper,
                            Clock clock,
                            TransactionTemplate transactionTemplate) {
        this.sessionMapper = Objects.requireNonNull(sessionMapper, "sessionMapper");
        this.turnMapper = Objects.requireNonNull(turnMapper, "turnMapper");
        this.stateMachine = Objects.requireNonNull(stateMachine, "stateMachine");
        this.resumeQueryService = Objects.requireNonNull(resumeQueryService, "resumeQueryService");
        this.jobTargetQueryService = Objects.requireNonNull(jobTargetQueryService, "jobTargetQueryService");
        this.quotaService = Objects.requireNonNull(quotaService, "quotaService");
        this.firstQuestionGenerator = Objects.requireNonNull(firstQuestionGenerator, "firstQuestionGenerator");
        this.idempotencyService = Objects.requireNonNull(idempotencyService, "idempotencyService");
        this.createLock = Objects.requireNonNull(createLock, "createLock");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.transactionTemplate = Objects.requireNonNull(transactionTemplate, "transactionTemplate");
    }

    /**
     * 创建面试会话并生成首题。
     *
     * @throws BizException 10002 幂等键缺失/过长或参数非法；10004 简历/岗位不存在；
     *                     10009 幂等键复用或同 key 并发超时；20029 配额不足；
     *                     40009 已有进行中会话；40010 状态机冲突；70001 AI 不可用
     */
    public CreateOutcome create(Long userId, InterviewCreateRequest request, String idempotencyKey) {
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(request, "request");
        validateIdempotencyKey(idempotencyKey);
        String requestHash = HashUtils.sha256Hex(writeRequestJson(request));

        // 1. 快路径重放（含同 key 不同请求体的 409 判定）
        Optional<String> stored = idempotencyService.checkReplay(userId, IDEM_SCENE, idempotencyKey, requestHash);
        if (stored.isEmpty()) {
            // 2. 占位（同 key 并发等待期间对方完成 → 直接重放）
            stored = idempotencyService.begin(userId, IDEM_SCENE, idempotencyKey, requestHash);
        }
        if (stored.isPresent()) {
            return new CreateOutcome(readResponse(stored.get()), true);
        }

        // 3. 用户级创建锁：跨 key 并发串行化，保证"并发 N 次仅 1 个成功"
        if (!createLock.acquireWithWait(userId, SessionCreateLock.DEFAULT_WAIT_MS)) {
            log.warn("session create lock wait timeout userId={}", userId);
        }
        try {
            String body = transactionTemplate.execute(status -> doCreate(userId, request));
            idempotencyService.complete(userId, IDEM_SCENE, idempotencyKey, requestHash, body);
            return new CreateOutcome(readResponse(body), false);
        } catch (RuntimeException e) {
            idempotencyService.fail(userId, IDEM_SCENE, idempotencyKey);
            throw e;
        } finally {
            createLock.release(userId);
        }
    }

    // ---------- 事务内创建 ----------

    private String doCreate(Long userId, InterviewCreateRequest request) {
        LocalDateTime now = LocalDateTime.now(clock);

        // 1. 简历：本人且已解析
        ResumeProfile resume = resumeQueryService.getProfile(userId, request.resumeId());
        if (!resume.parsed()) {
            throw new BizException(ErrorCode.VALIDATION_FAILED,
                    "简历尚未解析完成，无法开始面试（当前 " + resume.parseStatus() + "）");
        }
        // 2. 目标岗位：本人未删除
        JobTargetView target = jobTargetQueryService.getOwned(userId, request.jobTargetId());
        // 3. 进行中拦截（IN_PROGRESS / REPORT_GENERATING）
        InterviewSession active = findActiveSession(userId);
        if (active != null) {
            throw new BizException(ErrorCode.INTERVIEW_ALREADY_IN_PROGRESS,
                    "已有进行中的面试", Map.of("existingSessionId", active.getId()));
        }
        // 4. 难度/公司参数校验（先于配额，参数错误不扣配额；难度缺省 NORMAL）
        String rawDifficulty = request.difficulty() == null || request.difficulty().isBlank()
                ? Difficulty.NORMAL.name() : request.difficulty();
        Difficulty difficulty = Difficulty.parse(rawDifficulty);
        if (difficulty == null) {
            throw new BizException(ErrorCode.VALIDATION_FAILED,
                    "difficulty 仅支持 " + Difficulty.allowedValues());
        }
        String company = normalizeCompany(request.company());
        // 5. 配额（事务内，失败回滚即自动退还）
        quotaService.tryConsume(userId, QuotaType.INTERVIEW);

        // 5. 建会话（CREATED）
        InterviewSession session = new InterviewSession();
        session.setUserId(userId);
        session.setResumeId(request.resumeId());
        session.setJobTargetId(request.jobTargetId());
        session.setPosition(target.title());
        session.setCompany(company);
        session.setDifficulty(difficulty.name());
        session.setMode(InterviewSession.MODE_TEXT);
        session.setStatus(InterviewStatus.CREATED.name());
        session.setCurrentSeq(0);
        session.setQuestionCount(InterviewSession.DEFAULT_QUESTION_COUNT);
        session.setAskedCount(0);
        session.setVersion(0);
        sessionMapper.insert(session);

        // 6. 首题生成（检索 + AI；供应商不可用抛出 → 整体回滚）
        GeneratedQuestion question = firstQuestionGenerator.generate(session.getId(), userId,
                target.title(), target.jdText(), PromptAssembler.abbreviate(resume.maskedText(), 600), difficulty);

        // 7. 首题回合（seq=1 READY）
        InterviewTurn turn = new InterviewTurn();
        turn.setSessionId(session.getId());
        turn.setSeq(1);
        turn.setType(TurnType.QUESTION.name());
        turn.setQuestionId(question.sourceQuestionId());
        turn.setStatus(TurnStatus.READY.name());
        turn.setContent(question.content());
        turn.setMetaJson(writeMeta(question));
        turnMapper.insert(turn);

        // 8. CREATED → IN_PROGRESS（乐观锁 + 首题进度）
        stateMachine.transit(session.getId(), InterviewStatus.CREATED, InterviewStatus.IN_PROGRESS, 0, w -> {
            w.set(InterviewSession::getCurrentSeq, 1);
            w.set(InterviewSession::getAskedCount, 1);
            w.set(InterviewSession::getStartedAt, now);
            w.set(InterviewSession::getLastActiveAt, now);
        });

        log.info("interview session created userId={} sessionId={} resumeId={} jobTargetId={} difficulty={} "
                        + "degraded={} turnId={}",
                userId, session.getId(), request.resumeId(), request.jobTargetId(), difficulty,
                question.degraded(), turn.getId());
        SessionCreatedResponse response = new SessionCreatedResponse(session.getId(),
                InterviewStatus.IN_PROGRESS.name(), session.getQuestionCount(),
                new FirstTurnResponse(turn.getId(), 1, TurnType.QUESTION.name(),
                        question.content(), question.sourceQuestionId(), question.degraded()));
        return writeResponseJson(response);
    }

    private InterviewSession findActiveSession(Long userId) {
        return sessionMapper.selectOne(new LambdaQueryWrapper<InterviewSession>()
                .eq(InterviewSession::getUserId, userId)
                .in(InterviewSession::getStatus, List.of(
                        InterviewStatus.IN_PROGRESS.name(), InterviewStatus.REPORT_GENERATING.name()))
                .orderByDesc(InterviewSession::getCreatedAt)
                .orderByDesc(InterviewSession::getId)
                .last("LIMIT 1"));
    }

    // ---------- 参数与序列化 ----------

    static void validateIdempotencyKey(String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new BizException(ErrorCode.VALIDATION_FAILED,
                    "缺少 Idempotency-Key 请求头（建议 UUID，≤64 字符）");
        }
        String key = idempotencyKey.trim();
        if (key.length() > IDEM_KEY_MAX) {
            throw new BizException(ErrorCode.VALIDATION_FAILED,
                    "Idempotency-Key 长度需 ≤" + IDEM_KEY_MAX + " 字符");
        }
    }

    private static String normalizeCompany(String company) {
        if (company == null) {
            return null;
        }
        String trimmed = company.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        if (trimmed.length() > COMPANY_MAX) {
            throw new BizException(ErrorCode.VALIDATION_FAILED,
                    "company 长度需 ≤" + COMPANY_MAX + " 字");
        }
        return trimmed;
    }

    private String writeRequestJson(InterviewCreateRequest request) {
        try {
            return objectMapper.writeValueAsString(request);
        } catch (Exception e) {
            throw new BizException(ErrorCode.SYSTEM_ERROR, "请求序列化失败");
        }
    }

    private String writeMeta(GeneratedQuestion question) {
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("degraded", question.degraded());
        meta.put("mock", question.mock());
        meta.put("provider", question.provider());
        meta.put("model", question.model());
        meta.put("candidates", question.candidates());
        meta.put("sourceQuestionId", question.sourceQuestionId());
        try {
            return objectMapper.writeValueAsString(meta);
        } catch (Exception e) {
            log.warn("turn meta serialize failed, store minimal", e);
            return "{}";
        }
    }

    private String writeResponseJson(SessionCreatedResponse response) {
        try {
            return objectMapper.writeValueAsString(response);
        } catch (Exception e) {
            throw new IllegalStateException("响应序列化失败", e);
        }
    }

    private SessionCreatedResponse readResponse(String bodyJson) {
        try {
            return objectMapper.readValue(bodyJson, SessionCreatedResponse.class);
        } catch (Exception e) {
            throw new IllegalStateException("幂等记录响应反序列化失败", e);
        }
    }
}
