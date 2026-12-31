package com.peilian.user.internal.security;

import com.peilian.common.ErrorCode;
import com.peilian.user.api.CurrentUser;
import com.peilian.user.api.UserInfo;
import com.peilian.user.api.UserQueryService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;
import java.util.Optional;

/**
 * 解析 {@code Authorization: Bearer <accessToken>} 并建立认证上下文。
 * <ul>
 *   <li>token 有效且用户正常 → 设置 principal 为 {@link CurrentUser}，权限 ROLE_{role}（role 取数据库当前值）；</li>
 *   <li>token 无效/过期 → 不认证，并记录 20001 供入口点使用（放行接口不受影响）；</li>
 *   <li>用户不存在 → 20001；用户被禁用 → 20004（受保护接口返回 403）；</li>
 *   <li>不抛异常、不直接写响应，统一交给 SecurityFilterChain 的入口点处理。</li>
 * </ul>
 */
@Component
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    public static final String AUTH_ERROR_ATTRIBUTE = "peilian.auth.errorCode";

    private static final String BEARER_PREFIX = "Bearer ";

    private final JwtService jwtService;
    private final UserQueryService userQueryService;

    public JwtAuthenticationFilter(JwtService jwtService, UserQueryService userQueryService) {
        this.jwtService = jwtService;
        this.userQueryService = userQueryService;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String token = resolveBearer(request);
        if (token != null && SecurityContextHolder.getContext().getAuthentication() == null) {
            authenticate(request, token);
        }
        chain.doFilter(request, response);
    }

    private void authenticate(HttpServletRequest request, String token) {
        Optional<JwtService.ParsedAccessToken> parsed = jwtService.parseAccessToken(token);
        if (parsed.isEmpty()) {
            request.setAttribute(AUTH_ERROR_ATTRIBUTE, ErrorCode.UNAUTHORIZED);
            return;
        }
        Optional<UserInfo> userOpt = userQueryService.findById(parsed.get().userId());
        if (userOpt.isEmpty()) {
            request.setAttribute(AUTH_ERROR_ATTRIBUTE, ErrorCode.UNAUTHORIZED);
            return;
        }
        UserInfo user = userOpt.get();
        if (!user.active()) {
            request.setAttribute(AUTH_ERROR_ATTRIBUTE, ErrorCode.ACCOUNT_DISABLED);
            return;
        }
        CurrentUser principal = new CurrentUser(user.id(), user.email(), user.nickname(), user.role());
        UsernamePasswordAuthenticationToken authentication = UsernamePasswordAuthenticationToken.authenticated(
                principal, null, List.of(new SimpleGrantedAuthority("ROLE_" + user.role())));
        authentication.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));
        SecurityContextHolder.getContext().setAuthentication(authentication);
    }

    private static String resolveBearer(HttpServletRequest request) {
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (header == null || header.length() <= BEARER_PREFIX.length()
                || !header.regionMatches(true, 0, BEARER_PREFIX, 0, BEARER_PREFIX.length())) {
            return null;
        }
        String token = header.substring(BEARER_PREFIX.length()).trim();
        return token.isEmpty() ? null : token;
    }
}
