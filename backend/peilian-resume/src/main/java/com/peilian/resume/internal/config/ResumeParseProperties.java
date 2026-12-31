package com.peilian.resume.internal.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * 简历解析 Worker 配置（application.yml 的 {@code peilian.resume.parse.*}，docs/02 4.1、ADR-0005）。
 */
@Component
@ConfigurationProperties(prefix = "peilian.resume.parse")
public class ResumeParseProperties {

    /** 调度开关：测试或临时停用 Worker 时可置 false。 */
    private boolean enabled = true;

    /** 解析失败后的最大重试次数（不含首次尝试）。 */
    private int maxRetries = 3;

    /** 第 1/2/3 次重试的退避时长（默认 2s/8s/30s）；次数多于列表长度时取最后一项。 */
    private List<Duration> backoff = new ArrayList<>(List.of(
            Duration.ofSeconds(2), Duration.ofSeconds(8), Duration.ofSeconds(30)));

    /** 有效文本最少字符数（少于视为扫描件/图片型简历，不可重试）。 */
    private int minTextChars = 100;

    /** 入库 masked_text 的最大字符数（防止超大文本撑爆存储）。 */
    private int maxTextChars = 100_000;

    /** 传给 AI 的简历文本最大字符数（控制 token 成本）。 */
    private int aiMaxChars = 12_000;

    /** pending 消息空闲多久后由 XCLAIM 接管（Worker 崩溃兜底）。 */
    private Duration claimIdle = Duration.ofSeconds(60);

    /** 调度轮询间隔（毫秒）：消费新消息、派发到期重试共用。 */
    private long pollIntervalMs = 300;

    /** 启动后首次调度延迟（毫秒）。 */
    private long initialDelayMs = 1000;

    /** 两次 pending 接管之间的最小间隔（毫秒）。 */
    private long claimIntervalMs = 30_000;

    /** PENDING 超过该时长仍未被解析则补偿重投（毫秒）。 */
    private long compensateAfterMs = 60_000;

    /** 两次补偿扫描之间的最小间隔（毫秒）。 */
    private long compensateIntervalMs = 60_000;

    public Duration backoffFor(int retryIndex) {
        if (backoff == null || backoff.isEmpty()) {
            return Duration.ofSeconds(2);
        }
        int idx = Math.max(0, Math.min(retryIndex, backoff.size() - 1));
        Duration d = backoff.get(idx);
        return d == null || d.isNegative() ? Duration.ZERO : d;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public int getMaxRetries() {
        return maxRetries;
    }

    public void setMaxRetries(int maxRetries) {
        this.maxRetries = maxRetries;
    }

    public List<Duration> getBackoff() {
        return backoff;
    }

    public void setBackoff(List<Duration> backoff) {
        this.backoff = backoff;
    }

    public int getMinTextChars() {
        return minTextChars;
    }

    public void setMinTextChars(int minTextChars) {
        this.minTextChars = minTextChars;
    }

    public int getMaxTextChars() {
        return maxTextChars;
    }

    public void setMaxTextChars(int maxTextChars) {
        this.maxTextChars = maxTextChars;
    }

    public int getAiMaxChars() {
        return aiMaxChars;
    }

    public void setAiMaxChars(int aiMaxChars) {
        this.aiMaxChars = aiMaxChars;
    }

    public Duration getClaimIdle() {
        return claimIdle;
    }

    public void setClaimIdle(Duration claimIdle) {
        this.claimIdle = claimIdle;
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

    public long getClaimIntervalMs() {
        return claimIntervalMs;
    }

    public void setClaimIntervalMs(long claimIntervalMs) {
        this.claimIntervalMs = claimIntervalMs;
    }

    public long getCompensateAfterMs() {
        return compensateAfterMs;
    }

    public void setCompensateAfterMs(long compensateAfterMs) {
        this.compensateAfterMs = compensateAfterMs;
    }

    public long getCompensateIntervalMs() {
        return compensateIntervalMs;
    }

    public void setCompensateIntervalMs(long compensateIntervalMs) {
        this.compensateIntervalMs = compensateIntervalMs;
    }
}
