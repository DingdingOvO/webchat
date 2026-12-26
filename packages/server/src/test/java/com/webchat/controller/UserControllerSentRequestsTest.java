package com.webchat.controller;

import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.webchat.dto.FriendRequestDTO;
import com.webchat.model.User;
import com.webchat.service.UserService;
import com.webchat.util.UnauthorizedException;
import java.time.LocalDateTime;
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

/**
 * 「我发出的好友申请」列表（新的朋友页发出栏）。此前只有「收到的」——发出方
 * 无法回看自己申请了谁、是否还挂起，社交闭环缺一半。
 */
@WebMvcTest(UserController.class)
class UserControllerSentRequestsTest {

    @Autowired private MockMvc mockMvc;

    @MockBean private UserService userService;
    @MockBean private AuthenticationSupport authentication;
    @MockBean private com.webchat.kvstore.RedisStateStore stateStore;

    @Autowired private WebApplicationContext context;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    private static User mockUser(Long id) {
        User user = org.mockito.Mockito.mock(User.class);
        when(user.getId()).thenReturn(id);
        return user;
    }

    @Test
    @DisplayName("列出我发出的待处理申请（带接收方昵称而非裸 id）")
    void listsSentPendingWithReceiverNickname() throws Exception {
        // 先构造 mock 用户再进 when——thenReturn 参数里嵌套 when() 会触发 UnfinishedStubbing
        User me = mockUser(7L);
        when(authentication.authenticate("tok", null)).thenReturn(me);
        when(userService.getSentRequests(7L))
                .thenReturn(
                        List.of(
                                new FriendRequestDTO(
                                        11L, 7L, "alice", "Alice", LocalDateTime.now())));

        mockMvc.perform(get("/api/users/friend-requests/sent")
                        .header(AuthenticationSupport.HEADER_X_AUTH_TOKEN, "tok"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].fromUserId").value(7))
                .andExpect(jsonPath("$[0].fromNickname").value("Alice"));
    }

    @Test
    @DisplayName("未登录 401")
    void requiresAuth() throws Exception {
        when(authentication.authenticate(null, null))
                .thenThrow(new UnauthorizedException("未授权")); // thenThrow 无参数求值，安全

        mockMvc.perform(get("/api/users/friend-requests/sent"))
                .andExpect(status().isUnauthorized());
    }
}
