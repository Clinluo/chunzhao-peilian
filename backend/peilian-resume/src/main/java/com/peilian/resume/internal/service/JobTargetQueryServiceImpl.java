package com.peilian.resume.internal.service;

import com.peilian.common.BizException;
import com.peilian.common.ErrorCode;
import com.peilian.resume.api.JobTargetQueryService;
import com.peilian.resume.api.JobTargetView;
import com.peilian.resume.internal.mapper.JobTargetMapper;
import org.springframework.stereotype.Service;

import java.util.Objects;

/**
 * 目标岗位查询契约实现（W2-04）：复用 W2-01 的归属查询，非本人/已软删一律 404。
 */
@Service
public class JobTargetQueryServiceImpl implements JobTargetQueryService {

    private final JobTargetMapper jobTargetMapper;

    public JobTargetQueryServiceImpl(JobTargetMapper jobTargetMapper) {
        this.jobTargetMapper = Objects.requireNonNull(jobTargetMapper, "jobTargetMapper");
    }

    @Override
    public JobTargetView getOwned(Long userId, Long jobTargetId) {
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(jobTargetId, "jobTargetId");
        var target = jobTargetMapper.selectActiveByIdAndUser(jobTargetId, userId);
        if (target == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "目标岗位不存在");
        }
        return new JobTargetView(target.getId(), target.getTitle(), target.getJdText());
    }
}
