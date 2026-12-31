package com.peilian.user.internal.config;

import com.peilian.user.api.QuotaType;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 每日配额上限配置（application.yml 的 {@code peilian.quota.*}）。
 * 上限只来自配置、不落表（docs/03 3.1）；管理员单独调额为 P1（quota_override）。
 */
@Component
@ConfigurationProperties(prefix = "peilian.quota")
public class QuotaProperties {

    /** 每日模拟面试场次上限（QuotaType.INTERVIEW）。 */
    private int interviewPerDay = 3;

    /** 每日简历诊断次数上限（QuotaType.RESUME_DIAG）。 */
    private int resumeDiagPerDay = 5;

    public int limitOf(QuotaType type) {
        return switch (type) {
            case INTERVIEW -> interviewPerDay;
            case RESUME_DIAG -> resumeDiagPerDay;
        };
    }

    public int getInterviewPerDay() {
        return interviewPerDay;
    }

    public void setInterviewPerDay(int interviewPerDay) {
        this.interviewPerDay = interviewPerDay;
    }

    public int getResumeDiagPerDay() {
        return resumeDiagPerDay;
    }

    public void setResumeDiagPerDay(int resumeDiagPerDay) {
        this.resumeDiagPerDay = resumeDiagPerDay;
    }
}
