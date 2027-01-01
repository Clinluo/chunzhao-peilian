package com.peilian.ai.internal.provider;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Mock 简历诊断生成器（仅 MockProvider 使用，W2-05）。
 *
 * <p>按确定性规则从 {@link DiagnosisPromptAssembler}（peilian-resume）装配的 userPrompt 中
 * 提取 JD 与简历文本，用技能词典做交集/差集得到 matchedSkills / missingSkills 与匹配分，
 * 并按模板生成恰好 5 条改写建议，输出符合 docs/03 3.2 schemaVersion=1 的 JSON。
 * 规则不追求语义完备，真实质量由 W3 接入真实模型承担；
 * 这里保证：任何输入都返回结构合法的 JSON、不抛异常、不访问外部资源。
 */
public final class MockDiagnosisGenerator {

    /** 分段标记（与 peilian-resume 的 DiagnosisPromptAssembler 约定一致）。 */
    static final String MARK_POSITION = "【目标岗位】";
    static final String MARK_JD = "【JD】";
    static final String MARK_RESUME = "【简历】";

    private static final int REQUIRED_SUGGESTIONS = 5;

    private final ObjectMapper objectMapper;

    public MockDiagnosisGenerator(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /**
     * 生成诊断 JSON。
     *
     * @return 结构合法的诊断结果 JSON；输入不含分段标记时退化为仅按简历评估的通用诊断
     */
    public String diagnose(String userPrompt) {
        String jd = section(userPrompt, MARK_JD, MARK_RESUME);
        String resume = section(userPrompt, MARK_RESUME, null);

        List<String> jdSkills = MockResumeParser.extractSkills(jd);
        List<String> resumeSkills = MockResumeParser.extractSkills(resume);

        List<String> matched = new ArrayList<>(jdSkills);
        matched.retainAll(new LinkedHashSet<>(resumeSkills));
        List<String> missing = new ArrayList<>(jdSkills);
        missing.removeAll(new LinkedHashSet<>(resumeSkills));

        if (jdSkills.isEmpty()) {
            // JD 无可识别技能：按简历自身技能量给一个保守分
            int size = Math.min(resumeSkills.size(), 8);
            int score = Math.max(30, 30 + size * 5);
            return render(score, List.copyOf(resumeSkills.subList(0, Math.min(resumeSkills.size(), 10))),
                    List.of(), resumeSkills.isEmpty() ? "简历未识别到有效技能，建议明确技术栈" : null);
        }

        int score = clamp(40 + matched.size() * 12 - missing.size() * 5, 20, 95);
        return render(score, matched, missing, null);
    }

    // ---------- 输出渲染 ----------

    private String render(int score, List<String> matched, List<String> missing, String overrideSummary) {
        List<java.util.Map<String, String>> suggestions = buildSuggestions(missing);
        String summary = overrideSummary != null ? overrideSummary
                : "匹配分 " + score + "：已覆盖 JD 技能 " + matched.size() + " 项，"
                + "缺失 " + missing.size() + " 项，建议优先补齐缺失技能并量化项目成果。";
        java.util.Map<String, Object> root = new java.util.LinkedHashMap<>();
        root.put("score", score);
        root.put("matchedSkills", matched);
        root.put("missingSkills", missing);
        root.put("suggestions", suggestions);
        root.put("summary", summary);
        try {
            return objectMapper.writeValueAsString(root);
        } catch (Exception e) {
            // 不可能发生（纯内存结构），防御性兜底
            throw new IllegalStateException("Mock 诊断结果序列化失败", e);
        }
    }

    /** 恰好 5 条：缺失技能逐条 3 条上限 + 通用建议补足。 */
    private List<java.util.Map<String, String>> buildSuggestions(List<String> missing) {
        List<String[]> raw = new ArrayList<>();
        for (String skill : missing) {
            if (raw.size() >= 3) {
                break;
            }
            raw.add(new String[]{
                    "简历未体现「" + skill + "」",
                    "在技能栏或项目经历中补充「" + skill + "」的实际使用场景与产出",
                    "目标 JD 明确要求该技能，补充后可显著提高简历通过率"});
        }
        List<String[]> generic = List.of(
                new String[]{"项目经历缺少可量化的结果",
                        "为 1-2 个核心项目补充量化指标（QPS/响应时间/数据量/用户数）",
                        "量化成果是简历筛选中最能体现工程能力的信号"},
                new String[]{"项目描述偏任务罗列",
                        "把「负责 XX 模块」改写为「设计了 XX 方案，解决了 XX 问题，带来 XX 收益」",
                        "JD 强调问题解决能力，结果导向的描述更贴合岗位要求"},
                new String[]{"技能罗列缺乏深度分层",
                        "按「精通/熟悉/了解」分层，并把最贴合 JD 的技能前置",
                        "帮助招聘方快速定位与岗位匹配的核心技能"},
                new String[]{"缺少与目标岗位对齐的关键词",
                        "在个人简介或技能栏自然融入 JD 中的高频关键词",
                        "简历筛选普遍有关键词匹配环节，对齐可提高命中率"},
                new String[]{"个人简介较为笼统",
                        "用一句话概括技术方向 + 最亮眼的成果，例如「专注高并发服务，主导 XX 系统支撑 XX 流量」",
                        "清晰的个人画像能显著降低筛选成本"});
        for (String[] item : generic) {
            if (raw.size() >= REQUIRED_SUGGESTIONS) {
                break;
            }
            raw.add(item);
        }
        List<java.util.Map<String, String>> list = new ArrayList<>();
        for (String[] item : raw) {
            java.util.Map<String, String> sug = new java.util.LinkedHashMap<>();
            sug.put("before", item[0]);
            sug.put("after", item[1]);
            sug.put("reason", item[2]);
            list.add(sug);
        }
        return list;
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    // ---------- 输入切分 ----------

    /** 取 from 标记到 to 标记（null 表示到结尾）之间的文本。 */
    static String section(String text, String from, String to) {
        if (text == null) {
            return "";
        }
        int begin = text.indexOf(from);
        if (begin < 0) {
            return "";
        }
        begin += from.length();
        int end = to == null ? text.length() : text.indexOf(to, begin);
        if (end < 0) {
            end = text.length();
        }
        return text.substring(begin, end);
    }
}
