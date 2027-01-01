package com.peilian.resume.internal.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 目标岗位 CRUD（docs/04 2.2、docs/06 第 4 节步骤 6，W2-01）。
 * <ul>
 *   <li>标题 2-80 字、JD 30-5000 字（去除首尾空白后计数）；</li>
 *   <li>归属校验：非本人或已软删一律 404（不泄露存在性）；</li>
 *   <li>删除为软删（deleted_at）；已创建的面试会话与诊断记录不受影响。</li>
 * </ul>
 */
@Service
public class JobTargetService {

    private static final Logger log = LoggerFactory.getLogger(JobTargetService.class);

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final int MAX_PAGE_SIZE = 100;
    private static final int TITLE_MIN = 2;
    private static final int TITLE_MAX = 80;
    private static final int JD_MIN = 30;
    private static final int JD_MAX = 5000;
    private static final int PREVIEW_LENGTH = 80;

    private final JobTargetMapper jobTargetMapper;
    private final Clock clock;

    @Autowired
    public JobTargetService(JobTargetMapper jobTargetMapper) {
        this(jobTargetMapper, Clock.system(ZONE));
    }

    JobTargetService(JobTargetMapper jobTargetMapper, Clock clock) {
        this.jobTargetMapper = Objects.requireNonNull(jobTargetMapper, "jobTargetMapper");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /** 新建目标岗位。 */
    public JobTargetCreatedResponse create(Long userId, JobTargetRequest request) {
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(request, "request");
        String title = normalizeTitle(request.title());
        String jdText = normalizeJdText(request.jdText());
        JobTarget entity = new JobTarget();
        entity.setUserId(userId);
        entity.setTitle(title);
        entity.setJdText(jdText);
        jobTargetMapper.insert(entity);
        log.info("job target created userId={} jobTargetId={} titleLen={} jdLen={}",
                userId, entity.getId(), title.length(), jdText.length());
        return new JobTargetCreatedResponse(entity.getId(), title, entity.getCreatedAt());
    }

    /** 我的目标岗位分页列表（按创建时间倒序）。 */
    public PageResult<JobTargetSummaryResponse> list(Long userId, int page, int size) {
        Objects.requireNonNull(userId, "userId");
        if (page < 1) {
            throw invalid("page", "page 必须大于等于 1");
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw invalid("size", "size 取值范围 1-" + MAX_PAGE_SIZE);
        }
        Page<JobTarget> result = jobTargetMapper.selectPage(new Page<>(page, size),
                new LambdaQueryWrapper<JobTarget>()
                        .select(JobTarget::getId, JobTarget::getTitle, JobTarget::getJdText, JobTarget::getCreatedAt)
                        .eq(JobTarget::getUserId, userId)
                        .isNull(JobTarget::getDeletedAt)
                        .orderByDesc(JobTarget::getCreatedAt)
                        .orderByDesc(JobTarget::getId));
        List<JobTargetSummaryResponse> list = result.getRecords() == null
                ? List.of()
                : result.getRecords().stream()
                .map(t -> new JobTargetSummaryResponse(t.getId(), t.getTitle(), preview(t.getJdText()), t.getCreatedAt()))
                .toList();
        return PageResult.of(list, page, size, result.getTotal());
    }

    /** 目标岗位详情（仅本人未删除记录；否则 404）。 */
    public JobTargetDetailResponse get(Long userId, Long id) {
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(id, "id");
        JobTarget target = jobTargetMapper.selectActiveByIdAndUser(id, userId);
        if (target == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "目标岗位不存在");
        }
        return new JobTargetDetailResponse(target.getId(), target.getTitle(), target.getJdText(),
                target.getCreatedAt(), target.getUpdatedAt());
    }

    /** 软删目标岗位（仅本人未删除记录；否则 404）。 */
    public void softDelete(Long userId, Long id) {
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(id, "id");
        int rows = jobTargetMapper.softDelete(id, userId, LocalDateTime.now(clock));
        if (rows == 0) {
            throw new BizException(ErrorCode.NOT_FOUND, "目标岗位不存在");
        }
        log.info("job target soft-deleted userId={} jobTargetId={}", userId, id);
    }

    // ---------- 内部辅助 ----------

    private static String normalizeTitle(String raw) {
        String title = raw == null ? null : raw.trim();
        if (title == null || title.isEmpty()) {
            throw invalid("title", "岗位名称不能为空");
        }
        if (title.length() < TITLE_MIN || title.length() > TITLE_MAX) {
            throw invalid("title", "岗位名称需为 " + TITLE_MIN + "-" + TITLE_MAX + " 个字符");
        }
        return title;
    }

    private static String normalizeJdText(String raw) {
        String jdText = raw == null ? null : raw.trim();
        if (jdText == null || jdText.isEmpty()) {
            throw invalid("jdText", "JD 正文不能为空");
        }
        if (jdText.length() < JD_MIN || jdText.length() > JD_MAX) {
            throw invalid("jdText", "JD 正文需为 " + JD_MIN + "-" + JD_MAX + " 个字符");
        }
        return jdText;
    }

    /** JD 摘要：空白折叠为单空格，超长截断并加省略号。 */
    static String preview(String jdText) {
        if (jdText == null) {
            return "";
        }
        String flat = jdText.replaceAll("\\s+", " ").trim();
        return flat.length() <= PREVIEW_LENGTH ? flat : flat.substring(0, PREVIEW_LENGTH) + "…";
    }

    private static BizException invalid(String field, String message) {
        return new BizException(ErrorCode.VALIDATION_FAILED, message, Map.of("field", field));
    }
}
