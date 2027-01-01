package com.peilian.bootstrap.support;

import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.lifecycle.Startables;
import org.testcontainers.utility.DockerImageName;

import java.time.Duration;

/**
 * 集成测试公共基础设施：Testcontainers 单例 MySQL 8 + Redis 7（Docker 可用时）。
 *
 * <p>所有 IT 继承本类。Docker 可用时静态容器在整个 Maven 测试进程内只启动一次，
 * 通过 {@link DynamicPropertySource} 覆盖 test shadow yml 中的 datasource/redis 配置，
 * 因此不依赖根目录 .env、本机 3307/6379 端口或手工启动 docker compose；容器为一次性空库，
 * Flyway 从 V1 起完整迁移，测试间用随机 userId / 前缀隔离并清理数据。
 *
 * <p>Docker 不可用但 {@code PEILIAN_IT=true} 时不启动容器，回退使用 test shadow yml 中的
 * 本机 MySQL/Redis 配置，兼容 Windows Docker Desktop 命名管道受限的本机环境。
 *
 * <p>MySQL 固定东八区，避免容器内 UTC 与应用 {@code Asia/Shanghai} 的日期边界偏差。
 */
public abstract class TestcontainersSupport {

    private static final MySQLContainer<?> MYSQL;
    private static final GenericContainer<?> REDIS;

    static {
        if (DockerClientFactory.instance().isDockerAvailable()) {
            MYSQL = new MySQLContainer<>(DockerImageName.parse("mysql:8.0"))
                    .withDatabaseName("peilian_it")
                    .withUsername("peilian_it")
                    .withPassword("peilian_it")
                    .withCommand("--default-time-zone=+08:00", "--character-set-server=utf8mb4")
                    .withStartupTimeout(Duration.ofMinutes(3));
            REDIS = new GenericContainer<>(DockerImageName.parse("redis:7-alpine"))
                    .withExposedPorts(6379)
                    .waitingFor(Wait.forListeningPort())
                    .withStartupTimeout(Duration.ofMinutes(2));
            Startables.deepStart(MYSQL, REDIS).join();
        } else {
            MYSQL = null;
            REDIS = null;
        }
    }

    @DynamicPropertySource
    static void testcontainersProperties(DynamicPropertyRegistry registry) {
        if (MYSQL == null || REDIS == null) {
            return;
        }
        registry.add("spring.datasource.url", MYSQL::getJdbcUrl);
        registry.add("spring.datasource.username", MYSQL::getUsername);
        registry.add("spring.datasource.password", MYSQL::getPassword);
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
        registry.add("spring.data.redis.password", () -> "");
        registry.add("spring.data.redis.database", () -> 0);
    }
}
