package com.peilian.user.internal.service;

import com.peilian.common.BizException;
import com.peilian.common.ErrorCode;
import com.peilian.user.internal.dto.LoginRequest;
import com.peilian.user.internal.dto.RegisterRequest;
import com.peilian.user.internal.dto.RegisterResponse;
import com.peilian.user.internal.dto.TokenResponse;
import com.peilian.user.internal.entity.User;
import com.peilian.user.internal.mapper.UserMapper;
import com.peilian.user.internal.security.JwtProperties;
import com.peilian.user.internal.security.JwtService;
import com.peilian.user.internal.security.RefreshTokenService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

    private static final String RAW_PASSWORD = "Passw0rd!";
    private static final String SECRET = "0123456789abcdef0123456789abcdef";

    @Mock
    private UserMapper userMapper;

    @Mock
    private RefreshTokenService refreshTokenService;

    private PasswordEncoder passwordEncoder;
    private JwtService jwtService;
    private AuthService authService;

    @BeforeEach
    void setUp() {
        passwordEncoder = new BCryptPasswordEncoder(4);
        JwtProperties props = new JwtProperties();
        props.setSecret(SECRET);
        props.setIssuer("peilian");
        props.setAccessTtl(Duration.ofMinutes(30));
        props.setRefreshTtl(Duration.ofDays(7));
        jwtService = new JwtService(props);
        authService = new AuthService(userMapper, passwordEncoder, jwtService, refreshTokenService);
    }

    private User user(long id, int status) {
        User u = new User();
        u.setId(id);
        u.setEmail("alice@example.com");
        u.setPasswordHash(passwordEncoder.encode(RAW_PASSWORD));
        u.setNickname("小A");
        u.setRole("USER");
        u.setStatus(status);
        return u;
    }

    private static void assertBiz(BizException ex, ErrorCode code) {
        assertEquals(code, ex.errorCode());
        assertEquals(code.code(), ex.errorCode().code());
        assertEquals(code.defaultMessage(), ex.getMessage());
    }

    // ---------- register ----------

    @Test
    void registerNormalizesAndHashesPassword() {
        when(userMapper.selectCount(any())).thenReturn(0L);
        doAnswer(inv -> {
            User u = inv.getArgument(0);
            u.setId(7L);
            return 1;
        }).when(userMapper).insert(any(User.class));

        RegisterResponse response = authService.register(
                new RegisterRequest("  Alice@Example.COM ", " Passw0rd! ", "  小A  "));

        assertEquals(7L, response.userId());
        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userMapper).insert(captor.capture());
        User saved = captor.getValue();
        assertEquals("alice@example.com", saved.getEmail());
        assertEquals("小A", saved.getNickname());
        assertEquals("USER", saved.getRole());
        assertEquals(1, saved.getStatus());
        assertNotEquals(" Passw0rd! ", saved.getPasswordHash());
        assertTrue(passwordEncoder.matches(" Passw0rd! ", saved.getPasswordHash()));
    }

    @Test
    void registerDuplicateEmailRejected() {
        when(userMapper.selectCount(any())).thenReturn(1L);

        BizException ex = assertThrows(BizException.class, () -> authService.register(
                new RegisterRequest("alice@example.com", "Passw0rd!", "小A")));

        assertEquals(ErrorCode.CONFLICT, ex.errorCode());
        assertEquals("邮箱已注册", ex.getMessage());
        assertEquals(Map.of("field", "email"), ex.data());
        verify(userMapper, never()).insert(any(User.class));
    }

    @Test
    void registerRaceOnUniqueIndexRejected() {
        when(userMapper.selectCount(any())).thenReturn(0L);
        when(userMapper.insert(any(User.class))).thenThrow(new DuplicateKeyException("uk_users_email"));

        BizException ex = assertThrows(BizException.class, () -> authService.register(
                new RegisterRequest("alice@example.com", "Passw0rd!", "小A")));

        assertEquals(ErrorCode.CONFLICT, ex.errorCode());
    }

    @Test
    void registerRejectsPasswordOver72Bytes() {
        String longPassword = "a1" + "密".repeat(30); // 92 UTF-8 字节，但字符数仅 32

        BizException ex = assertThrows(BizException.class, () -> authService.register(
                new RegisterRequest("alice@example.com", longPassword, "小A")));

        assertEquals(ErrorCode.VALIDATION_FAILED, ex.errorCode());
        assertEquals(Map.of("field", "password"), ex.data());
        verifyNoInteractions(userMapper);
    }

    @Test
    void registerRejectsBlankTrimmedNickname() {
        BizException ex = assertThrows(BizException.class, () -> authService.register(
                new RegisterRequest("alice@example.com", "Passw0rd!", "   ")));

        assertEquals(ErrorCode.VALIDATION_FAILED, ex.errorCode());
        assertEquals(Map.of("field", "nickname"), ex.data());
        verifyNoInteractions(userMapper);
    }

    // ---------- login ----------

    @Test
    void loginIssuesTokenPairAndUserSummary() {
        when(userMapper.selectOne(any())).thenReturn(user(5L, 1));
        when(refreshTokenService.issue(5L)).thenReturn("5.jti.secret");

        TokenResponse response = authService.login(new LoginRequest(" ALICE@Example.com ", RAW_PASSWORD));

        assertEquals("Bearer", response.tokenType());
        assertEquals(1800L, response.expiresIn());
        assertEquals("5.jti.secret", response.refreshToken());
        assertEquals(5L, response.user().id());
        assertEquals("小A", response.user().nickname());
        assertEquals("USER", response.user().role());
        assertNotNull(response.accessToken());
        JwtService.ParsedAccessToken parsed = jwtService.parseAccessToken(response.accessToken()).orElseThrow();
        assertEquals(5L, parsed.userId());
        assertEquals("USER", parsed.role());
        verify(refreshTokenService).issue(5L);
    }

    @Test
    void loginWrongPasswordReturns20002() {
        when(userMapper.selectOne(any())).thenReturn(user(5L, 1));

        BizException ex = assertThrows(BizException.class,
                () -> authService.login(new LoginRequest("alice@example.com", "WrongPass1")));

        assertBiz(ex, ErrorCode.BAD_CREDENTIALS);
        verifyNoInteractions(refreshTokenService);
    }

    @Test
    void loginUnknownEmailReturnsSame20002() {
        when(userMapper.selectOne(any())).thenReturn(null);

        BizException ex = assertThrows(BizException.class,
                () -> authService.login(new LoginRequest("nobody@example.com", RAW_PASSWORD)));

        assertBiz(ex, ErrorCode.BAD_CREDENTIALS);
        verifyNoInteractions(refreshTokenService);
    }

    @Test
    void loginDisabledAccountWithCorrectPasswordReturns20004() {
        when(userMapper.selectOne(any())).thenReturn(user(5L, 0));

        BizException ex = assertThrows(BizException.class,
                () -> authService.login(new LoginRequest("alice@example.com", RAW_PASSWORD)));

        assertBiz(ex, ErrorCode.ACCOUNT_DISABLED);
        verifyNoInteractions(refreshTokenService);
    }

    @Test
    void loginDisabledAccountWithWrongPasswordReturns20002ToAvoidLeak() {
        when(userMapper.selectOne(any())).thenReturn(user(5L, 0));

        BizException ex = assertThrows(BizException.class,
                () -> authService.login(new LoginRequest("alice@example.com", "WrongPass1")));

        assertBiz(ex, ErrorCode.BAD_CREDENTIALS);
    }

    @Test
    void loginOverlongPasswordReturns20002WithoutBcryptError() {
        when(userMapper.selectOne(any())).thenReturn(user(5L, 1));

        BizException ex = assertThrows(BizException.class,
                () -> authService.login(new LoginRequest("alice@example.com", "a".repeat(100))));

        assertBiz(ex, ErrorCode.BAD_CREDENTIALS);
    }

    // ---------- refresh ----------

    @Test
    void refreshConsumesOldTokenAndIssuesNewPair() {
        when(refreshTokenService.consume("5.jti.secret")).thenReturn(Optional.of(5L));
        when(userMapper.selectById(5L)).thenReturn(user(5L, 1));
        when(refreshTokenService.issue(5L)).thenReturn("5.newjti.newsecret");

        TokenResponse response = authService.refresh("5.jti.secret");

        assertEquals("5.newjti.newsecret", response.refreshToken());
        assertEquals("Bearer", response.tokenType());
        assertEquals(5L, response.user().id());
        assertFalse(response.accessToken().isBlank());
        verify(refreshTokenService).consume("5.jti.secret");
        verify(refreshTokenService).issue(5L);
    }

    @Test
    void refreshInvalidTokenReturns20001() {
        when(refreshTokenService.consume("bad.token.value")).thenReturn(Optional.empty());

        BizException ex = assertThrows(BizException.class, () -> authService.refresh("bad.token.value"));

        assertEquals(ErrorCode.UNAUTHORIZED, ex.errorCode());
        assertEquals("刷新令牌无效或已过期，请重新登录", ex.getMessage());
        verify(userMapper, never()).selectById(anyLong());
        verify(refreshTokenService, never()).issue(anyLong());
    }

    @Test
    void refreshUnknownUserRevokesAllAndReturns20001() {
        when(refreshTokenService.consume("5.jti.secret")).thenReturn(Optional.of(5L));
        when(userMapper.selectById(5L)).thenReturn(null);

        BizException ex = assertThrows(BizException.class, () -> authService.refresh("5.jti.secret"));

        assertEquals(ErrorCode.UNAUTHORIZED, ex.errorCode());
        verify(refreshTokenService).revokeAll(5L);
        verify(refreshTokenService, never()).issue(anyLong());
    }

    @Test
    void refreshDisabledUserRevokesAllAndReturns20004() {
        when(refreshTokenService.consume("5.jti.secret")).thenReturn(Optional.of(5L));
        when(userMapper.selectById(5L)).thenReturn(user(5L, 0));

        BizException ex = assertThrows(BizException.class, () -> authService.refresh("5.jti.secret"));

        assertBiz(ex, ErrorCode.ACCOUNT_DISABLED);
        verify(refreshTokenService).revokeAll(5L);
        verify(refreshTokenService, never()).issue(anyLong());
    }

    // ---------- logout ----------

    @Test
    void logoutDelegatesToRefreshStore() {
        authService.logout("5.jti.secret");
        verify(refreshTokenService).revoke("5.jti.secret");
    }
}
