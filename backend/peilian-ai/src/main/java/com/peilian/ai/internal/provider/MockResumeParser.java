package com.peilian.ai.internal.provider;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.peilian.ai.api.AiException;
import com.peilian.ai.api.AiScene;
import com.peilian.common.ErrorCode;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Mock 简历结构化抽取器（仅 MockProvider 使用，W1 演示与测试）。
 *
 * <p>按确定性规则从脱敏后的简历文本提取姓名、教育、技能、项目、奖项并生成摘要，输出符合
 * {@code parsed_json schemaVersion=1} 的 JSON。规则不追求语义完备，真实质量由 W3 接入真实模型承担；
 * 这里保证：任何输入都返回结构合法的 JSON、不抛异常、不访问外部资源。
 */
public final class MockResumeParser {

    private static final int MAX_LINES = 400;

    private static final Pattern NAME_LABEL = Pattern.compile(
            "(?:姓\\s*名|Name)\\s*[:：]\\s*([^\\s,，;；|/]{1,20})", Pattern.CASE_INSENSITIVE);
    private static final Set<String> NAME_STOP_WORDS = Set.of(
            "简历", "大学", "学院", "专业", "电话", "邮箱", "求职", "意向", "项目", "技能", "教育",
            "工作", "实习", "姓名", "个人", "信息", "联系", "经历", "背景", "特长");

    private static final Pattern SCHOOL = Pattern.compile(
            "([\\u4e00-\\u9fa5A-Za-z]{2,30}(?:大学|学院|学校|University|College))");
    private static final Pattern MAJOR_LABEL = Pattern.compile(
            "专\\s*业\\s*[:：]\\s*([^\\s,，;；|/]{2,30})");
    private static final Pattern GPA_PATTERN = Pattern.compile(
            "(?i)(?:GPA|绩点)\\s*[:：]?\\s*([0-9](?:\\.[0-9]+)?(?:\\s*/\\s*[0-9](?:\\.[0-9]+)?)?)");
    private static final Pattern RANK_PATTERN = Pattern.compile(
            "(?:排名|Rank)\\s*[:：]?\\s*([^\\s,，;；|]{1,15})", Pattern.CASE_INSENSITIVE);
    private static final Pattern YEAR_MONTH = Pattern.compile(
            "(20\\d{2})(?:\\s*[.\\-/年]\\s*(\\d{1,2})(?!\\d))?");
    private static final List<String> DEGREES = List.of("博士", "硕士", "本科", "学士", "大专", "研究生");
    private static final Set<String> EDUCATION_NOISE = Set.of(
            "gpa", "绩点", "排名", "rank", "学历", "时间", "期间", "就读", "统招", "全日制",
            "本科", "硕士", "博士", "学士", "大专", "研究生", "毕业", "在读");

    private static final Pattern PROJECT_HEADING = Pattern.compile(
            "^(项目经历|项目经验|项目实践|Projects?)\\s*[:：]?$", Pattern.CASE_INSENSITIVE);
    private static final Pattern SECTION_HEADING = Pattern.compile(
            "^(教育背景|教育经历|专业技能|技能特长|技能|工作经历|实习经历|校园经历|获奖情况|获奖经历|荣誉奖项|"
                    + "证书|自我评价|个人信息|求职意向|实践经历|科研经历|论文|发表论文)\\s*[:：]?$");
    private static final Pattern PROJECT_NAME_LABEL = Pattern.compile(
            "^(?:项目名称|项目)\\s*[:：]\\s*(.+)$");
    private static final Pattern ROLE_PATTERN = Pattern.compile(
            "(?:角\\s*色|担\\s*任|职责角色|Role)\\s*[:：]\\s*(.+)", Pattern.CASE_INSENSITIVE);
    private static final Set<String> PROJECT_META_PREFIXES = Set.of(
            "角色", "担任", "技术栈", "技术选型", "技术", "开发时间", "项目时间", "时间", "期间", "职责", "描述", "项目描述");
    private static final Pattern METRIC_PATTERN = Pattern.compile(
            "\\d+(?:\\.\\d+)?\\s*(?:%|％|ms|毫秒|秒|万|千|倍|QPS|TPS|并发|用户|次|条|个)", Pattern.CASE_INSENSITIVE);

    private static final Pattern AWARD_HEADING = Pattern.compile(
            "^(获奖情况|获奖经历|荣誉奖项|奖励情况|获奖|荣誉|证书情况|证书)\\s*[:：]?$");
    private static final Pattern AWARD_PATTERN = Pattern.compile(
            "奖|奖学金|荣誉|竞赛|证书|CET-?[46]|英语[四六]级|优秀学生|三好学生");

    /** 技能词典：展示名 + 匹配正则（按词边界避免误伤长单词内部）。 */
    private static final List<String[]> SKILL_DICTIONARY = List.of(
            new String[]{"Java", "(?i)(?<![A-Za-z0-9+#.])java(?![A-Za-z0-9+#.])"},
            new String[]{"Spring Boot", "(?i)spring\\s*boot"},
            new String[]{"Spring Cloud", "(?i)spring\\s*cloud"},
            new String[]{"Spring MVC", "(?i)spring\\s*mvc"},
            new String[]{"MySQL", "(?i)mysql"},
            new String[]{"Redis", "(?i)redis"},
            new String[]{"MyBatis", "(?i)mybatis"},
            new String[]{"Linux", "(?i)linux"},
            new String[]{"Docker", "(?i)docker"},
            new String[]{"Git", "(?i)(?<![A-Za-z0-9])git(?![A-Za-z0-9])"},
            new String[]{"Vue", "(?i)(?<![A-Za-z0-9])vue(?:\\.js|3|2)?(?![A-Za-z0-9])"},
            new String[]{"JavaScript", "(?i)javascript"},
            new String[]{"TypeScript", "(?i)typescript"},
            new String[]{"Python", "(?i)python"},
            new String[]{"C++", "(?i)(?<![A-Za-z0-9])c\\+\\+"},
            new String[]{"C#", "(?i)(?<![A-Za-z0-9])c#"},
            new String[]{"Go", "(?<![A-Za-z])Go(?![A-Za-z])"},
            new String[]{"Kotlin", "(?i)kotlin"},
            new String[]{"Kafka", "(?i)kafka"},
            new String[]{"RabbitMQ", "(?i)rabbitmq"},
            new String[]{"Elasticsearch", "(?i)elasticsearch"},
            new String[]{"JVM", "(?i)(?<![A-Za-z0-9])jvm(?![A-Za-z0-9])"},
            new String[]{"多线程", "多线程|并发编程"},
            new String[]{"微服务", "微服务"},
            new String[]{"Maven", "(?i)maven"},
            new String[]{"Nginx", "(?i)nginx"},
            new String[]{"Kubernetes", "(?i)kubernetes|k8s"},
            new String[]{"HTML", "(?i)html"},
            new String[]{"CSS", "(?i)css"},
            new String[]{"Node.js", "(?i)node\\.js"},
            new String[]{"SQL", "(?i)(?<![A-Za-z])sql(?![A-Za-z])"},
            new String[]{"Android", "(?i)android"}
    );

    private final ObjectMapper objectMapper;

    public MockResumeParser(ObjectMapper objectMapper) {
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
    }

    /** 解析简历文本为 schemaVersion=1 的 JSON 字符串。 */
    public String parse(String text) {
        String safe = text == null ? "" : text;
        List<String> lines = normalizeLines(safe);
        String name = extractName(lines);
        List<Map<String, Object>> education = extractEducation(lines);
        List<String> skills = extractSkills(safe);
        List<Map<String, Object>> projects = extractProjects(lines);
        List<String> awards = extractAwards(lines);
        String summary = buildSummary(name, education, skills, projects);

        Map<String, Object> root = new LinkedHashMap<>();
        root.put("schemaVersion", 1);
        root.put("name", name);
        root.put("education", education);
        root.put("skills", skills);
        root.put("projects", projects);
        root.put("awards", awards);
        root.put("summary", summary);
        try {
            return objectMapper.writeValueAsString(root);
        } catch (JsonProcessingException e) {
            throw new AiException(ErrorCode.AI_OUTPUT_INVALID, "Mock 简历档案序列化失败", e);
        }
    }

    // ---------- 文本准备 ----------

    private static List<String> normalizeLines(String text) {
        String[] raw = text.replace("\r\n", "\n").replace('\r', '\n').split("\n");
        List<String> lines = new ArrayList<>();
        for (String line : raw) {
            String s = line.strip();
            if (!s.isEmpty()) {
                lines.add(s);
                if (lines.size() >= MAX_LINES) {
                    break;
                }
            }
        }
        return lines;
    }

    private static String extractName(List<String> lines) {
        for (String line : lines) {
            Matcher m = NAME_LABEL.matcher(line);
            if (m.find()) {
                String n = m.group(1).strip();
                if (!n.isEmpty()) {
                    return cut(n, 40);
                }
            }
        }
        for (int i = 0; i < Math.min(3, lines.size()); i++) {
            String line = lines.get(i);
            if (line.length() >= 2 && line.length() <= 20
                    && line.chars().noneMatch(Character::isDigit)
                    && line.indexOf('@') < 0
                    && !containsAny(line, Set.of("、", ",", "，", ";", "；", "/", "|"))
                    && !containsAny(line, NAME_STOP_WORDS)) {
                return line;
            }
        }
        return "候选人";
    }

    // ---------- 教育 ----------

    private static List<Map<String, Object>> extractEducation(List<String> lines) {
        List<Map<String, Object>> result = new ArrayList<>();
        for (String line : lines) {
            if (result.size() >= 3) {
                break;
            }
            Matcher sm = SCHOOL.matcher(line);
            if (!sm.find()) {
                continue;
            }
            String school = sm.group(1);
            String degree = firstContained(line, DEGREES);
            String major = extractMajor(line, school, degree);
            String gpa = matchGroup(GPA_PATTERN, line);
            String rank = matchGroup(RANK_PATTERN, line);
            List<String> dates = extractDates(line);
            String start = dates.size() > 0 ? dates.get(0) : "";
            String end = dates.size() > 1 ? dates.get(1) : "";

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("school", cut(school, 100));
            item.put("major", cut(major, 80));
            item.put("degree", cut(degree, 40));
            item.put("start", start);
            item.put("end", end);
            item.put("gpa", cut(gpa, 20));
            item.put("rank", cut(rank, 30));
            result.add(item);
        }
        return result;
    }

    private static String extractMajor(String line, String school, String degree) {
        Matcher mm = MAJOR_LABEL.matcher(line);
        if (mm.find()) {
            return mm.group(1).strip();
        }
        String rest = line.replace(school, " ");
        if (!degree.isEmpty()) {
            rest = rest.replace(degree, " ");
        }
        for (String token : rest.split("[\\s,，;；|/()（）\\[\\]【】]+")) {
            String t = token.strip();
            if (t.length() < 2 || t.length() > 30) {
                continue;
            }
            if (t.chars().anyMatch(Character::isDigit)) {
                continue;
            }
            if (EDUCATION_NOISE.contains(t.toLowerCase())) {
                continue;
            }
            if (containsAny(t, Set.of("大学", "学院", "学校", "GPA", "绩点", "排名", "学历"))) {
                continue;
            }
            return t;
        }
        return "";
    }

    private static List<String> extractDates(String line) {
        List<String> dates = new ArrayList<>();
        Matcher ym = YEAR_MONTH.matcher(line);
        while (ym.find()) {
            String year = ym.group(1);
            String month = ym.group(2);
            if (month != null) {
                int mo = Integer.parseInt(month);
                if (mo >= 1 && mo <= 12) {
                    dates.add(year + "-" + String.format("%02d", mo));
                } else {
                    dates.add(year);
                }
            } else {
                dates.add(year);
            }
            if (dates.size() >= 4) {
                break;
            }
        }
        return dates;
    }

    // ---------- 技能 ----------

    static List<String> extractSkills(String text) {
        List<String> skills = new ArrayList<>();
        if (text == null || text.isBlank()) {
            return skills;
        }
        for (String[] entry : SKILL_DICTIONARY) {
            if (skills.size() >= 30) {
                break;
            }
            if (Pattern.compile(entry[1]).matcher(text).find()) {
                skills.add(entry[0]);
            }
        }
        return skills;
    }

    // ---------- 项目 ----------

    private static List<Map<String, Object>> extractProjects(List<String> lines) {
        int heading = -1;
        for (int i = 0; i < lines.size(); i++) {
            if (PROJECT_HEADING.matcher(lines.get(i)).matches()) {
                heading = i;
                break;
            }
        }
        if (heading < 0) {
            return List.of();
        }
        List<String> section = new ArrayList<>();
        for (int i = heading + 1; i < lines.size(); i++) {
            String line = lines.get(i);
            if (SECTION_HEADING.matcher(line).matches()) {
                break;
            }
            section.add(line);
        }
        if (section.isEmpty()) {
            return List.of();
        }

        String name = "";
        String role = "";
        int nameIdx = -1;
        for (int i = 0; i < section.size(); i++) {
            String line = section.get(i);
            Matcher nm = PROJECT_NAME_LABEL.matcher(line);
            if (nm.matches()) {
                name = stripBullet(nm.group(1));
                nameIdx = i;
                break;
            }
            if (isProjectMeta(line)) {
                continue;
            }
            // 跳过只有时间/数字的行
            if (line.chars().anyMatch(Character::isDigit) && line.length() <= 24
                    && !line.matches(".*[\\u4e00-\\u9fa5A-Za-z]{2,}.*")) {
                continue;
            }
            name = stripBullet(line);
            nameIdx = i;
            break;
        }
        if (name.isEmpty()) {
            name = "项目经历";
        }

        List<String> highlights = new ArrayList<>();
        List<String> metrics = new ArrayList<>();
        for (int i = 0; i < section.size(); i++) {
            String line = section.get(i);
            Matcher rm = ROLE_PATTERN.matcher(line);
            if (rm.find()) {
                if (role.isEmpty()) {
                    role = cut(rm.group(1).strip(), 40);
                }
                continue;
            }
            if (i == nameIdx || PROJECT_NAME_LABEL.matcher(line).matches()) {
                continue;
            }
            String cleaned = stripBullet(line);
            if (cleaned.isEmpty() || isProjectMeta(line) || cleaned.equals(name)) {
                continue;
            }
            if (highlights.size() < 4 && cleaned.length() >= 2) {
                highlights.add(cut(cleaned, 150));
            }
            if (metrics.size() < 3 && METRIC_PATTERN.matcher(cleaned).find()) {
                metrics.add(cut(cleaned, 120));
            }
        }

        Map<String, Object> project = new LinkedHashMap<>();
        project.put("name", cut(name, 120));
        project.put("role", role);
        project.put("tech", extractSkills(String.join("\n", section)));
        project.put("highlights", highlights);
        project.put("metrics", metrics);
        List<Map<String, Object>> projects = new ArrayList<>();
        projects.add(project);
        return projects;
    }

    private static boolean isProjectMeta(String line) {
        String s = stripBullet(line);
        for (String prefix : PROJECT_META_PREFIXES) {
            if (s.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    // ---------- 奖项 ----------

    private static List<String> extractAwards(List<String> lines) {
        Set<String> awards = new LinkedHashSet<>();
        for (String line : lines) {
            if (awards.size() >= 5) {
                break;
            }
            String s = stripBullet(line);
            if (s.isEmpty() || AWARD_HEADING.matcher(s).matches()) {
                continue;
            }
            if (AWARD_PATTERN.matcher(s).find() && s.length() >= 2 && s.length() <= 100) {
                awards.add(s);
            }
        }
        return new ArrayList<>(awards);
    }

    // ---------- 摘要 ----------

    private static String buildSummary(String name, List<Map<String, Object>> education,
                                       List<String> skills, List<Map<String, Object>> projects) {
        StringBuilder sb = new StringBuilder(name);
        if (!education.isEmpty()) {
            Map<String, Object> e = education.get(0);
            String edu = joinNonEmpty(" ", asText(e.get("school")), asText(e.get("major")), asText(e.get("degree")));
            if (!edu.isEmpty()) {
                sb.append("，").append(edu);
            }
        }
        if (!skills.isEmpty()) {
            List<String> top = skills.subList(0, Math.min(6, skills.size()));
            sb.append("，掌握 ").append(String.join("、", top));
        }
        if (!projects.isEmpty()) {
            sb.append("，有 ").append(projects.size()).append(" 段项目经历");
        }
        if (sb.length() == name.length()) {
            return "简历信息有限，建议补充教育、技能与项目经历。";
        }
        return cut(sb.append("。").toString(), 200);
    }

    // ---------- 小工具 ----------

    private static String matchGroup(Pattern pattern, String line) {
        Matcher m = pattern.matcher(line);
        if (m.find()) {
            return m.group(1).strip();
        }
        return "";
    }

    private static String firstContained(String line, List<String> candidates) {
        for (String c : candidates) {
            if (line.contains(c)) {
                return c;
            }
        }
        return "";
    }

    private static boolean containsAny(String s, Set<String> tokens) {
        for (String t : tokens) {
            if (s.contains(t)) {
                return true;
            }
        }
        return false;
    }

    private static String stripBullet(String line) {
        String s = line.strip();
        s = s.replaceFirst("^[-•·*●○▪◦]+\\s*", "");
        s = s.replaceFirst("^\\d+[.、)）]\\s*", "");
        return s.strip();
    }

    private static String asText(Object o) {
        return o == null ? "" : String.valueOf(o);
    }

    private static String joinNonEmpty(String delimiter, String... parts) {
        List<String> list = new ArrayList<>();
        for (String p : parts) {
            if (p != null && !p.isBlank()) {
                list.add(p.strip());
            }
        }
        return String.join(delimiter, list);
    }

    private static String cut(String s, int max) {
        if (s == null) {
            return "";
        }
        String v = s.strip();
        return v.length() <= max ? v : v.substring(0, max);
    }
}
