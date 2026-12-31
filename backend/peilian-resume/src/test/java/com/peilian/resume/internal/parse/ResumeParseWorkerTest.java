package com.peilian.resume.internal.parse;

import com.peilian.common.task.DelayTask;
import com.peilian.common.task.StreamTask;
import com.peilian.common.task.TaskQueue;
import com.peilian.resume.internal.config.ResumeParseProperties;
import com.peilian.resume.internal.mapper.ResumeMapper;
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
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ResumeParseWorkerTest {

    private static final String CONSUMER = "parse-test";
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final Clock FIXED = Clock.fixed(Instant.parse("2026-12-31T02:00:00Z"), ZONE);

    @Mock
    private TaskQueue taskQueue;
    @Mock
    private ResumeParseProcessor processor;
    @Mock
    private ResumeMapper resumeMapper;

    private ResumeParseProperties properties;
    private ResumeParseWorker worker;

    @BeforeEach
    void setUp() {
        properties = new ResumeParseProperties();
        worker = new ResumeParseWorker(taskQueue, processor, resumeMapper, properties, FIXED, CONSUMER);
    }

    private static Map<String, String> payload(String resumeId, String attempt) {
        return Map.of(ResumeParseQueue.FIELD_RESUME_ID, resumeId, ResumeParseQueue.FIELD_ATTEMPT, attempt);
    }

    @Test
    void disabledWorkerDoesNothing() {
        properties.setEnabled(false);

        worker.scheduledTick();

        verifyNoInteractions(taskQueue, processor, resumeMapper);
    }

    @Test
    void consumesMessageProcessesAndAcks() {
        StreamTask task = new StreamTask("1-0", Map.of(ResumeParseQueue.FIELD_RESUME_ID, "100"));
        when(taskQueue.poll(ResumeParseQueue.STREAM, ResumeParseQueue.GROUP, CONSUMER, 1))
                .thenReturn(List.of(task), List.of());
        when(processor.process(100L, 0)).thenReturn(ParseOutcome.PARSED);

        worker.tick();

        verify(taskQueue).ensureGroup(ResumeParseQueue.STREAM, ResumeParseQueue.GROUP);
        verify(processor).process(100L, 0);
        verify(taskQueue).ack(ResumeParseQueue.STREAM, ResumeParseQueue.GROUP, "1-0");
        verify(taskQueue, never()).publishDead(any(), any(), any());
    }

    @Test
    void attemptFieldIsPassedToProcessor() {
        StreamTask task = new StreamTask("3-0", payload("100", "2"));
        when(taskQueue.poll(ResumeParseQueue.STREAM, ResumeParseQueue.GROUP, CONSUMER, 1))
                .thenReturn(List.of(task), List.of());

        worker.tick();

        verify(processor).process(100L, 2);
        verify(taskQueue).ack(ResumeParseQueue.STREAM, ResumeParseQueue.GROUP, "3-0");
    }

    @Test
    void invalidPayloadIsDeadLetteredAndAcked() {
        StreamTask bad = new StreamTask("2-0", Map.of("foo", "bar"));
        when(taskQueue.poll(ResumeParseQueue.STREAM, ResumeParseQueue.GROUP, CONSUMER, 1))
                .thenReturn(List.of(bad), List.of());

        worker.tick();

        verify(taskQueue).publishDead(eq(ResumeParseQueue.STREAM), eq(Map.of("foo", "bar")), anyString());
        verify(taskQueue).ack(ResumeParseQueue.STREAM, ResumeParseQueue.GROUP, "2-0");
        verifyNoInteractions(processor);
    }

    @Test
    void unexpectedProcessorErrorLeavesMessagePendingWithoutAck() {
        StreamTask task = new StreamTask("4-0", Map.of(ResumeParseQueue.FIELD_RESUME_ID, "100"));
        when(taskQueue.poll(ResumeParseQueue.STREAM, ResumeParseQueue.GROUP, CONSUMER, 1))
                .thenReturn(List.of(task), List.of());
        when(processor.process(100L, 0)).thenThrow(new IllegalStateException("db down"));

        assertDoesNotThrow(() -> worker.tick());

        verify(processor).process(100L, 0);
        verify(taskQueue, never()).ack(anyString(), anyString(), anyString());
        verify(taskQueue, never()).publishDead(any(), any(), any());
    }

    @Test
    void ackFailureDoesNotThrow() {
        StreamTask task = new StreamTask("5-0", Map.of(ResumeParseQueue.FIELD_RESUME_ID, "100"));
        when(taskQueue.poll(ResumeParseQueue.STREAM, ResumeParseQueue.GROUP, CONSUMER, 1))
                .thenReturn(List.of(task), List.of());
        doThrow(new IllegalStateException("redis down")).when(taskQueue)
                .ack(ResumeParseQueue.STREAM, ResumeParseQueue.GROUP, "5-0");

        assertDoesNotThrow(() -> worker.tick());
        verify(processor).process(100L, 0);
    }

    @Test
    void dueDelayedTasksAreRePublished() {
        Map<String, String> payload = payload("100", "1");
        when(taskQueue.pollDueDelayed(ResumeParseQueue.DELAY_KEY, 20))
                .thenReturn(List.of(new DelayTask(ResumeParseQueue.STREAM, payload)));

        worker.tick();

        verify(taskQueue).publish(ResumeParseQueue.STREAM, payload);
        verifyNoInteractions(processor);
    }

    @Test
    void failedDelayedRepublishIsRescheduled() {
        Map<String, String> payload = payload("100", "1");
        when(taskQueue.pollDueDelayed(ResumeParseQueue.DELAY_KEY, 20))
                .thenReturn(List.of(new DelayTask(ResumeParseQueue.STREAM, payload)));
        when(taskQueue.publish(ResumeParseQueue.STREAM, payload)).thenThrow(new IllegalStateException("redis down"));

        assertDoesNotThrow(() -> worker.tick());

        verify(taskQueue).scheduleRetry(ResumeParseQueue.DELAY_KEY, ResumeParseQueue.STREAM, payload, 1000L);
    }

    @Test
    void stalePendingMessagesAreClaimedAndProcessed() {
        StreamTask task = new StreamTask("9-0", payload("100", "2"));
        when(taskQueue.claimStale(ResumeParseQueue.STREAM, ResumeParseQueue.GROUP, CONSUMER,
                Duration.ofSeconds(60), 20)).thenReturn(List.of(task));
        when(taskQueue.poll(ResumeParseQueue.STREAM, ResumeParseQueue.GROUP, CONSUMER, 1)).thenReturn(List.of());

        worker.tick();

        verify(processor).process(100L, 2);
        verify(taskQueue).ack(ResumeParseQueue.STREAM, ResumeParseQueue.GROUP, "9-0");
    }

    @Test
    void stalePendingResumesAreCompensatedWithCutoff() {
        when(resumeMapper.selectStalePendingIds(any(), eq(20))).thenReturn(List.of(5L, 6L));

        worker.tick();

        ArgumentCaptor<LocalDateTime> cutoff = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(resumeMapper).selectStalePendingIds(cutoff.capture(), eq(20));
        assertEquals(LocalDateTime.of(2026, 12, 31, 9, 59), cutoff.getValue());
        verify(taskQueue).publish(ResumeParseQueue.STREAM, Map.of(ResumeParseQueue.FIELD_RESUME_ID, "5"));
        verify(taskQueue).publish(ResumeParseQueue.STREAM, Map.of(ResumeParseQueue.FIELD_RESUME_ID, "6"));
    }

    @Test
    void claimAndCompensateAreThrottledAcrossTicks() {
        when(resumeMapper.selectStalePendingIds(any(), eq(20))).thenReturn(List.of(5L));

        worker.tick();
        worker.tick();

        verify(taskQueue, times(1)).claimStale(eq(ResumeParseQueue.STREAM), eq(ResumeParseQueue.GROUP),
                eq(CONSUMER), any(Duration.class), eq(20));
        verify(resumeMapper, times(1)).selectStalePendingIds(any(), eq(20));
        verify(taskQueue, times(1)).publish(ResumeParseQueue.STREAM,
                Map.of(ResumeParseQueue.FIELD_RESUME_ID, "5"));
    }

    @Test
    void queueUnavailableStopsTickGracefullyAndRetriesGroupCreationNextTick() {
        doThrow(new IllegalStateException("redis down")).when(taskQueue)
                .ensureGroup(ResumeParseQueue.STREAM, ResumeParseQueue.GROUP);

        assertDoesNotThrow(() -> worker.tick());
        assertDoesNotThrow(() -> worker.tick());

        verify(taskQueue, times(2)).ensureGroup(ResumeParseQueue.STREAM, ResumeParseQueue.GROUP);
        verify(taskQueue, never()).poll(anyString(), anyString(), anyString(), anyInt());
        verifyNoInteractions(processor);
    }
}
