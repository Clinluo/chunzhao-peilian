package com.peilian.resume.internal.parse;

/**
 * AI 输出的结构化档案不符合 schema（可通过重试修复）。
 */
public class ResumeProfileInvalidException extends RuntimeException {

    public ResumeProfileInvalidException(String message) {
        super(message);
    }

    public ResumeProfileInvalidException(String message, Throwable cause) {
        super(message, cause);
    }
}
