package com.peilian.interview.internal.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.peilian.interview.internal.entity.InterviewTurn;
import org.apache.ibatis.annotations.Mapper;

/**
 * 面试回合 Mapper（W2-04）。(session_id, seq) 由 uk_turns_session_seq 唯一约束兜底。
 */
@Mapper
public interface InterviewTurnMapper extends BaseMapper<InterviewTurn> {
}
