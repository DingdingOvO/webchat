package com.webchat.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.webchat.dto.AuthResponse;
import com.webchat.model.User;
import com.webchat.service.AuthService;
import com.webchat.util.BusinessException;
import com.webchat.util.UnauthorizedException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * /api/auth 的 HTTP 层行为测试。
 *
 * <p>这一层的职责边界：@Valid 负责把字段形状/长度挡在门外（400「参数校验失败」），service
 * 负责业务规则（重复注册名 400），AuthenticationSupport 负责凭证（/me 的 200/401）。从 HTTP
 * 外面看才能验证这些职责没有被错位——比如 @Valid 失败若漏了 MethodArgumentNotValidException
 * 处理器，客户端只会看到 500「服务器内部错误」，无法据此修正请求。
 */
@WebMvcTest(AuthController.class)
class AuthControllerTest {

    @Autowired private MockMvc mockMvc;

    @MockBean private AuthService authService;

    @MockBean private AuthenticationSupport authentication;

    @Autowired private WebApplicationContext context;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    private static User me(Long id, String username, String nickname, String avatar) {
        User user = new User(username, "pw-hash", nickname);
        user.setId(id);
        user.setAvatar(avatar);
        return user;
    }

    @Nested
    @DisplayName("注册")
    class Register {

        @Test
        @DisplayName("注册成功：200 + token 与用户信息")
        void registerReturnsTokenAndProfile() throws Exception {
            when(authService.register(any(com.webchat.dto.RegisterRequest.class)))
                    .thenReturn(new AuthResponse("jwt-token", 7L, "alice", "Alice"));

            mockMvc.perform(post("/api/auth/register")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"username\":\"alice\",\"password\":\"pass1234\",\"nickname\":\"Alice\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.token").value("jwt-token"))
                    .andExpect(jsonPath("$.userId").value(7))
                    .andExpect(jsonPath("$.username").value("alice"))
                    .andExpect(jsonPath("$.nickname").value("Alice"));
        }

        @Test
        @DisplayName("用户名重复：service 抛业务异常 → 400 + 原始消息")
        void duplicateUsernameIs400() throws Exception {
            when(authService.register(any(com.webchat.dto.RegisterRequest.class)))
                    .thenThrow(new BusinessException("用户名已存在"));

            mockMvc.perform(post("/api/auth/register")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"username\":\"alice\",\"password\":\"pass1234\"}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error").value("用户名已存在"));
        }

        @Test
        @DisplayName("缺 username 字段：@NotBlank 失败 → 400 +「参数校验失败」而非 500")
        void missingUsernameIs400() throws Exception {
            mockMvc.perform(post("/api/auth/register")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"password\":\"pass1234\"}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error").value("参数校验失败: username"));
        }

        @Test
        @DisplayName("username 为空白字符串：@NotBlank 失败 → 400")
        void blankUsernameIs400() throws Exception {
            mockMvc.perform(post("/api/auth/register")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"username\":\"   \",\"password\":\"pass1234\"}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error").value("参数校验失败: username"));
        }

        @Test
        @DisplayName("username 少于 3 字符：@Size 失败 → 400")
        void shortUsernameIs400() throws Exception {
            mockMvc.perform(post("/api/auth/register")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"username\":\"ab\",\"password\":\"pass1234\"}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error").value("参数校验失败: username"));
        }

        @Test
        @DisplayName("username 超过 50 字符（列宽上限）：@Size 失败 → 400")
        void oversizedUsernameIs400() throws Exception {
            String tooLong = "u".repeat(51);
            mockMvc.perform(post("/api/auth/register")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"username\":\"" + tooLong + "\",\"password\":\"pass1234\"}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error").value("参数校验失败: username"));
        }

        @Test
        @DisplayName("缺 password 字段：@NotBlank 失败 → 400")
        void missingPasswordIs400() throws Exception {
            mockMvc.perform(post("/api/auth/register")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"username\":\"alice\"}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error").value("参数校验失败: password"));
        }

        @Test
        @DisplayName("password 少于 4 字符：@Size 失败 → 400")
        void shortPasswordIs400() throws Exception {
            mockMvc.perform(post("/api/auth/register")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"username\":\"alice\",\"password\":\"abc\"}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error").value("参数校验失败: password"));
        }
    }

    @Nested
    @DisplayName("登录")
    class Login {

        @Test
        @DisplayName("登录成功：200 + token 与用户信息")
        void loginReturnsTokenAndProfile() throws Exception {
            when(authService.login(any(com.webchat.dto.LoginRequest.class)))
                    .thenReturn(new AuthResponse("jwt-token", 7L, "alice", "Alice"));

            mockMvc.perform(post("/api/auth/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"username\":\"alice\",\"password\":\"pass1234\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.token").value("jwt-token"))
                    .andExpect(jsonPath("$.userId").value(7));
        }

        @Test
        @DisplayName("凭证错误：service 抛业务异常 → 400，不泄漏「用户不存在/密码错」细节")
        void wrongCredentialsAre400() throws Exception {
            when(authService.login(any(com.webchat.dto.LoginRequest.class)))
                    .thenThrow(new BusinessException("用户名或密码错误"));

            mockMvc.perform(post("/api/auth/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"username\":\"alice\",\"password\":\"wrong-pass\"}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error").value("用户名或密码错误"));
        }

        @Test
        @DisplayName("缺 password 字段：@NotBlank 失败 → 400")
        void missingPasswordIs400() throws Exception {
            mockMvc.perform(post("/api/auth/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"username\":\"alice\"}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error").value("参数校验失败: password"));
        }

        @Test
        @DisplayName("username 为空白字符串：@NotBlank 失败 → 400")
        void blankUsernameIs400() throws Exception {
            mockMvc.perform(post("/api/auth/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"username\":\"   \",\"password\":\"pass1234\"}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error").value("参数校验失败: username"));
        }
    }

    @Nested
    @DisplayName("当前用户信息（/me）")
    class Me {

        @Test
        @DisplayName("带有效 token：200 + id/用户名/昵称，头像为空时回退空串")
        void meWithTokenReturnsProfile() throws Exception {
            when(authentication.authenticate("token-ok", null))
                    .thenReturn(me(7L, "alice", "Alice", null));

            mockMvc.perform(get("/api/auth/me")
                            .header(AuthenticationSupport.HEADER_X_AUTH_TOKEN, "token-ok"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.id").value(7))
                    .andExpect(jsonPath("$.username").value("alice"))
                    .andExpect(jsonPath("$.nickname").value("Alice"))
                    .andExpect(jsonPath("$.avatar").value(""));
        }

        @Test
        @DisplayName("带有效 token 且有头像：200 + 头像原样回显")
        void meWithAvatarReturnsIt() throws Exception {
            when(authentication.authenticate("token-ok", null))
                    .thenReturn(me(7L, "alice", "Alice", "data:image/png;base64,QUJD"));

            mockMvc.perform(get("/api/auth/me")
                            .header(AuthenticationSupport.HEADER_X_AUTH_TOKEN, "token-ok"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.avatar").value("data:image/png;base64,QUJD"));
        }

        @Test
        @DisplayName("无 token：401，不触碰 AuthService 的用户查询")
        void meWithoutTokenIs401() throws Exception {
            when(authentication.authenticate(null, null))
                    .thenThrow(new UnauthorizedException("未授权"));

            mockMvc.perform(get("/api/auth/me"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.error").value("未授权"));
        }
    }
}
