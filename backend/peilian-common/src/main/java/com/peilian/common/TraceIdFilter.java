package com.peilian.common;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.regex.Pattern;

/**
 * 链路追踪过滤器：
 * <ol>
 *   <li>同一请求内（含 ERROR 二次分发）优先复用请求属性中的 traceId；否则读取客户端传入的
 *       {@code X-Request-Id}（兼容 {@code X-Trace-Id}），仅接受 8~64 位安全字符；</li>
 *   <li>缺失或非法时生成 16 位十六进制 traceId；</li>
 *   <li>写入 MDC（供日志模板 %X{traceId} 与 ApiResponse 使用），并回写响应头 {@code X-Trace-Id}；</li>
 *   <li>请求结束（含异常路径）清理 MDC，避免线程复用导致串号。</li>
 * </ol>
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class TraceIdFilter extends OncePerRequestFilter {

    /** 存放在 HttpServletRequest 属性中的键，供 ERROR 分发与错误控制器复用同一 traceId。 */
    public static final String REQUEST_ATTRIBUTE = "peilian.traceId";

    private static final Pattern SAFE_ID = Pattern.compile("^[A-Za-z0-9_-]{8,64}$");
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int GENERATED_LENGTH = 16;

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String traceId = resolveTraceId(request);
        request.setAttribute(REQUEST_ATTRIBUTE, traceId);
        TraceIdHolder.set(traceId);
        response.setHeader(TraceIdHolder.RESPONSE_HEADER, traceId);
        try {
            chain.doFilter(request, response);
        } finally {
            TraceIdHolder.clear();
        }
    }

    /** ERROR 分发也执行过滤器，保证容器错误页（/error）沿用同一个 traceId。 */
    @Override
    protected boolean shouldNotFilterErrorDispatch() {
        return false;
    }

    private String resolveTraceId(HttpServletRequest request) {
        Object attr = request.getAttribute(REQUEST_ATTRIBUTE);
        if (attr instanceof String existing && SAFE_ID.matcher(existing).matches()) {
            return existing;
        }
        String incoming = request.getHeader(TraceIdHolder.REQUEST_HEADER);
        if (incoming == null || incoming.isBlank()) {
            incoming = request.getHeader(TraceIdHolder.RESPONSE_HEADER);
        }
        if (incoming != null) {
            String trimmed = incoming.trim();
            if (SAFE_ID.matcher(trimmed).matches()) {
                return trimmed;
            }
        }
        return generate();
    }

    static String generate() {
        byte[] bytes = new byte[GENERATED_LENGTH / 2];
        RANDOM.nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }
}
