package com.webchat.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.webchat.dto.LoginRequest;
import com.webchat.dto.RegisterRequest;
import com.webchat.kvstore.StateStore;
import com.webchat.model.User;
import com.webchat.repository.UserRepository;
import com.webchat.util.BusinessException;
import com.webchat.util.RateLimitException;
import com.webchat.util.UnauthorizedException;
import com.webchat.util.JwtUtil;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

/**
 * 认证服务的行为测试：登录限流与密码版本失效是账号安全的两道闸。
 *
 * <p>用户可感知的承诺：
 *
 * <ul>
 *   <li>连续输错密码到上限后，短时间内不能再试（429 语义，暴力枚举被挡住）；
 *   <li>改过密码后，泄漏出去的旧 token 立刻作废，不必等 24 小时自然过期。
 * </ul>
 */
class AuthServiceTest {

    private UserRepository userRepo;
    private JwtUtil jwtUtil;
    private StateStore stateStore;
    private AuthService service;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

    @BeforeEach
    void setUp() {
        userRepo = mock(UserRepository.class);
        jwtUtil = mock(JwtUtil.class);
        stateStore = mock(StateStore.class);
        service = new AuthService(userRepo, jwtUtil, encoder, stateStore);
    }

    private User storedUser() {
        return new User("alice", encoder.encode("pass12345"), "Alice");
    }

    // ---------- 登录限流 ----------

    @Test
    @DisplayName("连续失败达到上限后，登录被限流拒绝（不再碰密码比对）")
    void loginIsBlockedAfterRepeatedFailures() {
        when(stateStore.isLoginBlocked("alice")).thenReturn(true);
        when(userRepo.findByUsername("alice")).thenReturn(Optional.of(storedUser()));

        assertThatThrownBy(() -> service.login(new LoginRequest("alice", "pass12345")))
                .isInstanceOf(RateLimitException.class)
                .hasMessageContaining("频繁");

        verify(stateStore, never()).recordLoginFailure(anyString());
    }

    @Test
    @DisplayName("密码错误会记录一次失败")
    void wrongPasswordRecordsFailure() {
        when(stateStore.isLoginBlocked("alice")).thenReturn(false);
        when(userRepo.findByUsername("alice")).thenReturn(Optional.of(storedUser()));

        assertThatThrownBy(() -> service.login(new LoginRequest("alice", "wrong")))
                .isInstanceOf(BusinessException.class);

        verify(stateStore).recordLoginFailure("alice");
    }

    @Test
    @DisplayName("登录成功后清零失败计数")
    void successfulLoginClearsFailures() {
        when(stateStore.isLoginBlocked("alice")).thenReturn(false);
        when(userRepo.findByUsername("alice")).thenReturn(Optional.of(storedUser()));
        when(jwtUtil.generateToken(anyLong(), anyString(), anyLong())).thenReturn("tok");
        when(stateStore.getPasswordVersion(1L)).thenReturn(0L);
        User user = storedUser();
        when(userRepo.save(any(User.class))).thenReturn(user);
        // 存量用户 id 由 save 生成，这里直接给实体设置
        org.mockito.Mockito.doAnswer(
                        inv -> {
                            ((User) inv.getArgument(0)).setId(1L);
                            return inv.getArgument(0);
                        })
                .when(userRepo)
                .save(any(User.class));

        service.login(new LoginRequest("alice", "pass12345"));

        verify(stateStore).clearLoginFailures("alice");
    }

    // ---------- 密码版本 ----------

    @Test
    @DisplayName("修改密码后（版本号已 bump），旧 token 校验失败")
    void tokenWithStalePasswordVersionIsRejected() {
        User user = storedUser();
        user.setId(1L);
        when(jwtUtil.validateToken("old-token")).thenReturn(true);
        when(jwtUtil.getUserIdFromToken("old-token")).thenReturn(1L);
        when(userRepo.findById(1L)).thenReturn(Optional.of(user));
        when(jwtUtil.getPasswordVersion("old-token")).thenReturn(0L);
        when(stateStore.getPasswordVersion(1L)).thenReturn(1L); // 已改密

        assertThatThrownBy(() -> service.validateToken("old-token"))
                .isInstanceOf(UnauthorizedException.class)
                .hasMessageContaining("失效");
    }

    @Test
    @DisplayName("密码版本一致的 token 正常通过")
    void tokenWithMatchingPasswordVersionPasses() {
        User user = storedUser();
        user.setId(1L);
        when(jwtUtil.validateToken("tok")).thenReturn(true);
        when(jwtUtil.getUserIdFromToken("tok")).thenReturn(1L);
        when(userRepo.findById(1L)).thenReturn(Optional.of(user));
        when(jwtUtil.getPasswordVersion("tok")).thenReturn(3L);
        when(stateStore.getPasswordVersion(1L)).thenReturn(3L);

        assertThat(service.validateToken("tok").getUsername()).isEqualTo("alice");
    }

    @Test
    @DisplayName("签名非法的 token 直接拒绝，不做后续查询")
    void invalidSignatureRejected() {
        when(jwtUtil.validateToken("forged")).thenReturn(false);

        assertThatThrownBy(() -> service.validateToken("forged"))
                .isInstanceOf(BusinessException.class);
        verify(userRepo, never()).findById(anyLong());
    }

    // ---------- 注册 ----------

    @Test
    @DisplayName("用户名重复注册被拒绝")
    void duplicateUsernameIsRejected() {
        when(userRepo.existsByUsername("alice")).thenReturn(true);

        assertThatThrownBy(() -> service.register(new RegisterRequest("alice", "pass12345", null)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("已存在");
    }

    @Test
    @DisplayName("注册成功返回可用 token 与用户信息")
    void registerReturnsTokenAndUser() {
        when(userRepo.existsByUsername("bob")).thenReturn(false);
        org.mockito.Mockito.doAnswer(
                        inv -> {
                            ((User) inv.getArgument(0)).setId(9L);
                            return inv.getArgument(0);
                        })
                .when(userRepo)
                .save(any(User.class));
        when(jwtUtil.generateToken(9L, "bob", 0L)).thenReturn("tok-bob");

        var response = service.register(new RegisterRequest("bob", "pass12345", "Bob"));

        assertThat(response.token()).isEqualTo("tok-bob");
        assertThat(response.username()).isEqualTo("bob");
        assertThat(response.nickname()).isEqualTo("Bob");
    }

    @Test
    @DisplayName("未提供昵称时回退到用户名")
    void nicknameFallsBackToUsername() {
        when(userRepo.existsByUsername("bob")).thenReturn(false);
        org.mockito.Mockito.doAnswer(
                        inv -> {
                            ((User) inv.getArgument(0)).setId(9L);
                            return inv.getArgument(0);
                        })
                .when(userRepo)
                .save(any(User.class));
        when(jwtUtil.generateToken(9L, "bob", 0L)).thenReturn("tok-bob");

        var response = service.register(new RegisterRequest("bob", "pass12345", null));

        assertThat(response.nickname()).isEqualTo("bob");
    }
}
