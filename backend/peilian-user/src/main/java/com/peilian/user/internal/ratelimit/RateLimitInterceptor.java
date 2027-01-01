package com.peilian.user.internal.ratelimit;

import com.peilian.common.BizException;
import com.peilian.common.ErrorCode;
import com.peilian.user.api.CurrentUser;
import com.peilian.user.api.RateLimit;
import com.peilian.user.api.RateLimitScene;
import com.peilian.user.internal.config.RateLimitProperties;
import com.peilian.user.internal.ratelimit.RateLimiter.RateLimitResult;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 限流拦截器（W2-06，docs/04 第 4 节）：读取 handler 方法上的 {@link RateLimit} 注解，
 * 按「当前登录用户 + 场景」调用 {@link RateLimiter} 做滑动窗口计数。
 *
 * <p>规则：
 * <ul>
 *   <li>非 {@link HandlerMethod}（静态资源等）或方法无注解 → 直接放行；</li>
 *   <li>总开关 {@code peilian.rate-limit.enabled=false} → 直接放行（测试/紧急止损）；</li>
 *   <li>未登录（无认证上下文）→ 放行，由安全过滤器链负责 20001；</li>
 *   <li>超限 → 抛 {@code BizException(RATE_LIMITED)}，由 GlobalExceptionHandler 统一渲染
 *       429/10029，data.reason=USER_RATE_LIMIT，并补 Retry-After 响应头。</li>
 * </ul>
 * 拦截器在 Spring Security 过滤器链之后执行，此时认证上下文已就绪；
 * 抛出异常经 DispatcherServlet 异常解析走 {@code @RestControllerAdvice}。
 */
@Component
public class RateLimitInterceptor implements HandlerInterceptor {

    /** 限流拒绝时 data.reason 的取值（docs/04 第 4 节）。 */
    public static final String REASON_USER_RATE_LIMIT = "USER_RATE_LIMIT";

    /** 限流拒绝响应体中携带的重试等待秒数（GlobalExceptionHandler 据此补 Retry-After 头）。 */
    public static final String DATA_RETRY_AFTER_SECONDS = "retryAfterSeconds";

    private final RateLimiter rateLimiter;
    private final RateLimitProperties properties;

    public RateLimitInterceptor(RateLimiter rateLimiter, RateLimitProperties properties) {
        this.rateLimiter = rateLimiter;
        this.properties = properties;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!properties.isEnabled()) {
            return true;
        }
        if (!(handler instanceof HandlerMethod handlerMethod)) {
            return true;
        }
        RateLimit annotation = handlerMethod.getMethodAnnotation(RateLimit.class);
        if (annotation == null) {
            return true;
        }
        Long userId = currentUserId();
        if (userId == null) {
            return true;
        }
        RateLimitScene scene = annotation.value();
        RateLimitResult result = rateLimiter.tryAcquire(userId, scene);
        if (result.allowed()) {
            return true;
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("reason", REASON_USER_RATE_LIMIT);
        data.put("scene", scene.code());
        data.put("limit", result.limit());
        data.put(DATA_RETRY_AFTER_SECONDS, result.retryAfterSeconds());
        throw new BizException(ErrorCode.RATE_LIMITED,
                "请求过于频繁，请在 " + result.retryAfterSeconds() + " 秒后重试", data);
    }

    private static Long currentUserId() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()) {
            return null;
        }
        if (authentication.getPrincipal() instanceof CurrentUser currentUser) {
            return currentUser.id();
        }
        return null;
    }
}
