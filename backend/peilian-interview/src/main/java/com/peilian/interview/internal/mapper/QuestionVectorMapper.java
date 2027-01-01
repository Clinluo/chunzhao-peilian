package com.peilian.interview.internal.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.peilian.interview.internal.entity.QuestionVector;
import org.apache.ibatis.annotations.Mapper;

/** question_vectors 表访问（VectorIndexService 同步/加载/重建使用）。 */
@Mapper
public interface QuestionVectorMapper extends BaseMapper<QuestionVector> {
}
