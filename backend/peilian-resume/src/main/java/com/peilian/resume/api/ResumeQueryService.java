package com.peilian.resume.api;

import com.peilian.common.BizException;

/**
 * 简历查询契约（peilian-resume 对其他模块暴露，W2-04）。
 * 只读、不含写操作；归属校验失败一律 404（不泄露存在性，见 docs/04 2.2）。
 */
public interface ResumeQueryService {

    /**
     * 取本人简历档案（未软删）。
     *
     * @throws BizException NOT_FOUND(10004) 简历不存在或不属于该用户
     */
    ResumeProfile getProfile(Long userId, Long resumeId);
}
