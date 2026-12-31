package com.peilian.resume.internal.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.peilian.resume.internal.entity.Resume;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;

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
}
