package com.peilian.user.internal.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.peilian.common.BizException;
import com.peilian.common.ErrorCode;
import com.peilian.user.api.CurrentUser;
import com.peilian.user.internal.dto.LoginRequest;
import com.peilian.user.internal.dto.RegisterRequest;
import com.peilian.user.internal.dto.RegisterResponse;
import com.peilian.user.internal.dto.TokenResponse;
import com.peilian.user.internal.entity.User;
import com.peilian.user.internal.mapper.UserMapper;
import com.peilian.user.internal.security.JwtService;
import com.peilian.user.internal.security.RefreshTokenService;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;

/**
 * 认证业务：注册、登录、刷新（轮换 + 复用检测）、登出。
 * <ul>
 *   <li>邮箱统一小写归一化；注册重复邮箱返回 10009 CONFLICT；</li>
 *   <li>登录失败统一返回 20002 BAD_CREDENTIALS（不区分“邮箱不存在/密码错误”，防账号枚举）；
 *       账号不存在时仍执行一次 BCrypt 校验以拉平时序；密码正确但账号被禁用返回 20004；</li>
 *   <li>刷新令牌由 {@link RefreshTokenService} 一次性消费并检测重放；</li>
 *   <li>每次签发同时返回新的 Access Token 与轮换后的 Refresh Token。</li>
 * </ul>
 */
@Service
public class AuthService {

    private static final String MSG_REFRESH_INVALID = "刷新令牌无效或已过期，请重新登录";
    /** BCrypt 仅处理前 72 字节，超出部分会被忽略或抛错，注册时直接拒绝。 */
    private static final int BCRYPT_MAX_PASSWORD_BYTES = 72;

    private final UserMapper userMapper;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final RefreshTokenService refreshTokenService;
    /** 用于“账号不存在”分支的等时校验，避免通过响应时间枚举邮箱。 */
    private final String dummyPasswordHash;

    public AuthService(UserMapper userMapper, PasswordEncoder passwordEncoder,
                       JwtService jwtService, RefreshTokenService refreshTokenService) {
        this.userMapper = userMapper;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.refreshTokenService = refreshTokenService;
        this.dummyPasswordHash = passwordEncoder.encode("peilian-timing-equalizer");
    }

    @Transactional(rollbackFor = Exception.class)
    public RegisterResponse register(RegisterRequest request) {
        String email = normalizeEmail(request.email());
        String nickname = request.nickname() == null ? "" : request.nickname().trim();
        if (nickname.isEmpty()) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "昵称不能为空", Map.of("field", "nickname"));
        }
        if (exceedsBcryptLimit(request.password())) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "密码过长（UTF-8 最多 72 字节）",
                    Map.of("field", "password"));
        }

        Long existing = userMapper.selectCount(new LambdaQueryWrapper<User>().eq(User::getEmail, email));
        if (existing != null && existing > 0) {
            throw new BizException(ErrorCode.CONFLICT, "邮箱已注册", Map.of("field", "email"));
        }

        User user = new User();
        user.setEmail(email);
        user.setPasswordHash(passwordEncoder.encode(request.password()));
        user.setNickname(nickname);
        user.setRole(CurrentUser.ROLE_USER);
        user.setStatus(1);
        try {
            userMapper.insert(user);
        } catch (DuplicateKeyException e) {
            // 并发注册同一邮箱：依赖唯一索引兜底
            throw new BizException(ErrorCode.CONFLICT, "邮箱已注册", Map.of("field", "email"));
        }
        return new RegisterResponse(user.getId());
    }

    public TokenResponse login(LoginRequest request) {
        String email = normalizeEmail(request.email());
        User user = userMapper.selectOne(new LambdaQueryWrapper<User>().eq(User::getEmail, email));
        if (user == null) {
            // 等时校验：无论邮箱是否存在都执行一次 BCrypt
            passwordEncoder.matches(request.password() == null ? "" : request.password(), dummyPasswordHash);
            throw badCredentials();
        }
        if (!passwordMatches(request.password(), user.getPasswordHash())) {
            throw badCredentials();
        }
        if (!isActive(user)) {
            throw new BizException(ErrorCode.ACCOUNT_DISABLED);
        }
        return issueTokens(user);
    }

    public TokenResponse refresh(String refreshToken) {
        Long userId = refreshTokenService.consume(refreshToken)
                .orElseThrow(() -> new BizException(ErrorCode.UNAUTHORIZED, MSG_REFRESH_INVALID));
        User user = userMapper.selectById(userId);
        if (user == null) {
            refreshTokenService.revokeAll(userId);
            throw new BizException(ErrorCode.UNAUTHORIZED, MSG_REFRESH_INVALID);
        }
        if (!isActive(user)) {
            refreshTokenService.revokeAll(userId);
            throw new BizException(ErrorCode.ACCOUNT_DISABLED);
        }
        return issueTokens(user);
    }

    public void logout(String refreshToken) {
        refreshTokenService.revoke(refreshToken);
    }

    // ---------- 内部辅助 ----------

    private TokenResponse issueTokens(User user) {
        JwtService.IssuedAccessToken access = jwtService.issueAccessToken(user.getId(), user.getRole());
        String refreshToken = refreshTokenService.issue(user.getId());
        return TokenResponse.of(access.token(), refreshToken, access.expiresInSeconds(),
                user.getId(), user.getNickname(), user.getRole());
    }

    private boolean passwordMatches(String rawPassword, String passwordHash) {
        if (rawPassword == null || passwordHash == null || exceedsBcryptLimit(rawPassword)) {
            return false;
        }
        try {
            return passwordEncoder.matches(rawPassword, passwordHash);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static boolean isActive(User user) {
        return user.getStatus() != null && user.getStatus() == 1;
    }

    private static boolean exceedsBcryptLimit(String rawPassword) {
        return rawPassword != null
                && rawPassword.getBytes(StandardCharsets.UTF_8).length > BCRYPT_MAX_PASSWORD_BYTES;
    }

    private static String normalizeEmail(String email) {
        return email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
    }

    private static BizException badCredentials() {
        return new BizException(ErrorCode.BAD_CREDENTIALS);
    }
}
