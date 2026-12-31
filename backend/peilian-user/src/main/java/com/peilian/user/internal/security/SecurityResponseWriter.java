package com.peilian.user.internal.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.peilian.common.ApiResponse;
import com.peilian.common.ErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * 在 Spring Security 过滤器层输出统一包络（入口点 / 拒绝访问处理器使用）。
 * 依赖 TraceIdFilter 先写入 MDC，使包络里的 traceId 与响应头 X-Trace-Id 一致。
 */
@Component
public class SecurityResponseWriter {

    private final ObjectMapper objectMapper;

    public SecurityResponseWriter(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public void write(HttpServletRequest request, HttpServletResponse response, ErrorCode code, String message)
            throws IOException {
        if (response.isCommitted()) {
            return;
        }
        response.setStatus(code.httpStatus());
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        String msg = (message == null || message.isBlank()) ? code.defaultMessage() : message;
        ApiResponse<Object> body = ApiResponse.fail(code, msg, null);
        objectMapper.writeValue(response.getWriter(), body);
    }
}
