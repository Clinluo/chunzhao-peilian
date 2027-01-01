package com.peilian.bootstrap.support;

import org.junit.jupiter.api.extension.ConditionEvaluationResult;
import org.junit.jupiter.api.extension.ExecutionCondition;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.testcontainers.DockerClientFactory;

import java.io.IOException;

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
 *
 * <p>注意：当 {@code docker info} CLI 可用但 Testcontainers 自身探测返回 false 时，仍然启用 IT，
 * 让 {@link TestcontainersSupport} 启动容器并抛出明确错误，避免 CI 静默跳过全部集成测试。
 */
public class DockerAvailableCondition implements ExecutionCondition {

    @Override
    public ConditionEvaluationResult evaluateExecutionCondition(ExtensionContext context) {
        if ("true".equalsIgnoreCase(System.getenv("PEILIAN_IT"))) {
            return ConditionEvaluationResult.enabled("PEILIAN_IT=true: using local MySQL/Redis");
        }
        boolean tcAvailable;
        try {
            tcAvailable = DockerClientFactory.instance().isDockerAvailable();
        } catch (Throwable t) {
            tcAvailable = false;
            System.out.println("[IT-DIAG] Testcontainers probe error: " + t);
        }
        System.out.println("[IT-DIAG] Testcontainers.isDockerAvailable=" + tcAvailable
                + ", DOCKER_HOST=" + System.getenv("DOCKER_HOST"));
        if (tcAvailable) {
            return ConditionEvaluationResult.enabled("Docker daemon available for Testcontainers");
        }
        boolean windows = System.getProperty("os.name", "").toLowerCase().contains("win");
        if (!windows && dockerCliWorks()) {
            System.out.println("[IT-DIAG] docker CLI works; enabling IT to force Testcontainers startup");
            return ConditionEvaluationResult.enabled("docker CLI available; Testcontainers startup forced");
        }
        return ConditionEvaluationResult.disabled(
                "Docker daemon unavailable; set PEILIAN_IT=true to run IT against local MySQL/Redis");
    }

    private static boolean dockerCliWorks() {
        try {
            Process p = new ProcessBuilder("docker", "info", "--format", "{{.ServerVersion}}")
                    .redirectErrorStream(true).start();
            String out = new String(p.getInputStream().readAllBytes()).trim();
            return p.waitFor() == 0 && !out.isBlank() && !out.contains("error");
        } catch (IOException | InterruptedException e) {
            return false;
        }
    }
}
