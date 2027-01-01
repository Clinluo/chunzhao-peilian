package com.peilian.resume.internal.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.peilian.resume.internal.entity.JobTarget;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;

/**
 * job_targets 表访问。仅 peilian-resume 内部使用。
 * 软删条件显式写在 SQL / 条件构造器里（deleted_at IS NULL）。
 */
@Mapper
public interface JobTargetMapper extends BaseMapper<JobTarget> {

    /** 本人未删除的目标岗位；他人或已删除均返回 null（上层统一 404，不泄露存在性）。 */
    @Select("SELECT * FROM job_targets WHERE id = #{id} AND user_id = #{userId} AND deleted_at IS NULL")
    JobTarget selectActiveByIdAndUser(@Param("id") Long id, @Param("userId") Long userId);

    /** 软删：仅当记录属于本人且尚未删除时生效，返回影响行数。 */
    @Update("""
            UPDATE job_targets
               SET deleted_at = #{deletedAt}
             WHERE id = #{id} AND user_id = #{userId} AND deleted_at IS NULL
            """)
    int softDelete(@Param("id") Long id, @Param("userId") Long userId, @Param("deletedAt") LocalDateTime deletedAt);
}
