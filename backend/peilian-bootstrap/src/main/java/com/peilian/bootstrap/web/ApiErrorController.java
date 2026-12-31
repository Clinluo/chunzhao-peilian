package com.peilian.bootstrap.web;

import com.peilian.common.ApiResponse;
import com.peilian.common.ErrorCode;
import com.peilian.common.TraceIdFilter;
import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.web.servlet.error.ErrorController;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 兜底错误控制器：容器级错误（未进入 DispatcherServlet 的 404、过滤器异常、Servlet 错误等）
 * 统一转为 ApiResponse 包络，避免返回 Whitelabel / HTML 错误页。
 * 已由 GlobalExceptionHandler 处理的控制器异常不会走到这里。
 */
@RestController
public class ApiErrorController implements ErrorController {

    private static final Logger log = LoggerFactory.getLogger(ApiErrorController.class);

    @RequestMapping("${server.error.path:/error}")
    public ResponseEntity<ApiResponse<Object>> error(HttpServletRequest request) {
        ErrorCode code = resolve(request.getAttribute(RequestDispatcher.ERROR_STATUS_CODE));
        Object traceAttr = request.getAttribute(TraceIdFilter.REQUEST_ATTRIBUTE);
        String traceId = traceAttr instanceof String s ? s : null;

        Object exception = request.getAttribute(RequestDispatcher.ERROR_EXCEPTION);
        if (exception != null || code.httpStatus() >= 500) {
            log.error("容器级错误 status={} uri={} traceId={}",
                    request.getAttribute(RequestDispatcher.ERROR_STATUS_CODE), request.getRequestURI(), traceId,
                    exception instanceof Throwable t ? t : null);
        }
        ApiResponse<Object> body = ApiResponse.fail(code).withTraceId(traceId);
        return ResponseEntity.status(code.httpStatus()).body(body);
    }

    private static ErrorCode resolve(Object statusAttr) {
        int status = statusAttr instanceof Integer i ? i : 500;
        return switch (status) {
            case 400 -> ErrorCode.BAD_REQUEST;
            case 401 -> ErrorCode.UNAUTHORIZED;
            case 403 -> ErrorCode.FORBIDDEN;
            case 404 -> ErrorCode.NOT_FOUND;
            case 405 -> ErrorCode.METHOD_NOT_ALLOWED;
            case 413 -> ErrorCode.PAYLOAD_TOO_LARGE;
            case 415 -> ErrorCode.UNSUPPORTED_MEDIA_TYPE;
            case 429 -> ErrorCode.RATE_LIMITED;
            case 502 -> ErrorCode.AI_OUTPUT_INVALID;
            case 503 -> ErrorCode.AI_UNAVAILABLE;
            default -> status >= 500 ? ErrorCode.SYSTEM_ERROR : ErrorCode.BAD_REQUEST;
        };
    }
}
