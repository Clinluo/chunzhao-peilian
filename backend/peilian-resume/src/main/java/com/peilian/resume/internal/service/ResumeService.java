package com.peilian.resume.internal.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.peilian.common.BizException;
import com.peilian.common.ErrorCode;
import com.peilian.common.PageResult;
import com.peilian.common.task.TaskQueue;
import com.peilian.resume.internal.config.ResumeProperties;
import com.peilian.resume.internal.dto.ResumeDetailResponse;
import com.peilian.resume.internal.dto.ResumeSummaryResponse;
import com.peilian.resume.internal.dto.ResumeUploadResult;
import com.peilian.resume.internal.entity.Resume;
import com.peilian.resume.internal.mapper.ResumeMapper;
import com.peilian.resume.internal.parse.ResumeParseQueue;
import com.peilian.resume.internal.storage.FileStorage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 简历上传、列表、详情与软删（docs/06 第 4 节 W1-06 范围）。
 *
 * <p>上传语义：
 * <ul>
 *   <li>同用户未删除的同哈希文件重复上传 → 返回已有记录（200，duplicated=true），不重复落盘/落库；</li>
 *   <li>同哈希记录已软删 → 复活复用原记录（重置为 PENDING，重新写入文件），仍返回 200；</li>
 *   <li>新文件：校验通过 → 落盘 → 落库 PENDING（202）；并发插入由唯一索引兜底并清理多余文件；</li>
 *   <li>单用户未删除简历数量上限 10 份，达到上限返回 30004/409；</li>
 *   <li>删除为软删（deleted_at），文件保留供异步清理任务在 7 天内物理删除（后续里程碑实现）；</li>
 *   <li>新建/复活成功后投递解析任务到 {@code stream:resume-parse}（W1-07）；入队失败不阻断上传，由 Worker 的
 *       PENDING 补偿扫描兜底重发。</li>
 * </ul>
 */
@Service
public class ResumeService {

    private static final Logger log = LoggerFactory.getLogger(ResumeService.class);

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final int MAX_PAGE_SIZE = 100;

    private final ResumeMapper resumeMapper;
    private final FileStorage fileStorage;
    private final ResumeFileValidator fileValidator;
    private final ResumeProperties properties;
    private final ObjectMapper objectMapper;
    private final TaskQueue taskQueue;
    private final Clock clock;

    @Autowired
    public ResumeService(ResumeMapper resumeMapper, FileStorage fileStorage, ResumeFileValidator fileValidator,
                         ResumeProperties properties, ObjectMapper objectMapper, TaskQueue taskQueue) {
        this(resumeMapper, fileStorage, fileValidator, properties, objectMapper, taskQueue, Clock.system(ZONE));
    }

    ResumeService(ResumeMapper resumeMapper, FileStorage fileStorage, ResumeFileValidator fileValidator,
                  ResumeProperties properties, ObjectMapper objectMapper, TaskQueue taskQueue, Clock clock) {
        this.resumeMapper = resumeMapper;
        this.fileStorage = fileStorage;
        this.fileValidator = fileValidator;
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.taskQueue = taskQueue;
        this.clock = clock;
    }

    /** 上传简历：校验 → 去重/复活 → 落盘 → 落库 PENDING。 */
    public ResumeUploadResult upload(Long userId, MultipartFile file) {
        Objects.requireNonNull(userId, "userId");
        ResumeFileValidator.ValidatedResumeFile validated = fileValidator.validate(file);

        Resume existing = resumeMapper.selectAnyByUserAndHash(userId, validated.sha256());
        if (existing != null) {
            if (existing.getDeletedAt() == null) {
                log.info("resume duplicate ignored userId={} resumeId={}", userId, existing.getId());
                return new ResumeUploadResult(existing.getId(), existing.getParseStatus(), existing.getFileName(), false);
            }
            return revive(userId, existing, validated);
        }
        ensureCapacity(userId);

        String storageKey = fileStorage.store(userId, validated.ext(), validated.bytes());
        Resume resume = new Resume();
        resume.setUserId(userId);
        resume.setFileName(validated.fileName());
        resume.setStorageKey(storageKey);
        resume.setFileHash(validated.sha256());
        resume.setFileSize(validated.bytes().length);
        resume.setParseStatus(Resume.STATUS_PENDING);
        try {
            resumeMapper.insert(resume);
        } catch (DuplicateKeyException e) {
            // 并发上传同一文件：本次落盘文件不再使用，清理后按已有记录返回
            safeDelete(storageKey);
            Resume raced = resumeMapper.selectAnyByUserAndHash(userId, validated.sha256());
            if (raced == null) {
                throw new BizException(ErrorCode.CONFLICT, "上传冲突，请重试");
            }
            if (raced.getDeletedAt() == null) {
                return new ResumeUploadResult(raced.getId(), raced.getParseStatus(), raced.getFileName(), false);
            }
            return revive(userId, raced, validated);
        } catch (RuntimeException e) {
            // 落库失败：清理已写入的文件，避免孤儿文件
            safeDelete(storageKey);
            throw e;
        }
        log.info("resume uploaded userId={} resumeId={} size={} ext={}",
                userId, resume.getId(), resume.getFileSize(), validated.ext());
        enqueueParse(resume.getId());
        return new ResumeUploadResult(resume.getId(), Resume.STATUS_PENDING, validated.fileName(), true);
    }

    /** 我的简历分页列表（按创建时间倒序）。 */
    public PageResult<ResumeSummaryResponse> list(Long userId, int page, int size) {
        Objects.requireNonNull(userId, "userId");
        if (page < 1) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "page 必须大于等于 1", Map.of("field", "page"));
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "size 取值范围 1-" + MAX_PAGE_SIZE,
                    Map.of("field", "size"));
        }
        Page<Resume> result = resumeMapper.selectPage(new Page<>(page, size),
                new LambdaQueryWrapper<Resume>()
                        .select(Resume::getId, Resume::getFileName, Resume::getParseStatus, Resume::getCreatedAt)
                        .eq(Resume::getUserId, userId)
                        .isNull(Resume::getDeletedAt)
                        .orderByDesc(Resume::getCreatedAt)
                        .orderByDesc(Resume::getId));
        List<ResumeSummaryResponse> list = result.getRecords() == null
                ? List.of()
                : result.getRecords().stream()
                .map(r -> new ResumeSummaryResponse(r.getId(), r.getFileName(), r.getParseStatus(), r.getCreatedAt()))
                .toList();
        return PageResult.of(list, page, size, result.getTotal());
    }

    /** 简历详情（仅本人未删除记录；否则 404）。 */
    public ResumeDetailResponse getDetail(Long userId, Long id) {
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(id, "id");
        Resume resume = resumeMapper.selectActiveByIdAndUser(id, userId);
        if (resume == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "简历不存在");
        }
        JsonNode parsedJson = null;
        if (resume.getParsedJson() != null && !resume.getParsedJson().isBlank()) {
            try {
                parsedJson = objectMapper.readTree(resume.getParsedJson());
            } catch (JsonProcessingException e) {
                log.warn("简历 parsedJson 解析失败 resumeId={}", resume.getId());
            }
        }
        long fileSize = resume.getFileSize() == null ? 0L : resume.getFileSize().longValue();
        return new ResumeDetailResponse(resume.getId(), resume.getFileName(), fileSize,
                resume.getParseStatus(), resume.getParseError(), parsedJson,
                resume.getCreatedAt(), resume.getUpdatedAt());
    }

    /** 软删简历（仅本人未删除记录；否则 404）。文件保留至延迟清理任务物理删除。 */
    public void softDelete(Long userId, Long id) {
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(id, "id");
        int rows = resumeMapper.softDelete(id, userId, LocalDateTime.now(clock));
        if (rows == 0) {
            throw new BizException(ErrorCode.NOT_FOUND, "简历不存在");
        }
        log.info("resume soft-deleted userId={} resumeId={}", userId, id);
    }

    // ---------- 内部辅助 ----------

    /** 复活已软删记录：重新写入文件并重置为 PENDING（保留原记录 ID）。 */
    private ResumeUploadResult revive(Long userId, Resume existing, ResumeFileValidator.ValidatedResumeFile validated) {
        ensureCapacity(userId);
        String newKey = fileStorage.store(userId, validated.ext(), validated.bytes());
        int updated = resumeMapper.update(null, new LambdaUpdateWrapper<Resume>()
                .eq(Resume::getId, existing.getId())
                .eq(Resume::getUserId, userId)
                .set(Resume::getFileName, validated.fileName())
                .set(Resume::getStorageKey, newKey)
                .set(Resume::getFileSize, validated.bytes().length)
                .set(Resume::getParseStatus, Resume.STATUS_PENDING)
                .set(Resume::getParseError, null)
                .set(Resume::getParsedJson, null)
                .set(Resume::getMaskedText, null)
                .set(Resume::getDeletedAt, null));
        if (updated != 1) {
            safeDelete(newKey);
            throw new BizException(ErrorCode.CONFLICT, "简历状态已变化，请重试");
        }
        if (existing.getStorageKey() != null && !existing.getStorageKey().equals(newKey)) {
            safeDelete(existing.getStorageKey());
        }
        log.info("resume revived userId={} resumeId={}", userId, existing.getId());
        enqueueParse(existing.getId());
        return new ResumeUploadResult(existing.getId(), Resume.STATUS_PENDING, validated.fileName(), false);
    }

    /** 投递解析任务；失败只记录告警，由 Worker 的 PENDING 补偿扫描兜底。 */
    private void enqueueParse(Long resumeId) {
        try {
            taskQueue.publish(ResumeParseQueue.STREAM,
                    Map.of(ResumeParseQueue.FIELD_RESUME_ID, String.valueOf(resumeId)));
        } catch (RuntimeException e) {
            log.warn("简历解析任务入队失败，等待补偿扫描重发 resumeId={} err={}", resumeId, e.toString());
        }
    }

    private void ensureCapacity(Long userId) {
        Long active = resumeMapper.selectCount(new LambdaQueryWrapper<Resume>()
                .eq(Resume::getUserId, userId)
                .isNull(Resume::getDeletedAt));
        int max = properties.getMaxPerUser();
        if (active != null && active >= max) {
            throw new BizException(ErrorCode.RESUME_LIMIT_EXCEEDED,
                    "最多保留 " + max + " 份简历，请先删除不需要的简历", Map.of("limit", max));
        }
    }

    private void safeDelete(String storageKey) {
        try {
            fileStorage.delete(storageKey);
        } catch (RuntimeException e) {
            log.warn("清理简历文件失败 key={} err={}", storageKey, e.toString());
        }
    }
}
