package com.peilian.ai.internal.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.peilian.ai.api.AiGateway;
import com.peilian.ai.internal.provider.ChatProvider;
import com.peilian.ai.internal.provider.MockProvider;
import com.peilian.ai.internal.router.DefaultAiGateway;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;

/**
 * AI 网关装配：MockProvider 始终注册，是否允许调用由 {@code peilian.ai.mock-enabled} 控制。
 */
@Configuration
@EnableConfigurationProperties(AiProperties.class)
public class AiConfig {

    @Bean
    public MockProvider mockProvider(AiProperties properties, ObjectMapper objectMapper) {
        return new MockProvider(properties, objectMapper);
    }

    @Bean
    public AiGateway aiGateway(AiProperties properties, List<ChatProvider> providers) {
        return new DefaultAiGateway(properties, providers);
    }
}
