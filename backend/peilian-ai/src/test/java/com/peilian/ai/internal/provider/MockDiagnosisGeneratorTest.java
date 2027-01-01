package com.peilian.ai.internal.provider;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Mock 诊断生成器单测（W2-05）：结构合规、技能匹配逻辑正确、结果确定。
 */
class MockDiagnosisGeneratorTest {

    private final MockDiagnosisGenerator generator = new MockDiagnosisGenerator(new ObjectMapper());

    private static final String USER_PROMPT = """
            【目标岗位】Java 后端开发（校招）
            【JD】负责订单系统开发与优化，需要熟悉 MySQL 索引与事务、Redis 缓存、高并发场景
            【简历】华南理工 本科 Java 后端方向。技能：Java、Spring Boot、MySQL。项目：缓存一致性改造，QPS 提升 3 倍""";

    @Test
    void generatesValidStructureWithFiveSuggestions() throws Exception {
        JsonNode root = new ObjectMapper().readTree(generator.diagnose(USER_PROMPT));
        assertTrue(root.has("score"));
        int score = root.get("score").intValue();
        assertTrue(score >= 0 && score <= 100, "score in range: " + score);
        assertTrue(root.get("matchedSkills").isArray());
        assertTrue(root.get("missingSkills").isArray());
        assertEquals(5, root.get("suggestions").size());
        for (JsonNode sug : root.get("suggestions")) {
            assertTrue(sug.has("before") && !sug.get("before").asText().isBlank());
            assertTrue(sug.has("after") && !sug.get("after").asText().isBlank());
            assertTrue(sug.has("reason") && !sug.get("reason").asText().isBlank());
        }
        assertTrue(root.has("summary") && !root.get("summary").asText().isBlank());
    }

    @Test
    void matchedAndMissingSkillsReflectIntersection() throws Exception {
        JsonNode root = new ObjectMapper().readTree(generator.diagnose(USER_PROMPT));
        // JD 提到 MySQL/Redis；简历提到 MySQL，未提 Redis
        assertTrue(root.get("matchedSkills").toString().contains("MySQL"));
        assertTrue(root.get("missingSkills").toString().contains("Redis"));
        assertTrue(!root.get("matchedSkills").toString().contains("Redis"));
    }

    @Test
    void scoreHigherWhenMoreSkillsMatched() throws Exception {
        String strongResume = """
                【目标岗位】Java 后端开发
                【JD】需要 Java、MySQL、Redis、Spring Boot、MyBatis、Linux
                【简历】技能：Java、MySQL、Redis、Spring Boot、MyBatis、Linux，均有项目实践""";
        String weakResume = """
                【目标岗位】Java 后端开发
                【JD】需要 Java、MySQL、Redis、Spring Boot、MyBatis、Linux
                【简历】技能：Java""";
        int strong = new ObjectMapper().readTree(generator.diagnose(strongResume)).get("score").intValue();
        int weak = new ObjectMapper().readTree(generator.diagnose(weakResume)).get("score").intValue();
        assertTrue(strong > weak, "strong=" + strong + " weak=" + weak);
    }

    @Test
    void deterministicForSameInput() {
        assertEquals(generator.diagnose(USER_PROMPT), generator.diagnose(USER_PROMPT));
    }

    @Test
    void degradesGracefullyWithoutMarkers() throws Exception {
        JsonNode root = new ObjectMapper().readTree(generator.diagnose("没有任何标记的输入"));
        assertEquals(5, root.get("suggestions").size());
        assertTrue(root.get("score").intValue() >= 0);
    }

    @Test
    void emptyResumeStillValid() throws Exception {
        String prompt = """
                【目标岗位】Java 后端
                【JD】需要 Java、Redis
                【简历】（空）""";
        JsonNode root = new ObjectMapper().readTree(generator.diagnose(prompt));
        assertTrue(root.get("missingSkills").toString().contains("Java"));
        assertEquals(5, root.get("suggestions").size());
    }
}
