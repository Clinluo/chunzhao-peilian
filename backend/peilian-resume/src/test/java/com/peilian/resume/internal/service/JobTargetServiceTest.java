package com.peilian.resume.internal.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.peilian.common.BizException;
import com.peilian.common.ErrorCode;
import com.peilian.common.PageResult;
import com.peilian.resume.internal.dto.JobTargetCreatedResponse;
import com.peilian.resume.internal.dto.JobTargetDetailResponse;
import com.peilian.resume.internal.dto.JobTargetRequest;
import com.peilian.resume.internal.dto.JobTargetSummaryResponse;
import com.peilian.resume.internal.entity.JobTarget;
import com.peilian.resume.internal.mapper.JobTargetMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 目标岗位 CRUD 单测（W2-01）：字段校验、归属 404、软删时间来源（固定 Clock）、列表摘要。
 */
@ExtendWith(MockitoExtension.class)
class JobTargetServiceTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2027, 1, 8, 10, 0);
    private static final String JD = "岗位职责：负责后端服务设计与开发，熟练掌握 Java、Spring Boot、MySQL、Redis，熟悉分布式与消息队列。";

    @Mock
    private JobTargetMapper jobTargetMapper;

    private JobTargetService service;

    @BeforeAll
    static void initMybatisPlusLambdaCache() {
        // 纯单测不启动 Spring/MyBatis：手动注册实体元数据，供 LambdaQueryWrapper.select 解析列名
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), JobTarget.class);
    }

    @BeforeEach
    void setUp() {
        Clock fixed = Clock.fixed(Instant.parse("2027-01-08T02:00:00Z"), ZoneId.of("Asia/Shanghai"));
        service = new JobTargetService(jobTargetMapper, fixed);
    }

    // ---------- create ----------

    @Test
    void createTrimsAndInsert() {
        when(jobTargetMapper.insert(any(JobTarget.class))).thenAnswer(invocation -> {
            JobTarget t = invocation.getArgument(0);
            t.setId(21L);
            t.setCreatedAt(NOW);
            return 1;
        });

        JobTargetCreatedResponse response = service.create(7L, new JobTargetRequest("  Java 后端开发  ", "  " + JD + "  "));

        assertEquals(21L, response.id());
        assertEquals("Java 后端开发", response.title());
        assertEquals(NOW, response.createdAt());
        ArgumentCaptor<JobTarget> captor = ArgumentCaptor.forClass(JobTarget.class);
        verify(jobTargetMapper).insert(captor.capture());
        assertEquals(7L, captor.getValue().getUserId());
        assertEquals("Java 后端开发", captor.getValue().getTitle());
        assertEquals(JD, captor.getValue().getJdText());
    }

    @Test
    void createTitleTooShortAfterTrimThrowsValidation() {
        BizException ex = assertThrows(BizException.class,
                () -> service.create(7L, new JobTargetRequest(" a ", JD)));

        assertEquals(ErrorCode.VALIDATION_FAILED, ex.errorCode());
        assertEquals("title", ((Map<?, ?>) ex.data()).get("field"));
        verify(jobTargetMapper, never()).insert(any(JobTarget.class));
    }

    @Test
    void createTitleTooLongThrowsValidation() {
        String title = "岗".repeat(81);
        BizException ex = assertThrows(BizException.class,
                () -> service.create(7L, new JobTargetRequest(title, JD)));

        assertEquals("title", ((Map<?, ?>) ex.data()).get("field"));
    }

    @Test
    void createJdTooShortThrowsValidation() {
        BizException ex = assertThrows(BizException.class,
                () -> service.create(7L, new JobTargetRequest("Java 后端开发", "太短的 JD")));

        assertEquals("jdText", ((Map<?, ?>) ex.data()).get("field"));
    }

    @Test
    void createJdTooLongThrowsValidation() {
        String jd = "岗".repeat(5001);
        BizException ex = assertThrows(BizException.class,
                () -> service.create(7L, new JobTargetRequest("Java 后端开发", jd)));

        assertEquals("jdText", ((Map<?, ?>) ex.data()).get("field"));
    }

    // ---------- list ----------

    @Test
    void listValidatesPaging() {
        assertEquals("page", ((Map<?, ?>) assertThrows(BizException.class,
                () -> service.list(7L, 0, 20)).data()).get("field"));
        assertEquals("size", ((Map<?, ?>) assertThrows(BizException.class,
                () -> service.list(7L, 1, 101)).data()).get("field"));
    }

    @Test
    void listMapsSummaryWithJdPreview() {
        JobTarget t = target(1L, "Java 后端开发", JD + " " + "x".repeat(200));
        Page<JobTarget> page = new Page<>(1, 20);
        page.setRecords(List.of(t));
        page.setTotal(1);
        when(jobTargetMapper.selectPage(any(), any())).thenReturn(page);

        PageResult<JobTargetSummaryResponse> result = service.list(7L, 1, 20);

        assertEquals(1, result.getList().size());
        JobTargetSummaryResponse item = result.getList().get(0);
        assertEquals(1L, item.id());
        assertEquals("Java 后端开发", item.title());
        assertEquals(81, item.jdPreview().length());
        assertTrue(item.jdPreview().endsWith("…"));
        assertTrue(!item.jdPreview().contains("\n"));
    }

    @Test
    void previewCollapsesWhitespaceAndKeepsShortJd() {
        assertEquals("第一行 第二行", JobTargetService.preview(" 第一行\n\n  第二行 "));
        assertEquals("", JobTargetService.preview(null));
    }

    // ---------- get / delete ----------

    @Test
    void getMissingThrowsNotFound() {
        when(jobTargetMapper.selectActiveByIdAndUser(404L, 7L)).thenReturn(null);

        BizException ex = assertThrows(BizException.class, () -> service.get(7L, 404L));
        assertEquals(ErrorCode.NOT_FOUND, ex.errorCode());
    }

    @Test
    void getReturnsDetail() {
        when(jobTargetMapper.selectActiveByIdAndUser(1L, 7L)).thenReturn(target(1L, "Java 后端开发", JD));

        JobTargetDetailResponse detail = service.get(7L, 1L);

        assertEquals(1L, detail.id());
        assertEquals("Java 后端开发", detail.title());
        assertEquals(JD, detail.jdText());
    }

    @Test
    void softDeleteUsesClockAndThrowsWhenNoRowAffected() {
        when(jobTargetMapper.softDelete(eq(404L), eq(7L), any(LocalDateTime.class))).thenReturn(0);

        BizException ex = assertThrows(BizException.class, () -> service.softDelete(7L, 404L));
        assertEquals(ErrorCode.NOT_FOUND, ex.errorCode());
    }

    @Test
    void softDeleteWritesNowFromClock() {
        when(jobTargetMapper.softDelete(1L, 7L, NOW)).thenReturn(1);

        service.softDelete(7L, 1L);

        verify(jobTargetMapper).softDelete(1L, 7L, NOW);
    }

    private static JobTarget target(Long id, String title, String jdText) {
        JobTarget t = new JobTarget();
        t.setId(id);
        t.setUserId(7L);
        t.setTitle(title);
        t.setJdText(jdText);
        t.setCreatedAt(NOW);
        t.setUpdatedAt(NOW);
        return t;
    }
}
