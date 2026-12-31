package com.peilian.user.internal.controller;

import com.peilian.common.GlobalExceptionHandler;
import com.peilian.user.api.CurrentUser;
import com.peilian.user.api.QuotaSnapshot;
import com.peilian.user.internal.dto.MeResponse;
import com.peilian.user.internal.dto.NicknameResponse;
import com.peilian.user.internal.service.UserService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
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

import java.time.LocalDate;
import java.util.List;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class UserControllerTest {

    private static final CurrentUser ALICE = new CurrentUser(7L, "alice@example.com", "小A", "USER");

    private MockMvc mockMvc;
    private UserService userService;

    @BeforeEach
    void setUp() {
        userService = mock(UserService.class);
        LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();
        // 与主应用一致：日期输出 ISO 字符串而非时间戳数组
        ObjectMapper objectMapper = Jackson2ObjectMapperBuilder.json()
                .featuresToDisable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
                .build();
        mockMvc = MockMvcBuilders.standaloneSetup(new UserController(userService))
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
    void getMeReturnsProfileAndQuota() throws Exception {
        QuotaSnapshot quota = new QuotaSnapshot(LocalDate.of(2026, 12, 31), 3, 1, 2, 5, 0, 5);
        when(userService.me(7L)).thenReturn(
                new MeResponse(7L, "alice@example.com", "小A", "USER", quota));

        mockMvc.perform(get("/api/v1/users/me"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.id").value(7))
                .andExpect(jsonPath("$.data.email").value("alice@example.com"))
                .andExpect(jsonPath("$.data.nickname").value("小A"))
                .andExpect(jsonPath("$.data.role").value("USER"))
                .andExpect(jsonPath("$.data.quota.date").value("2026-12-31"))
                .andExpect(jsonPath("$.data.quota.interviewLimit").value(3))
                .andExpect(jsonPath("$.data.quota.interviewUsed").value(1))
                .andExpect(jsonPath("$.data.quota.interviewRemaining").value(2))
                .andExpect(jsonPath("$.data.quota.diagLimit").value(5))
                .andExpect(jsonPath("$.data.quota.diagUsed").value(0))
                .andExpect(jsonPath("$.data.quota.diagRemaining").value(5));
    }

    @Test
    void getMeWithoutAuthenticationReturnsUnauthorizedEnvelope() throws Exception {
        SecurityContextHolder.clearContext();

        mockMvc.perform(get("/api/v1/users/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(20001));
        verifyNoInteractions(userService);
    }

    @Test
    void patchMeUpdatesNickname() throws Exception {
        when(userService.updateNickname(7L, "小C")).thenReturn(new NicknameResponse(7L, "小C"));

        mockMvc.perform(patch("/api/v1/users/me")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nickname\":\"小C\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.id").value(7))
                .andExpect(jsonPath("$.data.nickname").value("小C"));
        verify(userService).updateNickname(7L, "小C");
    }

    @Test
    void patchMeBlankNicknameReturnsValidationError() throws Exception {
        mockMvc.perform(patch("/api/v1/users/me")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nickname\":\"   \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(10002))
                .andExpect(jsonPath("$.data.errors.nickname").exists());
        verifyNoInteractions(userService);
    }

    @Test
    void patchMeNicknameTooLongReturnsValidationError() throws Exception {
        mockMvc.perform(patch("/api/v1/users/me")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nickname\":\"" + "春".repeat(41) + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(10002))
                .andExpect(jsonPath("$.data.errors.nickname").exists());
        verifyNoInteractions(userService);
    }

    @Test
    void patchMeMissingBodyReturnsBadRequest() throws Exception {
        mockMvc.perform(patch("/api/v1/users/me")
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(10001));
        verifyNoInteractions(userService);
    }
}
