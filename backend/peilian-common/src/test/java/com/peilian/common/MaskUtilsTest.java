package com.peilian.common;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class MaskUtilsTest {

    @Test
    void maskPhone_standardMobile() {
        assertThat(MaskUtils.maskPhone("13812345678")).isEqualTo("138****5678");
    }

    @Test
    void maskPhone_nullAndBlankKept() {
        assertThat(MaskUtils.maskPhone(null)).isNull();
        assertThat(MaskUtils.maskPhone("   ")).isEqualTo("   ");
    }

    @Test
    void maskPhone_irregularLengthsAreConservativelyMasked() {
        assertThat(MaskUtils.maskPhone("12345")).isEqualTo("1****5");
        assertThat(MaskUtils.maskPhone("123")).isEqualTo("***");
        assertThat(MaskUtils.maskPhone("+8613812345678")).isEqualTo("+86****78");
    }

    @Test
    void maskEmail_keepsFirstCharAndDomain() {
        assertThat(MaskUtils.maskEmail("zhangsan@example.com")).isEqualTo("z***@example.com");
        assertThat(MaskUtils.maskEmail("a@b.cn")).isEqualTo("a***@b.cn");
    }

    @Test
    void maskEmail_invalidFallsBackToGenericMask() {
        assertThat(MaskUtils.maskEmail("not-an-email")).isEqualTo("n***l");
        assertThat(MaskUtils.maskEmail(null)).isNull();
    }

    @Test
    void maskName_keepsSurnameAndMasksRest() {
        assertThat(MaskUtils.maskName("陈伟国")).isEqualTo("陈**");
        assertThat(MaskUtils.maskName("张三")).isEqualTo("张*");
        assertThat(MaskUtils.maskName("李")).isEqualTo("李*");
        assertThat(MaskUtils.maskName("  ")).isEqualTo("  ");
        assertThat(MaskUtils.maskName(null)).isNull();
    }

    @Test
    void maskText_replacesPhoneEmailAndIdCard() {
        String raw = "联系人手机 13812345678，邮箱 zhang.san@test.com，身份证 110105199001011234，"
                + "QQ 群 123456789012，项目预算 888888。";
        String masked = MaskUtils.maskText(raw);

        assertThat(masked).contains("138****5678");
        assertThat(masked).contains("z***@test.com");
        assertThat(masked).contains("110105********1234");
        assertThat(masked).doesNotContain("13812345678", "zhang.san@test.com", "110105199001011234");
        // 与脱敏无关的文本保持不变
        assertThat(masked).contains("QQ 群 123456789012，项目预算 888888");
    }

    @Test
    void maskText_nullAndBlankKept() {
        assertThat(MaskUtils.maskText(null)).isNull();
        assertThat(MaskUtils.maskText(" ")).isEqualTo(" ");
    }
}
