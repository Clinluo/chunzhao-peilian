package com.peilian.user.internal.security;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

class RefreshTokenServiceTest {

    private static final String JTI = "0123456789abcdef0123456789abcdef";
    private static final String SECRET = "A".repeat(43);

    @Test
    void formatAndParseRoundTrip() {
        String token = RefreshTokenService.formatToken(123456789012345678L, JTI, SECRET);
        RefreshTokenService.ParsedRefreshToken parsed = RefreshTokenService.parse(token);
        assertNotNull(parsed);
        assertEquals(123456789012345678L, parsed.userId());
        assertEquals(JTI, parsed.jti());
        assertEquals(SECRET, parsed.secret());
        assertEquals(3, token.split("\\.", -1).length);
    }

    @Test
    void malformedTokensRejected() {
        assertNull(RefreshTokenService.parse(null));
        assertNull(RefreshTokenService.parse(""));
        assertNull(RefreshTokenService.parse("abc"));
        assertNull(RefreshTokenService.parse("1.2.3"));
        assertNull(RefreshTokenService.parse("1." + JTI));
        assertNull(RefreshTokenService.parse("1." + JTI + "." + SECRET + ".extra"));
        assertNull(RefreshTokenService.parse("0." + JTI + "." + SECRET));
        assertNull(RefreshTokenService.parse("-1." + JTI + "." + SECRET));
        assertNull(RefreshTokenService.parse("abc." + JTI + "." + SECRET));
        assertNull(RefreshTokenService.parse("12345678901234567890." + JTI + "." + SECRET));
    }

    @Test
    void malformedJtiRejected() {
        assertNull(RefreshTokenService.parse("1." + JTI.substring(1) + "." + SECRET)); // 31 位
        assertNull(RefreshTokenService.parse("1." + JTI + "0." + SECRET)); // 33 位
        assertNull(RefreshTokenService.parse("1." + JTI.toUpperCase() + "." + SECRET)); // 大写 hex
        assertNull(RefreshTokenService.parse("1." + "g".repeat(32) + "." + SECRET)); // 非 hex
    }

    @Test
    void malformedSecretRejected() {
        assertNull(RefreshTokenService.parse("1." + JTI + "." + "A".repeat(42)));
        assertNull(RefreshTokenService.parse("1." + JTI + "." + "A".repeat(44)));
        assertNull(RefreshTokenService.parse("1." + JTI + "." + "A".repeat(42) + "+"));
        assertNull(RefreshTokenService.parse("1." + JTI + "." + "A".repeat(42) + "="));
    }
}
