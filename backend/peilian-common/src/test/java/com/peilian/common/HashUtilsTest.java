package com.peilian.common;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

class HashUtilsTest {

    @Test
    void sha256Hex_knownVector() {
        assertThat(HashUtils.sha256Hex("abc"))
                .isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
        assertThat(HashUtils.sha256Hex("abc".getBytes(StandardCharsets.UTF_8)))
                .isEqualTo(HashUtils.sha256Hex("abc"));
    }

    @Test
    void sha256Hex_shortVectorAndNull() {
        assertThat(HashUtils.sha256Hex(""))
                .isEqualTo("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855");
        assertThat(HashUtils.sha256Hex((String) null)).isNull();
        assertThat(HashUtils.sha256Hex((byte[]) null)).isNull();
    }

    @Test
    void hmacSha256Hex_knownVector() {
        assertThat(HashUtils.hmacSha256Hex("key", "The quick brown fox jumps over the lazy dog"))
                .isEqualTo("f7bc83f430538424b13298e6aa6fb143ef4d59a14946175997479dbc2d1a3cd8");
        assertThat(HashUtils.hmacSha256Hex(null, "x")).isNull();
        assertThat(HashUtils.hmacSha256Hex("k", null)).isNull();
    }

    @Test
    void constantTimeEquals() {
        assertThat(HashUtils.constantTimeEquals("abc", "abc")).isTrue();
        assertThat(HashUtils.constantTimeEquals("abc", "abd")).isFalse();
        assertThat(HashUtils.constantTimeEquals(null, "abc")).isFalse();
    }
}
