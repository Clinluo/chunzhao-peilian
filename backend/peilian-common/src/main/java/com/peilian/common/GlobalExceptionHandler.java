package com.peilian.common;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.MessageSourceResolvable;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.BindException;
import org.springframework.validation.FieldError;
import org.springframework.validation.method.ParameterValidationResult;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 全局异常处理：把控制器/过滤器抛出的异常统一收敛为 {@link ApiResponse} 包络。
 * <ul>
 *   <li>业务异常（BizException）按 ErrorCode 的 HTTP 状态返回，data 可带定位信息；</li>
 *   <li>参数校验/绑定错误统一 10002，message 取首个字段错误，data 带 field 与 errors；</li>
 *   <li>未预期异常记录 error 日志（含 traceId），响应只给通用提示，不外泄堆栈与内部信息。</li>
 * </ul>
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    // ---------- 业务异常 ----------

    /** 限流拒绝响应体 data 中携带重试等待秒数的键（与 RateLimitInterceptor 约定）。 */
    public static final String DATA_RETRY_AFTER_SECONDS = "retryAfterSeconds";

    @ExceptionHandler(BizException.class)
    public ResponseEntity<ApiResponse<Object>> handleBiz(BizException ex) {
        ErrorCode code = ex.errorCode();
        if (code.httpStatus() >= 500) {
            log.error("业务异常(5xx) code={} traceId={} msg={}", code.code(), TraceIdHolder.currentOrEmpty(), ex.getMessage(), ex);
        } else {
            log.debug("业务异常 code={} traceId={} msg={}", code.code(), TraceIdHolder.currentOrEmpty(), ex.getMessage());
        }
        return build(code, ex.getMessage(), ex.data(), retryAfterSecondsOf(code, ex.data()));
    }

    /** 限流命中（10029）且 data 携带 retryAfterSeconds 时输出 Retry-After 响应头（docs/04 第 4 节）。 */
    private static Long retryAfterSecondsOf(ErrorCode code, Object data) {
        if (code != ErrorCode.RATE_LIMITED || !(data instanceof Map<?, ?> map)) {
            return null;
        }
        Object seconds = map.get(DATA_RETRY_AFTER_SECONDS);
        if (seconds instanceof Number number && number.longValue() > 0) {
            return number.longValue();
        }
        return null;
    }

    // ---------- 参数校验 ----------

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiResponse<Object>> handleMethodArgumentNotValid(MethodArgumentNotValidException ex) {
        return validationResponse(ex.getBindingResult().getFieldErrors());
    }

    @ExceptionHandler(BindException.class)
    public ResponseEntity<ApiResponse<Object>> handleBind(BindException ex) {
        return validationResponse(ex.getBindingResult().getFieldErrors());
    }

    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<ApiResponse<Object>> handleConstraintViolation(ConstraintViolationException ex) {
        String field = null;
        String message = ErrorCode.VALIDATION_FAILED.defaultMessage();
        for (ConstraintViolation<?> v : ex.getConstraintViolations()) {
            String path = v.getPropertyPath() == null ? null : v.getPropertyPath().toString();
            field = lastPathSegment(path);
            message = v.getMessage();
            break;
        }
        return validationResponse(field, message, null);
    }

    @ExceptionHandler(HandlerMethodValidationException.class)
    public ResponseEntity<ApiResponse<Object>> handleHandlerMethodValidation(HandlerMethodValidationException ex) {
        String field = null;
        String message = ErrorCode.VALIDATION_FAILED.defaultMessage();
        List<ParameterValidationResult> results = ex.getParameterValidationResults();
        for (ParameterValidationResult result : results) {
            List<MessageSourceResolvable> errors = result.getResolvableErrors();
            if (!errors.isEmpty()) {
                field = result.getMethodParameter().getParameterName();
                message = errors.get(0).getDefaultMessage();
                break;
            }
        }
        return validationResponse(field, message, null);
    }

    // ---------- 请求格式与协议 ----------

    @ExceptionHandler(MissingRequestHeaderException.class)
    public ResponseEntity<ApiResponse<Object>> handleMissingHeader(MissingRequestHeaderException ex) {
        return build(ErrorCode.BAD_REQUEST, "缺少请求头: " + ex.getHeaderName(), Map.of("header", ex.getHeaderName()));
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<ApiResponse<Object>> handleMissingParam(MissingServletRequestParameterException ex) {
        return build(ErrorCode.BAD_REQUEST, "缺少请求参数: " + ex.getParameterName(), Map.of("field", ex.getParameterName()));
    }

    @ExceptionHandler(MissingServletRequestPartException.class)
    public ResponseEntity<ApiResponse<Object>> handleMissingPart(MissingServletRequestPartException ex) {
        return build(ErrorCode.BAD_REQUEST, "缺少上传字段: " + ex.getRequestPartName(), Map.of("field", ex.getRequestPartName()));
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ApiResponse<Object>> handleTypeMismatch(MethodArgumentTypeMismatchException ex) {
        return build(ErrorCode.BAD_REQUEST, "参数类型错误: " + ex.getName(), Map.of("field", ex.getName()));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiResponse<Object>> handleNotReadable(HttpMessageNotReadableException ex) {
        log.debug("请求体解析失败 traceId={} msg={}", TraceIdHolder.currentOrEmpty(), ex.getMessage());
        return build(ErrorCode.BAD_REQUEST, "请求体格式错误", null);
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<ApiResponse<Object>> handleMaxUploadSize(MaxUploadSizeExceededException ex) {
        return build(ErrorCode.PAYLOAD_TOO_LARGE, ErrorCode.PAYLOAD_TOO_LARGE.defaultMessage(), null);
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ApiResponse<Object>> handleMethodNotSupported(HttpRequestMethodNotSupportedException ex) {
        return build(ErrorCode.METHOD_NOT_ALLOWED, "请求方法不支持: " + ex.getMethod(), null);
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<ApiResponse<Object>> handleMediaTypeNotSupported(HttpMediaTypeNotSupportedException ex) {
        return build(ErrorCode.UNSUPPORTED_MEDIA_TYPE, ErrorCode.UNSUPPORTED_MEDIA_TYPE.defaultMessage(), null);
    }

    // ---------- 路由不存在（404） ----------

    @ExceptionHandler({NoResourceFoundException.class, NoHandlerFoundException.class})
    public ResponseEntity<ApiResponse<Object>> handleNotFound(Exception ex) {
        return build(ErrorCode.NOT_FOUND, "接口不存在", null);
    }

    // ---------- 兜底 ----------

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse<Object>> handleUnexpected(Exception ex) {
        log.error("未预期异常 traceId={}", TraceIdHolder.currentOrEmpty(), ex);
        return build(ErrorCode.SYSTEM_ERROR, ErrorCode.SYSTEM_ERROR.defaultMessage(), null);
    }

    // ---------- 辅助 ----------

    private ResponseEntity<ApiResponse<Object>> validationResponse(List<FieldError> fieldErrors) {
        Map<String, String> errors = new LinkedHashMap<>();
        for (FieldError fe : fieldErrors) {
            String msg = fe.getDefaultMessage() == null ? "参数不合法" : fe.getDefaultMessage();
            errors.putIfAbsent(fe.getField(), msg);
        }
        String field = errors.isEmpty() ? null : errors.keySet().iterator().next();
        String message = errors.isEmpty() ? ErrorCode.VALIDATION_FAILED.defaultMessage() : errors.values().iterator().next();
        return validationResponse(field, message, errors.isEmpty() ? null : errors);
    }

    private ResponseEntity<ApiResponse<Object>> validationResponse(String field, String message, Map<String, String> errors) {
        Map<String, Object> data = new LinkedHashMap<>();
        if (field != null) {
            data.put("field", field);
        }
        if (errors != null && !errors.isEmpty()) {
            data.put("errors", errors);
        }
        return build(ErrorCode.VALIDATION_FAILED, message == null ? ErrorCode.VALIDATION_FAILED.defaultMessage() : message,
                data.isEmpty() ? null : data);
    }

    private static String lastPathSegment(String path) {
        if (path == null || path.isBlank()) {
            return null;
        }
        int idx = path.lastIndexOf('.');
        return idx >= 0 && idx < path.length() - 1 ? path.substring(idx + 1) : path;
    }

    private ResponseEntity<ApiResponse<Object>> build(ErrorCode code, String message, Object data) {
        String msg = (message == null || message.isBlank()) ? code.defaultMessage() : message;
        return ResponseEntity.status(code.httpStatus()).body(ApiResponse.fail(code, msg, data));
    }

    private static ResponseEntity<ApiResponse<Object>> build(ErrorCode code, String message, Object data, Long retryAfterSeconds) {
        String msg = (message == null || message.isBlank()) ? code.defaultMessage() : message;
        ResponseEntity.BodyBuilder builder = ResponseEntity.status(code.httpStatus());
        if (retryAfterSeconds != null) {
            builder.header("Retry-After", Long.toString(retryAfterSeconds));
        }
        return builder.body(ApiResponse.fail(code, msg, data));
    }
}
