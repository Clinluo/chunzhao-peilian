package com.peilian.resume.api;

/**
 * 简历档案快照（供 peilian-interview 出题 / 诊断使用，W2-04）。
 * parsedJson 为解析产物原文（schemaVersion:1），maskedText 为脱敏全文；两者都可能为 null
 * （简历尚未解析完成时 parsedJson/maskedText 为空，调用方须自行校验 parseStatus）。
 *
 * @param resumeId    简历 ID
 * @param fileName    原始文件名
 * @param parseStatus 解析状态（PENDING/PARSING/PARSED/FAILED）
 * @param parsedJson  解析 JSON（未解析时 null）
 * @param maskedText  脱敏文本（未解析时 null）
 */
public record ResumeProfile(Long resumeId,
                            String fileName,
                            String parseStatus,
                            String parsedJson,
                            String maskedText) {

    /** 简历已解析完成（可进入面试/诊断）。 */
    public boolean parsed() {
        return "PARSED".equals(parseStatus);
    }
}
