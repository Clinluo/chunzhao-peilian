package com.peilian.resume.internal.controller;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.peilian.common.BizException;
import com.peilian.common.ErrorCode;
import com.peilian.common.GlobalExceptionHandler;
import com.peilian.common.PageResult;
import com.peilian.resume.internal.dto.JobTargetCreatedResponse;
import com.peilian.resume.internal.dto.JobTargetDetailResponse;
import com.peilian.resume.internal.dto.JobTargetRequest;
import com.peilian.resume.internal.dto.JobTargetSummaryResponse;
import com.peilian.resume.internal.service.JobTargetService;
import com.peilian.user.api.CurrentUser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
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

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 目标岗位接口单测（W2-01）：201/200/204/404 状态码、参数校验字段定位、用户 ID 取自认证上下文。
 */
class JobTargetControllerTest {

    private static final CurrentUser ALICE = new CurrentUser(7L, "alice@example.com", "小A", "USER");
    private static final LocalDateTime NOW = LocalDateTime.of(2027, 1, 8, 10, 0);
    private static final String JD = "岗位职责：负责后端服务设计与开发，熟练掌握 Java、Spring Boot、MySQL、Redis，熟悉分布式与消息队列。";

    private MockMvc mockMvc;
    private JobTargetService jobTargetService;

    @BeforeEach
    void setUp() {
        jobTargetService = mock(JobTargetService.class);
        LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();
        ObjectMapper objectMapper = Jackson2ObjectMapperBuilder.json()
                .serializationInclusion(JsonInclude.Include.NON_NULL)
                .featuresToDisable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
                .build();
        mockMvc = MockMvcBuilders.standaloneSetup(new JobTargetController(jobTargetService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .setValidator(validator)
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(objectMapper))
                .build();
        authenticateAs(ALICE);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private static void authenticateAs(CurrentUser user) {
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                user, null, List.of(new SimpleGrantedAuthority("ROLE_" + user.role()))));
        SecurityContextHolder.setContext(context);
    }

    @Test
    void createReturns201() throws Exception {
        when(jobTargetService.create(eq(7L), any(JobTargetRequest.class)))
                .thenReturn(new JobTargetCreatedResponse(21L, "Java 后端开发", NOW));

        mockMvc.perform(post("/api/v1/job-targets")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Java 后端开发\",\"jdText\":\"" + JD + "\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.id").value(21))
                .andExpect(jsonPath("$.data.title").value("Java 后端开发"));
        verify(jobTargetService).create(eq(7L), any(JobTargetRequest.class));
    }

    @Test
    void createShortJdReturns10002WithField() throws Exception {
        mockMvc.perform(post("/api/v1/job-targets")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Java 后端开发\",\"jdText\":\"太短的 JD\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(10002))
                .andExpect(jsonPath("$.data.field").value("jdText"));
        verifyNoInteractions(jobTargetService);
    }

    @Test
    void createBlankTitleReturns10002WithField() throws Exception {
        mockMvc.perform(post("/api/v1/job-targets")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\" \",\"jdText\":\"" + JD + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(10002))
                .andExpect(jsonPath("$.data.field").value("title"));
        verifyNoInteractions(jobTargetService);
    }

    @Test
    void listReturnsPage() throws Exception {
        when(jobTargetService.list(7L, 1, 20)).thenReturn(PageResult.of(
                List.of(new JobTargetSummaryResponse(21L, "Java 后端开发", "岗位职责：负责后端服务设计与开发…", NOW)),
                1, 20, 1));

        mockMvc.perform(get("/api/v1/job-targets"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.list[0].id").value(21))
                .andExpect(jsonPath("$.data.list[0].title").value("Java 后端开发"));
    }

    @Test
    void detailReturnsFullJd() throws Exception {
        when(jobTargetService.get(7L, 21L))
                .thenReturn(new JobTargetDetailResponse(21L, "Java 后端开发", JD, NOW, NOW));

        mockMvc.perform(get("/api/v1/job-targets/21"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(21))
                .andExpect(jsonPath("$.data.jdText").value(JD));
    }

    @Test
    void detailMissingReturns404() throws Exception {
        when(jobTargetService.get(7L, 404L))
                .thenThrow(new BizException(ErrorCode.NOT_FOUND, "目标岗位不存在"));

        mockMvc.perform(get("/api/v1/job-targets/404"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(10004))
                .andExpect(jsonPath("$.message").value("目标岗位不存在"));
    }

    @Test
    void deleteReturns204() throws Exception {
        mockMvc.perform(delete("/api/v1/job-targets/21"))
                .andExpect(status().isNoContent());
        verify(jobTargetService).softDelete(7L, 21L);
    }

    @Test
    void unauthenticatedReturns20001() throws Exception {
        SecurityContextHolder.clearContext();

        mockMvc.perform(get("/api/v1/job-targets"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(20001));
        verifyNoInteractions(jobTargetService);
    }
}
