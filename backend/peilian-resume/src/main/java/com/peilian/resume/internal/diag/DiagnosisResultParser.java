package com.peilian.resume.internal.diag;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 诊断结果解析与 Schema 校验（W2-05）。
 *
 * <p>从模型输出中提取首个平衡的 JSON 对象（容忍 ```json 代码块包裹、前后缀说明文字），
 * 并按 docs/03 3.2 校验：
 * <ul>
 *   <li>score 必须是 0-100 整数；</li>
 *   <li>matchedSkills / missingSkills 必须是字符串数组（可空，规范化为非空列表）；</li>
 *   <li>suggestions 必须是恰好 {@value DiagnosisResult#REQUIRED_SUGGESTIONS} 条，
 *       每条含非空 before / after / reason 字符串；</li>
 *   <li>summary 必须是非空字符串。</li>
 * </ul>
 * 任一不满足返回 empty（由调用方决定修复重试或置 FAILED）。
 */
public final class DiagnosisResultParser {

    /** 提取首个 {...} JSON 片段（贪心平衡扫描，避免正则跨对象误配）。 */
    private static final Pattern JSON_START = Pattern.compile("\\{");

    private final ObjectMapper objectMapper;

    public DiagnosisResultParser(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /**
     * 解析并校验模型输出。
     *
     * @return 合规结果；无法提取 JSON 或校验失败返回 empty
     */
    public java.util.Optional<DiagnosisResult> parse(String content) {
        if (content == null || content.isBlank()) {
            return java.util.Optional.empty();
        }
        String json = extractFirstJsonObject(content);
        if (json == null) {
            return java.util.Optional.empty();
        }
        try {
            JsonNode root = objectMapper.readTree(json);
            Integer score = readScore(root);
            List<String> matched = readStringArray(root, "matchedSkills", 30);
            List<String> missing = readStringArray(root, "missingSkills", 30);
            List<DiagnosisResult.Suggestion> suggestions = readSuggestions(root);
            String summary = readNonBlankText(root, "summary", 500);
            if (score == null || suggestions == null || summary == null) {
                return java.util.Optional.empty();
            }
            return java.util.Optional.of(new DiagnosisResult(score, matched, missing, suggestions, summary));
        } catch (Exception e) {
            return java.util.Optional.empty();
        }
    }

    /**
     * 扫描文本中首个括号平衡的 JSON 对象（忽略字符串字面量内的括号）。
     */
    String extractFirstJsonObject(String text) {
        Matcher start = JSON_START.matcher(text);
        while (start.find()) {
            int begin = start.start();
            int depth = 0;
            boolean inString = false;
            boolean escaped = false;
            for (int i = begin; i < text.length(); i++) {
                char c = text.charAt(i);
                if (escaped) {
                    escaped = false;
                    continue;
                }
                if (c == '\\' && inString) {
                    escaped = true;
                    continue;
                }
                if (c == '"') {
                    inString = !inString;
                    continue;
                }
                if (inString) {
                    continue;
                }
                if (c == '{') {
                    depth++;
                } else if (c == '}') {
                    depth--;
                    if (depth == 0) {
                        return text.substring(begin, i + 1);
                    }
                }
            }
            // 该起始括号无法闭合，尝试下一个 {
        }
        return null;
    }

    private Integer readScore(JsonNode root) {
        JsonNode node = root.get("score");
        if (node == null || !node.canConvertToInt() || node.isFloatingPointNumber()) {
            return null;
        }
        int value = node.intValue();
        return value >= 0 && value <= 100 ? value : null;
    }

    private List<String> readStringArray(JsonNode root, String field, int maxItems) {
        JsonNode node = root.get(field);
        if (node == null) {
            return List.of();
        }
        if (!node.isArray()) {
            return null;
        }
        List<String> items = new ArrayList<>();
        for (JsonNode item : node) {
            if (!item.isTextual() || item.asText().isBlank()) {
                return null;
            }
            items.add(item.asText().trim());
            if (items.size() > maxItems) {
                return null;
            }
        }
        return items;
    }

    private List<DiagnosisResult.Suggestion> readSuggestions(JsonNode root) {
        JsonNode node = root.get("suggestions");
        if (node == null || !node.isArray()
                || node.size() != DiagnosisResult.REQUIRED_SUGGESTIONS) {
            return null;
        }
        List<DiagnosisResult.Suggestion> list = new ArrayList<>();
        for (JsonNode item : node) {
            String before = readNonBlankText(item, "before", 300);
            String after = readNonBlankText(item, "after", 600);
            String reason = readNonBlankText(item, "reason", 300);
            if (before == null || after == null || reason == null) {
                return null;
            }
            list.add(new DiagnosisResult.Suggestion(before, after, reason));
        }
        return list;
    }

    private String readNonBlankText(JsonNode node, String field, int maxLen) {
        JsonNode value = node.get(field);
        if (value == null || !value.isTextual() || value.asText().isBlank()) {
            return null;
        }
        String text = value.asText().trim();
        return text.length() <= maxLen ? text : null;
    }
}
