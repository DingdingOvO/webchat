package com.webchat.controller;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.webchat.model.User;
import com.webchat.service.ChatService;
import com.webchat.util.UnauthorizedException;
import java.util.Map;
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
 * /api/chat/unread 的 HTTP 层行为测试。
 *
 * <p>未读数回填接口的契约：带 token 返回「会话键 → 数量」的 map（键形如 p2p:3:9 / group:5），
 * 无 token 401。键名本身包含冒号，从 HTTP 外面断言可以锁死「没有对键做任何再加工」。
 */
@WebMvcTest(ChatController.class)
class ChatControllerUnreadTest {

    @Autowired private MockMvc mockMvc;

    @MockBean private ChatService chatService;

    @MockBean private com.webchat.kvstore.StateStore stateStore;

    @MockBean private AuthenticationSupport authentication;

    @Autowired private WebApplicationContext context;

    private final User me = me();

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    private static User me() {
        User user = new User("alice", "pw-hash", "Alice");
        user.setId(7L);
        return user;
    }

    @Nested
    @DisplayName("已登录")
    class Authorized {

        @Test
        @DisplayName("返回会话键 → 未读数的 map，键原样透传")
        void unreadReturnsMapBody() throws Exception {
            when(authentication.authenticate("token-ok", null)).thenReturn(me);
            when(chatService.getUnreadCounts(7L)).thenReturn(Map.of("p2p:2:7", 3L, "group:5", 10L));

            mockMvc.perform(get("/api/chat/unread")
                            .header(AuthenticationSupport.HEADER_X_AUTH_TOKEN, "token-ok"))
                    .andExpect(status().isOk())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                    .andExpect(jsonPath("$['p2p:2:7']").value(3))
                    .andExpect(jsonPath("$['group:5']").value(10));
        }

        @Test
        @DisplayName("没有未读时返回空 map（前端据此清空全部徽标）")
        void unreadEmptyReturnsEmptyMap() throws Exception {
            when(authentication.authenticate("token-ok", null)).thenReturn(me);
            when(chatService.getUnreadCounts(7L)).thenReturn(Map.of());

            mockMvc.perform(get("/api/chat/unread")
                            .header(AuthenticationSupport.HEADER_X_AUTH_TOKEN, "token-ok"))
                    .andExpect(status().isOk())
                    .andExpect(content().json("{}"));
        }
    }

    @Nested
    @DisplayName("未登录")
    class Anonymous {

        @Test
        @DisplayName("无 token：401，不暴露未读数")
        void unreadWithoutTokenIs401() throws Exception {
            when(authentication.authenticate(null, null))
                    .thenThrow(new UnauthorizedException("未授权"));

            mockMvc.perform(get("/api/chat/unread"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.error").value("未授权"));
        }
    }
}
