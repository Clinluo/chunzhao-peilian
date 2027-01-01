package com.peilian.ai.internal.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * AI 网关配置（application.yml 的 {@code peilian.ai.*}）。
 * W1 只含 Mock 开关与可控延迟；W2-02 增加 Prompt 缓存 TTL 与记账开关；路由、预算在 W3 扩展。
 */
@ConfigurationProperties(prefix = "peilian.ai")
public class AiProperties {

    /** 是否启用 MockProvider（本地演示与测试不花钱跑通全链路）。 */
    private boolean mockEnabled = true;

    /** Mock 响应的人为延迟（毫秒），仅用于测试超时/延迟场景，默认 0。 */
    private long mockLatencyMs = 0;

    /** Prompt 本地缓存 TTL（毫秒），默认 5 分钟；后管热更后由 PromptRegistry.refresh() 主动失效。 */
    private long promptCacheTtlMs = 300_000;

    /** 是否写 llm_call_logs 记账，默认开；测试/演示可关。 */
    private boolean ledgerEnabled = true;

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

    public long getPromptCacheTtlMs() {
        return promptCacheTtlMs;
    }

    public void setPromptCacheTtlMs(long promptCacheTtlMs) {
        this.promptCacheTtlMs = promptCacheTtlMs;
    }

    public boolean isLedgerEnabled() {
        return ledgerEnabled;
    }

    public void setLedgerEnabled(boolean ledgerEnabled) {
        this.ledgerEnabled = ledgerEnabled;
    }
}
