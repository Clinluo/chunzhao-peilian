package com.peilian.resume.internal.service;

import com.peilian.common.BizException;
import com.peilian.common.ErrorCode;
import com.peilian.resume.api.ResumeProfile;
import com.peilian.resume.api.ResumeQueryService;
import com.peilian.resume.internal.entity.Resume;
import com.peilian.resume.internal.mapper.ResumeMapper;
import org.springframework.stereotype.Service;

import java.util.Objects;

/**
 * 简历查询契约实现（W2-04）：供面试/诊断模块校验简历归属与解析状态。
 * 归属校验失败一律 404；是否 PARSED 由调用方结合 {@link ResumeProfile#parsed()} 判断。
 */
@Service
public class ResumeQueryServiceImpl implements ResumeQueryService {

    private final ResumeMapper resumeMapper;

    public ResumeQueryServiceImpl(ResumeMapper resumeMapper) {
        this.resumeMapper = Objects.requireNonNull(resumeMapper, "resumeMapper");
    }

    @Override
    public ResumeProfile getProfile(Long userId, Long resumeId) {
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(resumeId, "resumeId");
        Resume resume = resumeMapper.selectActiveByIdAndUser(resumeId, userId);
        if (resume == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "简历不存在");
        }
        return new ResumeProfile(resume.getId(), resume.getFileName(), resume.getParseStatus(),
                resume.getParsedJson(), resume.getMaskedText());
    }
}
