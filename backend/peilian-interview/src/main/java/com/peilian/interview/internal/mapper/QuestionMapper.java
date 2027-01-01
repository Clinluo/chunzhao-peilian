package com.peilian.interview.internal.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.peilian.interview.internal.entity.Question;
import org.apache.ibatis.annotations.Mapper;

/**
 * questions 表访问。仅 peilian-interview 内部使用。
 * W2-01 仅需基础 CRUD 与条件查询（LambdaQueryWrapper）；全文检索 SQL 在 W2-03 接入。
 */
@Mapper
public interface QuestionMapper extends BaseMapper<Question> {
}
