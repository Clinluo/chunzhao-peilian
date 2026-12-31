package com.peilian.resume.internal.controller;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.databind.JsonSerializer;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.SerializerProvider;
import com.fasterxml.jackson.databind.module.SimpleModule;
import com.peilian.common.BizException;
import com.peilian.common.ErrorCode;
import com.peilian.common.GlobalExceptionHandler;
import com.peilian.common.PageResult;
import com.peilian.resume.internal.dto.ResumeDetailResponse;
import com.peilian.resume.internal.dto.ResumeSummaryResponse;
import com.peilian.resume.internal.dto.ResumeUploadResult;
import com.peilian.resume.internal.service.ResumeService;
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
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ResumeControllerTest {

    private static final CurrentUser ALICE = new CurrentUser(7L, "alice@example.com", "小A", "USER");
    private static final LocalDateTime T1 = LocalDateTime.of(2026, 12, 30, 20, 0);
    private static final LocalDateTime T2 = LocalDateTime.of(2026, 12, 31, 10, 0);

    private MockMvc mockMvc;
    private ResumeService resumeService;

    @BeforeEach
    void setUp() {
        resumeService = mock(ResumeService.class);
        LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();
        ObjectMapper objectMapper = Jackson2ObjectMapperBuilder.json()
                .serializationInclusion(JsonInclude.Include.NON_NULL)
                .featuresToDisable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
                .build();
        // 与主应用 JacksonConfig 一致：LocalDateTime 输出带 +08:00 偏移的 ISO-8601
        SimpleModule dateModule = new SimpleModule();
        dateModule.addSerializer(LocalDateTime.class, new JsonSerializer<>() {
            @Override
            public void serialize(LocalDateTime value, JsonGenerator gen, SerializerProvider serializers)
                    throws IOException {
                gen.writeString(value.atOffset(ZoneOffset.ofHours(8)).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME));
            }
        });
        objectMapper.registerModule(dateModule);
        mockMvc = MockMvcBuilders.standaloneSetup(new ResumeController(resumeService))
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

    private static MockMultipartFile pdf(String fileName) {
        return new MockMultipartFile("file", fileName, "application/pdf", "%PDF-1.7 sample".getBytes(StandardCharsets.UTF_8));
    }

    // ---------- POST /resumes ----------

    @Test
    void uploadNewReturns202Accepted() throws Exception {
        when(resumeService.upload(eq(7L), any(MultipartFile.class)))
                .thenReturn(new ResumeUploadResult(100L, "PENDING", "我的简历.pdf", true));

        mockMvc.perform(multipart("/api/v1/resumes").file(pdf("我的简历.pdf")))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.id").value(100))
                .andExpect(jsonPath("$.data.parseStatus").value("PENDING"))
                .andExpect(jsonPath("$.data.fileName").value("我的简历.pdf"))
                .andExpect(jsonPath("$.data.duplicated").value(false));
        verify(resumeService).upload(eq(7L), any(MultipartFile.class));
    }

    @Test
    void uploadDuplicateReturns200WithDuplicatedTrue() throws Exception {
        when(resumeService.upload(eq(7L), any(MultipartFile.class)))
                .thenReturn(new ResumeUploadResult(100L, "PARSED", "旧简历.pdf", false));

        mockMvc.perform(multipart("/api/v1/resumes").file(pdf("新名字.pdf")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.id").value(100))
                .andExpect(jsonPath("$.data.parseStatus").value("PARSED"))
                .andExpect(jsonPath("$.data.fileName").value("旧简历.pdf"))
                .andExpect(jsonPath("$.data.duplicated").value(true));
    }

    @Test
    void uploadMissingFilePartReturns10001() throws Exception {
        MockMultipartFile other = new MockMultipartFile("other", "x.txt", "text/plain", "x".getBytes(StandardCharsets.UTF_8));

        mockMvc.perform(multipart("/api/v1/resumes").file(other))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(10001))
                .andExpect(jsonPath("$.data.field").value("file"));
        verifyNoInteractions(resumeService);
    }

    @Test
    void uploadInvalidFileTypeMapsTo415And30003() throws Exception {
        when(resumeService.upload(eq(7L), any(MultipartFile.class)))
                .thenThrow(new BizException(ErrorCode.FILE_TYPE_NOT_ALLOWED, "仅支持 PDF 或 DOCX 格式的简历"));

        mockMvc.perform(multipart("/api/v1/resumes").file(pdf("fake.pdf")))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.code").value(30003))
                .andExpect(jsonPath("$.message").value("仅支持 PDF 或 DOCX 格式的简历"));
    }

    @Test
    void uploadOversizeMapsTo413And10013() throws Exception {
        when(resumeService.upload(eq(7L), any(MultipartFile.class)))
                .thenThrow(new BizException(ErrorCode.PAYLOAD_TOO_LARGE, "简历文件不能超过 5MB"));

        mockMvc.perform(multipart("/api/v1/resumes").file(pdf("big.pdf")))
                .andExpect(status().isPayloadTooLarge())
                .andExpect(jsonPath("$.code").value(10013));
    }

    @Test
    void uploadLimitExceededMapsTo409And30004() throws Exception {
        when(resumeService.upload(eq(7L), any(MultipartFile.class)))
                .thenThrow(new BizException(ErrorCode.RESUME_LIMIT_EXCEEDED, "最多保留 10 份简历"));

        mockMvc.perform(multipart("/api/v1/resumes").file(pdf("第11份.pdf")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(30004));
    }

    // ---------- GET /resumes ----------

    @Test
    void listUsesDefaultPagingAndReturnsSummary() throws Exception {
        when(resumeService.list(7L, 1, 20)).thenReturn(PageResult.of(
                List.of(new ResumeSummaryResponse(100L, "a.pdf", "PENDING", T2)), 1, 20, 1));

        mockMvc.perform(get("/api/v1/resumes"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.page").value(1))
                .andExpect(jsonPath("$.data.size").value(20))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.hasMore").value(false))
                .andExpect(jsonPath("$.data.list[0].id").value(100))
                .andExpect(jsonPath("$.data.list[0].fileName").value("a.pdf"))
                .andExpect(jsonPath("$.data.list[0].parseStatus").value("PENDING"))
                .andExpect(jsonPath("$.data.list[0].createdAt").value("2026-12-31T10:00:00+08:00"));
    }

    @Test
    void listPassesCustomPaging() throws Exception {
        when(resumeService.list(7L, 2, 5)).thenReturn(PageResult.empty(2, 5));

        mockMvc.perform(get("/api/v1/resumes").param("page", "2").param("size", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.list").isEmpty())
                .andExpect(jsonPath("$.data.total").value(0));

        verify(resumeService).list(7L, 2, 5);
    }

    @Test
    void listNonNumericPageReturns10001() throws Exception {
        mockMvc.perform(get("/api/v1/resumes").param("page", "abc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(10001))
                .andExpect(jsonPath("$.data.field").value("page"));
        verifyNoInteractions(resumeService);
    }

    // ---------- GET /resumes/{id} ----------

    @Test
    void detailReturnsParsedJsonObject() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        ResumeDetailResponse detail = new ResumeDetailResponse(100L, "我的简历.pdf", 2048L, "PARSED", null,
                mapper.readTree("{\"schemaVersion\":1,\"name\":\"陈**\"}"), T1, T2);
        when(resumeService.getDetail(7L, 100L)).thenReturn(detail);

        mockMvc.perform(get("/api/v1/resumes/100"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.id").value(100))
                .andExpect(jsonPath("$.data.fileName").value("我的简历.pdf"))
                .andExpect(jsonPath("$.data.fileSize").value(2048))
                .andExpect(jsonPath("$.data.parseStatus").value("PARSED"))
                .andExpect(jsonPath("$.data.parsedJson.name").value("陈**"))
                .andExpect(jsonPath("$.data.parseError").doesNotExist())
                .andExpect(jsonPath("$.data.storageKey").doesNotExist());
    }

    @Test
    void detailFailedResumeExposesParseError() throws Exception {
        ResumeDetailResponse detail = new ResumeDetailResponse(100L, "scan.pdf", 100L, "FAILED",
                "请上传文字版 PDF/Word", null, T1, T2);
        when(resumeService.getDetail(7L, 100L)).thenReturn(detail);

        mockMvc.perform(get("/api/v1/resumes/100"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.parseStatus").value("FAILED"))
                .andExpect(jsonPath("$.data.parseError").value("请上传文字版 PDF/Word"))
                .andExpect(jsonPath("$.data.parsedJson").doesNotExist());
    }

    @Test
    void detailNotFoundMapsTo404() throws Exception {
        when(resumeService.getDetail(7L, 999L)).thenThrow(new BizException(ErrorCode.NOT_FOUND, "简历不存在"));

        mockMvc.perform(get("/api/v1/resumes/999"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(10004));
    }

    @Test
    void detailNonNumericIdReturns10001() throws Exception {
        mockMvc.perform(get("/api/v1/resumes/abc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(10001))
                .andExpect(jsonPath("$.data.field").value("id"));
    }

    // ---------- DELETE /resumes/{id} ----------

    @Test
    void deleteReturns204NoContent() throws Exception {
        mockMvc.perform(delete("/api/v1/resumes/100"))
                .andExpect(status().isNoContent())
                .andExpect(content().string(""));
        verify(resumeService).softDelete(7L, 100L);
    }

    @Test
    void deleteNotFoundMapsTo404() throws Exception {
        org.mockito.Mockito.doThrow(new BizException(ErrorCode.NOT_FOUND, "简历不存在"))
                .when(resumeService).softDelete(7L, 999L);

        mockMvc.perform(delete("/api/v1/resumes/999"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(10004));
    }

    // ---------- 认证 ----------

    @Test
    void unauthenticatedRequestReturns401() throws Exception {
        SecurityContextHolder.clearContext();

        mockMvc.perform(get("/api/v1/resumes"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(20001));
        verifyNoInteractions(resumeService);
    }
}
