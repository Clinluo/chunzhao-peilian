package com.peilian.user.internal.service;

import com.peilian.common.BizException;
import com.peilian.common.ErrorCode;
import com.peilian.user.api.QuotaService;
import com.peilian.user.internal.dto.MeResponse;
import com.peilian.user.internal.dto.NicknameResponse;
import com.peilian.user.internal.entity.User;
import com.peilian.user.internal.mapper.UserMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;

/**
 * 当前用户资料服务：/users/me 聚合用户信息与当日配额、修改昵称。
 */
@Service
public class UserService {

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final int NICKNAME_MAX_LENGTH = 40;

    private final UserMapper userMapper;
    private final QuotaService quotaService;
    private final Clock clock;

    @Autowired
    public UserService(UserMapper userMapper, QuotaService quotaService) {
        this(userMapper, quotaService, Clock.system(ZONE));
    }

    UserService(UserMapper userMapper, QuotaService quotaService, Clock clock) {
        this.userMapper = userMapper;
        this.quotaService = quotaService;
        this.clock = clock;
    }

    /** 我的信息 + 当日（Asia/Shanghai）配额快照。 */
    public MeResponse me(Long userId) {
        User user = userMapper.selectById(userId);
        if (user == null) {
            throw new BizException(ErrorCode.UNAUTHORIZED);
        }
        LocalDate today = LocalDate.now(clock);
        return new MeResponse(user.getId(), user.getEmail(), user.getNickname(), user.getRole(),
                quotaService.remaining(userId, today));
    }

    /** 修改昵称（首尾空白去除后 1~40 字符），返回最新昵称。 */
    public NicknameResponse updateNickname(Long userId, String nickname) {
        String trimmed = nickname == null ? "" : nickname.trim();
        if (trimmed.isEmpty()) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "昵称不能为空", Map.of("field", "nickname"));
        }
        if (trimmed.length() > NICKNAME_MAX_LENGTH) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "昵称最多 40 个字符", Map.of("field", "nickname"));
        }
        User patch = new User();
        patch.setId(userId);
        patch.setNickname(trimmed);
        int updated = userMapper.updateById(patch);
        if (updated == 0) {
            throw new BizException(ErrorCode.NOT_FOUND, "用户不存在");
        }
        return new NicknameResponse(userId, trimmed);
    }
}
