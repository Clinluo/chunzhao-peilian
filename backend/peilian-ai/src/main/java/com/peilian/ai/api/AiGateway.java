package com.peilian.ai.api;

/**
 * AI 网关对外契约（W1 最小同步能力；W2-W3 扩展流式、Embedding、成本账本与路由）。
 */
public interface AiGateway {

    /**
     * 同步对话调用。
     *
     * @throws AiException 供应商不可用（70001）、预算耗尽（70002）、输出不合法（70003）
     */
    ChatResult chat(ChatCommand command);
}
