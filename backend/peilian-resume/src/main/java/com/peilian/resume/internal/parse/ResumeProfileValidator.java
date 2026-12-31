package com.peilian.resume.internal.parse;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Component;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * 简历结构化档案校验与规范化（parsed_json，schemaVersion=1，字段见 docs/03）。
 *
 * <p>AI 输出先经本校验器才会入库：必须是 JSON 对象、schemaVersion=1、name 非空字符串、各数组字段类型正确；
 * 未知字段丢弃，只保留白名单字段。不合法抛 {@link ResumeProfileInvalidException}（由处理器做一次修复重试）。
 * 注意：不做业务内容真实性判断（真实模型的质量评测在 W4）。
 */
@Component
public class ResumeProfileValidator {

    /** 规范化后 JSON 的最大字符数。 */
    private static final int MAX_JSON_CHARS = 200_000;

    private final ObjectMapper objectMapper;

    public ResumeProfileValidator(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /**
     * 校验并规范化 AI 输出的档案 JSON。
     *
     * @return 只含白名单字段的规范 JSON 字符串
     * @throws ResumeProfileInvalidException 输出不合法
     */
    public String validateAndNormalize(String raw) {
        String candidate = stripCodeFence(raw);
        if (candidate.isEmpty()) {
            throw new ResumeProfileInvalidException("输出为空");
        }
        JsonNode root;
        try {
            root = objectMapper.readTree(candidate);
        } catch (JsonProcessingException e) {
            throw new ResumeProfileInvalidException("不是合法 JSON", e);
        }
        if (root == null || !root.isObject()) {
            throw new ResumeProfileInvalidException("顶层必须是 JSON 对象");
        }

        JsonNode schemaVersion = root.get("schemaVersion");
        if (schemaVersion == null || !schemaVersion.isIntegralNumber() || schemaVersion.asInt() != 1) {
            throw new ResumeProfileInvalidException("schemaVersion 必须为 1");
        }

        ObjectNode out = objectMapper.createObjectNode();
        out.put("schemaVersion", 1);
        out.put("name", requireText(root.get("name"), "name", 1, 80));
        out.set("education", normalizeEducation(root.get("education")));
        out.set("skills", normalizeStringArray(root.get("skills"), "skills", 50, 60));
        out.set("projects", normalizeProjects(root.get("projects")));
        out.set("awards", normalizeStringArray(root.get("awards"), "awards", 20, 120));
        out.put("summary", optionalText(root.get("summary"), "summary", 300));

        String json;
        try {
            json = objectMapper.writeValueAsString(out);
        } catch (JsonProcessingException e) {
            throw new ResumeProfileInvalidException("档案序列化失败", e);
        }
        if (json.length() > MAX_JSON_CHARS) {
            throw new ResumeProfileInvalidException("档案内容过大");
        }
        return json;
    }

    // ---------- 字段规范化 ----------

    private ArrayNode normalizeEducation(JsonNode node) {
        ArrayNode array = objectMapper.createArrayNode();
        if (isAbsent(node)) {
            return array;
        }
        if (!node.isArray()) {
            throw new ResumeProfileInvalidException("education 必须是数组");
        }
        int count = 0;
        for (JsonNode item : node) {
            if (count >= 5) {
                break;
            }
            if (item == null || !item.isObject()) {
                throw new ResumeProfileInvalidException("education 元素必须是对象");
            }
            ObjectNode edu = objectMapper.createObjectNode();
            edu.put("school", requireText(item.get("school"), "education.school", 1, 100));
            edu.put("major", optionalText(item.get("major"), "education.major", 80));
            edu.put("degree", optionalText(item.get("degree"), "education.degree", 40));
            edu.put("start", optionalText(item.get("start"), "education.start", 30));
            edu.put("end", optionalText(item.get("end"), "education.end", 30));
            edu.put("gpa", optionalText(item.get("gpa"), "education.gpa", 20));
            edu.put("rank", optionalText(item.get("rank"), "education.rank", 30));
            array.add(edu);
            count++;
        }
        return array;
    }

    private ArrayNode normalizeProjects(JsonNode node) {
        ArrayNode array = objectMapper.createArrayNode();
        if (isAbsent(node)) {
            return array;
        }
        if (!node.isArray()) {
            throw new ResumeProfileInvalidException("projects 必须是数组");
        }
        int count = 0;
        for (JsonNode item : node) {
            if (count >= 10) {
                break;
            }
            if (item == null || !item.isObject()) {
                throw new ResumeProfileInvalidException("projects 元素必须是对象");
            }
            ObjectNode project = objectMapper.createObjectNode();
            project.put("name", requireText(item.get("name"), "projects.name", 1, 120));
            project.put("role", optionalText(item.get("role"), "projects.role", 40));
            project.set("tech", normalizeStringArray(item.get("tech"), "projects.tech", 20, 60));
            project.set("highlights", normalizeStringArray(item.get("highlights"), "projects.highlights", 8, 200));
            project.set("metrics", normalizeStringArray(item.get("metrics"), "projects.metrics", 5, 120));
            array.add(project);
            count++;
        }
        return array;
    }

    private ArrayNode normalizeStringArray(JsonNode node, String field, int maxItems, int maxItemLength) {
        ArrayNode array = objectMapper.createArrayNode();
        if (isAbsent(node)) {
            return array;
        }
        if (!node.isArray()) {
            throw new ResumeProfileInvalidException(field + " 必须是数组");
        }
        Set<String> seen = new LinkedHashSet<>();
        for (JsonNode item : node) {
            if (item == null || !item.isTextual()) {
                throw new ResumeProfileInvalidException(field + " 元素必须是字符串");
            }
            String value = item.asText().strip();
            if (value.isEmpty()) {
                continue;
            }
            if (value.length() > maxItemLength) {
                value = value.substring(0, maxItemLength);
            }
            if (seen.add(value)) {
                array.add(value);
                if (array.size() >= maxItems) {
                    break;
                }
            }
        }
        return array;
    }

    private static String requireText(JsonNode node, String field, int minLength, int maxLength) {
        if (node == null || !node.isTextual()) {
            throw new ResumeProfileInvalidException(field + " 必须是非空字符串");
        }
        String value = node.asText().strip();
        if (value.length() < minLength) {
            throw new ResumeProfileInvalidException(field + " 不能为空");
        }
        if (value.length() > maxLength) {
            throw new ResumeProfileInvalidException(field + " 超长");
        }
        return value;
    }

    private static String optionalText(JsonNode node, String field, int maxLength) {
        if (isAbsent(node)) {
            return "";
        }
        if (!node.isTextual()) {
            throw new ResumeProfileInvalidException(field + " 必须是字符串");
        }
        String value = node.asText().strip();
        if (value.length() > maxLength) {
            throw new ResumeProfileInvalidException(field + " 超长");
        }
        return value;
    }

    private static boolean isAbsent(JsonNode node) {
        return node == null || node.isNull() || node.isMissingNode();
    }

    /** 容错：模型偶尔把 JSON 包在 Markdown 代码块中。 */
    static String stripCodeFence(String raw) {
        if (raw == null) {
            return "";
        }
        String s = raw.strip();
        if (!s.startsWith("```")) {
            return s;
        }
        int firstLineEnd = s.indexOf('\n');
        if (firstLineEnd > 0) {
            s = s.substring(firstLineEnd + 1).strip();
        } else {
            s = s.substring(3).strip();
        }
        if (s.endsWith("```")) {
            s = s.substring(0, s.length() - 3).strip();
        }
        return s;
    }
}
