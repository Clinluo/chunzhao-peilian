package com.peilian.resume.internal.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.peilian.common.BizException;
import com.peilian.common.ErrorCode;
import com.peilian.common.PageResult;
import com.peilian.common.task.TaskQueue;
import com.peilian.resume.internal.ResumeTestFiles;
import com.peilian.resume.internal.config.ResumeProperties;
import com.peilian.resume.internal.config.StorageProperties;
import com.peilian.resume.internal.dto.ResumeDetailResponse;
import com.peilian.resume.internal.dto.ResumeSummaryResponse;
import com.peilian.resume.internal.dto.ResumeUploadResult;
import com.peilian.resume.internal.entity.Resume;
import com.peilian.resume.internal.mapper.ResumeMapper;
import com.peilian.resume.internal.parse.ResumeParseQueue;
import com.peilian.resume.internal.storage.LocalFileStorage;
import com.peilian.resume.internal.storage.StorageException;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.mock.web.MockMultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ResumeServiceTest {

    private static final long UID = 7L;
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    /** 2026-12-31 10:00:00 +08:00 */
    private static final Clock FIXED = Clock.fixed(Instant.parse("2026-12-31T02:00:00Z"), ZONE);
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 31, 10, 0);

    @TempDir
    Path tempDir;

    @Mock
    private ResumeMapper resumeMapper;

    @Mock
    private TaskQueue taskQueue;

    private Path storageRoot;
    private LocalFileStorage fileStorage;
    private ResumeProperties properties;
    private ResumeService resumeService;

    @BeforeAll
    static void initMybatisPlusLambdaCache() {
        // 纯单测不启动 Spring/MyBatis：手动注册实体元数据，供 LambdaQueryWrapper.select/set 解析列名
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), Resume.class);
    }

    @BeforeEach
    void setUp() {
        storageRoot = tempDir.resolve("resumes");
        StorageProperties storageProperties = new StorageProperties();
        storageProperties.setRoot(storageRoot.toString());
        fileStorage = new LocalFileStorage(storageProperties);
        properties = new ResumeProperties();
        resumeService = new ResumeService(resumeMapper, fileStorage, new ResumeFileValidator(properties),
                properties, new ObjectMapper(), taskQueue, FIXED);
    }

    private static MockMultipartFile pdfFile(String name, String variant) {
        return new MockMultipartFile("file", name, "application/pdf", ResumeTestFiles.pdf(variant));
    }

    private static Resume existing(Long id, String fileName, String parseStatus, LocalDateTime deletedAt) {
        Resume r = new Resume();
        r.setId(id);
        r.setUserId(UID);
        r.setFileName(fileName);
        r.setParseStatus(parseStatus);
        r.setDeletedAt(deletedAt);
        return r;
    }

    private long storedFileCount() {
        if (!Files.exists(storageRoot)) {
            return 0;
        }
        try (Stream<Path> stream = Files.walk(storageRoot)) {
            return stream.filter(Files::isRegularFile).count();
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    // ---------- upload ----------

    @Test
    void uploadNewResumeStoresFileAndInsertsPendingRow() {
        byte[] content = ResumeTestFiles.pdf("new");
        when(resumeMapper.selectAnyByUserAndHash(eq(UID), any())).thenReturn(null);
        when(resumeMapper.selectCount(any())).thenReturn(0L);
        doAnswer(inv -> {
            Resume r = inv.getArgument(0);
            r.setId(100L);
            return 1;
        }).when(resumeMapper).insert(any(Resume.class));

        ResumeUploadResult result = resumeService.upload(UID, pdfFile("我的简历.pdf", "new"));

        assertEquals(new ResumeUploadResult(100L, Resume.STATUS_PENDING, "我的简历.pdf", true), result);
        ArgumentCaptor<Resume> captor = ArgumentCaptor.forClass(Resume.class);
        verify(resumeMapper).insert(captor.capture());
        Resume saved = captor.getValue();
        assertEquals(UID, saved.getUserId());
        assertEquals("我的简历.pdf", saved.getFileName());
        assertEquals(Resume.STATUS_PENDING, saved.getParseStatus());
        assertEquals(content.length, saved.getFileSize());
        assertEquals(com.peilian.common.HashUtils.sha256Hex(content), saved.getFileHash());
        assertNull(saved.getDeletedAt());
        assertTrue(saved.getStorageKey().matches("7/[0-9a-f-]{36}\\.pdf"));
        assertEquals(1, storedFileCount());
        // 落盘内容与上传字节一致
        org.junit.jupiter.api.Assertions.assertArrayEquals(content, fileStorage.load(saved.getStorageKey()));
        // W1-07：提交后投递解析任务（字段 resumeId）
        verify(taskQueue).publish(ResumeParseQueue.STREAM,
                Map.of(ResumeParseQueue.FIELD_RESUME_ID, String.valueOf(100L)));
    }

    @Test
    void uploadEnqueueFailureDoesNotFailUpload() {
        when(resumeMapper.selectAnyByUserAndHash(eq(UID), any())).thenReturn(null);
        when(resumeMapper.selectCount(any())).thenReturn(0L);
        doAnswer(inv -> {
            ((Resume) inv.getArgument(0)).setId(102L);
            return 1;
        }).when(resumeMapper).insert(any(Resume.class));
        doThrow(new IllegalStateException("redis down")).when(taskQueue).publish(any(String.class), any(Map.class));

        ResumeUploadResult result = resumeService.upload(UID, pdfFile("入队失败.pdf", "enqueue-fail"));

        assertEquals(new ResumeUploadResult(102L, Resume.STATUS_PENDING, "入队失败.pdf", true), result);
        assertEquals(1, storedFileCount());
        verify(taskQueue).publish(ResumeParseQueue.STREAM,
                Map.of(ResumeParseQueue.FIELD_RESUME_ID, String.valueOf(102L)));
    }

    @Test
    void uploadDuplicateActiveReturnsExistingWithoutWritingOrInserting() {
        when(resumeMapper.selectAnyByUserAndHash(eq(UID), any()))
                .thenReturn(existing(100L, "旧简历.pdf", Resume.STATUS_PARSED, null));

        ResumeUploadResult result = resumeService.upload(UID, pdfFile("新名字.pdf", "dup-active"));

        assertEquals(new ResumeUploadResult(100L, Resume.STATUS_PARSED, "旧简历.pdf", false), result);
        verify(resumeMapper, never()).insert(any(Resume.class));
        verify(resumeMapper, never()).selectCount(any());
        verify(resumeMapper, never()).update(any(), any());
        assertEquals(0, storedFileCount());
        verifyNoInteractions(taskQueue);
    }

    @Test
    void uploadSameHashAfterSoftDeleteRevivesExistingRow() {
        String oldKey = fileStorage.store(UID, "pdf", ResumeTestFiles.pdf("old-file"));
        Resume deleted = existing(100L, "旧简历.pdf", Resume.STATUS_PARSED, NOW.minusDays(1));
        deleted.setStorageKey(oldKey);
        when(resumeMapper.selectAnyByUserAndHash(eq(UID), any())).thenReturn(deleted);
        when(resumeMapper.selectCount(any())).thenReturn(0L);
        when(resumeMapper.update(any(), any())).thenReturn(1);

        ResumeUploadResult result = resumeService.upload(UID, pdfFile("恢复简历.pdf", "revive"));

        assertEquals(new ResumeUploadResult(100L, Resume.STATUS_PENDING, "恢复简历.pdf", false), result);
        verify(resumeMapper).update(any(), any());
        // 旧文件被清理，新文件落盘
        assertThrows(StorageException.class, () -> fileStorage.load(oldKey));
        assertEquals(1, storedFileCount());
        // 复活后重新投递解析任务（复用原 ID）
        verify(taskQueue).publish(ResumeParseQueue.STREAM,
                Map.of(ResumeParseQueue.FIELD_RESUME_ID, String.valueOf(100L)));
    }

    @Test
    void uploadLimitReachedRejectedWith30004() {
        properties.setMaxPerUser(10);
        when(resumeMapper.selectAnyByUserAndHash(eq(UID), any())).thenReturn(null);
        when(resumeMapper.selectCount(any())).thenReturn(10L);

        BizException ex = assertThrows(BizException.class, () -> resumeService.upload(UID, pdfFile("第11份.pdf", "limit")));

        assertEquals(ErrorCode.RESUME_LIMIT_EXCEEDED, ex.errorCode());
        assertEquals(409, ex.errorCode().httpStatus());
        assertEquals(10, ((Map<?, ?>) ex.data()).get("limit"));
        assertTrue(ex.getMessage().contains("10"));
        assertEquals(0, storedFileCount());
        verify(resumeMapper, never()).insert(any(Resume.class));
    }

    @Test
    void uploadBelowLimitIsAccepted() {
        properties.setMaxPerUser(10);
        when(resumeMapper.selectAnyByUserAndHash(eq(UID), any())).thenReturn(null);
        when(resumeMapper.selectCount(any())).thenReturn(9L);
        doAnswer(inv -> {
            ((Resume) inv.getArgument(0)).setId(101L);
            return 1;
        }).when(resumeMapper).insert(any(Resume.class));

        ResumeUploadResult result = resumeService.upload(UID, pdfFile("第10份.pdf", "limit-ok"));

        assertTrue(result.createdNew());
        assertEquals(101L, result.id());
    }

    @Test
    void uploadConcurrentDuplicateInsertCleansFileAndReturnsExisting() {
        when(resumeMapper.selectAnyByUserAndHash(eq(UID), any()))
                .thenReturn(null)
                .thenReturn(existing(100L, "已有.pdf", Resume.STATUS_PENDING, null));
        when(resumeMapper.selectCount(any())).thenReturn(1L);
        when(resumeMapper.insert(any(Resume.class))).thenThrow(new DuplicateKeyException("uk_resumes_user_hash"));

        ResumeUploadResult result = resumeService.upload(UID, pdfFile("并发.pdf", "race-duplicate"));

        assertEquals(new ResumeUploadResult(100L, Resume.STATUS_PENDING, "已有.pdf", false), result);
        assertEquals(0, storedFileCount(), "并发冲突时应清理本次已写入的文件");
        verifyNoInteractions(taskQueue);
    }

    @Test
    void uploadConcurrentDuplicateOfDeletedRowRevives() {
        Resume deleted = existing(100L, "已删.pdf", Resume.STATUS_PARSED, NOW.minusHours(1));
        when(resumeMapper.selectAnyByUserAndHash(eq(UID), any()))
                .thenReturn(null)
                .thenReturn(deleted);
        when(resumeMapper.selectCount(any())).thenReturn(0L);
        when(resumeMapper.insert(any(Resume.class))).thenThrow(new DuplicateKeyException("uk_resumes_user_hash"));
        when(resumeMapper.update(any(), any())).thenReturn(1);

        ResumeUploadResult result = resumeService.upload(UID, pdfFile("复活.pdf", "race-revive"));

        assertEquals(new ResumeUploadResult(100L, Resume.STATUS_PENDING, "复活.pdf", false), result);
        assertEquals(1, storedFileCount());
        verify(resumeMapper).update(any(), any());
        verify(taskQueue).publish(ResumeParseQueue.STREAM,
                Map.of(ResumeParseQueue.FIELD_RESUME_ID, String.valueOf(100L)));
    }

    @Test
    void uploadUnexpectedInsertFailureCleansFileAndRethrows() {
        when(resumeMapper.selectAnyByUserAndHash(eq(UID), any())).thenReturn(null);
        when(resumeMapper.selectCount(any())).thenReturn(0L);
        when(resumeMapper.insert(any(Resume.class))).thenThrow(new IllegalStateException("db down"));

        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> resumeService.upload(UID, pdfFile("失败.pdf", "db-error")));

        assertEquals("db down", ex.getMessage());
        assertEquals(0, storedFileCount(), "落库失败时应清理已写入的文件");
    }

    @Test
    void uploadInvalidFileRejectedWithoutTouchingDbOrStorage() {
        MockMultipartFile fake = new MockMultipartFile("file", "fake.pdf", "application/pdf",
                "not pdf".getBytes(StandardCharsets.UTF_8));

        BizException ex = assertThrows(BizException.class, () -> resumeService.upload(UID, fake));

        assertEquals(ErrorCode.FILE_TYPE_NOT_ALLOWED, ex.errorCode());
        verifyNoInteractions(resumeMapper);
        assertEquals(0, storedFileCount());
    }

    // ---------- list ----------

    @Test
    void listMapsPageAndSummaryFields() {
        Resume r1 = existing(101L, "b.pdf", Resume.STATUS_PARSED, null);
        r1.setCreatedAt(NOW);
        Resume r2 = existing(100L, "a.docx", Resume.STATUS_PENDING, null);
        r2.setCreatedAt(NOW.minusMinutes(5));
        Page<Resume> page = new Page<>(1, 2);
        page.setTotal(3);
        page.setRecords(List.of(r1, r2));
        when(resumeMapper.selectPage(any(Page.class), any())).thenReturn(page);

        PageResult<ResumeSummaryResponse> result = resumeService.list(UID, 1, 2);

        assertEquals(1, result.getPage());
        assertEquals(2, result.getSize());
        assertEquals(3, result.getTotal());
        assertTrue(result.isHasMore());
        assertEquals(List.of(
                new ResumeSummaryResponse(101L, "b.pdf", Resume.STATUS_PARSED, NOW),
                new ResumeSummaryResponse(100L, "a.docx", Resume.STATUS_PENDING, NOW.minusMinutes(5))), result.getList());
    }

    @Test
    void listEmptyResult() {
        Page<Resume> page = new Page<>(2, 20);
        page.setTotal(0);
        page.setRecords(List.of());
        when(resumeMapper.selectPage(any(Page.class), any())).thenReturn(page);

        PageResult<ResumeSummaryResponse> result = resumeService.list(UID, 2, 20);

        assertEquals(0, result.getTotal());
        assertTrue(result.getList().isEmpty());
        assertEquals(false, result.isHasMore());
    }

    @Test
    void listRejectsInvalidPagingParams() {
        BizException pageEx = assertThrows(BizException.class, () -> resumeService.list(UID, 0, 20));
        assertEquals(ErrorCode.VALIDATION_FAILED, pageEx.errorCode());
        assertEquals("page", ((Map<?, ?>) pageEx.data()).get("field"));

        BizException sizeZero = assertThrows(BizException.class, () -> resumeService.list(UID, 1, 0));
        assertEquals("size", ((Map<?, ?>) sizeZero.data()).get("field"));

        BizException sizeTooBig = assertThrows(BizException.class, () -> resumeService.list(UID, 1, 101));
        assertEquals("size", ((Map<?, ?>) sizeTooBig.data()).get("field"));

        verifyNoInteractions(resumeMapper);
    }

    // ---------- detail ----------

    @Test
    void detailParsesStoredJsonIntoObject() {
        Resume r = existing(100L, "我的简历.pdf", Resume.STATUS_PARSED, null);
        r.setFileSize(2048);
        r.setParsedJson("{\"schemaVersion\":1,\"name\":\"陈**\",\"skills\":[\"Java\"]}");
        r.setCreatedAt(NOW.minusDays(1));
        r.setUpdatedAt(NOW);
        when(resumeMapper.selectActiveByIdAndUser(100L, UID)).thenReturn(r);

        ResumeDetailResponse detail = resumeService.getDetail(UID, 100L);

        assertEquals(100L, detail.id());
        assertEquals("我的简历.pdf", detail.fileName());
        assertEquals(2048L, detail.fileSize());
        assertEquals(Resume.STATUS_PARSED, detail.parseStatus());
        assertNull(detail.parseError());
        assertNotNull(detail.parsedJson());
        assertEquals("陈**", detail.parsedJson().get("name").asText());
        assertEquals("Java", detail.parsedJson().get("skills").get(0).asText());
    }

    @Test
    void detailFailedResumeKeepsParseErrorAndNullJson() {
        Resume r = existing(100L, "scan.pdf", Resume.STATUS_FAILED, null);
        r.setParseError("请上传文字版 PDF/Word");
        when(resumeMapper.selectActiveByIdAndUser(100L, UID)).thenReturn(r);

        ResumeDetailResponse detail = resumeService.getDetail(UID, 100L);

        assertEquals(Resume.STATUS_FAILED, detail.parseStatus());
        assertEquals("请上传文字版 PDF/Word", detail.parseError());
        assertNull(detail.parsedJson());
        assertEquals(0L, detail.fileSize());
    }

    @Test
    void detailCorruptedParsedJsonDoesNotFailRequest() {
        Resume r = existing(100L, "broken.pdf", Resume.STATUS_PARSED, null);
        r.setParsedJson("{not-json");
        when(resumeMapper.selectActiveByIdAndUser(100L, UID)).thenReturn(r);

        ResumeDetailResponse detail = resumeService.getDetail(UID, 100L);

        assertNull(detail.parsedJson());
    }

    @Test
    void detailOfOthersOrDeletedResumeIs404() {
        when(resumeMapper.selectActiveByIdAndUser(999L, UID)).thenReturn(null);

        BizException ex = assertThrows(BizException.class, () -> resumeService.getDetail(UID, 999L));

        assertEquals(ErrorCode.NOT_FOUND, ex.errorCode());
        assertEquals(404, ex.errorCode().httpStatus());
    }

    // ---------- softDelete ----------

    @Test
    void softDeleteUsesBusinessClockAndSucceeds() {
        when(resumeMapper.softDelete(100L, UID, NOW)).thenReturn(1);

        resumeService.softDelete(UID, 100L);

        verify(resumeMapper).softDelete(100L, UID, NOW);
    }

    @Test
    void softDeleteMissingOrOthersResumeIs404() {
        when(resumeMapper.softDelete(anyLong(), eq(UID), any())).thenReturn(0);

        BizException ex = assertThrows(BizException.class, () -> resumeService.softDelete(UID, 999L));

        assertEquals(ErrorCode.NOT_FOUND, ex.errorCode());
    }
}
