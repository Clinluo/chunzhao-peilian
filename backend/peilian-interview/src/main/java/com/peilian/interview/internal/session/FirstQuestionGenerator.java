package com.peilian.interview.internal.session;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.peilian.ai.api.AiException;
import com.peilian.ai.api.AiGateway;
import com.peilian.ai.api.AiScene;
import com.peilian.ai.api.ChatCommand;
import com.peilian.ai.api.ChatResult;
import com.peilian.common.BizException;
import com.peilian.common.ErrorCode;
import com.peilian.interview.internal.mapper.QuestionMapper;
import com.peilian.interview.internal.model.Difficulty;
import com.peilian.interview.internal.retrieve.HybridRetriever;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * 首题生成器（docs/06 第 5 节步骤 7，W2-04）。
 *
 * <p>链路：混合检索候选题目（按难度过滤，为空退化全题库）→ PromptAssembler 装配
 * → AiGateway.chat(Q_GEN) → 解析 JSON {@code {"question":"..."}}。
 * 降级策略（docs/03 interview_turns.meta_json 的 degraded 语义）：
 * <ul>
 *   <li>AI 输出不可解析/题目为空 → 降级直接使用检索 Top1 题干（degraded=true），不中断建会话；</li>
 *   <li>AI 供应商不可用（70001）→ 抛出，由上层事务回滚整个创建（docs/06：失败回滚状态并退配额）。</li>
 * </ul>
 */
@Service
public class FirstQuestionGenerator {

    private static final Logger log = LoggerFactory.getLogger(FirstQuestionGenerator.class);

    /** 检索候选条数（首题只取 Top1 为选题来源，其余进 Prompt 作风格参考）。 */
    static final int CANDIDATE_TOP_K = 5;
    /** 生成题目长度上下限（超出视为无效输出）。 */
    static final int MIN_QUESTION_LENGTH = 10;
    static final int MAX_QUESTION_LENGTH = 300;

    private final HybridRetriever retriever;
    private final QuestionMapper questionMapper;
    private final AiGateway aiGateway;
    private final ObjectMapper objectMapper;

    public FirstQuestionGenerator(HybridRetriever retriever, QuestionMapper questionMapper,
                                  AiGateway aiGateway, ObjectMapper objectMapper) {
        this.retriever = Objects.requireNonNull(retriever, "retriever");
        this.questionMapper = Objects.requireNonNull(questionMapper, "questionMapper");
        this.aiGateway = Objects.requireNonNull(aiGateway, "aiGateway");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
    }

    /**
     * 生成首题。
     *
     * @param sessionId    会话 ID（AI 记账 llm_call_logs.session_id 用）
     * @param userId       触发用户（记账归属用）
     * @param position     目标岗位名（可空，Prompt 内兜底）
     * @param jdText       JD 原文（可空，内部截断；同时用于检索文本）
     * @param resumeDigest 简历脱敏摘要（可空，内部截断；同时用于检索文本）
     * @param difficulty   难度（检索过滤 + Prompt）
     */
    public GeneratedQuestion generate(Long sessionId, Long userId, String position, String jdText,
                                      String resumeDigest, Difficulty difficulty) {
        Objects.requireNonNull(sessionId, "sessionId");
        Objects.requireNonNull(difficulty, "difficulty");
        String queryText = buildQueryText(position, jdText, resumeDigest);
        List<HybridRetriever.Hit> hits = retrieveCandidates(queryText, difficulty);
        if (hits.isEmpty()) {
            throw new BizException(ErrorCode.SYSTEM_ERROR, "题库检索无可用题目，无法开始面试");
        }
        List<Candidate> candidates = loadCandidates(hits);
        if (candidates.isEmpty()) {
            throw new BizException(ErrorCode.SYSTEM_ERROR, "题库候选题目不可用，无法开始面试");
        }
        PromptAssembler.AssembledPrompt prompt = PromptAssembler.forFirstQuestion(
                position, difficulty.name(), jdText, resumeDigest,
                candidates.stream().map(Candidate::stem).toList());

        // trace_id 是 llm_call_logs 非空列：无 HTTP 上下文时用当前 MDC 值或空串兜底
        ChatCommand command = ChatCommand.of(AiScene.Q_GEN, prompt.systemPrompt(), prompt.userPrompt())
                .withTrace(com.peilian.common.TraceIdHolder.currentOrEmpty(), userId)
                .withSession(sessionId, null);
        ChatResult result;
        try {
            result = aiGateway.chat(command);
        } catch (AiException e) {
            // 供应商不可用/预算耗尽：不降级，整次创建回滚
            throw e;
        }
        String question = extractQuestion(result.content());
        boolean mock = "mock".equals(result.provider());
        if (question != null) {
            log.info("first question generated sessionId={} provider={} degraded=false candidates={}",
                    sessionId, result.provider(), candidates.size());
            return new GeneratedQuestion(candidates.get(0).id(), question, false, mock,
                    result.provider(), result.model(), candidates.size());
        }
        log.warn("first question degraded to retrieval top1 sessionId={} provider={} contentHead={}",
                sessionId, result.provider(), abbreviateHead(result.content()));
        return new GeneratedQuestion(candidates.get(0).id(), candidates.get(0).stem(), true, mock,
                result.provider(), result.model(), candidates.size());
    }

    /** 检索候选（题目 ID + 题干），跳过索引/题库不一致的条目（如共享上下文中被直删的测试数据）。 */
    private record Candidate(Long id, String stem) {
    }

    private List<Candidate> loadCandidates(List<HybridRetriever.Hit> hits) {
        List<Candidate> candidates = new ArrayList<>(hits.size());
        for (HybridRetriever.Hit hit : hits) {
            var q = questionMapper.selectById(hit.questionId());
            if (q != null && q.getStem() != null && !q.getStem().isBlank()) {
                candidates.add(new Candidate(q.getId(), q.getStem()));
            }
        }
        return candidates;
    }

    /** 检索文本：岗位 + JD 摘要 + 简历摘要（截断控制 token）。 */
    private static String buildQueryText(String position, String jdText, String resumeDigest) {
        String text = (position == null ? "" : position) + " "
                + PromptAssembler.abbreviate(jdText, 200) + " "
                + PromptAssembler.abbreviate(resumeDigest, 200);
        return text.trim();
    }

    /** 按难度过滤检索；为空（该难度题太少）退化全题库检索。 */
    private List<HybridRetriever.Hit> retrieveCandidates(String queryText, Difficulty difficulty) {
        List<HybridRetriever.Hit> hits = retriever.retrieve(queryText,
                new HybridRetriever.Filters(null, difficulty.name()), Set.of(), CANDIDATE_TOP_K);
        if (!hits.isEmpty()) {
            return hits;
        }
        return retriever.retrieve(queryText, HybridRetriever.Filters.none(), Set.of(), CANDIDATE_TOP_K);
    }

    /**
     * 从模型输出解析题目文本：取首个 {...} JSON 片段的 "question" 字段；
     * 长度不在 [10,300] 或字段为空视为无效（返回 null → 降级）。
     */
    String extractQuestion(String content) {
        if (content == null || content.isBlank()) {
            return null;
        }
        int start = content.indexOf('{');
        int end = content.lastIndexOf('}');
        if (start < 0 || end <= start) {
            return null;
        }
        try {
            JsonNode node = objectMapper.readTree(content.substring(start, end + 1));
            String question = node.path("question").asText(null);
            if (question == null) {
                return null;
            }
            question = question.trim();
            if (question.length() < MIN_QUESTION_LENGTH || question.length() > MAX_QUESTION_LENGTH) {
                return null;
            }
            return question;
        } catch (Exception e) {
            return null;
        }
    }

    private static String abbreviateHead(String s) {
        if (s == null) {
            return "";
        }
        return s.length() <= 40 ? s : s.substring(0, 40) + "...";
    }
}
