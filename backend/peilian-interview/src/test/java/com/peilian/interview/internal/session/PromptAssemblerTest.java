package com.peilian.interview.internal.session;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 出题 Prompt 装配器单测（W2-04）：分区完整、截断、null 兜底、无残留占位符。
 */
class PromptAssemblerTest {

    @Test
    void systemPromptContainsRoleRulesAndOutputFormat() {
        PromptAssembler.AssembledPrompt p = PromptAssembler.forFirstQuestion(
                "Java 后端开发", "NORMAL", "负责电商订单系统", "熟悉 Spring 与 MySQL",
                List.of("什么是索引下推？"));
        assertTrue(p.systemPrompt().contains("面试官"));
        assertTrue(p.systemPrompt().contains("JSON"));
        assertTrue(p.systemPrompt().contains("EASY"));
        assertTrue(p.systemPrompt().contains("HARD"));
        assertTrue(p.systemPrompt().contains("不要照抄"));
    }

    @Test
    void userPromptContainsAllSections() {
        PromptAssembler.AssembledPrompt p = PromptAssembler.forFirstQuestion(
                "Java 后端（校招）", "HARD", "负责支付网关的稳定性建设",
                "本科 华南理工；项目：缓存一致性改造", List.of("缓存穿透怎么解决？", "Redis 持久化方案对比"));
        assertTrue(p.userPrompt().contains("【目标岗位】Java 后端（校招）"));
        assertTrue(p.userPrompt().contains("【难度】HARD"));
        assertTrue(p.userPrompt().contains("【简历摘要】本科 华南理工"));
        assertTrue(p.userPrompt().contains("【JD 摘要】负责支付网关"));
        assertTrue(p.userPrompt().contains("1. 缓存穿透怎么解决？"));
        assertTrue(p.userPrompt().contains("2. Redis 持久化方案对比"));
    }

    @Test
    void longInputsTruncated() {
        String longResume = "经历".repeat(800); // 1600 字
        String longJd = "职责".repeat(600);     // 1200 字
        PromptAssembler.AssembledPrompt p = PromptAssembler.forFirstQuestion(
                "Java 后端", "NORMAL", longJd, longResume, List.of("题干"));
        assertTrue(p.userPrompt().contains("…"), "超长内容应截断加省略号");
        assertFalse(p.userPrompt().contains("经历".repeat(500)), "简历摘要不应完整放入");
    }

    @Test
    void nullAndBlankInputsFallback() {
        PromptAssembler.AssembledPrompt p = PromptAssembler.forFirstQuestion(
                null, null, null, null, null);
        assertTrue(p.userPrompt().contains("【目标岗位】Java 后端开发"));
        assertTrue(p.userPrompt().contains("【难度】NORMAL"));
        assertTrue(p.userPrompt().contains("【简历摘要】无"));
        assertTrue(p.userPrompt().contains("【JD 摘要】无"));
        assertTrue(p.userPrompt().contains("【参考题目（仅作选题与风格参考）】无"));
        assertFalse(PromptAssembler.containsPlaceholder(p));
    }

    @Test
    void candidatesLimitedToFive() {
        List<String> stems = new java.util.ArrayList<>();
        for (int i = 1; i <= 8; i++) {
            stems.add("题目" + i);
        }
        PromptAssembler.AssembledPrompt p = PromptAssembler.forFirstQuestion(
                "Java 后端", "NORMAL", "jd", "简历", stems);
        assertTrue(p.userPrompt().contains("5. 题目5"));
        assertFalse(p.userPrompt().contains("6. 题目6"), "候选题最多 5 条");
    }

    @Test
    void placeholderDetection() {
        PromptAssembler.AssembledPrompt p = PromptAssembler.forFirstQuestion(
                "Java", "NORMAL", "{{jdText}}", "简历", List.of("题干"));
        assertTrue(PromptAssembler.containsPlaceholder(p), "变量未替换应被检出");
    }
}
