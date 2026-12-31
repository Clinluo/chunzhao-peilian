package com.peilian.ai.internal.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * AI 网关配置（application.yml 的 {@code peilian.ai.*}）。
 * W1 只含 Mock 开关与可控延迟；路由、预算、缓存等在 W2-W3 扩展。
 */
@ConfigurationProperties(prefix = "peilian.ai")
public class AiProperties {

    /** 是否启用 MockProvider（本地演示与测试不花钱跑通全链路）。 */
    private boolean mockEnabled = true;

    /** Mock 响应的人为延迟（毫秒），仅用于测试超时/延迟场景，默认 0。 */
    private long mockLatencyMs = 0;

    public boolean isMockEnabled() {
        return mockEnabled;
    }

    public void setMockEnabled(boolean mockEnabled) {
        this.mockEnabled = mockEnabled;
    }

    public long getMockLatencyMs() {
        return mockLatencyMs;
    }

    public void setMockLatencyMs(long mockLatencyMs) {
        this.mockLatencyMs = mockLatencyMs;
    }
}
