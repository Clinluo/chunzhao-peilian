package com.peilian.resume.internal.parse;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ResumeProfileValidatorTest {

    private static final String VALID = """
            {
              "schemaVersion": 1,
              "name": " 陈伟国 ",
              "education": [
                {"school": "广东工业大学", "major": "计算机科学与技术", "degree": "本科",
                 "start": "2023-09", "end": "2027-06", "gpa": "4.08", "rank": "前5%"}
              ],
              "skills": [" Java ", "Spring Boot", "Java", "", "MySQL"],
              "projects": [
                {"name": "春招陪练", "role": "后端", "tech": ["Spring Boot", "Redis"],
                 "highlights": ["实现 SSE 流式追问"], "metrics": ["P95 120ms"]}
              ],
              "awards": ["蓝桥杯省赛二等奖"],
              "summary": "计算机专业本科生",
              "unexpectedField": "应被丢弃",
              "extra": 123
            }
            """;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final ResumeProfileValidator validator = new ResumeProfileValidator(objectMapper);

    @Test
    void validProfileIsNormalizedAndWhitelisted() throws Exception {
        String json = validator.validateAndNormalize(VALID);
        JsonNode root = objectMapper.readTree(json);

        assertEquals(1, root.get("schemaVersion").asInt());
        assertEquals("陈伟国", root.get("name").asText());
        JsonNode edu = root.get("education").get(0);
        assertEquals("广东工业大学", edu.get("school").asText());
        assertEquals("4.08", edu.get("gpa").asText());
        // 去空白、去重、去空串（Java 重复与空串各去一条）
        assertEquals(3, root.get("skills").size());
        assertEquals("Java", root.get("skills").get(0).asText());
        assertEquals("MySQL", root.get("skills").get(2).asText());
        JsonNode project = root.get("projects").get(0);
        assertEquals("春招陪练", project.get("name").asText());
        assertEquals("Redis", project.get("tech").get(1).asText());
        assertEquals("蓝桥杯省赛二等奖", root.get("awards").get(0).asText());
        assertEquals("计算机专业本科生", root.get("summary").asText());
        // 白名单字段之外的字段被丢弃
        assertFalse(root.has("unexpectedField"));
        assertFalse(root.has("extra"));
    }

    @Test
    void markdownCodeFenceIsTolerated() throws Exception {
        String fenced = "```json\n" + VALID + "\n```";

        JsonNode root = objectMapper.readTree(validator.validateAndNormalize(fenced));

        assertEquals("陈伟国", root.get("name").asText());
    }

    @Test
    void missingSchemaVersionOrWrongVersionRejected() {
        ResumeProfileInvalidException missing = assertThrows(ResumeProfileInvalidException.class,
                () -> validator.validateAndNormalize("{\"name\":\"陈伟国\"}"));
        assertTrue(missing.getMessage().contains("schemaVersion"), missing.getMessage());

        ResumeProfileInvalidException wrong = assertThrows(ResumeProfileInvalidException.class,
                () -> validator.validateAndNormalize("{\"schemaVersion\":2,\"name\":\"陈伟国\"}"));
        assertTrue(wrong.getMessage().contains("schemaVersion"), wrong.getMessage());
    }

    @Test
    void notJsonOrNotObjectRejected() {
        assertThrows(ResumeProfileInvalidException.class, () -> validator.validateAndNormalize("这不是 JSON"));
        assertThrows(ResumeProfileInvalidException.class, () -> validator.validateAndNormalize("[1,2,3]"));
        assertThrows(ResumeProfileInvalidException.class, () -> validator.validateAndNormalize("   "));
        assertThrows(ResumeProfileInvalidException.class, () -> validator.validateAndNormalize(null));
    }

    @Test
    void nameRequiredAndMustBeText() {
        assertThrows(ResumeProfileInvalidException.class,
                () -> validator.validateAndNormalize("{\"schemaVersion\":1,\"name\":\"  \"}"));
        assertThrows(ResumeProfileInvalidException.class,
                () -> validator.validateAndNormalize("{\"schemaVersion\":1,\"name\":123}"));
        assertThrows(ResumeProfileInvalidException.class,
                () -> validator.validateAndNormalize("{\"schemaVersion\":1,\"name\":\"" + "a".repeat(81) + "\"}"));
    }

    @Test
    void wrongFieldTypesRejected() {
        assertThrows(ResumeProfileInvalidException.class, () -> validator.validateAndNormalize(
                "{\"schemaVersion\":1,\"name\":\"陈\",\"skills\":\"Java\"}"));
        assertThrows(ResumeProfileInvalidException.class, () -> validator.validateAndNormalize(
                "{\"schemaVersion\":1,\"name\":\"陈\",\"skills\":[\"Java\",1]}"));
        assertThrows(ResumeProfileInvalidException.class, () -> validator.validateAndNormalize(
                "{\"schemaVersion\":1,\"name\":\"陈\",\"education\":{}}"));
        assertThrows(ResumeProfileInvalidException.class, () -> validator.validateAndNormalize(
                "{\"schemaVersion\":1,\"name\":\"陈\",\"projects\":[{\"role\":\"后端\"}]}"));
        assertThrows(ResumeProfileInvalidException.class, () -> validator.validateAndNormalize(
                "{\"schemaVersion\":1,\"name\":\"陈\",\"summary\":42}"));
    }

    @Test
    void optionalArraysDefaultToEmptyAndSummaryDefaultsToEmptyString() throws Exception {
        JsonNode root = objectMapper.readTree(
                validator.validateAndNormalize("{\"schemaVersion\":1,\"name\":\"陈伟国\"}"));
        assertEquals(0, root.get("education").size());
        assertEquals(0, root.get("skills").size());
        assertEquals(0, root.get("projects").size());
        assertEquals(0, root.get("awards").size());
        assertEquals("", root.get("summary").asText());
    }

    @Test
    void largeCollectionsAreCapped() throws Exception {
        StringBuilder skills = new StringBuilder();
        for (int i = 0; i < 80; i++) {
            if (i > 0) {
                skills.append(',');
            }
            skills.append("\"skill-").append(i).append("\"");
        }
        String raw = "{\"schemaVersion\":1,\"name\":\"陈\",\"skills\":[" + skills + "]}";
        JsonNode root = objectMapper.readTree(validator.validateAndNormalize(raw));
        assertEquals(50, root.get("skills").size());
    }
}
