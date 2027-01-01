package com.peilian.resume.internal.parse;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.peilian.ai.api.AiException;
import com.peilian.ai.api.AiGateway;
import com.peilian.ai.api.AiScene;
import com.peilian.ai.api.ChatCommand;
import com.peilian.ai.api.ChatResult;
import com.peilian.common.ErrorCode;
import com.peilian.common.TraceIdHolder;
import com.peilian.common.task.TaskQueue;
import com.peilian.resume.internal.config.ResumeParseProperties;
import com.peilian.resume.internal.entity.Resume;
import com.peilian.resume.internal.mapper.ResumeMapper;
import com.peilian.resume.internal.storage.FileStorage;
import com.peilian.resume.internal.storage.StorageException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ResumeParseProcessorTest {

    private static final long UID = 7L;
    private static final long RID = 100L;
    private static final String STORAGE_KEY = "7/abc.pdf";
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final Clock FIXED = Clock.fixed(Instant.parse("2026-12-31T02:00:00Z"), ZONE);
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 31, 10, 0);
    private static final String VALID_JSON = """
            {"schemaVersion":1,"name":"陈伟国","education":[],"skills":["Java","Spring Boot"],
             "projects":[{"name":"春招陪练","role":"后端","tech":["Java"],"highlights":["SSE 流式追问"],"metrics":["P95 120ms"]}],
             "awards":[],"summary":"计算机专业本科生"}
            """;

    @Mock
    private ResumeMapper resumeMapper;
    @Mock
    private FileStorage fileStorage;
    @Mock
    private DocumentTextExtractor textExtractor;
    @Mock
    private AiGateway aiGateway;
    @Mock
    private TaskQueue taskQueue;

    private ResumeParseProperties properties;
    private ResumeProfileValidator validator;
    private ResumeParseProcessor processor;

    @BeforeEach
    void setUp() {
        properties = new ResumeParseProperties();
        validator = new ResumeProfileValidator(new ObjectMapper());
        processor = new ResumeParseProcessor(resumeMapper, fileStorage, textExtractor, validator,
                aiGateway, taskQueue, properties, FIXED);
    }

    // ---------- helpers ----------

    private static Resume resume(String status, LocalDateTime deletedAt) {
        Resume r = new Resume();
        r.setId(RID);
        r.setUserId(UID);
        r.setFileName("我的简历.pdf");
        r.setStorageKey(STORAGE_KEY);
        r.setParseStatus(status);
        r.setDeletedAt(deletedAt);
        return r;
    }

    private static String longResumeText() {
        StringBuilder sb = new StringBuilder("陈伟国 电话 13812345678 邮箱 chenwei@example.com\n");
        while (sb.length() < 240) {
            sb.append("Java Spring Boot MySQL Redis 项目开发经历。\n");
        }
        return sb.toString();
    }

    private void stubPendingWithText(String text) {
        when(resumeMapper.selectById(RID)).thenReturn(resume(Resume.STATUS_PENDING, null));
        when(resumeMapper.markParsing(eq(RID), any())).thenReturn(1);
        when(fileStorage.load(STORAGE_KEY)).thenReturn(new byte[]{1, 2, 3});
        when(textExtractor.extract(any(), eq("pdf"))).thenReturn(text);
    }

    private static ChatResult result(String content) {
        return new ChatResult(content, "mock", "mock-resume-v1", 100, 50, 0L, 12L, null, false);
    }

    private static Map<String, String> payload(int attempt) {
        return Map.of(ResumeParseQueue.FIELD_RESUME_ID, String.valueOf(RID),
                ResumeParseQueue.FIELD_ATTEMPT, String.valueOf(attempt));
    }

    // ---------- success ----------

    @Test
    void parsesPendingResumeMasksPiiAndPersistsProfile() throws Exception {
        stubPendingWithText(longResumeText());
        when(resumeMapper.markParsed(eq(RID), any(), any(), eq(NOW))).thenReturn(1);
        when(aiGateway.chat(any())).thenReturn(result(VALID_JSON));

        ParseOutcome outcome = processor.process(RID, 0);

        assertEquals(ParseOutcome.PARSED, outcome);
        verify(resumeMapper).markParsing(RID, NOW);

        ArgumentCaptor<String> jsonCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> maskedCaptor = ArgumentCaptor.forClass(String.class);
        verify(resumeMapper).markParsed(eq(RID), jsonCaptor.capture(), maskedCaptor.capture(), eq(NOW));
        String masked = maskedCaptor.getValue();
        assertTrue(masked.contains("138****5678"), masked);
        assertTrue(masked.contains("c***@example.com"), masked);
        assertFalse(masked.contains("13812345678"), masked);
        assertFalse(masked.contains("chenwei@example.com"), masked);
        JsonNode stored = new ObjectMapper().readTree(jsonCaptor.getValue());
        assertEquals(1, stored.get("schemaVersion").asInt());
        assertEquals("陈伟国", stored.get("name").asText());

        // 传给 AI 的是脱敏文本，且场景/用户/温度正确
        ArgumentCaptor<ChatCommand> cmdCaptor = ArgumentCaptor.forClass(ChatCommand.class);
        verify(aiGateway).chat(cmdCaptor.capture());
        ChatCommand cmd = cmdCaptor.getValue();
        assertEquals(AiScene.RESUME_PARSE, cmd.scene());
        assertEquals(UID, cmd.userId());
        assertEquals(0.0, cmd.temperature());
        assertTrue(cmd.userPrompt().contains("138****5678"), "AI 输入应为脱敏文本");
        assertFalse(cmd.userPrompt().contains("13812345678"), "AI 输入不得含原始手机号");
        assertTrue(cmd.systemPrompt().contains("JSON"));
        // Worker 线程无 MDC：处理器需兜底生成 traceId 并写入命令，处理结束后清理
        assertNotNull(cmd.traceId(), "traceId 不得为 null，否则 llm_call_logs 插入失败");
        assertFalse(cmd.traceId().isBlank(), "traceId 不得为空串");
        assertNull(TraceIdHolder.current(), "处理结束后应清理自己设置的 traceId");

        verifyNoInteractions(taskQueue);
        verify(resumeMapper, never()).markFailed(any(), any(), any());
    }

    @Test
    void aiInvalidOutputIsRetriedOnceWithFixPromptThenSucceeds() {
        stubPendingWithText(longResumeText());
        when(resumeMapper.markParsed(eq(RID), any(), any(), eq(NOW))).thenReturn(1);
        when(aiGateway.chat(any())).thenReturn(result("这不是 JSON"), result(VALID_JSON));

        ParseOutcome outcome = processor.process(RID, 0);

        assertEquals(ParseOutcome.PARSED, outcome);
        ArgumentCaptor<ChatCommand> cmdCaptor = ArgumentCaptor.forClass(ChatCommand.class);
        verify(aiGateway, times(2)).chat(cmdCaptor.capture());
        assertTrue(cmdCaptor.getAllValues().get(1).systemPrompt().contains("上一次输出不是合法档案 JSON"));
        verifyNoInteractions(taskQueue);
    }

    // ---------- non-retryable failures ----------

    @Test
    void scannedPdfFailsTerminalWithFriendlyMessageAndDeadLetter() {
        stubPendingWithText("太短了");
        when(resumeMapper.markFailed(eq(RID), eq(ResumeParseProcessor.MSG_SCANNED), eq(NOW))).thenReturn(1);

        ParseOutcome outcome = processor.process(RID, 0);

        assertEquals(ParseOutcome.FAILED, outcome);
        verify(aiGateway, never()).chat(any());
        verify(resumeMapper).markFailed(RID, ResumeParseProcessor.MSG_SCANNED, NOW);
        verify(taskQueue).publishDead(eq(ResumeParseQueue.STREAM), eq(payload(1)), any());
        verify(taskQueue, never()).scheduleRetry(any(), any(), any(), anyLong());
        assertTrue(ResumeParseProcessor.MSG_SCANNED.contains("扫描件"));
    }

    @Test
    void missingStorageFileFailsTerminal() {
        when(resumeMapper.selectById(RID)).thenReturn(resume(Resume.STATUS_PENDING, null));
        when(resumeMapper.markParsing(eq(RID), any())).thenReturn(1);
        when(fileStorage.load(STORAGE_KEY)).thenThrow(new StorageException("missing file"));
        when(resumeMapper.markFailed(eq(RID), eq(DocumentTextExtractor.MSG_FILE_UNREADABLE), eq(NOW))).thenReturn(1);

        ParseOutcome outcome = processor.process(RID, 0);

        assertEquals(ParseOutcome.FAILED, outcome);
        verify(resumeMapper).markFailed(RID, DocumentTextExtractor.MSG_FILE_UNREADABLE, NOW);
        verify(taskQueue).publishDead(eq(ResumeParseQueue.STREAM), eq(payload(1)),
                eq("storage error: missing file"));
        verifyNoInteractions(textExtractor, aiGateway);
        verify(taskQueue, never()).scheduleRetry(any(), any(), any(), anyLong());
    }

    @Test
    void encryptedPdfFailureFromExtractorIsTerminal() {
        when(resumeMapper.selectById(RID)).thenReturn(resume(Resume.STATUS_PENDING, null));
        when(resumeMapper.markParsing(eq(RID), any())).thenReturn(1);
        when(fileStorage.load(STORAGE_KEY)).thenReturn(new byte[]{1});
        when(textExtractor.extract(any(), eq("pdf")))
                .thenThrow(new ResumeParseFailure(false, DocumentTextExtractor.MSG_PDF_ENCRYPTED));
        when(resumeMapper.markFailed(eq(RID), eq(DocumentTextExtractor.MSG_PDF_ENCRYPTED), eq(NOW))).thenReturn(1);

        ParseOutcome outcome = processor.process(RID, 0);

        assertEquals(ParseOutcome.FAILED, outcome);
        verify(aiGateway, never()).chat(any());
        verify(resumeMapper).markFailed(RID, DocumentTextExtractor.MSG_PDF_ENCRYPTED, NOW);
        verify(taskQueue).publishDead(eq(ResumeParseQueue.STREAM), eq(payload(1)),
                eq("non-retryable: " + DocumentTextExtractor.MSG_PDF_ENCRYPTED));
    }

    // ---------- retryable failures ----------

    @Test
    void aiUnavailableSchedulesFirstRetryAfter2s() {
        stubPendingWithText(longResumeText());
        when(aiGateway.chat(any())).thenThrow(new AiException(ErrorCode.AI_UNAVAILABLE, "mock down"));

        ParseOutcome outcome = processor.process(RID, 0);

        assertEquals(ParseOutcome.RETRYING, outcome);
        verify(taskQueue).scheduleRetry(ResumeParseQueue.DELAY_KEY, ResumeParseQueue.STREAM, payload(1), 2000L);
        verify(taskQueue, never()).publishDead(any(), any(), any());
        verify(resumeMapper, never()).markFailed(any(), any(), any());
        verify(resumeMapper, never()).markParsed(any(), any(), any(), any());
    }

    @Test
    void aiOutputStillInvalidAfterFixIsRetryable() {
        stubPendingWithText(longResumeText());
        when(aiGateway.chat(any())).thenReturn(result("bad-1"), result("{\"schemaVersion\":1}"));

        ParseOutcome outcome = processor.process(RID, 0);

        assertEquals(ParseOutcome.RETRYING, outcome);
        verify(aiGateway, times(2)).chat(any());
        verify(taskQueue).scheduleRetry(ResumeParseQueue.DELAY_KEY, ResumeParseQueue.STREAM, payload(1), 2000L);
        verify(taskQueue, never()).publishDead(any(), any(), any());
    }

    @Test
    void retryBackoffSequenceIs2s8s30sAndExhaustionDeadLetters() {
        stubPendingWithText(longResumeText());
        when(aiGateway.chat(any())).thenThrow(new AiException(ErrorCode.AI_UNAVAILABLE, "mock down"));

        assertEquals(ParseOutcome.RETRYING, processor.process(RID, 1));
        assertEquals(ParseOutcome.RETRYING, processor.process(RID, 2));
        ArgumentCaptor<Long> delays = ArgumentCaptor.forClass(Long.class);
        verify(taskQueue, times(2)).scheduleRetry(eq(ResumeParseQueue.DELAY_KEY), eq(ResumeParseQueue.STREAM),
                any(), delays.capture());
        assertEquals(java.util.List.of(8000L, 30000L), delays.getAllValues());

        // 第 4 次失败（attempt=3 之后 next=4 > maxRetries=3）：写死信 + FAILED
        when(resumeMapper.markFailed(eq(RID), eq(ResumeParseProcessor.MSG_AI_FAILED), eq(NOW))).thenReturn(1);
        ParseOutcome exhausted = processor.process(RID, 3);

        assertEquals(ParseOutcome.FAILED, exhausted);
        verify(taskQueue).publishDead(eq(ResumeParseQueue.STREAM), eq(payload(4)), any());
        verify(resumeMapper).markFailed(RID, ResumeParseProcessor.MSG_AI_FAILED, NOW);
        verify(taskQueue, times(2)).scheduleRetry(any(), any(), any(), anyLong());
    }

    // ---------- idempotency / state guards ----------

    @Test
    void alreadyParsedOrFailedResumeIsSkipped() {
        when(resumeMapper.selectById(RID)).thenReturn(resume(Resume.STATUS_PARSED, null));

        assertEquals(ParseOutcome.SKIPPED, processor.process(RID, 0));
        verify(resumeMapper, never()).markParsing(any(), any());
        verifyNoInteractions(fileStorage, textExtractor, aiGateway, taskQueue);
    }

    @Test
    void softDeletedOrMissingResumeIsSkipped() {
        when(resumeMapper.selectById(RID)).thenReturn(resume(Resume.STATUS_PENDING, NOW.minusMinutes(1)));
        assertEquals(ParseOutcome.SKIPPED, processor.process(RID, 0));

        when(resumeMapper.selectById(RID)).thenReturn(null);
        assertEquals(ParseOutcome.SKIPPED, processor.process(RID, 0));

        verify(resumeMapper, never()).markParsing(any(), any());
        verifyNoInteractions(fileStorage, textExtractor, aiGateway, taskQueue);
    }

    @Test
    void markParsingConflictSkipsProcessing() {
        when(resumeMapper.selectById(RID)).thenReturn(resume(Resume.STATUS_PARSING, null));
        when(resumeMapper.markParsing(eq(RID), any())).thenReturn(0);

        assertEquals(ParseOutcome.SKIPPED, processor.process(RID, 0));
        verifyNoInteractions(fileStorage, textExtractor, aiGateway, taskQueue);
    }

    @Test
    void resumeDeletedDuringParsingDiscardsResultAndSkips() {
        stubPendingWithText(longResumeText());
        when(aiGateway.chat(any())).thenReturn(result(VALID_JSON));
        when(resumeMapper.markParsed(eq(RID), any(), any(), eq(NOW))).thenReturn(0);

        ParseOutcome outcome = processor.process(RID, 0);

        assertEquals(ParseOutcome.SKIPPED, outcome);
        verify(resumeMapper, never()).markFailed(any(), any(), any());
        verifyNoInteractions(taskQueue);
    }

    // ---------- truncation & config ----------

    @Test
    void longTextAndAiPromptAreTruncatedToConfiguredLimits() {
        properties.setMaxTextChars(130);
        properties.setAiMaxChars(60);
        stubPendingWithText(longResumeText());
        when(aiGateway.chat(any())).thenReturn(result(VALID_JSON));
        when(resumeMapper.markParsed(eq(RID), any(), any(), eq(NOW))).thenReturn(1);

        assertEquals(ParseOutcome.PARSED, processor.process(RID, 0));

        ArgumentCaptor<String> maskedCaptor = ArgumentCaptor.forClass(String.class);
        verify(resumeMapper).markParsed(eq(RID), any(), maskedCaptor.capture(), eq(NOW));
        // 先截断再脱敏：脱敏替换会缩短邮箱等占位长度，故长度不超过上限
        assertTrue(maskedCaptor.getValue().length() <= 130, "masked length=" + maskedCaptor.getValue().length());
        assertTrue(maskedCaptor.getValue().length() >= 100, "masked length=" + maskedCaptor.getValue().length());
        assertFalse(maskedCaptor.getValue().contains("13812345678"));

        ArgumentCaptor<ChatCommand> cmdCaptor = ArgumentCaptor.forClass(ChatCommand.class);
        verify(aiGateway).chat(cmdCaptor.capture());
        assertEquals(60, cmdCaptor.getValue().userPrompt().length());
    }

    @Test
    void backoffDefaultsAndClamping() {
        assertEquals(Duration.ofSeconds(2), properties.backoffFor(0));
        assertEquals(Duration.ofSeconds(8), properties.backoffFor(1));
        assertEquals(Duration.ofSeconds(30), properties.backoffFor(2));
        assertEquals(Duration.ofSeconds(30), properties.backoffFor(5));
        assertEquals(Duration.ofSeconds(2), properties.backoffFor(-3));
    }
}
