package com.peilian.interview.internal.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.peilian.interview.internal.dto.FullTextHit;
import com.peilian.interview.internal.entity.Question;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * questions 表访问。仅 peilian-interview 内部使用。
 * 基础 CRUD 与条件查询用 LambdaQueryWrapper；全文检索用 FULLTEXT(stem, tags) WITH PARSER ngram。
 */
@Mapper
public interface QuestionMapper extends BaseMapper<Question> {

    /**
     * 全文检索（ngram 自然语言模式，按相关度降序），只取上线题目，可按分类/难度过滤。
     * 返回 topN 条（HybridRetriever 取 20 条做 RRF 融合）。
     */
    @Select("""
            <script>
            SELECT id,
                   MATCH(stem, tags) AGAINST(#{query} IN NATURAL LANGUAGE MODE) AS score
              FROM questions
             WHERE status = 1
               AND MATCH(stem, tags) AGAINST(#{query} IN NATURAL LANGUAGE MODE) &gt; 0
            <if test="category != null"> AND category = #{category} </if>
            <if test="difficulty != null"> AND difficulty = #{difficulty} </if>
             ORDER BY score DESC
             LIMIT #{limit}
            </script>
            """)
    List<FullTextHit> fullTextSearch(@Param("query") String query,
                                     @Param("category") String category,
                                     @Param("difficulty") String difficulty,
                                     @Param("limit") int limit);
}
