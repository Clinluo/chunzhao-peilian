package com.peilian.resume.internal.diag;

import java.util.List;

/**
 * 诊断结果结构（{@code result_json}，schemaVersion=1，docs/03 3.2）：
 * {@code {schemaVersion, matchedSkills[], missingSkills[], suggestions[{before,after,reason}], summary}}。
 *
 * @param score         匹配分 0-100
 * @param matchedSkills 简历已具备、与 JD 相关的技能
 * @param missingSkills JD 要求但简历缺失的技能
 * @param suggestions   改写建议（正好 5 条）
 * @param summary       一句话总评
 */
public record DiagnosisResult(int score,
                              List<String> matchedSkills,
                              List<String> missingSkills,
                              List<Suggestion> suggestions,
                              String summary) {

    public static final int SCHEMA_VERSION = 1;
    /** 建议条数固定 5 条（docs/05 W2-05 验收标准）。 */
    public static final int REQUIRED_SUGGESTIONS = 5;

    /** 单条改写建议。 */
    public record Suggestion(String before, String after, String reason) {
    }
}
