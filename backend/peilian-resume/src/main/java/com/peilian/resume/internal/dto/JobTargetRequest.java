package com.peilian.resume.internal.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 新建目标岗位请求（POST /api/v1/job-targets，docs/04 2.2，W2-01）。
 * 标题 2-80 个字符，JD 正文 30-5000 个字符（按去除首尾空白后的字符数计，Service 再校验一次）。
 */
public record JobTargetRequest(
        @NotBlank(message = "岗位名称不能为空")
        @Size(min = 2, max = 80, message = "岗位名称需为 2-80 个字符")
        String title,

        @NotBlank(message = "JD 正文不能为空")
        @Size(min = 30, max = 5000, message = "JD 正文需为 30-5000 个字符")
        String jdText) {
}
