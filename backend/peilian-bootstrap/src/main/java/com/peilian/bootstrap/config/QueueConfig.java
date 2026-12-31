package com.peilian.bootstrap.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.peilian.common.task.RedisTaskQueue;
import com.peilian.common.task.TaskQueue;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * 异步任务队列装配（ADR-0005）：业务模块依赖 common 的 {@link TaskQueue} 接口，基础设施实现在此注入。
 */
@Configuration
public class QueueConfig {

    @Bean
    public TaskQueue taskQueue(StringRedisTemplate redis, ObjectMapper objectMapper) {
        return new RedisTaskQueue(redis, objectMapper);
    }
}
