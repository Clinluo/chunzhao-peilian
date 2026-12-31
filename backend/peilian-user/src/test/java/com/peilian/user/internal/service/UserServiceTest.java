package com.peilian.user.internal.service;

import com.peilian.common.BizException;
import com.peilian.common.ErrorCode;
import com.peilian.user.api.QuotaService;
import com.peilian.user.api.QuotaSnapshot;
import com.peilian.user.internal.dto.MeResponse;
import com.peilian.user.internal.dto.NicknameResponse;
import com.peilian.user.internal.entity.User;
import com.peilian.user.internal.mapper.UserMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class UserServiceTest {

    private static final long UID = 7L;
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 31);
    private static final Clock FIXED = Clock.fixed(Instant.parse("2026-12-31T02:00:00Z"), ZoneId.of("Asia/Shanghai"));

    @Mock
    private UserMapper userMapper;

    @Mock
    private QuotaService quotaService;

    private UserService userService;

    @BeforeEach
    void setUp() {
        userService = new UserService(userMapper, quotaService, FIXED);
    }

    private static User user() {
        User u = new User();
        u.setId(UID);
        u.setEmail("alice@example.com");
        u.setNickname("小A");
        u.setRole("USER");
        u.setStatus(1);
        return u;
    }

    @Test
    void meReturnsProfileAndTodayQuota() {
        QuotaSnapshot snapshot = new QuotaSnapshot(TODAY, 3, 1, 2, 5, 0, 5);
        when(userMapper.selectById(UID)).thenReturn(user());
        when(quotaService.remaining(UID, TODAY)).thenReturn(snapshot);

        MeResponse me = userService.me(UID);

        assertEquals(new MeResponse(UID, "alice@example.com", "小A", "USER", snapshot), me);
        verify(quotaService).remaining(UID, TODAY);
    }

    @Test
    void meMissingUserThrowsUnauthorized() {
        when(userMapper.selectById(UID)).thenReturn(null);

        BizException ex = assertThrows(BizException.class, () -> userService.me(UID));

        assertEquals(ErrorCode.UNAUTHORIZED, ex.errorCode());
        verifyNoInteractions(quotaService);
    }

    @Test
    void updateNicknameTrimsAndReturnsResult() {
        when(userMapper.updateById(any(User.class))).thenReturn(1);

        NicknameResponse response = userService.updateNickname(UID, "  小C  ");

        assertEquals(new NicknameResponse(UID, "小C"), response);
        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userMapper).updateById(captor.capture());
        assertEquals(UID, captor.getValue().getId());
        assertEquals("小C", captor.getValue().getNickname());
        assertEquals(null, captor.getValue().getEmail());
    }

    @Test
    void updateNicknameAcceptsFortyChars() {
        String nickname = "春".repeat(40);
        when(userMapper.updateById(any(User.class))).thenReturn(1);

        NicknameResponse response = userService.updateNickname(UID, nickname);

        assertEquals(nickname, response.nickname());
    }

    @Test
    void updateNicknameBlankRejected() {
        for (String blank : new String[]{null, "", "   "}) {
            BizException ex = assertThrows(BizException.class, () -> userService.updateNickname(UID, blank));
            assertEquals(ErrorCode.VALIDATION_FAILED, ex.errorCode());
            assertEquals("nickname", ((Map<?, ?>) ex.data()).get("field"));
        }
        verifyNoInteractions(userMapper);
    }

    @Test
    void updateNicknameTooLongRejected() {
        BizException ex = assertThrows(BizException.class,
                () -> userService.updateNickname(UID, "春".repeat(41)));

        assertEquals(ErrorCode.VALIDATION_FAILED, ex.errorCode());
        assertEquals("nickname", ((Map<?, ?>) ex.data()).get("field"));
        verify(userMapper, never()).updateById(any(User.class));
    }

    @Test
    void updateNicknameMissingUserThrowsNotFound() {
        when(userMapper.updateById(any(User.class))).thenReturn(0);

        BizException ex = assertThrows(BizException.class, () -> userService.updateNickname(UID, "小C"));

        assertEquals(ErrorCode.NOT_FOUND, ex.errorCode());
    }
}
