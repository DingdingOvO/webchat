package com.webchat.service;

import com.webchat.dto.AuthResponse;
import com.webchat.dto.LoginRequest;
import com.webchat.dto.RegisterRequest;
import com.webchat.kvstore.StateStore;
import com.webchat.model.User;
import com.webchat.repository.UserRepository;
import com.webchat.util.BusinessException;
import com.webchat.util.RateLimitException;
import com.webchat.util.UnauthorizedException;
import com.webchat.util.JwtUtil;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;

@Service
public class AuthService {

    private final UserRepository userRepo;
    private final JwtUtil jwtUtil;
    private final BCryptPasswordEncoder encoder;
    private final StateStore stateStore;

    public AuthService(
            UserRepository userRepo,
            JwtUtil jwtUtil,
            BCryptPasswordEncoder encoder,
            StateStore stateStore) {
        this.userRepo = userRepo;
        this.jwtUtil = jwtUtil;
        this.encoder = encoder;
        this.stateStore = stateStore;
    }

    public AuthResponse register(RegisterRequest req) {
        if (userRepo.existsByUsername(req.username())) {
            throw new BusinessException("用户名已存在");
        }
        String nickname =
                req.nickname() != null && !req.nickname().isBlank()
                        ? req.nickname()
                        : req.username();
        User user = new User(req.username(), encoder.encode(req.password()), nickname);
        user = userRepo.save(user);
        String token = jwtUtil.generateToken(user.getId(), user.getUsername(), 0);
        return new AuthResponse(token, user.getId(), user.getUsername(), user.getNickname());
    }

    public AuthResponse login(LoginRequest req) {
        // 登录限流：连续失败达到上限后锁定 15 分钟（计数窗口即 TTL）。
        // 无限次尝试等于把账号密码交给暴力枚举。
        if (stateStore.isLoginBlocked(req.username())) {
            throw new RateLimitException("尝试过于频繁，请 15 分钟后再试");
        }
        User user =
                userRepo.findByUsername(req.username())
                        .orElseThrow(() -> new BusinessException("用户名或密码错误"));
        if (!encoder.matches(req.password(), user.getPassword())) {
            stateStore.recordLoginFailure(req.username());
            throw new BusinessException("用户名或密码错误");
        }
        stateStore.clearLoginFailures(req.username());
        String token = jwtUtil.generateToken(user.getId(), user.getUsername(), stateStore.getPasswordVersion(user.getId()));
        return new AuthResponse(token, user.getId(), user.getUsername(), user.getNickname());
    }

    public User validateToken(String token) {
        if (!jwtUtil.validateToken(token)) {
            throw new BusinessException("无效 token");
        }
        Long userId = jwtUtil.getUserIdFromToken(token);
        User user = userRepo.findById(userId).orElseThrow(() -> new BusinessException("用户不存在"));
        // 密码版本比对：修改密码后版本号被 bump，旧 token 立即失效（不必等自然过期）。
        if (jwtUtil.getPasswordVersion(token) != stateStore.getPasswordVersion(userId)) {
            throw new UnauthorizedException("登录状态已失效，请重新登录");
        }
        return user;
    }
}
