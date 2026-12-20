package com.webchat.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.webchat.config.SecurityConfig;
import com.webchat.kvstore.StateStore;
import com.webchat.model.User;
import com.webchat.repository.UserRepository;
import com.webchat.util.UnauthorizedException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * /api/users/profile/* 的 HTTP 层行为测试。
 *
 * <p>SettingsController 自带一套手写校验（用户名 3-50、密码 4-100、头像前缀与长度）——这些规则
 * 与 User 列宽/BCrypt 的 72 字节截断直接相关，写错就是「改完资料登录不上」，从 HTTP 外面锁死。
 * 改密成功后必须 bumpPasswordVersion：否则旧 token 不失效，泄漏的 token 还能继续用。
 *
 * <p>BCryptPasswordEncoder 在生产里是 {@link SecurityConfig} 的 @Bean，这里 @Import 该配置用真实
 * 编码器——改密路径要验证「新密码真的被 BCrypt 哈希落库」，用 mock 会把这条断言变成空转。
 */
@WebMvcTest(SettingsController.class)
@Import(SecurityConfig.class)
class SettingsControllerTest {

    @Autowired private MockMvc mockMvc;

    @MockBean private UserRepository userRepo;

    @MockBean private StateStore stateStore;

    @MockBean private AuthenticationSupport authentication;

    @Autowired private WebApplicationContext context;

    /** 与 controller 里注入的是同一实现；BCrypt 校验只依赖哈希自带的盐，跨实例可用。 */
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

    private User me;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
        me = new User("alice", encoder.encode("old-pass"), "Alice");
        me.setId(7L);
    }

    @Nested
    @DisplayName("修改用户名")
    class UpdateUsername {

        @Test
        @DisplayName("改用户名成功：200 + 新用户名回显，用户实体被保存")
        void renameSucceeds() throws Exception {
            when(authentication.authenticate("token-ok", null)).thenReturn(me);

            mockMvc.perform(put("/api/users/profile/username")
                            .header(AuthenticationSupport.HEADER_X_AUTH_TOKEN, "token-ok")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"username\":\"alice-new\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.ok").value(true))
                    .andExpect(jsonPath("$.username").value("alice-new"));

            verify(userRepo).save(me);
            assertThat(me.getUsername()).isEqualTo("alice-new");
        }

        @Test
        @DisplayName("新用户名与当前相同：跳过重名检查直接保存（不误报「已被使用」）")
        void sameUsernameSkipsUniquenessCheck() throws Exception {
            when(authentication.authenticate("token-ok", null)).thenReturn(me);

            mockMvc.perform(put("/api/users/profile/username")
                            .header(AuthenticationSupport.HEADER_X_AUTH_TOKEN, "token-ok")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"username\":\"alice\"}"))
                    .andExpect(status().isOk());

            verify(userRepo, never()).existsByUsername("alice");
        }

        @Test
        @DisplayName("新用户名已被别人占用：400 +「用户名已被使用」")
        void takenUsernameIs400() throws Exception {
            when(authentication.authenticate("token-ok", null)).thenReturn(me);
            when(userRepo.existsByUsername("bob")).thenReturn(true);

            mockMvc.perform(put("/api/users/profile/username")
                            .header(AuthenticationSupport.HEADER_X_AUTH_TOKEN, "token-ok")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"username\":\"bob\"}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error").value("用户名已被使用"));

            verify(userRepo, never()).save(any(User.class));
        }

        @Test
        @DisplayName("用户名 2 字符（低于下限 3）：400")
        void tooShortUsernameIs400() throws Exception {
            when(authentication.authenticate("token-ok", null)).thenReturn(me);

            mockMvc.perform(put("/api/users/profile/username")
                            .header(AuthenticationSupport.HEADER_X_AUTH_TOKEN, "token-ok")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"username\":\"ab\"}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error").value("用户名长度须在 3-50 个字符"));
        }

        @Test
        @DisplayName("用户名 51 字符（超过列宽 50）：400")
        void tooLongUsernameIs400() throws Exception {
            when(authentication.authenticate("token-ok", null)).thenReturn(me);

            mockMvc.perform(put("/api/users/profile/username")
                            .header(AuthenticationSupport.HEADER_X_AUTH_TOKEN, "token-ok")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"username\":\"" + "u".repeat(51) + "\"}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error").value("用户名长度须在 3-50 个字符"));
        }

        @Test
        @DisplayName("用户名为空白/缺字段：400，不落库")
        void blankUsernameIs400() throws Exception {
            when(authentication.authenticate("token-ok", null)).thenReturn(me);

            mockMvc.perform(put("/api/users/profile/username")
                            .header(AuthenticationSupport.HEADER_X_AUTH_TOKEN, "token-ok")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"username\":\"   \"}"))
                    .andExpect(status().isBadRequest());

            verify(userRepo, never()).save(any(User.class));
        }

        @Test
        @DisplayName("无 token：401")
        void renameWithoutTokenIs401() throws Exception {
            when(authentication.authenticate(null, null))
                    .thenThrow(new UnauthorizedException("未授权"));

            mockMvc.perform(put("/api/users/profile/username")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"username\":\"alice-new\"}"))
                    .andExpect(status().isUnauthorized());
        }
    }

    @Nested
    @DisplayName("修改密码")
    class UpdatePassword {

        @Test
        @DisplayName("改密成功：新密码 BCrypt 落库，密码版本被 bump（旧 token 失效）")
        void passwordChangeBumpsVersion() throws Exception {
            when(authentication.authenticate("token-ok", null)).thenReturn(me);

            mockMvc.perform(put("/api/users/profile/password")
                            .header(AuthenticationSupport.HEADER_X_AUTH_TOKEN, "token-ok")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"oldPassword\":\"old-pass\",\"newPassword\":\"new-pass-123\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.ok").value(true));

            // 新密码必须是真 BCrypt 哈希：明文/可逆编码落库都是安全事故。
            assertThat(encoder.matches("new-pass-123", me.getPassword()))
                    .as("落库的应是 new-pass-123 的 BCrypt 哈希")
                    .isTrue();
            verify(userRepo).save(me);
            // 密码版本 +1：改密后旧 token 立即失效，不必等自然过期。
            verify(stateStore).bumpPasswordVersion(7L);
        }

        @Test
        @DisplayName("原密码错误：400 +「原密码错误」，不落库也不 bump 版本")
        void wrongOldPasswordIs400() throws Exception {
            when(authentication.authenticate("token-ok", null)).thenReturn(me);

            mockMvc.perform(put("/api/users/profile/password")
                            .header(AuthenticationSupport.HEADER_X_AUTH_TOKEN, "token-ok")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"oldPassword\":\"not-my-password\",\"newPassword\":\"new-pass-123\"}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error").value("原密码错误"));

            verify(userRepo, never()).save(any(User.class));
            verify(stateStore, never()).bumpPasswordVersion(any());
        }

        @Test
        @DisplayName("新密码 3 字符（低于下限 4）：400")
        void tooShortNewPasswordIs400() throws Exception {
            when(authentication.authenticate("token-ok", null)).thenReturn(me);

            mockMvc.perform(put("/api/users/profile/password")
                            .header(AuthenticationSupport.HEADER_X_AUTH_TOKEN, "token-ok")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"oldPassword\":\"old-pass\",\"newPassword\":\"abc\"}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error").value("密码长度须在 4-100 个字符"));
        }

        @Test
        @DisplayName("新密码 101 字符（超过上限 100，BCrypt 只取前 72 字节）：400")
        void tooLongNewPasswordIs400() throws Exception {
            when(authentication.authenticate("token-ok", null)).thenReturn(me);

            mockMvc.perform(put("/api/users/profile/password")
                            .header(AuthenticationSupport.HEADER_X_AUTH_TOKEN, "token-ok")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"oldPassword\":\"old-pass\",\"newPassword\":\""
                                    + "p".repeat(101) + "\"}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error").value("密码长度须在 4-100 个字符"));
        }

        @Test
        @DisplayName("缺 oldPassword 字段：400")
        void missingOldPasswordIs400() throws Exception {
            when(authentication.authenticate("token-ok", null)).thenReturn(me);

            mockMvc.perform(put("/api/users/profile/password")
                            .header(AuthenticationSupport.HEADER_X_AUTH_TOKEN, "token-ok")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"newPassword\":\"new-pass-123\"}"))
                    .andExpect(status().isBadRequest());

            verify(stateStore, never()).bumpPasswordVersion(any());
        }

        @Test
        @DisplayName("缺 newPassword 字段：400")
        void missingNewPasswordIs400() throws Exception {
            when(authentication.authenticate("token-ok", null)).thenReturn(me);

            mockMvc.perform(put("/api/users/profile/password")
                            .header(AuthenticationSupport.HEADER_X_AUTH_TOKEN, "token-ok")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"oldPassword\":\"old-pass\"}"))
                    .andExpect(status().isBadRequest());
        }
    }

    @Nested
    @DisplayName("修改头像")
    class UpdateAvatar {

        @Test
        @DisplayName("上传合法头像：200 + 截断摘要（不整段回吐 base64），头像落库")
        void validAvatarReturnsPreview() throws Exception {
            when(authentication.authenticate("token-ok", null)).thenReturn(me);
            String avatar = "data:image/png;base64," + "A".repeat(100);

            mockMvc.perform(post("/api/users/profile/avatar")
                            .header(AuthenticationSupport.HEADER_X_AUTH_TOKEN, "token-ok")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"avatar\":\"" + avatar + "\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.ok").value(true))
                    .andExpect(jsonPath("$.avatar").value(avatar.substring(0, 50) + "..."));

            verify(userRepo).save(me);
            assertThat(me.getAvatar()).isEqualTo(avatar);
        }

        @Test
        @DisplayName("上传短于 50 字符的小头像：200 + 完整回显（不截断越界）")
        void smallAvatarIsNotTruncated() throws Exception {
            when(authentication.authenticate("token-ok", null)).thenReturn(me);
            // 历史缺陷：substring(0, 50) 对短头像抛越界异常，表现为「上传小图必 500」。
            String avatar = "data:image/png;base64,QUJD";

            mockMvc.perform(post("/api/users/profile/avatar")
                            .header(AuthenticationSupport.HEADER_X_AUTH_TOKEN, "token-ok")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"avatar\":\"" + avatar + "\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.avatar").value(avatar));
        }

        @Test
        @DisplayName("头像不是 data:image/ 前缀：400（前端只允许 base64 Data URL）")
        void nonDataImagePrefixIs400() throws Exception {
            when(authentication.authenticate("token-ok", null)).thenReturn(me);

            mockMvc.perform(post("/api/users/profile/avatar")
                            .header(AuthenticationSupport.HEADER_X_AUTH_TOKEN, "token-ok")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"avatar\":\"https://cdn.example.com/a.png\"}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error").value("头像必须是 base64 图片（data:image/*）"));

            verify(userRepo, never()).save(any(User.class));
        }

        @Test
        @DisplayName("头像超过 512000 字符：400（防超大字符串入库）")
        void oversizedAvatarIs400() throws Exception {
            when(authentication.authenticate("token-ok", null)).thenReturn(me);
            String avatar = "data:image/png;base64," + "A".repeat(512000 - 1);

            mockMvc.perform(post("/api/users/profile/avatar")
                            .header(AuthenticationSupport.HEADER_X_AUTH_TOKEN, "token-ok")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"avatar\":\"" + avatar + "\"}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error").value("图片过大，请压缩后上传"));

            verify(userRepo, never()).save(any(User.class));
        }

        @Test
        @DisplayName("头像为空字符串：400 +「请选择图片」")
        void blankAvatarIs400() throws Exception {
            when(authentication.authenticate("token-ok", null)).thenReturn(me);

            mockMvc.perform(post("/api/users/profile/avatar")
                            .header(AuthenticationSupport.HEADER_X_AUTH_TOKEN, "token-ok")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"avatar\":\"\"}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error").value("请选择图片"));
        }
    }
}
