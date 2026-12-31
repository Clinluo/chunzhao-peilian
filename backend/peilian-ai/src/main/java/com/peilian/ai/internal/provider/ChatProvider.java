package com.peilian.ai.internal.provider;

import com.peilian.ai.api.ChatCommand;
import com.peilian.ai.api.ChatResult;

/**
 * 模型供应商 SPI（docs/06 第 3 节）。W1 仅同步 chat；W2-W3 增加 stream / embed。
 */
public interface ChatProvider {

    /** 供应商名称，如 mock、deepseek、qwen。 */
    String name();

    ChatResult chat(ChatCommand command);
}
