package com.peilian.ai.api;

import com.peilian.common.ErrorCode;

/**
 * AI 网关异常：携带全局错误码（70001 AI_UNAVAILABLE / 70002 AI_BUDGET_EXCEEDED / 70003 AI_OUTPUT_INVALID）。
 * HTTP 映射由调用方（GlobalExceptionHandler 或业务模块）按 errorCode 决定。
 */
public class AiException extends RuntimeException {

    private final ErrorCode errorCode;

    public AiException(ErrorCode errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }

    public AiException(ErrorCode errorCode, String message, Throwable cause) {
        super(message, cause);
        this.errorCode = errorCode;
    }

    public ErrorCode errorCode() {
        return errorCode;
    }
}
