package com.peilian.resume.internal.parse;

/**
 * 简历解析业务失败：message 为面向用户的简短原因（写入 parse_error，不暴露堆栈）。
 * retryable=true 表示可通过重试恢复（如 AI 暂不可用）；false 表示确定性失败（如扫描件、文件损坏）。
 */
public class ResumeParseFailure extends RuntimeException {

    private final boolean retryable;

    public ResumeParseFailure(boolean retryable, String userMessage) {
        super(userMessage);
        this.retryable = retryable;
    }

    public ResumeParseFailure(boolean retryable, String userMessage, Throwable cause) {
        super(userMessage, cause);
        this.retryable = retryable;
    }

    public boolean retryable() {
        return retryable;
    }
}
