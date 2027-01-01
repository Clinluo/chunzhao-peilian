package com.peilian.ai.internal.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.peilian.ai.internal.entity.LlmCallLog;
import org.apache.ibatis.annotations.Mapper;

/** AI 调用日志 Mapper（CostLedger 写入；W4 监控查询接入）。 */
@Mapper
public interface LlmCallLogMapper extends BaseMapper<LlmCallLog> {
}
