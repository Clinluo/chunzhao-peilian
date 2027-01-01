package com.peilian.resume.internal.diag;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 诊断结果解析与 Schema 校验单测（W2-05）。
 */
class DiagnosisResultParserTest {

    private static final String VALID = """
            {"score":72,"matchedSkills":["Java","MySQL"],"missingSkills":["Redis"],
             "suggestions":[
               {"before":"b1","after":"a1","reason":"r1"},
               {"before":"b2","after":"a2","reason":"r2"},
               {"before":"b3","after":"a3","reason":"r3"},
               {"before":"b4","after":"a4","reason":"r4"},
               {"before":"b5","after":"a5","reason":"r5"}],
             "summary":"总体匹配良好"}""";

    private final DiagnosisResultParser parser = new DiagnosisResultParser(new ObjectMapper());

    @Test
    void parsesValidResult() {
        Optional<DiagnosisResult> result = parser.parse(VALID);
        assertTrue(result.isPresent());
        assertEquals(72, result.get().score());
        assertEquals(List.of("Java", "MySQL"), result.get().matchedSkills());
        assertEquals(List.of("Redis"), result.get().missingSkills());
        assertEquals(5, result.get().suggestions().size());
        assertEquals("总体匹配良好", result.get().summary());
    }

    @Test
    void parsesJsonWrappedInCodeFenceAndProse() {
        String content = "以下是诊断结果：\n```json\n" + VALID + "\n```\n希望对你有帮助";
        Optional<DiagnosisResult> result = parser.parse(content);
        assertTrue(result.isPresent());
        assertEquals(72, result.get().score());
    }

    @Test
    void rejectsScoreOutOfRange() {
        String bad = VALID.replace("\"score\":72", "\"score\":150");
        assertTrue(parser.parse(bad).isEmpty());
    }

    @Test
    void rejectsWrongSuggestionCount() {
        String bad = """
                {"score":72,"matchedSkills":[],"missingSkills":[],
                 "suggestions":[{"before":"b","after":"a","reason":"r"}],
                 "summary":"s"}""";
        assertTrue(parser.parse(bad).isEmpty());
    }

    @Test
    void rejectsMissingSummary() {
        String bad = """
                {"score":72,"matchedSkills":["Java"],"missingSkills":[],
                 "suggestions":[
                   {"before":"b1","after":"a1","reason":"r1"},
                   {"before":"b2","after":"a2","reason":"r2"},
                   {"before":"b3","after":"a3","reason":"r3"},
                   {"before":"b4","after":"a4","reason":"r4"},
                   {"before":"b5","after":"a5","reason":"r5"}]}""";
        assertTrue(parser.parse(bad).isEmpty());
    }

    @Test
    void rejectsNonIntegerScore() {
        String bad = VALID.replace("\"score\":72", "\"score\":\"72\"");
        assertTrue(parser.parse(bad).isEmpty());
    }

    @Test
    void emptyOrNullInputYieldsEmpty() {
        assertTrue(parser.parse(null).isEmpty());
        assertTrue(parser.parse("").isEmpty());
        assertTrue(parser.parse("没有 JSON 的回答").isEmpty());
        assertTrue(parser.parse("{\"answer\":\"字段名不对\"}").isEmpty());
    }

    @Test
    void acceptsEmptySkillArrays() {
        String bad = VALID.replace("\"matchedSkills\":[\"Java\",\"MySQL\"]", "\"matchedSkills\":[]")
                .replace("\"missingSkills\":[\"Redis\"]", "\"missingSkills\":[]");
        Optional<DiagnosisResult> result = parser.parse(bad);
        assertTrue(result.isPresent());
        assertTrue(result.get().matchedSkills().isEmpty());
    }

    @Test
    void extractsFirstBalancedJsonObject() {
        assertEquals("{\"a\":1}", parser.extractFirstJsonObject("前缀 {\"a\":1} 后缀"));
        assertEquals("{\"a\":{\"b\":2}}", parser.extractFirstJsonObject("x{\"a\":{\"b\":2}}y"));
        // 字符串内的花括号不影响平衡
        assertEquals("{\"a\":\"}\"}", parser.extractFirstJsonObject("{\"a\":\"}\"}"));
    }
}
