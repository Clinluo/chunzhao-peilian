package com.peilian.resume.internal.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.peilian.common.BizException;
import com.peilian.common.ErrorCode;
import com.peilian.common.GlobalExceptionHandler;
import com.peilian.resume.internal.dto.DiagnosisCreateRequest;
import com.peilian.resume.internal.dto.DiagnosisCreateResponse;
import com.peilian.resume.internal.dto.DiagnosisDetailResponse;
import com.peilian.resume.internal.service.ResumeDiagnosisService;
import com.peilian.user.api.CurrentUser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;

import java.time.LocalDateTime;
import java.util.List;

import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 简历诊断控制器单测（W2-05）：202 创建、幂等重放头、参数校验、404 透传、鉴权兜底。
 */
class ResumeDiagnosisControllerTest {

    private static final CurrentUser USER = new CurrentUser(7L, "alice@example.com", "小A", "USER");
    private static final String BODY = "{\"jobTargetId\":22}";

    private MockMvc mockMvc;
    private ResumeDiagnosisService diagnosisService;
    private final ObjectMapper objectMapper = new ObjectMapper()
            .registerModule(new com.fasterxml.jackson.datatype.jsr310.JavaTimeModule())
            .disable(com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    @BeforeEach
    void setUp() {
        diagnosisService = mock(ResumeDiagnosisService.class);
        LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();
        mockMvc = MockMvcBuilders.standaloneSetup(new ResumeDiagnosisController(diagnosisService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .setValidator(validator)
                .setMessageConverters(new MappingJackson2HttpMessageConverter(objectMapper))
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .build();
        authenticateAs(USER);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void createReturns202Pending() throws Exception {
        when(diagnosisService.create(eq(7L), eq(11L), eq(22L), eq("key-1")))
                .thenReturn(new ResumeDiagnosisService.DiagnosisCreateOutcome(
                        new DiagnosisCreateResponse(900L, "PENDING"), false));
        mockMvc.perform(post("/api/v1/resumes/11/diagnoses")
                        .header("Idempotency-Key", "key-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(BODY))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.diagnosisId").value(900))
                .andExpect(jsonPath("$.data.status").value("PENDING"));
    }

    @Test
    void replayAddsHeader() throws Exception {
        when(diagnosisService.create(eq(7L), eq(11L), eq(22L), eq("key-1")))
                .thenReturn(new ResumeDiagnosisService.DiagnosisCreateOutcome(
                        new DiagnosisCreateResponse(900L, "PENDING"), true));
        mockMvc.perform(post("/api/v1/resumes/11/diagnoses")
                        .header("Idempotency-Key", "key-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(BODY))
                .andExpect(status().isAccepted())
                .andExpect(header().string(ResumeDiagnosisController.HEADER_IDEMPOTENT_REPLAYED,
                        "true"));
    }

    @Test
    void missingIdempotencyKeyReturns400() throws Exception {
        when(diagnosisService.create(eq(7L), eq(11L), eq(22L), isNull()))
                .thenThrow(new BizException(ErrorCode.VALIDATION_FAILED,
                        "Idempotency-Key 必填且不超过 64 字符", java.util.Map.of("header", "Idempotency-Key")));
        mockMvc.perform(post("/api/v1/resumes/11/diagnoses")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(BODY))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(10002));
    }

    @Test
    void missingJobTargetIdRejectedByValidation() throws Exception {
        mockMvc.perform(post("/api/v1/resumes/11/diagnoses")
                        .header("Idempotency-Key", "key-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void notFoundFromServicePassesThrough() throws Exception {
        when(diagnosisService.create(eq(7L), eq(11L), eq(22L), eq("key-1")))
                .thenThrow(new BizException(ErrorCode.NOT_FOUND, "简历不存在"));
        mockMvc.perform(post("/api/v1/resumes/11/diagnoses")
                        .header("Idempotency-Key", "key-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(BODY))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(10004));
    }

    @Test
    void getReturnsDetail() throws Exception {
        when(diagnosisService.get(7L, 900L)).thenReturn(new DiagnosisDetailResponse(
                900L, 11L, 22L, "SUCCEEDED", 72,
                new DiagnosisDetailResponse.DiagnosisResultView(72,
                        List.of("Java"), List.of("Redis"),
                        List.of(new DiagnosisDetailResponse.SuggestionView("b", "a", "r")),
                        "总体匹配良好"),
                null, LocalDateTime.of(2027, 1, 8, 10, 0), LocalDateTime.of(2027, 1, 8, 10, 1)));
        mockMvc.perform(get("/api/v1/diagnoses/900"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.data.score").value(72))
                .andExpect(jsonPath("$.data.result.suggestions.length()").value(1))
                .andExpect(jsonPath("$.data.result.summary").value("总体匹配良好"));
    }

    @Test
    void unauthorizedReturns401() throws Exception {
        SecurityContextHolder.clearContext();
        mockMvc.perform(post("/api/v1/resumes/11/diagnoses")
                        .header("Idempotency-Key", "key-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(BODY))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(20001));
    }

    private static void authenticateAs(CurrentUser user) {
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                user, null, List.of(new SimpleGrantedAuthority("ROLE_" + user.role()))));
        SecurityContextHolder.setContext(context);
    }
}
