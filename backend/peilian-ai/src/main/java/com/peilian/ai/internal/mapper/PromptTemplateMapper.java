package com.peilian.ai.internal.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.peilian.ai.internal.entity.PromptTemplate;
import org.apache.ibatis.annotations.Mapper;

/** Prompt 模板 Mapper（PromptRegistry 读 ACTIVE 版本；写路径 W5 后管接入）。 */
@Mapper
public interface PromptTemplateMapper extends BaseMapper<PromptTemplate> {
}
