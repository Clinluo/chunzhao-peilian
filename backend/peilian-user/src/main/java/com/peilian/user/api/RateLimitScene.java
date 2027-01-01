package com.peilian.user.api;

/**
 * 限流场景（W2-06，docs/04 第 4 节、docs/05 W2-06）。
 *
 * <p>每个场景对应一个 Redis 滑动窗口计数器，键为 {@code rl:{code}:{userId}}；
 * {@link #code()} 用于 Redis 键与 {@code peilian.rate-limit.scenes.*} 配置映射；
 * {@link #defaultLimit()} / {@link #defaultWindowSeconds()} 为配置缺省时的默认阈值
 * （生成类接口按 docs/05 验收口径：1 分钟 20 次）。
 */
public enum RateLimitScene {

    /** 创建模拟面试（POST /interviews，含首题生成）。 */
    INTERVIEW_CREATE("interview-create", 20, 60),

    /** 发起简历诊断（POST /resumes/{resumeId}/diagnoses，异步 AI 调用）。 */
    DIAGNOSIS_CREATE("diagnosis-create", 20, 60),

    /** 上传简历（POST /resumes，文件写入 + 解析任务入队）。 */
    RESUME_UPLOAD("resume-upload", 10, 60);

    private final String code;
    private final int defaultLimit;
    private final int defaultWindowSeconds;

    RateLimitScene(String code, int defaultLimit, int defaultWindowSeconds) {
        this.code = code;
        this.defaultLimit = defaultLimit;
        this.defaultWindowSeconds = defaultWindowSeconds;
    }

    public String code() {
        return code;
    }

    /** 配置缺省时的每窗口次数上限。 */
    public int defaultLimit() {
        return defaultLimit;
    }

    /** 配置缺省时的窗口长度（秒）。 */
    public int defaultWindowSeconds() {
        return defaultWindowSeconds;
    }
}
