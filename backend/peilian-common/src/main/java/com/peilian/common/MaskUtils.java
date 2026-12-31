package com.peilian.common;

import java.util.regex.Pattern;

/**
 * 脱敏工具：用于日志、AI Prompt、简历档案等处的手机号 / 邮箱 / 姓名 / 文本替换。
 * 原则：空值原样返回；非预期格式不抛异常，尽量做保守遮蔽。
 */
public final class MaskUtils {

    /** 中国大陆 11 位手机号（前后不能紧邻数字，避免把长数字串截断造成误伤）。 */
    private static final Pattern PHONE = Pattern.compile("(?<!\\d)(1[3-9]\\d)\\d{4}(\\d{4})(?!\\d)");
    /** 邮箱（尽量宽松，覆盖常见字符集）。 */
    private static final Pattern EMAIL = Pattern.compile("([A-Za-z0-9._%+-])[A-Za-z0-9._%+-]*@([A-Za-z0-9.-]+\\.[A-Za-z]{2,})");
    /** 18 位二代身份证号。 */
    private static final Pattern ID_CARD = Pattern.compile("(?<![0-9A-Za-z])([1-9]\\d{5})\\d{8}(\\d{3}[0-9Xx])(?![0-9A-Za-z])");

    private MaskUtils() {
    }

    /** 手机号：138****5678；无法识别为 11 位手机号时，保留前 3 后 2，中间用 **** 替代。 */
    public static String maskPhone(String phone) {
        if (phone == null || phone.isBlank()) {
            return phone;
        }
        String v = phone.trim();
        if (v.length() == 11 && v.chars().allMatch(Character::isDigit)) {
            return v.substring(0, 3) + "****" + v.substring(7);
        }
        if (v.length() <= 4) {
            return "*".repeat(v.length());
        }
        if (v.length() <= 7) {
            return v.charAt(0) + "****" + v.charAt(v.length() - 1);
        }
        return v.substring(0, 3) + "****" + v.substring(v.length() - 2);
    }

    /** 邮箱：zhangsan@example.com -> z***@example.com。 */
    public static String maskEmail(String email) {
        if (email == null || email.isBlank()) {
            return email;
        }
        String v = email.trim();
        int at = v.indexOf('@');
        if (at <= 0 || at == v.length() - 1) {
            return maskGeneric(v);
        }
        String local = v.substring(0, at);
        String domain = v.substring(at + 1);
        return local.charAt(0) + "***@" + domain;
    }

    /** 姓名：保留首字（姓），其余替换为 *。如 陈伟国 -> 陈**，张三 -> 张*。 */
    public static String maskName(String name) {
        if (name == null || name.isBlank()) {
            return name;
        }
        String v = name.trim();
        if (v.length() == 1) {
            return v.charAt(0) + "*";
        }
        return v.charAt(0) + "*".repeat(v.length() - 1);
    }

    /**
     * 文本脱敏：替换其中的手机号、邮箱、身份证号，其余内容保持不变。
     * 用于简历正文入库前的 {@code masked_text}。
     */
    public static String maskText(String text) {
        if (text == null || text.isBlank()) {
            return text;
        }
        String out = PHONE.matcher(text).replaceAll("$1****$2");
        out = EMAIL.matcher(out).replaceAll("$1***@$2");
        out = ID_CARD.matcher(out).replaceAll("$1********$2");
        return out;
    }

    private static String maskGeneric(String v) {
        if (v.length() <= 2) {
            return "*".repeat(v.length());
        }
        return v.charAt(0) + "***" + v.charAt(v.length() - 1);
    }
}
