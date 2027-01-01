package com.peilian.interview.internal.session;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.peilian.common.BizException;
import com.peilian.common.ErrorCode;
import com.peilian.interview.internal.entity.InterviewSession;
import com.peilian.interview.internal.mapper.InterviewSessionMapper;
import com.peilian.interview.internal.model.InterviewStatus;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 会话状态机单测（W2-04）：合法迁移全矩阵、非法迁移 40010、乐观锁 0 行冲突回查。
 */
class SessionStateMachineTest {

    private InterviewSessionMapper sessionMapper;
    private SessionStateMachine stateMachine;

    @BeforeEach
    void setUp() {
        // LambdaUpdateWrapper 断言需要 TableInfo（否则 lambda cache 未初始化）
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""),
                InterviewSession.class);
        sessionMapper = mock(InterviewSessionMapper.class);
        stateMachine = new SessionStateMachine(sessionMapper);
    }

    @Test
    void transitionMatrixMatchesDocs() {
        // docs/03 第 4 节状态图逐条核对
        assertTrue(stateMachine.allowed(InterviewStatus.CREATED, InterviewStatus.IN_PROGRESS));
        assertTrue(stateMachine.allowed(InterviewStatus.CREATED, InterviewStatus.ABORTED));
        assertTrue(stateMachine.allowed(InterviewStatus.IN_PROGRESS, InterviewStatus.IN_PROGRESS));
        assertTrue(stateMachine.allowed(InterviewStatus.IN_PROGRESS, InterviewStatus.REPORT_GENERATING));
        assertTrue(stateMachine.allowed(InterviewStatus.IN_PROGRESS, InterviewStatus.ABORTED));
        assertTrue(stateMachine.allowed(InterviewStatus.IN_PROGRESS, InterviewStatus.TIMEOUT_CLOSED));
        assertTrue(stateMachine.allowed(InterviewStatus.REPORT_GENERATING, InterviewStatus.FINISHED));
        assertTrue(stateMachine.allowed(InterviewStatus.REPORT_GENERATING, InterviewStatus.REPORT_FAILED));
        assertTrue(stateMachine.allowed(InterviewStatus.REPORT_FAILED, InterviewStatus.REPORT_GENERATING));

        assertFalse(stateMachine.allowed(InterviewStatus.CREATED, InterviewStatus.FINISHED));
        assertFalse(stateMachine.allowed(InterviewStatus.CREATED, InterviewStatus.REPORT_GENERATING));
        assertFalse(stateMachine.allowed(InterviewStatus.IN_PROGRESS, InterviewStatus.CREATED));
        assertFalse(stateMachine.allowed(InterviewStatus.IN_PROGRESS, InterviewStatus.FINISHED));
        assertFalse(stateMachine.allowed(InterviewStatus.REPORT_GENERATING, InterviewStatus.IN_PROGRESS));
        assertFalse(stateMachine.allowed(InterviewStatus.REPORT_GENERATING, InterviewStatus.ABORTED));
        assertFalse(stateMachine.allowed(InterviewStatus.REPORT_FAILED, InterviewStatus.FINISHED));
        for (InterviewStatus terminal : Set.of(InterviewStatus.FINISHED, InterviewStatus.ABORTED,
                InterviewStatus.TIMEOUT_CLOSED)) {
            for (InterviewStatus to : InterviewStatus.values()) {
                if (to == terminal) {
                    continue;
                }
                assertFalse(stateMachine.allowed(terminal, to), terminal + " -> " + to + " 应为非法");
            }
        }
        assertEquals(Set.of(), SessionStateMachine.targetsOf(InterviewStatus.FINISHED));
    }

    @Test
    void statusFlags() {
        assertTrue(InterviewStatus.IN_PROGRESS.active());
        assertTrue(InterviewStatus.REPORT_GENERATING.active());
        assertFalse(InterviewStatus.CREATED.active());
        assertTrue(InterviewStatus.FINISHED.terminal());
        assertTrue(InterviewStatus.ABORTED.terminal());
        assertTrue(InterviewStatus.TIMEOUT_CLOSED.terminal());
        assertFalse(InterviewStatus.REPORT_FAILED.terminal());
    }

    @Test
    void transitSuccessReturnsRefreshedSession() {
        InterviewSession updated = new InterviewSession();
        updated.setId(501L);
        updated.setStatus(InterviewStatus.IN_PROGRESS.name());
        updated.setVersion(1);
        when(sessionMapper.update(eq(null), any())).thenReturn(1);
        when(sessionMapper.selectById(501L)).thenReturn(updated);

        InterviewSession result = stateMachine.transit(501L, InterviewStatus.CREATED,
                InterviewStatus.IN_PROGRESS, 0, null);
        assertSame(updated, result);
        ArgumentCaptor<com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<InterviewSession>> captor =
                ArgumentCaptor.forClass(com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper.class);
        verify(sessionMapper).update(eq(null), captor.capture());
        String sqlSet = captor.getValue().getSqlSet();
        assertTrue(sqlSet.contains("status"), "必须更新 status");
        assertTrue(sqlSet.contains("version"), "必须推进 version");
    }

    @Test
    void transitWithExtraFieldsAppliesConsumer() {
        when(sessionMapper.update(eq(null), any())).thenReturn(1);
        when(sessionMapper.selectById(1L)).thenReturn(new InterviewSession());
        stateMachine.transit(1L, InterviewStatus.CREATED, InterviewStatus.IN_PROGRESS, 0, w ->
                w.set(InterviewSession::getCurrentSeq, 1));
        ArgumentCaptor<com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<InterviewSession>> captor =
                ArgumentCaptor.forClass(com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper.class);
        verify(sessionMapper).update(eq(null), captor.capture());
        assertTrue(captor.getValue().getSqlSet().contains("current_seq"));
    }

    @Test
    void transitZeroRowsThrowsStateInvalidWithCurrentStatus() {
        when(sessionMapper.update(eq(null), any())).thenReturn(0);
        InterviewSession current = new InterviewSession();
        current.setId(502L);
        current.setStatus(InterviewStatus.REPORT_GENERATING.name());
        when(sessionMapper.selectById(502L)).thenReturn(current);

        BizException ex = assertThrows(BizException.class, () -> stateMachine.transit(502L,
                InterviewStatus.CREATED, InterviewStatus.IN_PROGRESS, 0, null));
        assertEquals(ErrorCode.INTERVIEW_STATE_INVALID, ex.errorCode());
        assertEquals(40010, ex.errorCode().code());
        @SuppressWarnings("unchecked")
        Map<String, Object> data = (Map<String, Object>) ex.data();
        assertEquals("REPORT_GENERATING", data.get("currentStatus"));
        assertEquals("CREATED", data.get("expectedFrom"));
    }

    @Test
    void transitZeroRowsWithMissingSessionReportsNotFound() {
        when(sessionMapper.update(eq(null), any())).thenReturn(0);
        when(sessionMapper.selectById(999L)).thenReturn(null);
        BizException ex = assertThrows(BizException.class, () -> stateMachine.transit(999L,
                InterviewStatus.IN_PROGRESS, InterviewStatus.REPORT_GENERATING, 3, null));
        assertEquals(ErrorCode.INTERVIEW_STATE_INVALID, ex.errorCode());
        @SuppressWarnings("unchecked")
        Map<String, Object> data = (Map<String, Object>) ex.data();
        assertEquals("NOT_FOUND", data.get("currentStatus"));
    }

    @Test
    void illegalTransitionRejectedBeforeSql() {
        BizException ex = assertThrows(BizException.class, () -> stateMachine.transit(1L,
                InterviewStatus.CREATED, InterviewStatus.FINISHED, 0, null));
        assertEquals(ErrorCode.INTERVIEW_STATE_INVALID, ex.errorCode());
        verify(sessionMapper, never()).update(any(), any());
    }

    @Test
    void touchUpdatesLastActiveAtOnly() {
        when(sessionMapper.update(eq(null), any())).thenReturn(1);
        stateMachine.touch(1L, java.time.LocalDateTime.of(2027, 1, 8, 10, 0));
        ArgumentCaptor<com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<InterviewSession>> captor =
                ArgumentCaptor.forClass(com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper.class);
        verify(sessionMapper).update(eq(null), captor.capture());
        String sqlSet = captor.getValue().getSqlSet();
        assertTrue(sqlSet.contains("last_active_at"));
        assertFalse(sqlSet.contains("status"));
    }
}
