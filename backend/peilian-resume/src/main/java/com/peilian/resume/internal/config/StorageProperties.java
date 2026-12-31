package com.peilian.resume.internal.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 简历文件存储配置（application.yml 的 {@code peilian.storage.*}）。
 * root 为文件根目录：local 为 ./data/resumes，prod 为 /opt/peilian/data/resumes（容器挂卷）。
 */
@Component
@ConfigurationProperties(prefix = "peilian.storage")
public class StorageProperties {

    private String root = "./data/resumes";

    public String getRoot() {
        return root;
    }

    public void setRoot(String root) {
        this.root = root;
    }
}
