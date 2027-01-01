package com.peilian.ai.internal.cost;

import com.peilian.ai.api.ChatCommand;
import com.peilian.ai.api.ChatResult;
import com.peilian.ai.internal.entity.LlmCallLog;
import com.peilian.ai.internal.mapper.LlmCallLogMapper;
import com.peilian.common.ErrorCode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Objects;

/**
 * 成本记账（docs/06 第 3 节 CostLedger；docs/05 W2-02 记账骨架）。
 *
 * <p>职责：把每次 AI 调用（成功或失败）写成一条 {@code llm_call_logs}；成本
 * {@code costMicros}（1 元 = 1,000,000 micros）优先取供应商返回值，供应商未报时按
 * 价格表 {@code provider/model → 每 1K token 单价} 估算（W3-01 接真实供应商后补充价格）。
 * 记账是旁路：DB 写失败只打 WARN，绝不影响业务主流程；{@code peilian.ai.ledger-enabled=false}
 * 可整体关闭（测试/演示用）。
 *
 * <p>W2-02 为骨架：只覆盖同步 chat 的成功/失败记录；今日成本汇总（Redis 缓存 + 回源）、
 * 场景化预算守卫、fallbackFrom 在 W3-02 路由与容错时接入。
 */
@Component
public class CostLedger {

    private static final Logger log = LoggerFactory.getLogger(CostLedger.class);

    /** 网关未选出任何供应商时的记账占位（如 mock-enabled=false 直接抛 70001）。 */
    public static final String PROVIDER_NONE = "none";

    /** 未知模型（价格表未配置）的记账占位。 */
    public static final String MODEL_UNKNOWN = "unknown";

    /**
     * 价格表（key = provider + "/" + model，单位 micros / 1K token）。
     * Mock 免费；真实模型价格在 W3-01/02 联调后从配置读取（骨架先内置已知项）。
     */
    static final Map<String, Rate> PRICE_TABLE = Map.of(
            "mock/mock-resume-v1", new Rate(0L, 0L),
            "mock/mock-chat", new Rate(0L, 0L)
    );

    /** 每 1K token 单价（micros）。 */
    record Rate(long inMicrosPer1K, long outMicrosPer1K) {
    }

    private final LlmCallLogMapper mapper;
    private final boolean enabled;

    public CostLedger(LlmCallLogMapper mapper, boolean enabled) {
        this.mapper = Objects.requireNonNull(mapper, "mapper");
        this.enabled = enabled;
    }

    /** 记录一次成功调用（tokens/cost/latency 取自 ChatResult）。 */
    public void record(ChatCommand command, ChatResult result) {
        if (!enabled) {
            return;
        }
        Objects.requireNonNull(command, "command");
        Objects.requireNonNull(result, "result");
        LlmCallLog row = new LlmCallLog();
        fillCommon(row, command);
        row.setProvider(result.provider());
        row.setModel(result.model());
        row.setPromptTokens(clamp(result.promptTokens()));
        row.setCompletionTokens(clamp(result.completionTokens()));
        row.setCostMicros(resolveCost(result.provider(), result.model(),
                result.promptTokens(), result.completionTokens(), result.costMicros()));
        row.setLatencyMs((int) Math.min(result.latencyMs(), Integer.MAX_VALUE));
        row.setSuccess(true);
        row.setCacheHit(result.cacheHit());
        insertQuietly(row, "success");
    }

    /**
     * 记录一次失败调用（失败也落库，success=0 + error_code）。
     *
     * @param provider  实际尝试的供应商名；未选出任何供应商时传 {@link #PROVIDER_NONE}
     * @param errorCode 失败错误码（记枚举名，如 AI_UNAVAILABLE）
     */
    public void recordFailure(ChatCommand command, String provider, ErrorCode errorCode, long latencyMs) {
        if (!enabled) {
            return;
        }
        Objects.requireNonNull(command, "command");
        Objects.requireNonNull(errorCode, "errorCode");
        LlmCallLog row = new LlmCallLog();
        fillCommon(row, command);
        row.setProvider(provider == null || provider.isBlank() ? PROVIDER_NONE : provider);
        row.setModel(MODEL_UNKNOWN);
        row.setPromptTokens(0);
        row.setCompletionTokens(0);
        row.setCostMicros(0L);
        row.setLatencyMs((int) Math.min(Math.max(latencyMs, 0L), Integer.MAX_VALUE));
        row.setSuccess(false);
        row.setErrorCode(errorCode.name());
        row.setCacheHit(false);
        insertQuietly(row, "failure(" + errorCode.name() + ")");
    }

    /** 按 1K token 单价估算成本（micros）；价格表未配置的模型按 0 记并打 WARN。 */
    public long estimateCostMicros(String provider, String model, int promptTokens, int completionTokens) {
        Rate rate = PRICE_TABLE.get(provider + "/" + model);
        if (rate == null) {
            log.warn("no price configured for {}/{}, cost recorded as 0 (add entry when provider lands)", provider, model);
            return 0L;
        }
        return Math.round(promptTokens / 1000.0 * rate.inMicrosPer1K())
                + Math.round(completionTokens / 1000.0 * rate.outMicrosPer1K());
    }

    /** 供应商已报成本优先；未报（<=0）时按价格表估算。 */
    private long resolveCost(String provider, String model, int promptTokens, int completionTokens, long reportedCost) {
        if (reportedCost > 0) {
            return reportedCost;
        }
        return estimateCostMicros(provider, model, promptTokens, completionTokens);
    }

    private void fillCommon(LlmCallLog row, ChatCommand command) {
        row.setTraceId(command.traceId());
        row.setUserId(command.userId());
        row.setSessionId(command.sessionId());
        row.setScene(command.scene().name());
        row.setPromptVersion(command.promptVersion());
        row.setFirstTokenMs(null);
        row.setFallbackFrom(null);
    }

    private void insertQuietly(LlmCallLog row, String what) {
        try {
            mapper.insert(row);
        } catch (RuntimeException e) {
            // 记账是旁路，不能影响主流程：吞掉并留下 WARN 供排查
            log.warn("llm_call_logs insert failed for {} scene={} provider={}, ignoring: {}",
                    what, row.getScene(), row.getProvider(), e.getMessage());
        }
    }

    private static int clamp(int tokens) {
        return Math.max(0, tokens);
    }
}
