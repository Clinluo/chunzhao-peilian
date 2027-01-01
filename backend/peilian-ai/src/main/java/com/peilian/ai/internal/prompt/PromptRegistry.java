package com.peilian.ai.internal.prompt;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.peilian.ai.api.AiException;
import com.peilian.ai.api.AiScene;
import com.peilian.ai.internal.config.AiProperties;
import com.peilian.ai.internal.entity.PromptTemplate;
import com.peilian.ai.internal.mapper.PromptTemplateMapper;
import com.peilian.common.ErrorCode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Prompt 版本注册表（docs/06 第 3 节；docs/05 W2-02）。
 *
 * <p>从 {@code prompt_templates} 读每个场景（或 code）的 ACTIVE 版本，Caffeine 本地缓存
 * （TTL {@code peilian.ai.prompt-cache-ttl-ms}，默认 5 分钟）；后管热更 Prompt 后调 {@link #refresh()}
 * 主动失效。渲染做 {@code {{var}}} 替换与缺失变量校验：
 * <ul>
 *   <li>场景没有 ACTIVE 模板 → {@link ErrorCode#AI_UNAVAILABLE}（70001，提示检查 V7 种子/后管配置）；</li>
 *   <li>变量缺失或值为 null → {@link ErrorCode#AI_OUTPUT_INVALID}（70003，渲染产物不完整，宁可失败不要半成品 Prompt）。</li>
 * </ul>
 *
 * <p>W2 阶段模板表为空（V7 初始 Prompt 在 W3 写入），此时调用方用自建 Prompt 走 Mock；
 * {@code findActive*} 返回 empty 不抛异常，只有 {@link #render} 在确实要渲染时才要求模板存在。
 */
@Component
public class PromptRegistry {

    private static final Logger log = LoggerFactory.getLogger(PromptRegistry.class);

    /** 占位符：{{name}}，允许花括号内空白；变量名限定字母/数字/下划线/点。 */
    private static final Pattern VARIABLE = Pattern.compile("\\{\\{\\s*([A-Za-z0-9_.]+)\\s*}}");

    private final PromptTemplateMapper mapper;
    private final Cache<String, Optional<ActivePrompt>> cache;

    public PromptRegistry(PromptTemplateMapper mapper, AiProperties properties) {
        this.mapper = Objects.requireNonNull(mapper, "mapper");
        this.cache = Caffeine.newBuilder()
                .expireAfterWrite(Duration.ofMillis(properties.getPromptCacheTtlMs()))
                .maximumSize(128)
                .build();
    }

    /** 取某场景当前 ACTIVE 版本（activated_at 最新）。无则 empty，不抛异常。 */
    public Optional<ActivePrompt> findActiveByScene(AiScene scene) {
        Objects.requireNonNull(scene, "scene");
        return cache.get("scene:" + scene.name(), key -> load(query -> {
            query.eq(PromptTemplate::getScene, scene.name());
        }));
    }

    /** 取某编码当前 ACTIVE 版本（activated_at 最新）。无则 empty，不抛异常。 */
    public Optional<ActivePrompt> findActiveByCode(String code) {
        Objects.requireNonNull(code, "code");
        return cache.get("code:" + code, key -> load(query -> {
            query.eq(PromptTemplate::getCode, code);
        }));
    }

    /**
     * 渲染某场景 ACTIVE 模板。缺失变量或值为 null 抛 70003；场景无 ACTIVE 模板抛 70001。
     *
     * @param vars 变量名 → 值；值可为任意对象（toString 后替换）
     */
    public RenderedPrompt render(AiScene scene, Map<String, ?> vars) {
        ActivePrompt prompt = findActiveByScene(scene)
                .orElseThrow(() -> new AiException(ErrorCode.AI_UNAVAILABLE,
                        "场景 " + scene.name() + " 没有 ACTIVE Prompt 模板（检查 prompt_templates 数据与 V7 种子）"));
        return new RenderedPrompt(prompt.code(), prompt.version(), renderContent(prompt, vars));
    }

    /** 渲染指定 code 的 ACTIVE 模板，规则同 {@link #render(AiScene, Map)}。 */
    public RenderedPrompt renderByCode(String code, Map<String, ?> vars) {
        ActivePrompt prompt = findActiveByCode(code)
                .orElseThrow(() -> new AiException(ErrorCode.AI_UNAVAILABLE,
                        "Prompt 编码 " + code + " 没有 ACTIVE 模板（检查 prompt_templates 数据与 V7 种子）"));
        return new RenderedPrompt(prompt.code(), prompt.version(), renderContent(prompt, vars));
    }

    /** 后管热更/测试插桩后主动失效全部缓存。 */
    public void refresh() {
        cache.invalidateAll();
    }

    private Optional<ActivePrompt> load(java.util.function.Consumer<LambdaQueryWrapper<PromptTemplate>> filter) {
        LambdaQueryWrapper<PromptTemplate> query = new LambdaQueryWrapper<PromptTemplate>()
                .eq(PromptTemplate::getStatus, PromptTemplate.STATUS_ACTIVE)
                .orderByDesc(PromptTemplate::getActivatedAt)
                .orderByDesc(PromptTemplate::getId)
                .last("LIMIT 1");
        filter.accept(query);
        PromptTemplate row = mapper.selectOne(query);
        if (row == null) {
            return Optional.empty();
        }
        return Optional.of(new ActivePrompt(row.getCode(), row.getVersion(), row.getContent(), row.getActivatedAt()));
    }

    private String renderContent(ActivePrompt prompt, Map<String, ?> vars) {
        Map<String, ?> safeVars = vars == null ? Map.of() : vars;
        Matcher matcher = VARIABLE.matcher(prompt.content());
        StringBuilder out = new StringBuilder();
        Set<String> missing = new LinkedHashSet<>();
        while (matcher.find()) {
            String name = matcher.group(1);
            Object value = safeVars.get(name);
            if (value == null) {
                missing.add(name);
                matcher.appendReplacement(out, Matcher.quoteReplacement(matcher.group(0)));
            } else {
                matcher.appendReplacement(out, Matcher.quoteReplacement(String.valueOf(value)));
            }
        }
        matcher.appendTail(out);
        if (!missing.isEmpty()) {
            throw new AiException(ErrorCode.AI_OUTPUT_INVALID,
                    "Prompt " + prompt.code() + ":" + prompt.version() + " 缺少变量 " + missing
                            + "（调用方必须提供全部占位符变量）");
        }
        return out.toString();
    }

    /** 当前缓存键数（运维/测试观测用）。 */
    public int cachedKeys() {
        ConcurrentMap<String, Optional<ActivePrompt>> map = cache.asMap();
        return map.size();
    }
}
