package com.peilian.bootstrap.support;

import org.junit.jupiter.api.extension.ConditionEvaluationResult;
import org.junit.jupiter.api.extension.ExecutionCondition;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.testcontainers.DockerClientFactory;

/**
 * 集成测试执行条件（双模式）：
 *
 * <ol>
 *   <li>Docker daemon 可用（Linux CI / 常规开发机）→ 启用 IT，由 {@link TestcontainersSupport}
 *       启动一次性 MySQL 8 + Redis 7 容器，{@code mvn verify} 默认执行全部 IT；</li>
 *   <li>无 Docker 但设置了 {@code PEILIAN_IT=true}（例如 Windows Docker Desktop 命名管道
 *       不兼容 Testcontainers 的本机）→ 启用 IT，使用 test shadow yml 中的本机 MySQL/Redis；</li>
 *   <li>两者都不满足 → 跳过 IT 并给出原因，避免连不上中间件造成假失败。</li>
 * </ol>
 */
public class DockerAvailableCondition implements ExecutionCondition {

    @Override
    public ConditionEvaluationResult evaluateExecutionCondition(ExtensionContext context) {
        if ("true".equalsIgnoreCase(System.getenv("PEILIAN_IT"))) {
            return ConditionEvaluationResult.enabled("PEILIAN_IT=true: using local MySQL/Redis");
        }
        if (DockerClientFactory.instance().isDockerAvailable()) {
            return ConditionEvaluationResult.enabled("Docker daemon available for Testcontainers");
        }
        return ConditionEvaluationResult.disabled(
                "Docker daemon unavailable; set PEILIAN_IT=true to run IT against local MySQL/Redis");
    }
}
