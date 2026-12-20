package com.webchat.controller;

import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.webchat.model.User;
import com.webchat.service.ChatService;
import com.webchat.util.UnauthorizedException;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * /api/chat/messages 的 HTTP 层行为测试。
 *
 * <p>这一层的职责是：把头部 token 交给 {@link AuthenticationSupport} 鉴权、把「当前用户」传入
 * service、把 service 的结果如实映射为 HTTP 状态码。鉴权谁来做、越权映射成什么状态码，只有
 * 从 HTTP 外面看才能验证——这也是历史上「authenticate 返回值被丢弃导致 IDOR」漏网的层。
 */
@WebMvcTest(ChatController.class)
class ChatControllerTest {

    @Autowired private MockMvc mockMvc;

    @MockBean private ChatService chatService;

    @MockBean private com.webchat.kvstore.StateStore stateStore;

    @MockBean private AuthenticationSupport authentication;

    @Autowired private WebApplicationContext context;

    private final User me = mockUser(7L);

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    private static User mockUser(Long id) {
        User user = org.mockito.Mockito.mock(User.class);
        when(user.getId()).thenReturn(id);
        return user;
    }

    @Nested
    @DisplayName("已登录且有权限")
    class Authorized {

        @Test
        @DisplayName("参与方读取会话历史：200 + 消息列表，service 收到当前用户 id")
        void participantGetsHistory() throws Exception {
            when(authentication.authenticate("token-ok", null)).thenReturn(me);
            when(chatService.getMessages(eq("p2p:7:8"), eq(7L)))
                    .thenReturn(
                            List.of(
                                    new com.webchat.dto.MessageDTO(
                                            "m1", 7L, "me", 8L, "P2P", "hi",
                                            Instant.parse("2026-01-01T00:00:00Z"))));

            mockMvc.perform(get("/api/chat/messages").param("convKey", "p2p:7:8")
                            .header(AuthenticationSupport.HEADER_X_AUTH_TOKEN, "token-ok"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$[0].content").value("hi"))
                    .andExpect(jsonPath("$[0].senderId").value(7));
        }
    }

    @Nested
    @DisplayName("已登录但越权")
    class Forbidden {

        @Test
        @DisplayName("service 判定无权时返回 403，而不是 400 或 200")
        void strangerGets403() throws Exception {
            when(authentication.authenticate("token-stranger", null)).thenReturn(me);
            when(chatService.getMessages(eq("p2p:1:2"), eq(7L)))
                    .thenThrow(new com.webchat.util.ForbiddenException("无权访问该会话"));

            mockMvc.perform(get("/api/chat/messages").param("convKey", "p2p:1:2")
                            .header(AuthenticationSupport.HEADER_X_AUTH_TOKEN, "token-stranger"))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.error").value("无权访问该会话"));
        }
    }

    @Nested
    @DisplayName("未登录")
    class Anonymous {

        @Test
        @DisplayName("缺 token：401，不触碰 service")
        void missingTokenIs401() throws Exception {
            when(authentication.authenticate(null, null))
                    .thenThrow(new UnauthorizedException("未授权"));

            mockMvc.perform(get("/api/chat/messages").param("convKey", "p2p:1:2"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.error").value("未授权"));
        }
    }

    @Nested
    @DisplayName("参数问题")
    class BadParams {

        @Test
        @DisplayName("缺 convKey 参数：400")
        void missingConvKeyIs400() throws Exception {
            when(authentication.authenticate("token-ok", null)).thenReturn(me);

            mockMvc.perform(get("/api/chat/messages")
                            .header(AuthenticationSupport.HEADER_X_AUTH_TOKEN, "token-ok"))
                    .andExpect(status().isBadRequest());
        }
    }
}
