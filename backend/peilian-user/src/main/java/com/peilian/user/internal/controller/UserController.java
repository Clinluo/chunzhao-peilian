package com.peilian.user.internal.controller;

import com.peilian.common.ApiResponse;
import com.peilian.common.BizException;
import com.peilian.common.ErrorCode;
import com.peilian.user.api.CurrentUser;
import com.peilian.user.internal.dto.MeResponse;
import com.peilian.user.internal.dto.NicknameResponse;
import com.peilian.user.internal.dto.UpdateMeRequest;
import com.peilian.user.internal.service.UserService;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 当前用户接口（docs/04 2.1）：
 * GET /api/v1/users/me（信息 + 当日配额）、PATCH /api/v1/users/me（改昵称）。
 * 均要求已登录，只能访问自己（用户 ID 取自认证上下文，不接受客户端传入）。
 */
@RestController
@RequestMapping("/api/v1/users")
public class UserController {

    private final UserService userService;

    public UserController(UserService userService) {
        this.userService = userService;
    }

    @GetMapping("/me")
    public ApiResponse<MeResponse> me(@AuthenticationPrincipal CurrentUser currentUser) {
        return ApiResponse.ok(userService.me(requireUser(currentUser).id()));
    }

    @PatchMapping("/me")
    public ApiResponse<NicknameResponse> updateMe(@AuthenticationPrincipal CurrentUser currentUser,
                                                  @Valid @RequestBody UpdateMeRequest request) {
        return ApiResponse.ok(userService.updateNickname(requireUser(currentUser).id(), request.nickname()));
    }

    private static CurrentUser requireUser(CurrentUser currentUser) {
        if (currentUser == null) {
            // 正常情况下由 SecurityFilterChain 拦截并返回 20001，此处仅防御性兜底
            throw new BizException(ErrorCode.UNAUTHORIZED);
        }
        return currentUser;
    }
}
