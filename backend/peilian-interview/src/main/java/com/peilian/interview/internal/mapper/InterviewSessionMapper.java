package com.peilian.interview.internal.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.peilian.interview.internal.entity.InterviewSession;
import org.apache.ibatis.annotations.Mapper;

/**
 * 面试会话 Mapper（W2-04）。
 * 状态迁移不走通用 updateById，统一由 SessionStateMachine 用条件更新（status+version）保证原子性；
 * 进行中会话查询用 LambdaQueryWrapper 在服务层完成。
 */
@Mapper
public interface InterviewSessionMapper extends BaseMapper<InterviewSession> {
}
