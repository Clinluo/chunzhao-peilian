package com.peilian.resume.internal.diag;

/**
 * 诊断 Prompt 装配器（docs/06 第 4 节诊断部分，W2-05）。
 *
 * <p>W2 阶段 {@code prompt_templates} 尚无 ACTIVE 模板（V7 种子属 W3），先在代码内静态装配，
 * 与 W2-04 的 PromptAssembler 同一策略；W3 迁移 PromptRegistry 后退化为变量拼装。
 * userPrompt 采用【标记】分段（【目标岗位】/【JD】/【简历】），MockProvider 的
 * MockDiagnosisGenerator 也依赖这些标记切分输入，改动需两侧同步。
 */
public final class DiagnosisPromptAssembler {

    /** 分段标记（MockDiagnosisGenerator 依赖）。 */
    public static final String MARK_POSITION = "【目标岗位】";
    public static final String MARK_JD = "【JD】";
    public static final String MARK_RESUME = "【简历】";

    private DiagnosisPromptAssembler() {
    }

    /** 装配结果：可直接作为 ChatCommand 的 system/user Prompt。 */
    public record AssembledPrompt(String systemPrompt, String userPrompt) {
    }

    /**
     * 装配诊断 Prompt。
     *
     * @param position     目标岗位名
     * @param jdText       JD 原文（内部截断）
     * @param resumeDigest 简历脱敏文本（内部截断）
     * @param jdMaxChars   JD 截断上限
     * @param resumeMaxChars 简历截断上限
     */
    public static AssembledPrompt assemble(String position, String jdText, String resumeDigest,
                                           int jdMaxChars, int resumeMaxChars) {
        String pos = position == null || position.isBlank() ? "Java 后端开发" : position.trim();

        String system = """
                你是资深 Java 后端技术招聘顾问，请把候选人简历与目标岗位 JD 进行匹配诊断。
                规则：
                1. 只输出一个 JSON 对象，不要输出代码块标记或任何其他内容，格式：
                   {"score":匹配分0-100整数,"matchedSkills":["简历中与JD相关的技能"],"missingSkills":["JD要求但简历缺失的技能"],\
                   "suggestions":[{"before":"简历原文片段","after":"改写后的片段","reason":"改写理由"}x5],"summary":"一句话总评"}
                2. suggestions 必须恰好 5 条，before 须摘自简历原文（30 字以内），after 给出更贴合 JD 的改写。
                3. score 综合技能覆盖、项目相关度与经历质量评估，反映该简历通过该岗位简历筛选的概率。
                4. 全部使用简体中文。""";

        StringBuilder user = new StringBuilder();
        user.append(MARK_POSITION).append(pos).append('\n');
        user.append(MARK_JD).append(abbreviate(jdText, jdMaxChars)).append('\n');
        user.append(MARK_RESUME).append(abbreviate(resumeDigest, resumeMaxChars));
        return new AssembledPrompt(system, user.toString());
    }

    /** 修复指令：输出不合规时附加原输出要求模型重出。 */
    public static AssembledPrompt repair(AssembledPrompt original, String badOutput, String problem) {
        String system = original.systemPrompt()
                + "\n\n补充要求：你上一次的输出不符合格式要求（" + problem + "）。"
                + "请严格按第 1 条的 JSON 格式重新输出，不要有任何额外文字。";
        String user = original.userPrompt()
                + "\n\n【你上一次的输出（不合规，仅作参考）】\n" + abbreviate(badOutput, 2000);
        return new AssembledPrompt(system, user);
    }

    /** 空白折叠为单空格并截断（null 安全）。 */
    static String abbreviate(String text, int max) {
        if (text == null) {
            return "";
        }
        String normalized = text.replaceAll("\\s+", " ").trim();
        return normalized.length() <= max ? normalized : normalized.substring(0, max) + "...";
    }
}
