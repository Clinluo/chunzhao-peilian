package com.peilian.ai.internal.router;

import com.peilian.ai.api.AiException;
import com.peilian.ai.api.AiGateway;
import com.peilian.ai.api.ChatCommand;
import com.peilian.ai.api.ChatResult;
import com.peilian.ai.internal.config.AiProperties;
import com.peilian.ai.internal.cost.CostLedger;
import com.peilian.ai.internal.provider.ChatProvider;
import com.peilian.ai.internal.provider.MockProvider;
import com.peilian.common.ErrorCode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Objects;

/**
 * 默认 AI 网关：W1 支持 Mock 开关；W2-02 增加成本记账（成功与失败都写 llm_call_logs）。
 * W3 在此接入按场景路由、故障降级、预算守卫、语义缓存（docs/06 第 3 节）。
 *
 * <p>记账是旁路：ledger 为 null（纯单测）或写库失败都不影响调用本身。
 */
public class DefaultAiGateway implements AiGateway {

    private static final Logger log = LoggerFactory.getLogger(DefaultAiGateway.class);

    private final AiProperties properties;
    private final List<ChatProvider> providers;
    private final CostLedger ledger;

    public DefaultAiGateway(AiProperties properties, List<ChatProvider> providers) {
        this(properties, providers, null);
    }

    public DefaultAiGateway(AiProperties properties, List<ChatProvider> providers, CostLedger ledger) {
        this.properties = Objects.requireNonNull(properties, "properties");
        this.providers = providers == null ? List.of() : List.copyOf(providers);
        this.ledger = ledger;
    }

    @Override
    public ChatResult chat(ChatCommand command) {
        Objects.requireNonNull(command, "command");
        long start = System.nanoTime();
        if (!properties.isMockEnabled()) {
            // W1 尚未接入真实供应商（W3-01 OpenAiCompatProvider）；未开启 Mock 时明确报 70001
            recordFailureQuietly(command, CostLedger.PROVIDER_NONE, ErrorCode.AI_UNAVAILABLE, elapsedMs(start));
            log.warn("AI 调用被拒绝（无可用供应商）：scene={} userId={}", command.scene(), command.userId());
            throw new AiException(ErrorCode.AI_UNAVAILABLE,
                    "未配置可用的 AI 供应商（当前仅支持 Mock，检查 peilian.ai.mock-enabled）");
        }
        ChatProvider provider = providers.stream()
                .filter(p -> MockProvider.NAME.equals(p.name()))
                .findFirst()
                .orElseThrow(() -> new AiException(ErrorCode.AI_UNAVAILABLE, "MockProvider 未装配"));
        try {
            ChatResult result = provider.chat(command);
            recordQuietly(command, result);
            return result;
        } catch (AiException e) {
            recordFailureQuietly(command, provider.name(), e.errorCode(), elapsedMs(start));
            throw e;
        } catch (RuntimeException e) {
            // 供应商抛出的非受控异常统一归为 70001（W3-01 按错误类型细分超时/限流/内容策略）
            recordFailureQuietly(command, provider.name(), ErrorCode.AI_UNAVAILABLE, elapsedMs(start));
            throw new AiException(ErrorCode.AI_UNAVAILABLE, "AI 调用失败：" + e.getMessage(), e);
        }
    }

    /** 记账是旁路：ledger 自身有兜底，这里再加一层保护，记账异常绝不影响业务调用。 */
    private void recordQuietly(ChatCommand command, ChatResult result) {
        if (ledger == null) {
            return;
        }
        try {
            ledger.record(command, result);
        } catch (RuntimeException e) {
            log.warn("llm_call_logs 记账失败（已忽略）：scene={} provider={}", command.scene(), result.provider(), e);
        }
    }

    private void recordFailureQuietly(ChatCommand command, String provider, ErrorCode errorCode, long latencyMs) {
        if (ledger == null) {
            return;
        }
        try {
            ledger.recordFailure(command, provider, errorCode, latencyMs);
        } catch (RuntimeException e) {
            log.warn("llm_call_logs 失败记账异常（已忽略）：scene={} provider={}", command.scene(), provider, e);
        }
    }

    private static long elapsedMs(long startNanos) {
        return Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);
    }
}
