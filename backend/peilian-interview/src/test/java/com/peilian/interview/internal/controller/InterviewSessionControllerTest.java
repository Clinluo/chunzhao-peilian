package com.peilian.interview.internal.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.peilian.common.BizException;
import com.peilian.common.ErrorCode;
import com.peilian.common.GlobalExceptionHandler;
import com.peilian.interview.internal.dto.CreateOutcome;
import com.peilian.interview.internal.dto.FirstTurnResponse;
import com.peilian.interview.internal.dto.InterviewCreateRequest;
import com.peilian.interview.internal.dto.SessionCreatedResponse;
import com.peilian.interview.internal.service.InterviewSessionService;
import com.peilian.user.api.CurrentUser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;

import java.util.List;

import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 面试会话控制器单测（W2-04）：201 创建、幂等重放头、幂等键缺失/复用、409 拦截、参数校验、鉴权兜底。
 */
class InterviewSessionControllerTest {

    private static final CurrentUser USER = new CurrentUser(7L, "alice@example.com", "小A", "USER");
    private static final String BODY = """
            {"resumeId":11,"jobTargetId":22,"difficulty":"NORMAL","company":"字节跳动"}""";

    private MockMvc mockMvc;
    private InterviewSessionService sessionService;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        sessionService = mock(InterviewSessionService.class);
        LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();
        mockMvc = MockMvcBuilders.standaloneSetup(new InterviewSessionController(sessionService))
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

    private SessionCreatedResponse sampleResponse() {
        return new SessionCreatedResponse(500L, "IN_PROGRESS", 8,
                new FirstTurnResponse(600L, 1, "QUESTION", "请介绍你的项目。", 11L, false));
    }

    @Test
    void createReturns201WithFirstTurn() throws Exception {
        when(sessionService.create(eq(7L), any(InterviewCreateRequest.class), eq("key-1")))
                .thenReturn(new CreateOutcome(sampleResponse(), false));
        mockMvc.perform(post("/api/v1/interviews")
                        .header("Authorization", "Bearer dummy")
                        .header("Idempotency-Key", "key-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(BODY))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.sessionId").value(500))
                .andExpect(jsonPath("$.data.status").value("IN_PROGRESS"))
                .andExpect(jsonPath("$.data.questionCount").value(8))
                .andExpect(jsonPath("$.data.firstTurn.seq").value(1))
                .andExpect(jsonPath("$.data.firstTurn.type").value("QUESTION"))
                .andExpect(header().doesNotExist("Idempotent-Replayed"));
    }

    @Test
    void replayAddsIdempotentReplayedHeader() throws Exception {
        when(sessionService.create(eq(7L), any(InterviewCreateRequest.class), eq("key-1")))
                .thenReturn(new CreateOutcome(sampleResponse(), true));
        mockMvc.perform(post("/api/v1/interviews")
                        .header("Idempotency-Key", "key-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(BODY))
                .andExpect(status().isCreated())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andExpect(jsonPath("$.data.sessionId").value(500));
    }

    @Test
    void missingIdempotencyKeyReturns400() throws Exception {
        when(sessionService.create(eq(7L), any(InterviewCreateRequest.class), isNull()))
                .thenThrow(new BizException(ErrorCode.VALIDATION_FAILED, "缺少 Idempotency-Key 请求头"));
        mockMvc.perform(post("/api/v1/interviews")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(BODY))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(10002));
    }

    @Test
    void reusedKeyReturns409() throws Exception {
        when(sessionService.create(eq(7L), any(InterviewCreateRequest.class), eq("key-1")))
                .thenThrow(new BizException(ErrorCode.IDEMPOTENCY_KEY_REUSED, "幂等键已被不同请求使用",
                        Map.of("scene", "interview-create")));
        mockMvc.perform(post("/api/v1/interviews")
                        .header("Idempotency-Key", "key-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(BODY))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(10009));
    }

    @Test
    void activeSessionReturns409WithExistingId() throws Exception {
        when(sessionService.create(eq(7L), any(InterviewCreateRequest.class), eq("key-1")))
                .thenThrow(new BizException(ErrorCode.INTERVIEW_ALREADY_IN_PROGRESS, "已有进行中的面试",
                        Map.of("existingSessionId", 777L)));
        mockMvc.perform(post("/api/v1/interviews")
                        .header("Idempotency-Key", "key-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(BODY))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(40009))
                .andExpect(jsonPath("$.data.existingSessionId").value(777));
    }

    @Test
    void invalidBodyReturns400() throws Exception {
        mockMvc.perform(post("/api/v1/interviews")
                        .header("Idempotency-Key", "key-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"jobTargetId\":22}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(10002));
    }

    @Test
    void unauthorizedReturns401() throws Exception {
        SecurityContextHolder.clearContext();
        mockMvc.perform(post("/api/v1/interviews")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(BODY))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(20001));
    }

    private static void authenticateAs(CurrentUser user) {
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                user, null, List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority(
                        "ROLE_" + user.role()))));
        SecurityContextHolder.setContext(context);
    }
}
