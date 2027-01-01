package com.peilian.resume.internal.diag;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 诊断 Prompt 装配器单测（W2-05）。
 */
class DiagnosisPromptAssemblerTest {

    @Test
    void containsAllMarkersAndTruncatedInputs() {
        String longJd = "JD".repeat(5000);
        String longResume = "简历".repeat(10000);
        DiagnosisPromptAssembler.AssembledPrompt prompt =
                DiagnosisPromptAssembler.assemble("Java 后端", longJd, longResume, 100, 200);
        assertTrue(prompt.userPrompt().contains(DiagnosisPromptAssembler.MARK_POSITION));
        assertTrue(prompt.userPrompt().contains(DiagnosisPromptAssembler.MARK_JD));
        assertTrue(prompt.userPrompt().contains(DiagnosisPromptAssembler.MARK_RESUME));
        assertTrue(prompt.userPrompt().length() < 400, "截断后 userPrompt 应远小于原文");
        assertTrue(prompt.userPrompt().contains("..."));
    }

    @Test
    void blankPositionFallsBackToDefault() {
        DiagnosisPromptAssembler.AssembledPrompt prompt =
                DiagnosisPromptAssembler.assemble(" ", null, "简历文本", 100, 100);
        assertTrue(prompt.userPrompt().contains("【目标岗位】Java 后端开发"));
    }

    @Test
    void systemPromptConstrainsJsonOutputAndFiveSuggestions() {
        DiagnosisPromptAssembler.AssembledPrompt prompt =
                DiagnosisPromptAssembler.assemble("Java 后端", "jd", "resume", 100, 100);
        assertTrue(prompt.systemPrompt().contains("JSON"));
        assertTrue(prompt.systemPrompt().contains("5"));
        assertFalse(prompt.systemPrompt().isBlank());
    }

    @Test
    void repairPromptAppendsProblemAndBadOutput() {
        DiagnosisPromptAssembler.AssembledPrompt original =
                DiagnosisPromptAssembler.assemble("Java 后端", "jd", "resume", 100, 100);
        DiagnosisPromptAssembler.AssembledPrompt repaired =
                DiagnosisPromptAssembler.repair(original, "上次输出", "suggestions 不是 5 条");
        assertTrue(repaired.systemPrompt().contains("不符合格式要求"));
        assertTrue(repaired.systemPrompt().contains("suggestions 不是 5 条"));
        assertTrue(repaired.userPrompt().contains("上次输出"));
        assertTrue(repaired.userPrompt().contains(original.userPrompt()));
    }

    @Test
    void abbreviateCollapsesWhitespaceAndHandlesNull() {
        assertEquals("", DiagnosisPromptAssembler.abbreviate(null, 10));
        assertEquals("a b c", DiagnosisPromptAssembler.abbreviate("a\n  b\t c", 10));
        assertTrue(DiagnosisPromptAssembler.abbreviate("x".repeat(20), 5).endsWith("..."));
    }
}
