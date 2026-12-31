package com.peilian.user.internal.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.peilian.user.api.UserInfo;
import com.peilian.user.api.UserQueryService;
import com.peilian.user.internal.entity.User;
import com.peilian.user.internal.mapper.UserMapper;
import org.springframework.stereotype.Service;

import java.util.Locale;
import java.util.Optional;

/**
 * {@link UserQueryService} 实现：供 JWT 过滤器与其他模块读取用户信息。
 */
@Service
public class UserQueryServiceImpl implements UserQueryService {

    private final UserMapper userMapper;

    public UserQueryServiceImpl(UserMapper userMapper) {
        this.userMapper = userMapper;
    }

    @Override
    public Optional<UserInfo> findById(Long userId) {
        if (userId == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(userMapper.selectById(userId)).map(this::toInfo);
    }

    @Override
    public Optional<UserInfo> findByEmail(String email) {
        if (email == null || email.isBlank()) {
            return Optional.empty();
        }
        String normalized = email.trim().toLowerCase(Locale.ROOT);
        User user = userMapper.selectOne(new LambdaQueryWrapper<User>().eq(User::getEmail, normalized));
        return Optional.ofNullable(user).map(this::toInfo);
    }

    private UserInfo toInfo(User u) {
        int status = u.getStatus() == null ? 0 : u.getStatus();
        return new UserInfo(u.getId(), u.getEmail(), u.getNickname(), u.getRole(), status, u.getCreatedAt());
    }
}
