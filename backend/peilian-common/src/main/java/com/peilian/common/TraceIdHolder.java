package com.peilian.common;

import org.slf4j.MDC;

/**
 * 链路追踪上下文：基于 SLF4J MDC，键为 {@link #MDC_KEY}。
 * 由 {@link TraceIdFilter} 在请求进入时写入、请求结束时清理。
 */
public final class TraceIdHolder {

    public static final String MDC_KEY = "traceId";
    public static final String REQUEST_HEADER = "X-Request-Id";
    public static final String RESPONSE_HEADER = "X-Trace-Id";

    private TraceIdHolder() {
    }

    /** 当前请求的 traceId，不在请求上下文中时返回 null。 */
    public static String current() {
        return MDC.get(MDC_KEY);
    }

    /** 当前请求的 traceId，缺失时返回空串（用于日志/响应占位）。 */
    public static String currentOrEmpty() {
        String id = MDC.get(MDC_KEY);
        return id == null ? "" : id;
    }

    public static void set(String traceId) {
        if (traceId == null || traceId.isBlank()) {
            MDC.remove(MDC_KEY);
        } else {
            MDC.put(MDC_KEY, traceId);
        }
    }

    public static void clear() {
        MDC.remove(MDC_KEY);
    }
}
