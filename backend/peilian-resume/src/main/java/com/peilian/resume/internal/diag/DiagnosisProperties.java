package com.peilian.resume.internal.diag;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * 简历诊断 Worker 配置（application.yml 的 {@code peilian.resume.diag.*}，W2-05）。
 */
@Component
@ConfigurationProperties(prefix = "peilian.resume.diag")
public class DiagnosisProperties {

    /** 调度开关：测试或临时停用 Worker 时可置 false（手动 tick 不受限制）。 */
    private boolean enabled = true;

    /** 调度轮询间隔（毫秒）。 */
    private long pollIntervalMs = 300;

    /** 启动后首次调度延迟（毫秒）。 */
    private long initialDelayMs = 1000;

    /** pending 消息空闲多久后由 XCLAIM 接管（Worker 崩溃兜底）。 */
    private Duration claimIdle = Duration.ofSeconds(60);

    /** 两次 pending 接管之间的最小间隔（毫秒）。 */
    private long claimIntervalMs = 30_000;

    /** 传给 AI 的简历文本最大字符数（控制 token 成本）。 */
    private int aiMaxChars = 12_000;

    /** JD 文本传给 AI 的最大字符数。 */
    private int jdMaxChars = 6_000;

    /** Schema 不合规时的修复重试次数（不含首次尝试）。 */
    private int maxRepairRetries = 1;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public long getPollIntervalMs() {
        return pollIntervalMs;
    }

    public void setPollIntervalMs(long pollIntervalMs) {
        this.pollIntervalMs = pollIntervalMs;
    }

    public long getInitialDelayMs() {
        return initialDelayMs;
    }

    public void setInitialDelayMs(long initialDelayMs) {
        this.initialDelayMs = initialDelayMs;
    }

    public Duration getClaimIdle() {
        return claimIdle;
    }

    public void setClaimIdle(Duration claimIdle) {
        this.claimIdle = claimIdle;
    }

    public long getClaimIntervalMs() {
        return claimIntervalMs;
    }

    public void setClaimIntervalMs(long claimIntervalMs) {
        this.claimIntervalMs = claimIntervalMs;
    }

    public int getAiMaxChars() {
        return aiMaxChars;
    }

    public void setAiMaxChars(int aiMaxChars) {
        this.aiMaxChars = aiMaxChars;
    }

    public int getJdMaxChars() {
        return jdMaxChars;
    }

    public void setJdMaxChars(int jdMaxChars) {
        this.jdMaxChars = jdMaxChars;
    }

    public int getMaxRepairRetries() {
        return maxRepairRetries;
    }

    public void setMaxRepairRetries(int maxRepairRetries) {
        this.maxRepairRetries = maxRepairRetries;
    }
}
