package com.peilian.user.internal.security;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.Test;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Date;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JwtServiceTest {

    private static final String SECRET = "0123456789abcdef0123456789abcdef";
    private static final String OTHER_SECRET = "fedcba9876543210fedcba9876543210";
    private static final Instant NOW = Instant.parse("2027-01-05T02:30:00Z");
    private static final Clock FIXED = Clock.fixed(NOW, ZoneOffset.UTC);

    private static JwtProperties props(String secret, String issuer, Duration accessTtl) {
        JwtProperties p = new JwtProperties();
        p.setSecret(secret);
        p.setIssuer(issuer);
        p.setAccessTtl(accessTtl);
        p.setRefreshTtl(Duration.ofDays(7));
        return p;
    }

    private static JwtService service(String secret, String issuer, Duration ttl) {
        return new JwtService(props(secret, issuer, ttl), FIXED);
    }

    @Test
    void issueAndParseRoundTrip() {
        JwtService svc = service(SECRET, "peilian", Duration.ofMinutes(30));
        JwtService.IssuedAccessToken issued = svc.issueAccessToken(42L, "ADMIN");

        assertEquals(1800L, issued.expiresInSeconds());
        assertEquals(3, issued.token().split("\\.").length);

        Optional<JwtService.ParsedAccessToken> parsed = svc.parseAccessToken(issued.token());
        assertTrue(parsed.isPresent());
        assertEquals(42L, parsed.get().userId());
        assertEquals("ADMIN", parsed.get().role());
        assertEquals(32, parsed.get().jti().length());
        assertEquals(NOW.plus(Duration.ofMinutes(30)), parsed.get().expiresAt());
    }

    @Test
    void jtiIsUniquePerToken() {
        JwtService svc = service(SECRET, "peilian", Duration.ofMinutes(30));
        String jti1 = svc.parseAccessToken(svc.issueAccessToken(1L, "USER").token()).orElseThrow().jti();
        String jti2 = svc.parseAccessToken(svc.issueAccessToken(1L, "USER").token()).orElseThrow().jti();
        assertFalse(jti1.equals(jti2));
    }

    @Test
    void expiredTokenRejected() {
        JwtService svc = service(SECRET, "peilian", Duration.ofSeconds(-5));
        String token = svc.issueAccessToken(42L, "USER").token();
        assertEquals(0L, service(SECRET, "peilian", Duration.ofSeconds(-5)).issueAccessToken(42L, "USER").expiresInSeconds());
        assertTrue(svc.parseAccessToken(token).isEmpty());
    }

    @Test
    void tamperedTokenRejected() {
        JwtService svc = service(SECRET, "peilian", Duration.ofMinutes(30));
        String token = svc.issueAccessToken(42L, "USER").token();
        assertTrue(svc.parseAccessToken(token + "x").isEmpty());
        String[] parts = token.split("\\.");
        String forgedPayload = parts[0] + "." + parts[1].substring(0, parts[1].length() - 2) + "AA." + parts[2];
        assertTrue(svc.parseAccessToken(forgedPayload).isEmpty());
    }

    @Test
    void tokenFromOtherSecretRejected() {
        JwtService issuerSvc = service(SECRET, "peilian", Duration.ofMinutes(30));
        JwtService verifierSvc = service(OTHER_SECRET, "peilian", Duration.ofMinutes(30));
        String token = issuerSvc.issueAccessToken(42L, "USER").token();
        assertTrue(verifierSvc.parseAccessToken(token).isEmpty());
    }

    @Test
    void tokenFromOtherIssuerRejected() {
        JwtService issuerSvc = service(SECRET, "other-issuer", Duration.ofMinutes(30));
        JwtService verifierSvc = service(SECRET, "peilian", Duration.ofMinutes(30));
        String token = issuerSvc.issueAccessToken(42L, "USER").token();
        assertTrue(verifierSvc.parseAccessToken(token).isEmpty());
    }

    @Test
    void malformedTokenRejected() {
        JwtService svc = service(SECRET, "peilian", Duration.ofMinutes(30));
        assertTrue(svc.parseAccessToken(null).isEmpty());
        assertTrue(svc.parseAccessToken("").isEmpty());
        assertTrue(svc.parseAccessToken("not.a.jwt").isEmpty());
        assertTrue(svc.parseAccessToken("a.b").isEmpty());
    }

    @Test
    void tokenMissingRequiredClaimsRejected() {
        SecretKey key = Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8));
        String noRole = Jwts.builder()
                .issuer("peilian").subject("42").id("jti-1")
                .issuedAt(Date.from(NOW)).expiration(Date.from(NOW.plusSeconds(60)))
                .signWith(key, Jwts.SIG.HS256).compact();
        String noSubject = Jwts.builder()
                .issuer("peilian").claim("role", "USER").id("jti-1")
                .issuedAt(Date.from(NOW)).expiration(Date.from(NOW.plusSeconds(60)))
                .signWith(key, Jwts.SIG.HS256).compact();
        JwtService svc = service(SECRET, "peilian", Duration.ofMinutes(30));
        assertTrue(svc.parseAccessToken(noRole).isEmpty());
        assertTrue(svc.parseAccessToken(noSubject).isEmpty());
    }

    @Test
    void shortOrMissingSecretFailsFast() {
        IllegalStateException shortSecret = assertThrows(IllegalStateException.class,
                () -> service("0123456789abcdef0123456789abcde", "peilian", Duration.ofMinutes(30)));
        assertTrue(shortSecret.getMessage().contains("32"));
        assertThrows(IllegalStateException.class,
                () -> service(null, "peilian", Duration.ofMinutes(30)));
        assertThrows(IllegalStateException.class,
                () -> service(SECRET, " ", Duration.ofMinutes(30)));
        assertThrows(IllegalStateException.class,
                () -> service(SECRET, "peilian", null));
    }

    @Test
    void nullTokenParseReturnsEmpty() {
        JwtService svc = service(SECRET, "peilian", Duration.ofMinutes(30));
        assertNotNull(svc.issueAccessToken(1L, "USER").token());
        assertTrue(svc.parseAccessToken("   ").isEmpty());
    }
}
