package com.peilian.interview.internal.session;

import java.util.List;
import java.util.Objects;

/**
 * 出题 Prompt 装配器（docs/06 第 5 节步骤 6 的首题部分，W2-04）。
 *
 * <p>纯静态工具（无状态，方便单测）。W2 阶段 {@code prompt_templates} 尚无 ACTIVE 模板
 * （V7 种子属于 W3），先在代码内装配；W3 迁移到 PromptRegistry 后此处退化为变量拼装。
 * systemPrompt 放指令与输出格式约束，userPrompt 放岗位/JD/简历/参考题目等用户内容，
 * 二者隔离降低 Prompt 注入风险（docs/06 第 3 节）。
 */
public final class PromptAssembler {

    /** 各段摘要上限（控制 token，Mock/真实模型均适用）。 */
    static final int RESUME_DIGEST_MAX = 600;
    static final int JD_DIGEST_MAX = 800;
    static final int STEM_MAX = 120;
    static final int MAX_CANDIDATES = 5;

    private PromptAssembler() {
    }

    /** 装配结果：可直接作为 ChatCommand 的 system/user Prompt。 */
    public record AssembledPrompt(String systemPrompt, String userPrompt) {
    }

    /**
     * 装配首题生成 Prompt。
     *
     * @param position      目标岗位名
     * @param difficulty    EASY/NORMAL/HARD
     * @param jdText        JD 原文（内部截断）
     * @param resumeDigest  简历脱敏摘要（内部截断）
     * @param candidateStems 参考题目题干列表（仅作风格与选题参考）
     */
    public static AssembledPrompt forFirstQuestion(String position, String difficulty,
                                                   String jdText, String resumeDigest,
                                                   List<String> candidateStems) {
        String pos = position == null || position.isBlank() ? "Java 后端开发" : position.trim();
        String diff = difficulty == null || difficulty.isBlank() ? "NORMAL" : difficulty.trim();

        String system = """
                你是资深 Java 后端面试官，正在为校招候选人进行模拟面试。请根据候选人的简历、目标岗位 JD 与难度要求，\
                结合参考题目选出或改编出最合适的开场第一题。
                规则：
                1. 只输出一个 JSON 对象，格式为 {"question":"题目文本"}，不要输出代码块标记或任何其他内容。
                2. 题目使用简体中文，只问一个问题，长度 20-120 字。
                3. 难度符合要求：EASY 考基础概念，NORMAL 考常规工程实践，HARD 考底层原理与场景设计。
                4. 可基于参考题目改编，贴合候选人简历与 JD 场景，但不要照抄参考题干。""";

        StringBuilder user = new StringBuilder();
        user.append("【目标岗位】").append(pos).append('\n');
        user.append("【难度】").append(diff).append('\n');
        user.append("【简历摘要】").append(abbreviate(resumeDigest, RESUME_DIGEST_MAX)).append('\n');
        user.append("【JD 摘要】").append(abbreviate(jdText, JD_DIGEST_MAX)).append('\n');
        user.append("【参考题目（仅作选题与风格参考）】");
        List<String> stems = candidateStems == null ? List.of()
                : candidateStems.stream().limit(MAX_CANDIDATES).toList();
        if (stems.isEmpty()) {
            user.append("无");
        } else {
            for (int i = 0; i < stems.size(); i++) {
                user.append('\n').append(i + 1).append(". ").append(abbreviate(stems.get(i), STEM_MAX));
            }
        }
        return new AssembledPrompt(system, user.toString());
    }

    /** 空白折叠为单空格并截断（null 安全）。 */
    public static String abbreviate(String text, int max) {
        if (text == null) {
            return "无";
        }
        String flat = text.replaceAll("\\s+", " ").trim();
        if (flat.isEmpty()) {
            return "无";
        }
        return flat.length() <= max ? flat : flat.substring(0, max) + "…";
    }

    /** 防止意外残留模板占位符（校验用）。 */
    public static boolean containsPlaceholder(AssembledPrompt prompt) {
        Objects.requireNonNull(prompt, "prompt");
        return prompt.systemPrompt().contains("{{") || prompt.userPrompt().contains("{{");
    }
}
