package com.peilian.interview.internal.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.peilian.common.BizException;
import com.peilian.common.ErrorCode;
import com.peilian.common.PageResult;
import com.peilian.interview.internal.dto.QuestionCreatedResponse;
import com.peilian.interview.internal.dto.QuestionDetailResponse;
import com.peilian.interview.internal.dto.QuestionImportResult;
import com.peilian.interview.internal.dto.QuestionStatusResponse;
import com.peilian.interview.internal.dto.QuestionSummaryResponse;
import com.peilian.interview.internal.dto.QuestionUpsertRequest;
import com.peilian.interview.internal.entity.Question;
import com.peilian.interview.internal.mapper.QuestionMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 题库管理单测（W2-01）：校验归一化、CRUD 404、上下线、分页参数、JSONL 导入逐行容错与整体性错误。
 */
@ExtendWith(MockitoExtension.class)
class QuestionServiceTest {

    private static final LocalDateTime T = LocalDateTime.of(2027, 1, 8, 10, 0);

    @Mock
    private QuestionMapper questionMapper;

    private QuestionService service;

    @BeforeAll
    static void initMybatisPlusLambdaCache() {
        // 纯单测不启动 Spring/MyBatis：手动注册实体元数据，供 LambdaQueryWrapper 解析列名
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), Question.class);
    }

    @BeforeEach
    void setUp() {
        service = new QuestionService(questionMapper, new ObjectMapper(), event -> {
            // 单测不启动 Spring：no-op 发布器（事件消费者 VectorIndexService 在 IT 中验证）
        });
    }

    // ---------- create ----------

    @Test
    void createNormalizesFieldsAndInserts() {
        stubInsertAssignsId(11L);

        QuestionCreatedResponse response = service.create(new QuestionUpsertRequest(
                null, " java_basic ", " easy ", "  什么是 JVM？  ", "  运行时环境  ",
                "Java，基础, Java", List.of("要点1", " 要点2 ")));

        assertEquals(11L, response.id());
        Question inserted = captureInserted(1).get(0);
        assertEquals(Question.POSITION_JAVA_BACKEND, inserted.getPositionTag());
        assertEquals("JAVA_BASIC", inserted.getCategory());
        assertEquals("EASY", inserted.getDifficulty());
        assertEquals("什么是 JVM？", inserted.getStem());
        assertEquals("运行时环境", inserted.getReferenceAnswer());
        assertEquals("Java,基础", inserted.getTags());
        assertEquals("{\"points\":[\"要点1\",\"要点2\"]}", inserted.getRubricJson());
        assertEquals(Question.SOURCE_ADMIN, inserted.getSource());
        assertEquals(Question.STATUS_ONLINE, inserted.getStatus());
    }

    @Test
    void createWithoutTagsOrRubricStoresEmptyTagsAndNullRubric() {
        stubInsertAssignsId(12L);

        service.create(new QuestionUpsertRequest("JAVA_BACKEND", "MYSQL", "NORMAL",
                "什么是覆盖索引？", "从索引即可取到所需列", null, null));

        Question inserted = captureInserted(1).get(0);
        assertEquals("", inserted.getTags());
        assertNull(inserted.getRubricJson());
    }

    @Test
    void createInvalidCategoryThrowsValidationWithField() {
        BizException ex = assertThrows(BizException.class, () -> service.create(new QuestionUpsertRequest(
                null, "UNKNOWN", "EASY", "题干", "答案", null, null)));

        assertEquals(ErrorCode.VALIDATION_FAILED, ex.errorCode());
        assertEquals("category", ((java.util.Map<?, ?>) ex.data()).get("field"));
        verify(questionMapper, never()).insert(any(Question.class));
    }

    @Test
    void createInvalidDifficultyThrowsValidationWithField() {
        BizException ex = assertThrows(BizException.class, () -> service.create(new QuestionUpsertRequest(
                null, "JAVA_BASIC", "IMPOSSIBLE", "题干", "答案", null, null)));

        assertEquals(ErrorCode.VALIDATION_FAILED, ex.errorCode());
        assertEquals("difficulty", ((java.util.Map<?, ?>) ex.data()).get("field"));
    }

    @Test
    void createBlankStemThrowsValidationWithField() {
        BizException ex = assertThrows(BizException.class, () -> service.create(new QuestionUpsertRequest(
                null, "JAVA_BASIC", "EASY", "   ", "答案", null, null)));

        assertEquals("stem", ((java.util.Map<?, ?>) ex.data()).get("field"));
        assertTrue(ex.getMessage().contains("stem"));
    }

    @Test
    void createBlankReferenceAnswerThrowsValidationWithField() {
        BizException ex = assertThrows(BizException.class, () -> service.create(new QuestionUpsertRequest(
                null, "JAVA_BASIC", "EASY", "题干", " ", null, null)));

        assertEquals("referenceAnswer", ((java.util.Map<?, ?>) ex.data()).get("field"));
    }

    @Test
    void createTooLongStemThrowsValidation() {
        String stem = "a".repeat(2001);
        BizException ex = assertThrows(BizException.class, () -> service.create(new QuestionUpsertRequest(
                null, "JAVA_BASIC", "EASY", stem, "答案", null, null)));

        assertEquals("stem", ((java.util.Map<?, ?>) ex.data()).get("field"));
    }

    @Test
    void createTooLongTagsAfterNormalizationThrowsValidation() {
        List<String> tags = new ArrayList<>();
        for (int i = 0; i < 80; i++) {
            tags.add("标签" + i + "号");
        }
        BizException ex = assertThrows(BizException.class, () -> service.create(new QuestionUpsertRequest(
                null, "JAVA_BASIC", "EASY", "题干", "答案", String.join(",", tags), null)));

        assertEquals("tags", ((java.util.Map<?, ?>) ex.data()).get("field"));
    }

    @Test
    void createDeduplicatesTagsKeepingOrder() {
        stubInsertAssignsId(13L);

        service.create(new QuestionUpsertRequest(null, "JAVA_BASIC", "EASY", "题干", "答案",
                "Spring, spring , Spring,MySQL", null));

        assertEquals("Spring,spring,MySQL", captureInserted(1).get(0).getTags());
    }

    @Test
    void createTooManyRubricPointsThrowsValidation() {
        List<String> points = new ArrayList<>();
        for (int i = 0; i < 11; i++) {
            points.add("要点" + i);
        }
        BizException ex = assertThrows(BizException.class, () -> service.create(new QuestionUpsertRequest(
                null, "JAVA_BASIC", "EASY", "题干", "答案", null, points)));

        assertEquals("rubricPoints", ((java.util.Map<?, ?>) ex.data()).get("field"));
    }

    @Test
    void createBlankRubricPointThrowsValidation() {
        BizException ex = assertThrows(BizException.class, () -> service.create(new QuestionUpsertRequest(
                null, "JAVA_BASIC", "EASY", "题干", "答案", null, Arrays.asList("要点1", "  "))));

        assertEquals("rubricPoints", ((java.util.Map<?, ?>) ex.data()).get("field"));
    }

    // ---------- get / update / status ----------

    @Test
    void getReturnsDetailWithParsedRubricPoints() {
        Question q = existing(5L);
        q.setRubricJson("{\"points\":[\"p1\",\"p2\"]}");
        when(questionMapper.selectById(5L)).thenReturn(q);

        QuestionDetailResponse detail = service.get(5L);

        assertEquals(5L, detail.id());
        assertEquals(List.of("p1", "p2"), detail.rubricPoints());
        assertEquals("JAVA_BASIC", detail.category());
        assertEquals("题干5", detail.stem());
    }

    @Test
    void getToleratesMalformedRubricJson() {
        Question q = existing(6L);
        q.setRubricJson("not-json");
        when(questionMapper.selectById(6L)).thenReturn(q);

        assertEquals(List.of(), service.get(6L).rubricPoints());
    }

    @Test
    void getMissingThrowsNotFound() {
        when(questionMapper.selectById(404L)).thenReturn(null);

        BizException ex = assertThrows(BizException.class, () -> service.get(404L));
        assertEquals(ErrorCode.NOT_FOUND, ex.errorCode());
    }

    @Test
    void updateMissingThrowsNotFound() {
        when(questionMapper.selectById(404L)).thenReturn(null);

        BizException ex = assertThrows(BizException.class, () -> service.update(404L,
                new QuestionUpsertRequest(null, "JAVA_BASIC", "EASY", "题干", "答案", null, null)));
        assertEquals(ErrorCode.NOT_FOUND, ex.errorCode());
        verify(questionMapper, never()).updateById(any(Question.class));
    }

    @Test
    void updateRewritesFieldsAndKeepsSourceAndStatus() {
        Question before = existing(7L);
        Question after = existing(7L);
        after.setStem("新题干");
        after.setCategory("REDIS");
        after.setDifficulty("HARD");
        after.setTags("缓存");
        after.setRubricJson("{\"points\":[\"新要点\"]}");
        when(questionMapper.selectById(7L)).thenReturn(before, after);

        QuestionDetailResponse detail = service.update(7L, new QuestionUpsertRequest(
                "JAVA_BACKEND", "redis", "hard", "新题干", "新答案", "缓存", List.of("新要点")));

        ArgumentCaptor<Question> captor = ArgumentCaptor.forClass(Question.class);
        verify(questionMapper).updateById(captor.capture());
        Question patch = captor.getValue();
        assertEquals(7L, patch.getId());
        assertEquals("REDIS", patch.getCategory());
        assertEquals("HARD", patch.getDifficulty());
        assertEquals("新题干", patch.getStem());
        assertEquals("新答案", patch.getReferenceAnswer());
        assertEquals("缓存", patch.getTags());
        assertEquals("{\"points\":[\"新要点\"]}", patch.getRubricJson());
        // 不允许通过编辑接口改 source/status
        assertNull(patch.getSource());
        assertNull(patch.getStatus());
        assertEquals("新题干", detail.stem());
        assertEquals("REDIS", detail.category());
        assertEquals(List.of("新要点"), detail.rubricPoints());
    }

    @Test
    void updateStatusValidatesValue() {
        BizException nullStatus = assertThrows(BizException.class, () -> service.updateStatus(5L, null));
        assertEquals("status", ((java.util.Map<?, ?>) nullStatus.data()).get("field"));

        BizException badStatus = assertThrows(BizException.class, () -> service.updateStatus(5L, 2));
        assertEquals(ErrorCode.VALIDATION_FAILED, badStatus.errorCode());
        assertEquals("status", ((java.util.Map<?, ?>) badStatus.data()).get("field"));
        verify(questionMapper, never()).selectById(any());
    }

    @Test
    void updateStatusMissingThrowsNotFound() {
        when(questionMapper.selectById(404L)).thenReturn(null);

        BizException ex = assertThrows(BizException.class, () -> service.updateStatus(404L, 0));
        assertEquals(ErrorCode.NOT_FOUND, ex.errorCode());
    }

    @Test
    void updateStatusOfflineUpdatesOnlyStatus() {
        when(questionMapper.selectById(5L)).thenReturn(existing(5L));

        QuestionStatusResponse response = service.updateStatus(5L, Question.STATUS_OFFLINE);

        assertEquals(5L, response.id());
        assertEquals(0, response.status());
        ArgumentCaptor<Question> captor = ArgumentCaptor.forClass(Question.class);
        verify(questionMapper).updateById(captor.capture());
        assertEquals(5L, captor.getValue().getId());
        assertEquals(Question.STATUS_OFFLINE, captor.getValue().getStatus());
        assertNull(captor.getValue().getStem());
    }

    // ---------- page ----------

    @Test
    void pageValidatesBounds() {
        BizException p = assertThrows(BizException.class,
                () -> service.page(0, 20, null, null, null, null, null));
        assertEquals("page", ((java.util.Map<?, ?>) p.data()).get("field"));

        BizException s = assertThrows(BizException.class,
                () -> service.page(1, 101, null, null, null, null, null));
        assertEquals("size", ((java.util.Map<?, ?>) s.data()).get("field"));
    }

    @Test
    void pageRejectsInvalidFilterEnum() {
        BizException ex = assertThrows(BizException.class,
                () -> service.page(1, 20, null, "NOPE", null, null, null));
        assertEquals("category", ((java.util.Map<?, ?>) ex.data()).get("field"));
    }

    @Test
    void pageMapsRecordsAndTotal() {
        Question q1 = existing(1L);
        Question q2 = existing(2L);
        Page<Question> page = new Page<>(1, 20);
        page.setRecords(List.of(q1, q2));
        page.setTotal(42);
        when(questionMapper.selectPage(any(), any())).thenReturn(page);

        PageResult<QuestionSummaryResponse> result = service.page(1, 20, "JAVA_BACKEND", " java_basic ",
                "EASY", 1, " redis ");

        assertEquals(2, result.getList().size());
        assertEquals(42, result.getTotal());
        assertEquals(1L, result.getList().get(0).id());
        assertEquals("题干1", result.getList().get(0).stem());
        assertEquals(Question.STATUS_ONLINE, result.getList().get(0).status());
        assertNotNull(result.getList().get(1).updatedAt());
        assertTrue(result.isHasMore());
    }

    // ---------- JSONL import ----------

    @Test
    void importJsonlCountsSuccessAndReportsEachBadLine() {
        stubInsertAssignsId(100L);
        String jsonl = String.join("\n",
                "{\"stem\":\"Q1\",\"category\":\"JAVA_BASIC\",\"difficulty\":\"EASY\",\"referenceAnswer\":\"A1\",\"tags\":[\"Java\",\"基础\"],\"rubricPoints\":[\"p1\",\"p2\"]}",
                "",
                "not json",
                "{\"category\":\"JAVA_BASIC\",\"difficulty\":\"EASY\",\"referenceAnswer\":\"A\"}",
                "{\"stem\":\"Q5\",\"category\":\"UNKNOWN\",\"difficulty\":\"EASY\",\"referenceAnswer\":\"A\"}",
                "{\"stem\":\"Q6\",\"category\":\"JVM\",\"difficulty\":\"HARD\",\"referenceAnswer\":\"A6\",\"rubricPoints\":\"not-array\"}",
                "{\"stem\":\"Q7\",\"category\":\"REDIS\",\"difficulty\":\"NORMAL\",\"referenceAnswer\":\"A7\",\"positionTag\":\"JAVA_BACKEND\"}");

        QuestionImportResult result = service.importJsonl(jsonl);

        assertEquals(2, result.imported());
        assertEquals(4, result.failed());
        assertEquals(List.of(3, 4, 5, 6), result.errors().stream().map(QuestionImportResult.ImportError::line).toList());
        assertTrue(result.errors().get(0).message().contains("JSON"));
        assertTrue(result.errors().get(1).message().contains("stem"));
        assertTrue(result.errors().get(2).message().contains("category"));
        assertTrue(result.errors().get(3).message().contains("rubricPoints"));

        List<Question> inserted = captureInserted(2);
        Question first = inserted.get(0);
        assertEquals("Q1", first.getStem());
        assertEquals("Java,基础", first.getTags());
        assertEquals("{\"points\":[\"p1\",\"p2\"]}", first.getRubricJson());
        assertEquals(Question.SOURCE_IMPORT, first.getSource());
        assertEquals(Question.STATUS_ONLINE, first.getStatus());
        Question second = inserted.get(1);
        assertEquals("Q7", second.getStem());
        assertEquals("REDIS", second.getCategory());
        assertNull(second.getRubricJson());
    }

    @Test
    void importJsonlStripsUtf8Bom() {
        stubInsertAssignsId(1L);
        QuestionImportResult result = service.importJsonl(
                "\uFEFF{\"stem\":\"Q\",\"category\":\"JAVA_BASIC\",\"difficulty\":\"EASY\",\"referenceAnswer\":\"A\"}\r\n");

        assertEquals(1, result.imported());
        assertEquals(0, result.failed());
    }

    @Test
    void importJsonlRejectsNonObjectLine() {
        QuestionImportResult result = service.importJsonl("[1,2,3]");

        assertEquals(0, result.imported());
        assertEquals(1, result.failed());
        assertEquals(1, result.errors().get(0).line());
        assertTrue(result.errors().get(0).message().contains("JSON 对象"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "\n\n", "\r\n \r\n"})
    void importJsonlRejectsEmptyContent(String content) {
        BizException ex = assertThrows(BizException.class, () -> service.importJsonl(content));

        assertEquals(ErrorCode.IMPORT_FORMAT_ERROR, ex.errorCode());
        verify(questionMapper, never()).insert(any(Question.class));
    }

    @Test
    void importJsonlRejectsNullContent() {
        BizException ex = assertThrows(BizException.class, () -> service.importJsonl(null));
        assertEquals(ErrorCode.IMPORT_FORMAT_ERROR, ex.errorCode());
    }

    @Test
    void importJsonlRejectsTooManyLines() {
        String line = "{\"stem\":\"Q\",\"category\":\"JAVA_BASIC\",\"difficulty\":\"EASY\",\"referenceAnswer\":\"A\"}";
        String content = String.join("\n", java.util.Collections.nCopies(QuestionService.MAX_IMPORT_LINES + 1, line));

        BizException ex = assertThrows(BizException.class, () -> service.importJsonl(content));
        assertEquals(ErrorCode.IMPORT_FORMAT_ERROR, ex.errorCode());
        assertTrue(ex.getMessage().contains(String.valueOf(QuestionService.MAX_IMPORT_LINES)));
        verify(questionMapper, never()).insert(any(Question.class));
    }

    @Test
    void importJsonlReportsNonStringTagsElement() {
        QuestionImportResult result = service.importJsonl(
                "{\"stem\":\"Q\",\"category\":\"JAVA_BASIC\",\"difficulty\":\"EASY\",\"referenceAnswer\":\"A\",\"tags\":[\"ok\",1]}");

        assertEquals(0, result.imported());
        assertEquals(1, result.failed());
        assertTrue(result.errors().get(0).message().contains("tags"));
    }

    @Test
    void importJsonlReportsNonStringFieldType() {
        QuestionImportResult result = service.importJsonl(
                "{\"stem\":123,\"category\":\"JAVA_BASIC\",\"difficulty\":\"EASY\",\"referenceAnswer\":\"A\"}");

        assertEquals(0, result.imported());
        assertEquals(1, result.failed());
        assertTrue(result.errors().get(0).message().contains("stem 必须是字符串"));
    }

    // ---------- helpers ----------

    private void stubInsertAssignsId(long id) {
        when(questionMapper.insert(any(Question.class))).thenAnswer(invocation -> {
            Question q = invocation.getArgument(0);
            q.setId(id);
            return 1;
        });
    }

    private List<Question> captureInserted(int expectedTimes) {
        ArgumentCaptor<Question> captor = ArgumentCaptor.forClass(Question.class);
        verify(questionMapper, times(expectedTimes)).insert(captor.capture());
        return captor.getAllValues();
    }

    private static Question existing(Long id) {
        Question q = new Question();
        q.setId(id);
        q.setPositionTag(Question.POSITION_JAVA_BACKEND);
        q.setCategory("JAVA_BASIC");
        q.setDifficulty("EASY");
        q.setStem("题干" + id);
        q.setReferenceAnswer("参考答案" + id);
        q.setTags("");
        q.setSource(Question.SOURCE_SEED);
        q.setStatus(Question.STATUS_ONLINE);
        q.setCreatedAt(T);
        q.setUpdatedAt(T);
        return q;
    }
}
