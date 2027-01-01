package com.peilian.interview.internal.controller;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.peilian.common.BizException;
import com.peilian.common.ErrorCode;
import com.peilian.common.GlobalExceptionHandler;
import com.peilian.common.PageResult;
import com.peilian.interview.internal.dto.QuestionCreatedResponse;
import com.peilian.interview.internal.dto.QuestionDetailResponse;
import com.peilian.interview.internal.dto.QuestionImportResult;
import com.peilian.interview.internal.dto.QuestionImportResult.ImportError;
import com.peilian.interview.internal.dto.QuestionStatusResponse;
import com.peilian.interview.internal.dto.QuestionSummaryResponse;
import com.peilian.interview.internal.service.QuestionService;
import com.peilian.user.api.CurrentUser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 管理端题库接口单测（W2-01）：鉴权兜底、参数校验、CRUD 状态码、JSONL 导入响应结构。
 * 方法级 @PreAuthorize 由完整安全上下文验证；这里用 standaloneSetup 直接测控制器与异常映射。
 */
class QuestionAdminControllerTest {

    private static final CurrentUser ADMIN = new CurrentUser(1L, "admin@example.com", "管理员", "ADMIN");
    private static final CurrentUser USER = new CurrentUser(7L, "alice@example.com", "小A", "USER");
    private static final LocalDateTime T = LocalDateTime.of(2027, 1, 8, 10, 0);

    private MockMvc mockMvc;
    private QuestionService questionService;
    private com.peilian.interview.internal.vector.VectorIndexService vectorIndexService;

    @BeforeEach
    void setUp() {
        questionService = mock(QuestionService.class);
        vectorIndexService = mock(com.peilian.interview.internal.vector.VectorIndexService.class);
        LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();
        ObjectMapper objectMapper = Jackson2ObjectMapperBuilder.json()
                .serializationInclusion(JsonInclude.Include.NON_NULL)
                .featuresToDisable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
                .build();
        mockMvc = MockMvcBuilders.standaloneSetup(new QuestionAdminController(questionService, vectorIndexService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .setValidator(validator)
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(objectMapper))
                .build();
        authenticateAs(ADMIN);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    // ---------- reindex（W2-03） ----------

    @Test
    void reindexReturnsResult() throws Exception {
        when(vectorIndexService.reindexAll()).thenReturn(
                new com.peilian.interview.internal.vector.VectorIndexService.ReindexResult(102, 0, 55L, "mock-char-ngram-v1", 128));

        mockMvc.perform(post("/api/v1/admin/questions/reindex"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.indexed").value(102))
                .andExpect(jsonPath("$.data.failed").value(0))
                .andExpect(jsonPath("$.data.tookMs").value(55))
                .andExpect(jsonPath("$.data.model").value("mock-char-ngram-v1"))
                .andExpect(jsonPath("$.data.dim").value(128));
    }

    private static void authenticateAs(CurrentUser user) {
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                user, null, List.of(new SimpleGrantedAuthority("ROLE_" + user.role()))));
        SecurityContextHolder.setContext(context);
    }

    // ---------- list / detail ----------

    @Test
    void listPassesFiltersAndReturnsPage() throws Exception {
        when(questionService.page(1, 20, null, null, "EASY", 1, "redis")).thenReturn(PageResult.of(
                List.of(new QuestionSummaryResponse(5L, "JAVA_BACKEND", "REDIS", "EASY", "Redis 持久化？",
                        "Redis", 1, "IMPORT", T)), 1, 20, 1));

        mockMvc.perform(get("/api/v1/admin/questions")
                        .param("difficulty", "EASY")
                        .param("status", "1")
                        .param("keyword", "redis"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.list[0].id").value(5))
                .andExpect(jsonPath("$.data.list[0].difficulty").value("EASY"))
                .andExpect(jsonPath("$.data.list[0].status").value(1));
        verify(questionService).page(1, 20, null, null, "EASY", 1, "redis");
    }

    @Test
    void detailReturnsRubricPoints() throws Exception {
        when(questionService.get(5L)).thenReturn(new QuestionDetailResponse(5L, "JAVA_BACKEND", "JVM", "NORMAL",
                "类加载过程？", "加载、验证、准备、解析、初始化", List.of("五个阶段", "双亲委派"), "JVM",
                "SEED", 1, T, T));

        mockMvc.perform(get("/api/v1/admin/questions/5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(5))
                .andExpect(jsonPath("$.data.referenceAnswer").value("加载、验证、准备、解析、初始化"))
                .andExpect(jsonPath("$.data.rubricPoints[0]").value("五个阶段"))
                .andExpect(jsonPath("$.data.rubricPoints[1]").value("双亲委派"));
    }

    @Test
    void detailReturns404WhenMissing() throws Exception {
        when(questionService.get(404L)).thenThrow(new BizException(ErrorCode.NOT_FOUND, "题目不存在"));

        mockMvc.perform(get("/api/v1/admin/questions/404"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(10004))
                .andExpect(jsonPath("$.message").value("题目不存在"));
    }

    // ---------- create / update / status ----------

    @Test
    void createReturns201WithId() throws Exception {
        when(questionService.create(any())).thenReturn(new QuestionCreatedResponse(10L));

        mockMvc.perform(post("/api/v1/admin/questions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("JAVA_BASIC", "EASY", "什么是 JVM？", "运行时环境")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.id").value(10));
        verify(questionService).create(any());
    }

    @Test
    void createBlankStemReturns10002WithField() throws Exception {
        mockMvc.perform(post("/api/v1/admin/questions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("JAVA_BASIC", "EASY", "   ", "运行时环境")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(10002))
                .andExpect(jsonPath("$.data.field").value("stem"));
        verifyNoInteractions(questionService);
    }

    @Test
    void createInvalidEnumReturns10002FromService() throws Exception {
        when(questionService.create(any())).thenThrow(new BizException(ErrorCode.VALIDATION_FAILED,
                "category 取值必须是 JAVA_BASIC/JVM", java.util.Map.of("field", "category")));

        mockMvc.perform(post("/api/v1/admin/questions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("NOPE", "EASY", "题干", "答案")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(10002))
                .andExpect(jsonPath("$.data.field").value("category"));
    }

    @Test
    void updateReturnsDetail() throws Exception {
        when(questionService.update(eq(5L), any())).thenReturn(new QuestionDetailResponse(5L, "JAVA_BACKEND",
                "MYSQL", "HARD", "更新后的题干", "更新后的答案", List.of(), "MySQL", "ADMIN", 1, T, T));

        mockMvc.perform(put("/api/v1/admin/questions/5")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("mysql", "hard", "更新后的题干", "更新后的答案")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.stem").value("更新后的题干"))
                .andExpect(jsonPath("$.data.category").value("MYSQL"));
    }

    @Test
    void updateStatusReturnsNewStatus() throws Exception {
        when(questionService.updateStatus(5L, 0)).thenReturn(new QuestionStatusResponse(5L, 0));

        mockMvc.perform(patch("/api/v1/admin/questions/5/status")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.id").value(5))
                .andExpect(jsonPath("$.data.status").value(0));
    }

    @Test
    void updateStatusOutOfRangeReturns10002() throws Exception {
        mockMvc.perform(patch("/api/v1/admin/questions/5/status")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":2}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(10002))
                .andExpect(jsonPath("$.data.field").value("status"));
        verifyNoInteractions(questionService);
    }

    // ---------- import ----------

    @Test
    void importReturnsImportedAndErrorDetails() throws Exception {
        when(questionService.importJsonl(any())).thenReturn(new QuestionImportResult(2, 1,
                List.of(new ImportError(3, "JSON 解析失败"))));
        MockMultipartFile file = new MockMultipartFile("file", "questions.jsonl", "application/x-ndjson",
                "{\"stem\":\"Q\"}\n{\"stem\":\"Q2\"}\nbad\n".getBytes(StandardCharsets.UTF_8));

        mockMvc.perform(multipart("/api/v1/admin/questions/import").file(file))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.imported").value(2))
                .andExpect(jsonPath("$.data.failed").value(1))
                .andExpect(jsonPath("$.data.errors[0].line").value(3))
                .andExpect(jsonPath("$.data.errors[0].message").value("JSON 解析失败"));
    }

    @Test
    void importEmptyFileReturns60001() throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", "questions.jsonl", "application/x-ndjson", new byte[0]);

        mockMvc.perform(multipart("/api/v1/admin/questions/import").file(file))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(60001));
        verifyNoInteractions(questionService);
    }

    @Test
    void importMissingFilePartReturns10001() throws Exception {
        mockMvc.perform(multipart("/api/v1/admin/questions/import"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(10001))
                .andExpect(jsonPath("$.data.field").value("file"));
        verifyNoInteractions(questionService);
    }

    // ---------- 安全兜底 ----------

    @Test
    void nonAdminGets403() throws Exception {
        authenticateAs(USER);

        mockMvc.perform(get("/api/v1/admin/questions"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(20003));
        verifyNoInteractions(questionService);
    }

    @Test
    void unauthenticatedGets401() throws Exception {
        SecurityContextHolder.clearContext();

        mockMvc.perform(get("/api/v1/admin/questions"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(20001));
        verifyNoInteractions(questionService);
    }

    private static String body(String category, String difficulty, String stem, String referenceAnswer) {
        return """
                {"category":"%s","difficulty":"%s","stem":"%s","referenceAnswer":"%s","tags":"Java,基础","rubricPoints":["要点1"]}
                """.formatted(category, difficulty, stem, referenceAnswer);
    }
}
