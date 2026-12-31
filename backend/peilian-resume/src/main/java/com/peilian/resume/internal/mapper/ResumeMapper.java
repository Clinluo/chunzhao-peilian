package com.peilian.resume.internal.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.peilian.resume.internal.entity.Resume;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

/**
 * resumes 表访问。仅 peilian-resume 内部使用。
 * 软删条件全部显式写在 SQL/条件构造器中（deleted_at IS NULL），不依赖全局逻辑删除配置。
 */
@Mapper
public interface ResumeMapper extends BaseMapper<Resume> {

    /** 本人未删除的简历；他人或已删除均返回 null（上层统一 404，不泄露存在性）。 */
    @Select("SELECT * FROM resumes WHERE id = #{id} AND user_id = #{userId} AND deleted_at IS NULL")
    Resume selectActiveByIdAndUser(@Param("id") Long id, @Param("userId") Long userId);

    /** 按用户 + 文件哈希查任意状态的记录（含已软删），用于上传去重与复活。 */
    @Select("SELECT * FROM resumes WHERE user_id = #{userId} AND file_hash = #{fileHash} LIMIT 1")
    Resume selectAnyByUserAndHash(@Param("userId") Long userId, @Param("fileHash") String fileHash);

    /** 软删：仅当记录属于本人且尚未删除时生效，返回影响行数。 */
    @Update("""
            UPDATE resumes
               SET deleted_at = #{deletedAt}
             WHERE id = #{id} AND user_id = #{userId} AND deleted_at IS NULL
            """)
    int softDelete(@Param("id") Long id, @Param("userId") Long userId, @Param("deletedAt") LocalDateTime deletedAt);

    /** 解析开始：PENDING/PARSING → PARSING（仅未删除记录）；返回影响行数，0 表示状态已变化。 */
    @Update("""
            UPDATE resumes
               SET parse_status = 'PARSING', updated_at = #{now}
             WHERE id = #{id} AND deleted_at IS NULL AND parse_status IN ('PENDING', 'PARSING')
            """)
    int markParsing(@Param("id") Long id, @Param("now") LocalDateTime now);

    /** 解析成功：写入档案与脱敏文本并置 PARSED（仅未删除且仍为 PENDING/PARSING 的记录）。 */
    @Update("""
            UPDATE resumes
               SET parse_status = 'PARSED', parsed_json = #{parsedJson}, masked_text = #{maskedText},
                   parse_error = NULL, updated_at = #{now}
             WHERE id = #{id} AND deleted_at IS NULL AND parse_status IN ('PENDING', 'PARSING')
            """)
    int markParsed(@Param("id") Long id, @Param("parsedJson") String parsedJson,
                   @Param("maskedText") String maskedText, @Param("now") LocalDateTime now);

    /** 解析终态失败：写入面向用户的原因并置 FAILED（仅未删除且仍为 PENDING/PARSING 的记录）。 */
    @Update("""
            UPDATE resumes
               SET parse_status = 'FAILED', parse_error = #{parseError}, updated_at = #{now}
             WHERE id = #{id} AND deleted_at IS NULL AND parse_status IN ('PENDING', 'PARSING')
            """)
    int markFailed(@Param("id") Long id, @Param("parseError") String parseError, @Param("now") LocalDateTime now);

    /** PENDING 超过给定时间仍未被处理的简历 ID（入队失败/消息丢失的补偿扫描，最多 limit 条）。 */
    @Select("""
            SELECT id FROM resumes
             WHERE parse_status = 'PENDING' AND deleted_at IS NULL AND created_at < #{createdBefore}
             ORDER BY id
             LIMIT #{limit}
            """)
    List<Long> selectStalePendingIds(@Param("createdBefore") LocalDateTime createdBefore,
                                     @Param("limit") int limit);
}
