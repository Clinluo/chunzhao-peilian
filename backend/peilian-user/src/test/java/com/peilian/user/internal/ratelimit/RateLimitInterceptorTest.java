package com.peilian.user.internal.ratelimit;

import com.peilian.common.GlobalExceptionHandler;
import com.peilian.user.api.CurrentUser;
import com.peilian.user.api.RateLimit;
import com.peilian.user.api.RateLimitScene;
import com.peilian.user.internal.config.RateLimitProperties;
import com.peilian.user.internal.ratelimit.RateLimiter.RateLimitResult;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class RateLimitInterceptorTest {

    private static final long UID = 42L;

    @Mock
    private RateLimiter rateLimiter;

    private RateLimitProperties properties;
    private RateLimitInterceptor interceptor;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        properties = new RateLimitProperties();
        interceptor = new RateLimitInterceptor(rateLimiter, properties);
        mockMvc = MockMvcBuilders.standaloneSetup(new TestController())
                .setControllerAdvice(new GlobalExceptionHandler())
                .addInterceptors(interceptor)
                .build();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private static void login(long userId) {
        CurrentUser principal = new CurrentUser(userId, "u@example.com", "测试用户", "USER");
        SecurityContextHolder.getContext().setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated(principal, null,
                        List.of(new SimpleGrantedAuthority("ROLE_USER"))));
    }

    @Test
    void allowedPassesThroughAndConsumesQuota() throws Exception {
        login(UID);
        when(rateLimiter.tryAcquire(eq(UID), eq(RateLimitScene.INTERVIEW_CREATE)))
                .thenReturn(RateLimitResult.allowed(1, 20));

        mockMvc.perform(get("/limited"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));
    }

    @Test
    void rejectedReturns429WithRetryAfterAndReason() throws Exception {
        login(UID);
        when(rateLimiter.tryAcquire(eq(UID), eq(RateLimitScene.INTERVIEW_CREATE)))
                .thenReturn(RateLimitResult.rejected(20, 20, 7));

        mockMvc.perform(get("/limited"))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "7"))
                .andExpect(jsonPath("$.code").value(10029))
                .andExpect(jsonPath("$.data.reason").value("USER_RATE_LIMIT"))
                .andExpect(jsonPath("$.data.scene").value("interview-create"))
                .andExpect(jsonPath("$.data.limit").value(20))
                .andExpect(jsonPath("$.data.retryAfterSeconds").value(7))
                .andExpect(jsonPath("$.message").value("请求过于频繁，请在 7 秒后重试"));
    }

    @Test
    void disabledSwitchBypassesLimiter() throws Exception {
        login(UID);
        properties.setEnabled(false);

        mockMvc.perform(get("/limited"))
                .andExpect(status().isOk());

        verifyNoInteractions(rateLimiter);
    }

    @Test
    void methodWithoutAnnotationSkipsLimiter() throws Exception {
        login(UID);

        mockMvc.perform(get("/free"))
                .andExpect(status().isOk());

        verifyNoInteractions(rateLimiter);
    }

    @Test
    void anonymousRequestSkipsLimiter() throws Exception {
        mockMvc.perform(get("/limited"))
                .andExpect(status().isOk());

        verifyNoInteractions(rateLimiter);
    }

    @Test
    void nonUserPrincipalSkipsLimiter() throws Exception {
        SecurityContextHolder.getContext().setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated("anonymousUser", null, List.of()));

        mockMvc.perform(get("/limited"))
                .andExpect(status().isOk());

        verifyNoInteractions(rateLimiter);
    }

    @Test
    void interceptorUsesAuthenticatedUserId() throws Exception {
        login(UID);
        when(rateLimiter.tryAcquire(eq(UID), eq(RateLimitScene.INTERVIEW_CREATE)))
                .thenReturn(RateLimitResult.allowed(1, 20));

        jakarta.servlet.http.HttpServletRequest request = new org.springframework.mock.web.MockHttpServletRequest();
        jakarta.servlet.http.HttpServletResponse response = new org.springframework.mock.web.MockHttpServletResponse();
        org.springframework.web.method.HandlerMethod handlerMethod = new org.springframework.web.method.HandlerMethod(
                new TestController(), TestController.class.getMethod("limited"));

        boolean pass = interceptor.preHandle(request, response, handlerMethod);

        assertEquals(true, pass);
        verify(rateLimiter).tryAcquire(eq(UID), eq(RateLimitScene.INTERVIEW_CREATE));
    }

    @RestController
    static class TestController {

        @RateLimit(RateLimitScene.INTERVIEW_CREATE)
        @GetMapping("/limited")
        public com.peilian.common.ApiResponse<String> limited() {
            return com.peilian.common.ApiResponse.ok("ok");
        }

        @GetMapping("/free")
        public com.peilian.common.ApiResponse<String> free() {
            return com.peilian.common.ApiResponse.ok("ok");
        }
    }
}
