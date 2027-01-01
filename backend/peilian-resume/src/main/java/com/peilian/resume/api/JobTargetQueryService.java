package com.peilian.resume.api;

import com.peilian.common.BizException;

/**
 * 目标岗位查询契约（peilian-resume 对其他模块暴露，W2-04）。
 */
public interface JobTargetQueryService {

    /**
     * 取本人未删除的目标岗位。
     *
     * @throws BizException NOT_FOUND(10004) 岗位不存在、已删除或不属于该用户
     */
    JobTargetView getOwned(Long userId, Long jobTargetId);
}
