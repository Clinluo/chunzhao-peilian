package com.peilian.ai.internal.router;

import com.peilian.ai.api.AiException;
import com.peilian.ai.api.AiGateway;
import com.peilian.ai.api.ChatCommand;
import com.peilian.ai.api.ChatResult;
import com.peilian.ai.internal.config.AiProperties;
import com.peilian.ai.internal.provider.ChatProvider;
import com.peilian.ai.internal.provider.MockProvider;
import com.peilian.common.ErrorCode;

import java.util.List;
import java.util.Objects;

/**
 * 默认 AI 网关：W1 仅支持 Mock 开关（无 Key 本地跑通全链路）。
 * W2-W3 在此接入按场景路由、故障降级、预算守卫、语义缓存与成本记账（docs/06 第 3 节）。
 */
public class DefaultAiGateway implements AiGateway {

    private final AiProperties properties;
    private final List<ChatProvider> providers;

    public DefaultAiGateway(AiProperties properties, List<ChatProvider> providers) {
        this.properties = Objects.requireNonNull(properties, "properties");
        this.providers = providers == null ? List.of() : List.copyOf(providers);
    }

    @Override
    public ChatResult chat(ChatCommand command) {
        Objects.requireNonNull(command, "command");
        if (!properties.isMockEnabled()) {
            // W1 尚未接入真实供应商（W3-01 OpenAiCompatProvider）；未开启 Mock 时明确报 70001
            throw new AiException(ErrorCode.AI_UNAVAILABLE, "未配置可用的 AI 供应商（当前仅支持 Mock，检查 peilian.ai.mock-enabled）");
        }
        ChatProvider mock = providers.stream()
                .filter(p -> MockProvider.NAME.equals(p.name()))
                .findFirst()
                .orElseThrow(() -> new AiException(ErrorCode.AI_UNAVAILABLE, "MockProvider 未装配"));
        return mock.chat(command);
    }
}
