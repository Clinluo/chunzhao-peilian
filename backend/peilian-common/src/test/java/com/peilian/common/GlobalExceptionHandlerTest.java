package com.peilian.common;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class GlobalExceptionHandlerTest {

    record DemoRequest(
            @NotBlank(message = "邮箱不能为空")
            @Email(message = "邮箱格式不正确")
            String email) {
    }

    @RestController
    static class DemoController {

        @PostMapping("/biz")
        String biz() {
            throw new BizException(ErrorCode.QUOTA_EXCEEDED, "今日配额已用完", Map.of("limit", 3));
        }

        @PostMapping("/validate")
        String validate(@Valid @RequestBody DemoRequest request) {
            return "ok";
        }

        @GetMapping("/header")
        String header(@RequestHeader("X-Test") String value) {
            return value;
        }

        @PostMapping("/raw-json")
        String rawJson(@RequestBody DemoRequest request) {
            return "ok";
        }

        @GetMapping("/boom")
        String boom() {
            throw new IllegalStateException("内部机密信息不应泄露");
        }

        @GetMapping("/ok")
        ApiResponse<Map<String, String>> ok() {
            return ApiResponse.ok(Map.of("k", "v"));
        }
    }

    private MockMvc mockMvc;
    private LocalValidatorFactoryBean validator;

    @BeforeEach
    void setUp() {
        validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();
        mockMvc = MockMvcBuilders.standaloneSetup(new DemoController())
                .setControllerAdvice(new GlobalExceptionHandler())
                .setValidator(validator)
                .addFilters(new TraceIdFilter())
                .build();
    }

    @AfterEach
    void tearDown() {
        validator.close();
        TraceIdHolder.clear();
    }

    @Test
    void bizException_mapsToHttpStatusAndCarriesData() throws Exception {
        mockMvc.perform(post("/biz"))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists(TraceIdHolder.RESPONSE_HEADER))
                .andExpect(jsonPath("$.code").value(20029))
                .andExpect(jsonPath("$.message").value("今日配额已用完"))
                .andExpect(jsonPath("$.data.limit").value(3))
                .andExpect(jsonPath("$.traceId").isNotEmpty());
    }

    @Test
    void validationError_returnsUnifiedEnvelopeWithFieldAndTraceId() throws Exception {
        mockMvc.perform(post("/validate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"not-an-email\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(10002))
                .andExpect(jsonPath("$.message").value("邮箱格式不正确"))
                .andExpect(jsonPath("$.data.field").value("email"))
                .andExpect(jsonPath("$.traceId").isNotEmpty());
    }

    @Test
    void validationError_firstFieldErrorWinsWhenMultiple() throws Exception {
        mockMvc.perform(post("/validate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(10002))
                .andExpect(jsonPath("$.data.field").value("email"))
                .andExpect(jsonPath("$.message").value("邮箱不能为空"));
    }

    @Test
    void missingHeader_returnsBadRequestWithHeaderName() throws Exception {
        mockMvc.perform(get("/header"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(10001))
                .andExpect(jsonPath("$.message").value("缺少请求头: X-Test"))
                .andExpect(jsonPath("$.data.header").value("X-Test"));
    }

    @Test
    void malformedJson_returnsBadRequest() throws Exception {
        mockMvc.perform(post("/raw-json")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{broken"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(10001))
                .andExpect(jsonPath("$.message").value("请求体格式错误"));
    }

    @Test
    void wrongMethod_returns405WithMethodNotAllowedCode() throws Exception {
        mockMvc.perform(get("/biz"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath("$.code").value(10005));
    }

    @Test
    void unexpectedException_hidesInternalMessageAndLogs() throws Exception {
        mockMvc.perform(get("/boom"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value(90000))
                .andExpect(jsonPath("$.message").value("系统繁忙，请稍后重试"))
                .andExpect(jsonPath("$.traceId").isNotEmpty());
    }

    @Test
    void successResponse_includesTraceId() throws Exception {
        mockMvc.perform(get("/ok"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.message").value("ok"))
                .andExpect(jsonPath("$.data.k").value("v"))
                .andExpect(jsonPath("$.traceId").isNotEmpty());
    }

    @Test
    void notFoundException_returnsUnifiedEnvelope() {
        ResponseEntity<ApiResponse<Object>> resp =
                new GlobalExceptionHandler().handleNotFound(new NoResourceFoundException(HttpMethod.GET, "/api/v1/nope"));
        assertThat(resp.getStatusCode().value()).isEqualTo(404);
        assertThat(resp.getBody()).isNotNull();
        assertThat(resp.getBody().getCode()).isEqualTo(10004);
        assertThat(resp.getBody().getMessage()).isEqualTo("接口不存在");
    }
}
