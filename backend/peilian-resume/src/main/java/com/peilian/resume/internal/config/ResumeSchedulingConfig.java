package com.peilian.resume.internal.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * 启用定时调度：简历解析 Worker 的消费/重试/接管/补偿循环（{@code peilian.resume.parse.enabled} 可关）。
 */
@Configuration
@EnableScheduling
public class ResumeSchedulingConfig {
}
