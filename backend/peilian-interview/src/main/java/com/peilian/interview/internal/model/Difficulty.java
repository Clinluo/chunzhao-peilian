package com.peilian.interview.internal.model;

import java.util.Arrays;
import java.util.stream.Collectors;

/**
 * 题目难度（questions.difficulty），取值与 docs/03 第 3.3 节一致。
 * 数据库存英文常量（不用 MySQL ENUM），此处负责白名单校验。
 */
public enum Difficulty {

    EASY,
    NORMAL,
    HARD;

    /** 大小写不敏感解析；不合法返回 null（由调用方转成 10002 校验错误）。 */
    public static Difficulty parse(String raw) {
        if (raw == null) {
            return null;
        }
        String normalized = raw.trim();
        for (Difficulty value : values()) {
            if (value.name().equalsIgnoreCase(normalized)) {
                return value;
            }
        }
        return null;
    }

    /** 用于错误提示的合法取值列表，如 "EASY/NORMAL/HARD"。 */
    public static String allowedValues() {
        return Arrays.stream(values()).map(Enum::name).collect(Collectors.joining("/"));
    }
}
