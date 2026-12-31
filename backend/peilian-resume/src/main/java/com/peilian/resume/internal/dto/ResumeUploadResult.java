package com.peilian.resume.internal.dto;

/**
 * 上传结果（服务层返回，供控制器决定 202/200 与 duplicated 标记）。
 *
 * @param createdNew true=本次新建；false=命中已有（未删除重复文件或复活软删记录）
 */
public record ResumeUploadResult(Long id, String parseStatus, String fileName, boolean createdNew) {
}
