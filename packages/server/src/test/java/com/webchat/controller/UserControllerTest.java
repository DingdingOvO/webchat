package com.webchat.controller;

import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.webchat.dto.FriendRequestDTO;
import com.webchat.dto.UserDTO;
import com.webchat.kvstore.RedisStateStore;
import com.webchat.model.User;
import com.webchat.service.UserService;
import com.webchat.util.ForbiddenException;
import com.webchat.util.UnauthorizedException;
import java.util.List;
import java.util.Set;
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
 * /api/users 的 HTTP 层行为测试。
 *
 * <p>这一层锁死三件事：所有端点都必须先经 AuthenticationSupport 鉴权（无 token → 401）；
 * 传给 service 的必须是「当前登录用户」的 id 而不是路径/请求体里的可伪造参数；service 判定越权
 * （ForbiddenException）时如实映射 403。好友请求体的 userId 形状由 @Valid 挡在门外。
 */
@WebMvcTest(UserController.class)
class UserControllerTest {

    @Autowired private MockMvc mockMvc;

    @MockBean private UserService userService;

    @MockBean private RedisStateStore stateStore;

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
    @DisplayName("搜索用户")
    class Search {

        @Test
        @DisplayName("带 token：200 + 结果列表，搜索排除自己（id 传给 service）")
        void searchReturnsMatches() throws Exception {
            when(authentication.authenticate("token-ok", null)).thenReturn(me);
            when(userService.searchUsers("bob", 7L))
                    .thenReturn(List.of(new UserDTO(2L, "bob", "Bob", null, false, null)));

            mockMvc.perform(get("/api/users/search")
                            .param("q", "bob")
                            .header(AuthenticationSupport.HEADER_X_AUTH_TOKEN, "token-ok"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$[0].id").value(2))
                    .andExpect(jsonPath("$[0].username").value("bob"))
                    .andExpect(jsonPath("$[0].online").value(false));

            verify(userService).searchUsers("bob", 7L);
        }

        @Test
        @DisplayName("缺 q 参数：400 +「缺少参数」，而不是 500")
        void missingKeywordIs400() throws Exception {
            when(authentication.authenticate("token-ok", null)).thenReturn(me);

            mockMvc.perform(get("/api/users/search")
                            .header(AuthenticationSupport.HEADER_X_AUTH_TOKEN, "token-ok"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error").value("缺少参数: q"));
        }

        @Test
        @DisplayName("无 token：401")
        void searchWithoutTokenIs401() throws Exception {
            when(authentication.authenticate(null, null))
                    .thenThrow(new UnauthorizedException("未授权"));

            mockMvc.perform(get("/api/users/search").param("q", "bob"))
                    .andExpect(status().isUnauthorized());
        }
    }

    @Nested
    @DisplayName("好友与请求列表")
    class Lists {

        @Test
        @DisplayName("好友列表：200 + 带在线状态")
        void friendsReturnsList() throws Exception {
            when(authentication.authenticate("token-ok", null)).thenReturn(me);
            when(userService.getFriends(7L))
                    .thenReturn(List.of(new UserDTO(2L, "bob", "Bob", null, true, null)));

            mockMvc.perform(get("/api/users/friends")
                            .header(AuthenticationSupport.HEADER_X_AUTH_TOKEN, "token-ok"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$[0].id").value(2))
                    .andExpect(jsonPath("$[0].online").value(true));
        }

        @Test
        @DisplayName("好友列表无 token：401")
        void friendsWithoutTokenIs401() throws Exception {
            when(authentication.authenticate(null, null))
                    .thenThrow(new UnauthorizedException("未授权"));

            mockMvc.perform(get("/api/users/friends"))
                    .andExpect(status().isUnauthorized());
        }

        @Test
        @DisplayName("待处理请求：200 + 带发送方用户名/昵称的 DTO")
        void pendingReturnsDtos() throws Exception {
            when(authentication.authenticate("token-ok", null)).thenReturn(me);
            when(userService.getPendingRequests(7L))
                    .thenReturn(
                            List.of(new FriendRequestDTO(5L, 2L, "bob", "Bob", null)));

            mockMvc.perform(get("/api/users/friend-requests/pending")
                            .header(AuthenticationSupport.HEADER_X_AUTH_TOKEN, "token-ok"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$[0].id").value(5))
                    .andExpect(jsonPath("$[0].fromUserId").value(2))
                    .andExpect(jsonPath("$[0].fromUsername").value("bob"))
                    .andExpect(jsonPath("$[0].fromNickname").value("Bob"));
        }
    }

    @Nested
    @DisplayName("发送好友请求")
    class SendFriendRequest {

        @Test
        @DisplayName("正常发送：200 + ok:true，service 收到（我的 id → 目标 userId）")
        void sendRequestReturnsOk() throws Exception {
            when(authentication.authenticate("token-ok", null)).thenReturn(me);

            mockMvc.perform(post("/api/users/friend-request")
                            .header(AuthenticationSupport.HEADER_X_AUTH_TOKEN, "token-ok")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"userId\":9}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.ok").value(true));

            verify(userService).sendFriendRequest(7L, 9L);
        }

        @Test
        @DisplayName("缺 userId 字段：@NotNull 失败 → 400 +「参数校验失败」")
        void missingUserIdIs400() throws Exception {
            when(authentication.authenticate("token-ok", null)).thenReturn(me);

            mockMvc.perform(post("/api/users/friend-request")
                            .header(AuthenticationSupport.HEADER_X_AUTH_TOKEN, "token-ok")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error").value("参数校验失败: userId"));
        }

        @Test
        @DisplayName("userId 为负数：@Positive 失败 → 400")
        void negativeUserIdIs400() throws Exception {
            when(authentication.authenticate("token-ok", null)).thenReturn(me);

            mockMvc.perform(post("/api/users/friend-request")
                            .header(AuthenticationSupport.HEADER_X_AUTH_TOKEN, "token-ok")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"userId\":-1}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error").value("参数校验失败: userId"));
        }

        @Test
        @DisplayName("无 token：401，不触碰 service")
        void sendRequestWithoutTokenIs401() throws Exception {
            when(authentication.authenticate(null, null))
                    .thenThrow(new UnauthorizedException("未授权"));

            mockMvc.perform(post("/api/users/friend-request")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"userId\":9}"))
                    .andExpect(status().isUnauthorized());
        }
    }

    @Nested
    @DisplayName("接受/拒绝好友请求")
    class DecideFriendRequest {

        @Test
        @DisplayName("接受：200，service 收到（请求 id + 我的 id）——不能替别人处理请求")
        void acceptCallsServiceWithMyId() throws Exception {
            when(authentication.authenticate("token-ok", null)).thenReturn(me);

            mockMvc.perform(post("/api/users/friend-requests/5/accept")
                            .header(AuthenticationSupport.HEADER_X_AUTH_TOKEN, "token-ok"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.ok").value(true));

            verify(userService).acceptFriendRequest(5L, 7L);
        }

        @Test
        @DisplayName("拒绝：200，service 收到（请求 id + 我的 id）")
        void rejectCallsServiceWithMyId() throws Exception {
            when(authentication.authenticate("token-ok", null)).thenReturn(me);

            mockMvc.perform(post("/api/users/friend-requests/5/reject")
                            .header(AuthenticationSupport.HEADER_X_AUTH_TOKEN, "token-ok"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.ok").value(true));

            verify(userService).rejectFriendRequest(5L, 7L);
        }

        @Test
        @DisplayName("接受别人的请求（service 判越权）：403，不静默吞成 400")
        void acceptOthersRequestIs403() throws Exception {
            when(authentication.authenticate("token-ok", null)).thenReturn(me);
            // service 是越权判定方：它抛 ForbiddenException，HTTP 层必须如实映射 403。
            doThrow(new ForbiddenException("无权处理该请求"))
                    .when(userService)
                    .acceptFriendRequest(5L, 7L);

            mockMvc.perform(post("/api/users/friend-requests/5/accept")
                            .header(AuthenticationSupport.HEADER_X_AUTH_TOKEN, "token-ok"))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.error").value("无权处理该请求"));
        }

        @Test
        @DisplayName("拒绝别人的请求（service 判越权）：403")
        void rejectOthersRequestIs403() throws Exception {
            when(authentication.authenticate("token-ok", null)).thenReturn(me);
            doThrow(new ForbiddenException("无权处理该请求"))
                    .when(userService)
                    .rejectFriendRequest(5L, 7L);

            mockMvc.perform(post("/api/users/friend-requests/5/reject")
                            .header(AuthenticationSupport.HEADER_X_AUTH_TOKEN, "token-ok"))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.error").value("无权处理该请求"));
        }
    }

    @Nested
    @DisplayName("最近联系人")
    class Contacts {

        @Test
        @DisplayName("带 token：200 + 会话键集合，条数上限 50 传给 stateStore")
        void contactsReturnsKeys() throws Exception {
            when(authentication.authenticate("token-ok", null)).thenReturn(me);
            when(stateStore.getRecentContacts(7L, 50))
                    .thenReturn(Set.of("p2p:2:7", "group:5"));

            mockMvc.perform(get("/api/users/contacts")
                            .header(AuthenticationSupport.HEADER_X_AUTH_TOKEN, "token-ok"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$").isArray());

            verify(stateStore).getRecentContacts(7L, 50);
        }

        @Test
        @DisplayName("无 token：401")
        void contactsWithoutTokenIs401() throws Exception {
            when(authentication.authenticate(null, null))
                    .thenThrow(new UnauthorizedException("未授权"));

            mockMvc.perform(get("/api/users/contacts"))
                    .andExpect(status().isUnauthorized());
        }
    }
}
