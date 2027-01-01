package com.peilian.interview.internal.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.peilian.common.BizException;
import com.peilian.common.ErrorCode;
import com.peilian.common.PageResult;
import com.peilian.interview.internal.dto.QuestionCreatedResponse;
import com.peilian.interview.internal.dto.QuestionDetailResponse;
import com.peilian.interview.internal.dto.QuestionImportResult;
import com.peilian.interview.internal.dto.QuestionImportResult.ImportError;
import com.peilian.interview.internal.dto.QuestionStatusResponse;
import com.peilian.interview.internal.dto.QuestionSummaryResponse;
import com.peilian.interview.internal.dto.QuestionUpsertRequest;
import com.peilian.interview.internal.entity.Question;
import com.peilian.interview.internal.mapper.QuestionMapper;
import com.peilian.interview.internal.model.Difficulty;
import com.peilian.interview.internal.model.QuestionCategory;
import com.peilian.interview.internal.vector.QuestionVectorEvent;
import com.peilian.interview.internal.vector.VectorIndexService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 题库管理（W2-01 CRUD/导入；W2-03 增加向量索引事件发布）：题目 CRUD、上下线、JSONL 批量导入。
 * 写操作后发布 {@link QuestionVectorEvent}，由 VectorIndexService 增量同步内存向量索引。
 *
 * <p>校验口径（REST 接口与 JSONL 导入共用同一套 {@link #validate}）：
 * <ul>
 *   <li>category / difficulty 必须命中白名单枚举（大小写不敏感，入库统一大写）；</li>
 *   <li>stem ≤ 2000、referenceAnswer ≤ 20000、tags 归一化后 ≤ 255、rubricPoints ≤ 10 条且每条 ≤ 200；</li>
 *   <li>tags 支持英文/中文逗号分隔，去空白、去重（保序）后以英文逗号存储；</li>
 *   <li>rubricPoints 存入 questions.rubric_json，结构为 {@code {"points":["..."]}}；无得分点时为 NULL。</li>
 * </ul>
 *
 * <p>JSONL 导入语义：逐行解析（空行跳过但占行号），单行失败只记入 {@code errors}（行号 + 原因）不中断其他行；
 * 文件为空、非 JSON 对象行、超过 {@value #MAX_IMPORT_LINES} 行等整体性问题抛 60001（IMPORT_FORMAT_ERROR）。
 * 导入的题目 source=IMPORT、status=1（上线），立即参与后续检索与出题。
 */
@Service
public class QuestionService {

    private static final Logger log = LoggerFactory.getLogger(QuestionService.class);

    public static final int MAX_PAGE_SIZE = 100;
    /** 单次 JSONL 导入允许的最大非空行数（防止一次请求把大文件塞进内存与事务）。 */
    public static final int MAX_IMPORT_LINES = 2000;
    private static final int MAX_POSITION_TAG = 32;
    private static final int MAX_STEM = 2000;
    private static final int MAX_REFERENCE_ANSWER = 20000;
    private static final int MAX_TAGS = 255;
    private static final int MAX_RUBRIC_POINTS = 10;
    private static final int MAX_RUBRIC_POINT_LENGTH = 200;
    private static final int MAX_ERROR_MESSAGE = 200;

    private final QuestionMapper questionMapper;
    private final ObjectMapper objectMapper;
    private final ApplicationEventPublisher eventPublisher;

    public QuestionService(QuestionMapper questionMapper, ObjectMapper objectMapper,
                           ApplicationEventPublisher eventPublisher) {
        this.questionMapper = Objects.requireNonNull(questionMapper, "questionMapper");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
        this.eventPublisher = Objects.requireNonNull(eventPublisher, "eventPublisher");
    }

    private void publishVectorUpsert(Question entity) {
        eventPublisher.publishEvent(QuestionVectorEvent.upsert(entity.getId(),
                VectorIndexService.embeddingText(entity), entity.getCategory(), entity.getDifficulty()));
    }

    // ---------- 查询 ----------

    /** 管理端分页列表：可按岗位标签/分类/难度/上下线筛选，keyword 模糊匹配题干或标签；按 ID 倒序。 */
    public PageResult<QuestionSummaryResponse> page(int page, int size, String positionTag,
                                                    String category, String difficulty,
                                                    Integer status, String keyword) {
        if (page < 1) {
            throw invalid("page", "page 必须大于等于 1");
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw invalid("size", "size 取值范围 1-" + MAX_PAGE_SIZE);
        }
        String categoryFilter = null;
        if (isNotBlank(category)) {
            QuestionCategory parsed = QuestionCategory.parse(category);
            if (parsed == null) {
                throw invalid("category", "category 取值必须是 " + QuestionCategory.allowedValues()
                        + "（实际: " + brief(category) + "）");
            }
            categoryFilter = parsed.name();
        }
        String difficultyFilter = null;
        if (isNotBlank(difficulty)) {
            Difficulty parsed = Difficulty.parse(difficulty);
            if (parsed == null) {
                throw invalid("difficulty", "difficulty 取值必须是 " + Difficulty.allowedValues()
                        + "（实际: " + brief(difficulty) + "）");
            }
            difficultyFilter = parsed.name();
        }
        if (status != null && status != Question.STATUS_OFFLINE && status != Question.STATUS_ONLINE) {
            throw invalid("status", "status 只能是 0（下线）或 1（上线）");
        }

        LambdaQueryWrapper<Question> wrapper = new LambdaQueryWrapper<Question>()
                .eq(isNotBlank(positionTag), Question::getPositionTag, trim(positionTag))
                .eq(categoryFilter != null, Question::getCategory, categoryFilter)
                .eq(difficultyFilter != null, Question::getDifficulty, difficultyFilter)
                .eq(status != null, Question::getStatus, status)
                .orderByDesc(Question::getId);
        String kw = trim(keyword);
        if (isNotBlank(kw)) {
            wrapper.and(w -> w.like(Question::getStem, kw).or().like(Question::getTags, kw));
        }

        Page<Question> result = questionMapper.selectPage(new Page<>(page, size), wrapper);
        List<QuestionSummaryResponse> list = result.getRecords() == null
                ? List.of()
                : result.getRecords().stream().map(this::toSummary).toList();
        return PageResult.of(list, page, size, result.getTotal());
    }

    /** 题目详情（不存在抛 404）。 */
    public QuestionDetailResponse get(Long id) {
        Objects.requireNonNull(id, "id");
        Question question = questionMapper.selectById(id);
        if (question == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "题目不存在");
        }
        return toDetail(question);
    }

    // ---------- 写操作 ----------

    /** 新建题目（管理端）：source=ADMIN、status=1 上线。 */
    public QuestionCreatedResponse create(QuestionUpsertRequest request) {
        Objects.requireNonNull(request, "request");
        ValidatedQuestion validated = validate(request);
        Question entity = new Question();
        apply(entity, validated);
        entity.setSource(Question.SOURCE_ADMIN);
        entity.setStatus(Question.STATUS_ONLINE);
        questionMapper.insert(entity);
        publishVectorUpsert(entity);
        log.info("question created id={} category={} difficulty={}", entity.getId(),
                validated.category(), validated.difficulty());
        return new QuestionCreatedResponse(entity.getId());
    }

    /** 编辑题目（不存在抛 404；不改 source / status / createdAt）。 */
    public QuestionDetailResponse update(Long id, QuestionUpsertRequest request) {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(request, "request");
        Question existing = questionMapper.selectById(id);
        if (existing == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "题目不存在");
        }
        ValidatedQuestion validated = validate(request);
        Question patch = new Question();
        patch.setId(id);
        apply(patch, validated);
        questionMapper.updateById(patch);
        Question fresh = questionMapper.selectById(id);
        publishVectorUpsert(fresh == null ? existing : fresh);
        log.info("question updated id={} category={} difficulty={}", id,
                validated.category(), validated.difficulty());
        return toDetail(fresh == null ? existing : fresh);
    }

    /** 上线/下线（1 上线，0 下线）；下线后不再参与检索与出题（W2-03 同步移除向量索引）。 */
    public QuestionStatusResponse updateStatus(Long id, Integer status) {
        Objects.requireNonNull(id, "id");
        if (status == null || (status != Question.STATUS_OFFLINE && status != Question.STATUS_ONLINE)) {
            throw invalid("status", "status 只能是 0（下线）或 1（上线）");
        }
        Question existing = questionMapper.selectById(id);
        if (existing == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "题目不存在");
        }
        Question patch = new Question();
        patch.setId(id);
        patch.setStatus(status);
        questionMapper.updateById(patch);
        if (status == Question.STATUS_ONLINE) {
            publishVectorUpsert(existing);
        } else {
            eventPublisher.publishEvent(QuestionVectorEvent.remove(id));
        }
        log.info("question status changed id={} status={}", id, status);
        return new QuestionStatusResponse(id, status);
    }

    // ---------- JSONL 导入 ----------

    /**
     * 逐行导入 JSONL 题目。每行一个 JSON 对象，字段：stem、category、difficulty、referenceAnswer（必填），
     * tags（字符串或字符串数组，可选），rubricPoints（字符串数组，可选），positionTag（可选）。
     * 支持 UTF-8 BOM；单行失败不阻断其他行。
     *
     * @return imported/failed/errors（errors 行号从 1 开始，空行也占行号）
     * @throws BizException 60001：文件为空、仅空白、超过行数上限
     */
    public QuestionImportResult importJsonl(String content) {
        if (content == null || content.isBlank()) {
            throw new BizException(ErrorCode.IMPORT_FORMAT_ERROR, "导入文件为空");
        }
        String body = stripBom(content);
        String[] lines = body.split("\\r?\\n", -1);
        long nonBlank = 0;
        for (String line : lines) {
            if (!line.isBlank()) {
                nonBlank++;
            }
        }
        if (nonBlank == 0) {
            throw new BizException(ErrorCode.IMPORT_FORMAT_ERROR, "导入文件为空");
        }
        if (nonBlank > MAX_IMPORT_LINES) {
            throw new BizException(ErrorCode.IMPORT_FORMAT_ERROR,
                    "单次最多导入 " + MAX_IMPORT_LINES + " 行，当前 " + nonBlank + " 行，请拆分文件后重试");
        }

        int imported = 0;
        List<ImportError> errors = new ArrayList<>();
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].trim();
            if (line.isEmpty()) {
                continue;
            }
            int lineNo = i + 1;
            try {
                JsonNode node = objectMapper.readTree(line);
                if (node == null || !node.isObject()) {
                    throw new IllegalArgumentException("每行必须是一个 JSON 对象");
                }
                QuestionUpsertRequest request = parseImportLine(node);
                ValidatedQuestion validated = validate(request);
                Question entity = new Question();
                apply(entity, validated);
                entity.setSource(Question.SOURCE_IMPORT);
                entity.setStatus(Question.STATUS_ONLINE);
                questionMapper.insert(entity);
                publishVectorUpsert(entity);
                imported++;
            } catch (JsonProcessingException e) {
                errors.add(new ImportError(lineNo, "JSON 解析失败: " + abbreviate(rootMessage(e), MAX_ERROR_MESSAGE)));
            } catch (BizException e) {
                errors.add(new ImportError(lineNo, abbreviate(e.getMessage(), MAX_ERROR_MESSAGE)));
            } catch (IllegalArgumentException e) {
                errors.add(new ImportError(lineNo, abbreviate(e.getMessage(), MAX_ERROR_MESSAGE)));
            }
        }
        log.info("question import finished imported={} failed={}", imported, errors.size());
        return new QuestionImportResult(imported, errors.size(), errors);
    }

    /** 把 JSONL 一行（JSON 对象）转成与 REST 接口一致的请求 DTO；类型不符抛 IllegalArgumentException。 */
    private static QuestionUpsertRequest parseImportLine(JsonNode node) {
        String positionTag = textField(node, "positionTag");
        String category = textField(node, "category");
        String difficulty = textField(node, "difficulty");
        String stem = textField(node, "stem");
        String referenceAnswer = textField(node, "referenceAnswer");
        String tags = tagsField(node);
        List<String> rubricPoints = stringArrayField(node, "rubricPoints");
        return new QuestionUpsertRequest(positionTag, category, difficulty, stem, referenceAnswer, tags, rubricPoints);
    }

    private static String textField(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isTextual()) {
            throw new IllegalArgumentException(field + " 必须是字符串");
        }
        return value.asText();
    }

    /** tags 支持字符串（中英文逗号分隔）或字符串数组；数组按顺序用英文逗号拼接后走统一归一化。 */
    private static String tagsField(JsonNode node) {
        JsonNode value = node.get("tags");
        if (value == null || value.isNull()) {
            return null;
        }
        if (value.isTextual()) {
            return value.asText();
        }
        if (value.isArray()) {
            List<String> parts = new ArrayList<>();
            for (JsonNode item : value) {
                if (!item.isTextual()) {
                    throw new IllegalArgumentException("tags 数组元素必须是字符串");
                }
                parts.add(item.asText());
            }
            return String.join(",", parts);
        }
        throw new IllegalArgumentException("tags 必须是字符串或字符串数组");
    }

    private static List<String> stringArrayField(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isArray()) {
            throw new IllegalArgumentException(field + " 必须是字符串数组");
        }
        List<String> items = new ArrayList<>();
        for (JsonNode item : value) {
            if (!item.isTextual()) {
                throw new IllegalArgumentException(field + " 必须是字符串数组");
            }
            items.add(item.asText());
        }
        return items;
    }

    // ---------- 校验与映射 ----------

    /** 校验并归一化后的题目字段（入库前统一形态）。 */
    private record ValidatedQuestion(String positionTag, String category, String difficulty,
                                     String stem, String referenceAnswer, String tags, String rubricJson) {
    }

    private ValidatedQuestion validate(QuestionUpsertRequest request) {
        String positionTag = isNotBlank(request.positionTag()) ? request.positionTag().trim() : Question.POSITION_JAVA_BACKEND;
        if (positionTag.length() > MAX_POSITION_TAG) {
            throw invalid("positionTag", "positionTag 最长 " + MAX_POSITION_TAG + " 个字符");
        }
        QuestionCategory category = QuestionCategory.parse(request.category());
        if (category == null) {
            throw invalid("category", "category 取值必须是 " + QuestionCategory.allowedValues()
                    + "（实际: " + brief(request.category()) + "）");
        }
        Difficulty difficulty = Difficulty.parse(request.difficulty());
        if (difficulty == null) {
            throw invalid("difficulty", "difficulty 取值必须是 " + Difficulty.allowedValues()
                    + "（实际: " + brief(request.difficulty()) + "）");
        }
        String stem = trim(request.stem());
        if (stem == null || stem.isEmpty()) {
            throw invalid("stem", "stem 不能为空");
        }
        if (stem.length() > MAX_STEM) {
            throw invalid("stem", "stem 最长 " + MAX_STEM + " 个字符");
        }
        String referenceAnswer = trim(request.referenceAnswer());
        if (referenceAnswer == null || referenceAnswer.isEmpty()) {
            throw invalid("referenceAnswer", "referenceAnswer 不能为空");
        }
        if (referenceAnswer.length() > MAX_REFERENCE_ANSWER) {
            throw invalid("referenceAnswer", "referenceAnswer 最长 " + MAX_REFERENCE_ANSWER + " 个字符");
        }
        String tags = normalizeTags(request.tags());
        List<String> rubricPoints = normalizeRubricPoints(request.rubricPoints());
        return new ValidatedQuestion(positionTag, category.name(), difficulty.name(), stem, referenceAnswer,
                tags, toRubricJson(rubricPoints));
    }

    private static String normalizeTags(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        Set<String> parts = new LinkedHashSet<>();
        for (String piece : raw.split("[,，]")) {
            String tag = piece.trim();
            if (!tag.isEmpty()) {
                parts.add(tag);
            }
        }
        String joined = String.join(",", parts);
        if (joined.length() > MAX_TAGS) {
            throw invalid("tags", "tags 归一化后最长 " + MAX_TAGS + " 个字符（当前 " + joined.length() + "）");
        }
        return joined;
    }

    private static List<String> normalizeRubricPoints(List<String> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        if (raw.size() > MAX_RUBRIC_POINTS) {
            throw invalid("rubricPoints", "rubricPoints 最多 " + MAX_RUBRIC_POINTS + " 条");
        }
        List<String> points = new ArrayList<>();
        for (String item : raw) {
            String point = trim(item);
            if (point == null || point.isEmpty()) {
                throw invalid("rubricPoints", "rubricPoints 不能包含空要点");
            }
            if (point.length() > MAX_RUBRIC_POINT_LENGTH) {
                throw invalid("rubricPoints", "单个要点最长 " + MAX_RUBRIC_POINT_LENGTH + " 个字符");
            }
            points.add(point);
        }
        return points;
    }

    private String toRubricJson(List<String> points) {
        if (points.isEmpty()) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(Map.of("points", points));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("rubricPoints 序列化失败", e);
        }
    }

    private List<String> readRubricPoints(String rubricJson) {
        if (rubricJson == null || rubricJson.isBlank()) {
            return List.of();
        }
        try {
            JsonNode node = objectMapper.readTree(rubricJson);
            JsonNode points = node.isArray() ? node : node.get("points");
            if (points == null || !points.isArray()) {
                return List.of();
            }
            List<String> result = new ArrayList<>();
            for (JsonNode item : points) {
                if (item.isTextual()) {
                    result.add(item.asText());
                }
            }
            return result;
        } catch (JsonProcessingException e) {
            log.warn("rubric_json 解析失败，按无得分点处理 err={}", e.getOriginalMessage());
            return List.of();
        }
    }

    private static void apply(Question entity, ValidatedQuestion v) {
        entity.setPositionTag(v.positionTag());
        entity.setCategory(v.category());
        entity.setDifficulty(v.difficulty());
        entity.setStem(v.stem());
        entity.setReferenceAnswer(v.referenceAnswer());
        entity.setTags(v.tags());
        entity.setRubricJson(v.rubricJson());
    }

    private QuestionSummaryResponse toSummary(Question q) {
        return new QuestionSummaryResponse(q.getId(), q.getPositionTag(), q.getCategory(), q.getDifficulty(),
                q.getStem(), q.getTags(), q.getStatus() == null ? Question.STATUS_ONLINE : q.getStatus(),
                q.getSource(), q.getUpdatedAt());
    }

    private QuestionDetailResponse toDetail(Question q) {
        return new QuestionDetailResponse(q.getId(), q.getPositionTag(), q.getCategory(), q.getDifficulty(),
                q.getStem(), q.getReferenceAnswer(), readRubricPoints(q.getRubricJson()), q.getTags(),
                q.getSource(), q.getStatus() == null ? Question.STATUS_ONLINE : q.getStatus(),
                q.getCreatedAt(), q.getUpdatedAt());
    }

    // ---------- 小工具 ----------

    private static String trim(String value) {
        return value == null ? null : value.trim();
    }

    private static boolean isNotBlank(String value) {
        return value != null && !value.isBlank();
    }

    private static String brief(String value) {
        if (value == null) {
            return "null";
        }
        String trimmed = value.trim();
        return trimmed.length() <= 40 ? trimmed : trimmed.substring(0, 40) + "...";
    }

    private static String abbreviate(String message, int max) {
        if (message == null) {
            return "";
        }
        return message.length() <= max ? message : message.substring(0, max) + "...";
    }

    private static String rootMessage(Throwable e) {
        return e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
    }

    private static String stripBom(String content) {
        return content.startsWith("\uFEFF") ? content.substring(1) : content;
    }

    private static BizException invalid(String field, String message) {
        return new BizException(ErrorCode.VALIDATION_FAILED, message, Map.of("field", field));
    }
}
