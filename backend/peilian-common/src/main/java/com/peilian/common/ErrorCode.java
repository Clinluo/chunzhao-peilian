package com.peilian.common;

/**
 * 全局错误码，分段规则见 docs/04-接口与流式协议.md 1.3。
 * code 为业务码，httpStatus 为对应 HTTP 状态码。
 */
public enum ErrorCode {

    OK(0, 200, "ok"),

    // 10xxx 通用 / 参数
    BAD_REQUEST(10001, 400, "请求参数有误"),
    VALIDATION_FAILED(10002, 400, "参数校验失败"),
    UNSUPPORTED_MEDIA_TYPE(10003, 415, "不支持的请求媒体类型"),
    NOT_FOUND(10004, 404, "资源不存在"),
    METHOD_NOT_ALLOWED(10005, 405, "请求方法不支持"),
    CONFLICT(10009, 409, "资源状态冲突"),
    IDEMPOTENCY_KEY_REUSED(10009, 409, "幂等键已被不同请求使用"),
    PAYLOAD_TOO_LARGE(10013, 413, "请求体过大"),
    RATE_LIMITED(10029, 429, "请求过于频繁"),

    // 20xxx 用户 / 认证 / 配额
    UNAUTHORIZED(20001, 401, "未登录或登录已过期"),
    BAD_CREDENTIALS(20002, 401, "邮箱或密码错误"),
    FORBIDDEN(20003, 403, "无访问权限"),
    ACCOUNT_DISABLED(20004, 403, "账号已被禁用"),
    QUOTA_EXCEEDED(20029, 429, "今日配额已用完"),

    // 30xxx 简历
    RESUME_PARSE_FAILED(30001, 422, "简历解析失败"),
    RESUME_DUPLICATE(30002, 409, "简历已存在"),
    FILE_TYPE_NOT_ALLOWED(30003, 415, "不支持的文件类型"),
    RESUME_LIMIT_EXCEEDED(30004, 409, "简历数量已达上限"),

    // 40xxx 面试
    INTERVIEW_ALREADY_IN_PROGRESS(40009, 409, "已有进行中的面试"),
    INTERVIEW_STATE_INVALID(40010, 409, "当前面试状态不允许该操作"),
    TURN_STATE_INVALID(40011, 409, "当前回合状态不允许该操作"),
    REPORT_NOT_READY(40012, 409, "报告尚未生成完成"),

    // 50xxx 社区
    CONTENT_REJECTED(50001, 422, "内容未通过审核"),
    POST_NOT_PUBLISHED(50002, 404, "帖子不存在或未发布"),

    // 60xxx 管理端
    IMPORT_FORMAT_ERROR(60001, 400, "导入文件格式错误"),

    // 70xxx AI 网关
    AI_UNAVAILABLE(70001, 503, "AI 服务暂时不可用"),
    AI_BUDGET_EXCEEDED(70002, 429, "今日 AI 预算已用完"),
    AI_OUTPUT_INVALID(70003, 502, "AI 输出格式异常"),

    // 90xxx 系统
    SYSTEM_ERROR(90000, 500, "系统繁忙，请稍后重试");

    private final int code;
    private final int httpStatus;
    private final String defaultMessage;

    ErrorCode(int code, int httpStatus, String defaultMessage) {
        this.code = code;
        this.httpStatus = httpStatus;
        this.defaultMessage = defaultMessage;
    }

    public int code() {
        return code;
    }

    public int httpStatus() {
        return httpStatus;
    }

    public String defaultMessage() {
        return defaultMessage;
    }
}
