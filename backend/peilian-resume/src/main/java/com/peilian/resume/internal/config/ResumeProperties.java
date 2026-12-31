package com.peilian.resume.internal.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 简历上传限制配置（application.yml 的 {@code peilian.resume.*}，docs/01 2.2）。
 */
@Component
@ConfigurationProperties(prefix = "peilian.resume")
public class ResumeProperties {

    /** 单个简历文件大小上限（MB），默认 5；Spring multipart 另有 8MB 硬上限兜底。 */
    private int maxSizeMb = 5;

    /** 单用户最多保留的未删除简历份数，默认 10。 */
    private int maxPerUser = 10;

    public long maxSizeBytes() {
        return maxSizeMb * 1024L * 1024L;
    }

    public int getMaxSizeMb() {
        return maxSizeMb;
    }

    public void setMaxSizeMb(int maxSizeMb) {
        this.maxSizeMb = maxSizeMb;
    }

    public int getMaxPerUser() {
        return maxPerUser;
    }

    public void setMaxPerUser(int maxPerUser) {
        this.maxPerUser = maxPerUser;
    }
}
