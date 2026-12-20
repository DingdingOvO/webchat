package com.webchat.controller;

import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.webchat.dto.MessageDTO;
import com.webchat.model.User;
import com.webchat.service.ChatService;
import com.webchat.util.ForbiddenException;
import com.webchat.util.UnauthorizedException;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/** /api/chat/search 的 HTTP 层契约测试：认证、参数透传、越权 403。 */
@WebMvcTest(ChatController.class)
class ChatControllerSearchTest {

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

    @Test
    @DisplayName("已登录搜索：返回匹配消息列表")
    void searchReturnsMatches() throws Exception {
        when(authentication.authenticate("token-ok", null)).thenReturn(me);
        when(chatService.searchMessages("开会", 7L, "p2p:2:7", 50))
                .thenReturn(
                        List.of(
                                new MessageDTO(
                                        "m1", 2L, "Bob", 7L, "P2P", "明天开会", Instant.now(), false)));

        mockMvc.perform(
                        get("/api/chat/search")
                                .param("q", "开会")
                                .param("convKey", "p2p:2:7")
                                .header(AuthenticationSupport.HEADER_X_AUTH_TOKEN, "token-ok"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].content").value("明天开会"));
    }

    @Test
    @DisplayName("越权搜索：403")
    void searchForbiddenIs403() throws Exception {
        when(authentication.authenticate("token-ok", null)).thenReturn(me);
        when(chatService.searchMessages(anyString(), eq(7L), anyString(), anyInt()))
                .thenThrow(new ForbiddenException("无权访问该会话"));

        mockMvc.perform(
                        get("/api/chat/search")
                                .param("q", "敏感")
                                .param("convKey", "p2p:8:9")
                                .header(AuthenticationSupport.HEADER_X_AUTH_TOKEN, "token-ok"))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("无 token：401")
    void searchWithoutTokenIs401() throws Exception {
        when(authentication.authenticate(null, null)).thenThrow(new UnauthorizedException("未授权"));

        mockMvc.perform(get("/api/chat/search").param("q", "x").param("convKey", "p2p:2:7"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("limit 参数透传到 service")
    void limitIsPassedThrough() throws Exception {
        when(authentication.authenticate("token-ok", null)).thenReturn(me);
        when(chatService.searchMessages(anyString(), anyLong(), anyString(), anyInt()))
                .thenReturn(List.of());

        mockMvc.perform(
                        get("/api/chat/search")
                                .param("q", "x")
                                .param("convKey", "p2p:2:7")
                                .param("limit", "20")
                                .header(AuthenticationSupport.HEADER_X_AUTH_TOKEN, "token-ok"))
                .andExpect(status().isOk());

        verify(chatService).searchMessages("x", 7L, "p2p:2:7", 20);
    }
}
