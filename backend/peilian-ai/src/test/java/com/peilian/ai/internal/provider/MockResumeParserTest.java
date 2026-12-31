package com.peilian.ai.internal.provider;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MockResumeParserTest {

    private static final String SAMPLE = """
            陈伟国
            电话：138****5678    邮箱：chen***@example.com
            教育背景
            广东工业大学 计算机科学与技术 本科 2023-09 - 2027-06 GPA 4.08 排名前5%
            专业技能
            Java、Spring Boot、MySQL、Redis、Docker、Git
            项目经历
            春招陪练 AI 模拟面试平台
            角色：后端
            基于 Spring Boot + MySQL + Redis 实现 SSE 流式追问，接口 P95 从 800ms 降到 120ms，支持 1000 并发
            主导 Redis Stream 异步任务与死信重试，投递可靠性显著提升
            获奖情况
            蓝桥杯省赛二等奖
            """;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final MockResumeParser parser = new MockResumeParser(objectMapper);

    private JsonNode parse(String text) throws Exception {
        return objectMapper.readTree(parser.parse(text));
    }

    private static List<String> texts(JsonNode array) {
        List<String> list = new ArrayList<>();
        array.forEach(n -> list.add(n.asText()));
        return list;
    }

    @Test
    void parseExtractsStructuredProfile() throws Exception {
        JsonNode root = parse(SAMPLE);

        assertEquals(Set.of("schemaVersion", "name", "education", "skills", "projects", "awards", "summary"),
                fieldNames(root));
        assertEquals(1, root.get("schemaVersion").asInt());
        assertEquals("陈伟国", root.get("name").asText());

        JsonNode education = root.get("education");
        assertEquals(1, education.size());
        JsonNode edu = education.get(0);
        assertEquals("广东工业大学", edu.get("school").asText());
        assertEquals("计算机科学与技术", edu.get("major").asText());
        assertEquals("本科", edu.get("degree").asText());
        assertEquals("2023-09", edu.get("start").asText());
        assertEquals("2027-06", edu.get("end").asText());
        assertEquals("4.08", edu.get("gpa").asText());
        assertEquals("前5%", edu.get("rank").asText());

        List<String> skills = texts(root.get("skills"));
        assertTrue(skills.containsAll(List.of("Java", "Spring Boot", "MySQL", "Redis", "Docker", "Git")), skills.toString());
        // 同义词/重复出现不重复入列
        assertEquals(new HashSet<>(skills).size(), skills.size());
        // 词典外的 "SQL" 不应因 MySQL 被误判
        assertFalse(skills.contains("SQL"), skills.toString());

        JsonNode projects = root.get("projects");
        assertEquals(1, projects.size());
        JsonNode project = projects.get(0);
        assertEquals("春招陪练 AI 模拟面试平台", project.get("name").asText());
        assertEquals("后端", project.get("role").asText());
        List<String> tech = texts(project.get("tech"));
        assertTrue(tech.containsAll(List.of("Spring Boot", "MySQL", "Redis")), tech.toString());
        List<String> highlights = texts(project.get("highlights"));
        assertEquals(2, highlights.size(), highlights.toString());
        assertTrue(highlights.get(0).contains("SSE"), highlights.toString());
        List<String> metrics = texts(project.get("metrics"));
        assertEquals(1, metrics.size(), metrics.toString());
        assertTrue(metrics.get(0).contains("800ms"), metrics.toString());

        List<String> awards = texts(root.get("awards"));
        assertTrue(awards.contains("蓝桥杯省赛二等奖"), awards.toString());
        assertFalse(awards.contains("获奖情况"), awards.toString());

        String summary = root.get("summary").asText();
        assertTrue(summary.startsWith("陈伟国"), summary);
        assertTrue(summary.contains("广东工业大学"), summary);
        assertTrue(summary.endsWith("。"), summary);
        assertTrue(summary.length() <= 200, "summary too long: " + summary.length());
    }

    @Test
    void parseEmptyTextReturnsValidDefaultProfile() throws Exception {
        JsonNode root = parse("");

        assertEquals(1, root.get("schemaVersion").asInt());
        assertEquals("候选人", root.get("name").asText());
        assertEquals(0, root.get("education").size());
        assertEquals(0, root.get("skills").size());
        assertEquals(0, root.get("projects").size());
        assertEquals(0, root.get("awards").size());
        assertFalse(root.get("summary").asText().isBlank());
    }

    @Test
    void parseLabeledNameAndFallbackName() throws Exception {
        assertEquals("张三", parse("姓 名：张三\n电话：13800000000\nJava").get("name").asText());
        JsonNode fallback = parse("我是一名热爱技术并且希望在贵公司长期发展的后端开发工程师候选人\nJava、MySQL");
        assertEquals("候选人", fallback.get("name").asText());
        assertTrue(texts(fallback.get("skills")).containsAll(List.of("Java", "MySQL")));
    }

    @Test
    void parseWithoutProjectSectionReturnsEmptyProjects() throws Exception {
        JsonNode root = parse("李四\nJava、Spring Boot、Redis\n教育背景\n华南理工大学 软件工程 本科 2022-09 - 2026-06");
        assertEquals("李四", root.get("name").asText());
        assertEquals(0, root.get("projects").size());
        assertEquals(0, root.get("awards").size());
        assertEquals("华南理工大学", root.get("education").get(0).get("school").asText());
    }

    @Test
    void parseLargeNoisyTextStillReturnsValidJsonWithinLimits() throws Exception {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 800; i++) {
            sb.append("第").append(i).append("行：负责后端开发与接口联调，使用 Java / MySQL，包含数字 2025 与符号 ###@@@\n");
        }
        JsonNode root = parse(sb.toString());
        assertEquals(1, root.get("schemaVersion").asInt());
        assertFalse(root.get("name").asText().isBlank());
        assertTrue(root.get("skills").toString().contains("Java"));
        assertTrue(root.get("summary").asText().length() <= 200);
        assertTrue(root.get("awards").size() <= 5);
    }

    @Test
    void parseIsDeterministic() {
        assertEquals(parser.parse(SAMPLE), parser.parse(SAMPLE));
    }

    private static Set<String> fieldNames(JsonNode node) {
        Set<String> names = new HashSet<>();
        node.fieldNames().forEachRemaining(names::add);
        return names;
    }
}
