package com.peilian.interview.internal.model;

import java.util.Arrays;
import java.util.stream.Collectors;

/**
 * 题目分类（questions.category），取值与 docs/03 第 3.3 节一致。
 * 数据库存英文常量，此处负责白名单校验（JSONL 导入也走同一校验）。
 */
public enum QuestionCategory {

    /** Java 基础 */
    JAVA_BASIC,
    /** 虚拟机 */
    JVM,
    /** 并发 */
    CONCURRENCY,
    /** MySQL */
    MYSQL,
    /** Redis */
    REDIS,
    /** 消息队列 */
    MQ,
    /** 计算机网络 */
    NETWORK,
    /** 操作系统 */
    OS,
    /** Spring 全家桶 */
    SPRING,
    /** 项目经历 */
    PROJECT,
    /** HR 行为面 */
    HR;

    /** 大小写不敏感解析；不合法返回 null（由调用方转成 10002 校验错误）。 */
    public static QuestionCategory parse(String raw) {
        if (raw == null) {
            return null;
        }
        String normalized = raw.trim();
        for (QuestionCategory value : values()) {
            if (value.name().equalsIgnoreCase(normalized)) {
                return value;
            }
        }
        return null;
    }

    /** 用于错误提示的合法取值列表，如 "JAVA_BASIC/JVM/..."。 */
    public static String allowedValues() {
        return Arrays.stream(values()).map(Enum::name).collect(Collectors.joining("/"));
    }
}
