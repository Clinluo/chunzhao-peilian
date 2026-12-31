package com.peilian.user.internal.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.peilian.user.internal.entity.UserQuota;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * user_quota 表访问。仅 peilian-user 内部使用。
 *
 * <p>扣减/退回全部是带条件的单条 SQL（以 MySQL 为准，天然并发安全），
 * 调用方依据影响行数判断是否成功，不做“先查后改”。
 */
@Mapper
public interface UserQuotaMapper extends BaseMapper<UserQuota> {

    /** 已有当日记录时条件自增面试已用次数；影响行数 1 表示扣减成功，0 表示当日无记录或已达上限。 */
    @Update("""
            UPDATE user_quota
               SET interview_used = interview_used + 1, updated_at = #{updatedAt}
             WHERE user_id = #{userId} AND usage_date = #{usageDate} AND interview_used < #{limit}
            """)
    int consumeInterview(@Param("userId") Long userId,
                         @Param("usageDate") LocalDate usageDate,
                         @Param("limit") int limit,
                         @Param("updatedAt") LocalDateTime updatedAt);

    /** 同 {@link #consumeInterview}，作用于简历诊断次数。 */
    @Update("""
            UPDATE user_quota
               SET diag_used = diag_used + 1, updated_at = #{updatedAt}
             WHERE user_id = #{userId} AND usage_date = #{usageDate} AND diag_used < #{limit}
            """)
    int consumeDiag(@Param("userId") Long userId,
                    @Param("usageDate") LocalDate usageDate,
                    @Param("limit") int limit,
                    @Param("updatedAt") LocalDateTime updatedAt);

    /** 退回一次面试次数；已用为 0 时不影响任何行（幂等，不下溢）。 */
    @Update("""
            UPDATE user_quota
               SET interview_used = interview_used - 1, updated_at = #{updatedAt}
             WHERE user_id = #{userId} AND usage_date = #{usageDate} AND interview_used > 0
            """)
    int refundInterview(@Param("userId") Long userId,
                        @Param("usageDate") LocalDate usageDate,
                        @Param("updatedAt") LocalDateTime updatedAt);

    /** 退回一次简历诊断次数；已用为 0 时不影响任何行（幂等，不下溢）。 */
    @Update("""
            UPDATE user_quota
               SET diag_used = diag_used - 1, updated_at = #{updatedAt}
             WHERE user_id = #{userId} AND usage_date = #{usageDate} AND diag_used > 0
            """)
    int refundDiag(@Param("userId") Long userId,
                   @Param("usageDate") LocalDate usageDate,
                   @Param("updatedAt") LocalDateTime updatedAt);

    /**
     * 抢占式创建当日记录（INSERT IGNORE）：返回 1 表示本次插入成功（首次扣减），
     * 返回 0 表示并发下已被其他请求插入，调用方应重试条件更新。
     */
    @Insert("""
            INSERT IGNORE INTO user_quota (user_id, usage_date, interview_used, diag_used, created_at, updated_at)
            VALUES (#{userId}, #{usageDate}, #{interviewUsed}, #{diagUsed}, #{createdAt}, #{updatedAt})
            """)
    int insertIfAbsent(@Param("userId") Long userId,
                       @Param("usageDate") LocalDate usageDate,
                       @Param("interviewUsed") int interviewUsed,
                       @Param("diagUsed") int diagUsed,
                       @Param("createdAt") LocalDateTime createdAt,
                       @Param("updatedAt") LocalDateTime updatedAt);
}
