package com.peilian.user.internal.config;

import com.peilian.user.api.RateLimitScene;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;

/**
 * 限流配置（W2-06，{@code peilian.rate-limit.*}）。
 *
 * <p>{@code enabled} 总开关（false 时拦截器直接放行，便于测试与紧急止损）；
 * {@code scenes.{code}.limit} / {@code scenes.{code}.window-seconds} 按场景覆盖阈值，
 * 未配置的场景使用 {@link RateLimitScene} 枚举默认值；limit &le; 0 表示该场景不限制。
 */
@Component
@ConfigurationProperties(prefix = "peilian.rate-limit")
public class RateLimitProperties {

    /** 总开关，默认开启。 */
    private boolean enabled = true;

    /** 按场景覆盖配置（key 为 {@link RateLimitScene#code()}）。 */
    private Map<String, SceneConfig> scenes = new HashMap<>();

    /**
     * 场景的生效阈值：配置覆盖优先，缺省回落枚举默认值。
     *
     * @return limit 值（&le;0 表示不限制）
     */
    public int limitOf(RateLimitScene scene) {
        SceneConfig config = scenes.get(scene.code());
        if (config != null && config.getLimit() != null) {
            return config.getLimit();
        }
        return scene.defaultLimit();
    }

    /** 场景的生效窗口长度（秒）：配置覆盖优先，缺省回落枚举默认值。 */
    public int windowSecondsOf(RateLimitScene scene) {
        SceneConfig config = scenes.get(scene.code());
        if (config != null && config.getWindowSeconds() != null && config.getWindowSeconds() > 0) {
            return config.getWindowSeconds();
        }
        return scene.defaultWindowSeconds();
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public Map<String, SceneConfig> getScenes() {
        return scenes;
    }

    public void setScenes(Map<String, SceneConfig> scenes) {
        this.scenes = scenes;
    }

    /** 单场景覆盖配置。 */
    public static class SceneConfig {

        /** 每窗口次数上限；null 表示用枚举默认值；&le;0 表示不限制。 */
        private Integer limit;

        /** 窗口长度（秒）；null 或 &le;0 表示用枚举默认值。 */
        private Integer windowSeconds;

        public Integer getLimit() {
            return limit;
        }

        public void setLimit(Integer limit) {
            this.limit = limit;
        }

        public Integer getWindowSeconds() {
            return windowSeconds;
        }

        public void setWindowSeconds(Integer windowSeconds) {
            this.windowSeconds = windowSeconds;
        }
    }
}
