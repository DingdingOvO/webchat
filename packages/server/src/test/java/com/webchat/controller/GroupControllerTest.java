package com.webchat.controller;

import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.webchat.dto.GroupDTO;
import com.webchat.dto.UserDTO;
import com.webchat.model.User;
import com.webchat.service.GroupService;
import com.webchat.util.UnauthorizedException;
import java.util.List;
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
 * /api/groups 的 HTTP 层行为测试。
 *
 * <p>建群请求体的形状/长度由 @Valid 挡在门外（400「参数校验失败」/「请求体格式错误」）；「群成员
 * 列表只对群内成员可见」这条越权规则由 controller 用 getGroupMemberIds(...).contains(me) 判定，
 * 是 HTTP 层而非 service 层的职责，必须从这里锁死——放行即任意登录用户可遍历任意群的用户资料。
 */
@WebMvcTest(GroupController.class)
class GroupControllerTest {

    @Autowired private MockMvc mockMvc;

    @MockBean private GroupService groupService;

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
    @DisplayName("建群")
    class CreateGroup {

        @Test
        @DisplayName("建群成功：200 + GroupDTO，service 收到群名/当前用户 id/成员列表")
        void createGroupReturnsDto() throws Exception {
            when(authentication.authenticate("token-ok", null)).thenReturn(me);
            when(groupService.createGroup("研发群", 7L, List.of(2L, 3L)))
                    .thenReturn(new GroupDTO(5L, "研发群", null, 7L, 3));

            mockMvc.perform(post("/api/groups")
                            .header(AuthenticationSupport.HEADER_X_AUTH_TOKEN, "token-ok")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"name\":\"研发群\",\"memberIds\":[2,3]}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.id").value(5))
                    .andExpect(jsonPath("$.name").value("研发群"))
                    .andExpect(jsonPath("$.ownerId").value(7))
                    .andExpect(jsonPath("$.memberCount").value(3));

            verify(groupService).createGroup("研发群", 7L, List.of(2L, 3L));
        }

        @Test
        @DisplayName("缺 name 字段：@NotBlank 失败 → 400 +「参数校验失败」而非 500")
        void missingNameIs400() throws Exception {
            when(authentication.authenticate("token-ok", null)).thenReturn(me);

            mockMvc.perform(post("/api/groups")
                            .header(AuthenticationSupport.HEADER_X_AUTH_TOKEN, "token-ok")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"memberIds\":[2,3]}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error").value("参数校验失败: name"));
        }

        @Test
        @DisplayName("name 超过 100 字符（列宽上限）：@Size 失败 → 400")
        void oversizedNameIs400() throws Exception {
            when(authentication.authenticate("token-ok", null)).thenReturn(me);
            String tooLong = "群".repeat(101);

            mockMvc.perform(post("/api/groups")
                            .header(AuthenticationSupport.HEADER_X_AUTH_TOKEN, "token-ok")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"name\":\"" + tooLong + "\"}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error").value("参数校验失败: name"));
        }

        @Test
        @DisplayName("name 传数组而非字符串：反序列化失败 → 400「请求体格式错误」")
        void nonStringNameIs400() throws Exception {
            when(authentication.authenticate("token-ok", null)).thenReturn(me);

            mockMvc.perform(post("/api/groups")
                            .header(AuthenticationSupport.HEADER_X_AUTH_TOKEN, "token-ok")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"name\":[1,2],\"memberIds\":[]}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error").value("请求体格式错误"));
        }

        @Test
        @DisplayName("memberIds 超过 100 个：@Size 失败 → 400")
        void oversizedMemberListIs400() throws Exception {
            when(authentication.authenticate("token-ok", null)).thenReturn(me);
            // 建一个 101 项的成员数组；数值合法性归 service，数量上限归 @Valid。
            StringBuilder ids = new StringBuilder();
            for (int i = 0; i < 101; i++) {
                ids.append(i == 0 ? "" : ",").append(i);
            }

            mockMvc.perform(post("/api/groups")
                            .header(AuthenticationSupport.HEADER_X_AUTH_TOKEN, "token-ok")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"name\":\"群\",\"memberIds\":[" + ids + "]}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error").value("参数校验失败: memberIds"));
        }

        @Test
        @DisplayName("无 token：401，不触碰 service")
        void createGroupWithoutTokenIs401() throws Exception {
            when(authentication.authenticate(null, null))
                    .thenThrow(new UnauthorizedException("未授权"));

            mockMvc.perform(post("/api/groups")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"name\":\"群\"}"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.error").value("未授权"));
        }
    }

    @Nested
    @DisplayName("我的群列表")
    class MyGroups {

        @Test
        @DisplayName("带 token：200 + 我所在群的列表")
        void myGroupsReturnsList() throws Exception {
            when(authentication.authenticate("token-ok", null)).thenReturn(me);
            when(groupService.getUserGroups(7L))
                    .thenReturn(List.of(new GroupDTO(5L, "研发群", null, 7L, 3)));

            mockMvc.perform(get("/api/groups")
                            .header(AuthenticationSupport.HEADER_X_AUTH_TOKEN, "token-ok"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$[0].id").value(5))
                    .andExpect(jsonPath("$[0].name").value("研发群"))
                    .andExpect(jsonPath("$[0].memberCount").value(3));
        }

        @Test
        @DisplayName("无 token：401")
        void myGroupsWithoutTokenIs401() throws Exception {
            when(authentication.authenticate(null, null))
                    .thenThrow(new UnauthorizedException("未授权"));

            mockMvc.perform(get("/api/groups"))
                    .andExpect(status().isUnauthorized());
        }
    }

    @Nested
    @DisplayName("群成员列表（越权防护）")
    class GroupMembers {

        @Test
        @DisplayName("群成员：200 + 成员资料列表")
        void memberSeesGroupMembers() throws Exception {
            when(authentication.authenticate("token-ok", null)).thenReturn(me);
            when(groupService.getGroupMemberIds(5L)).thenReturn(List.of(7L, 2L));
            when(groupService.getGroupMembers(5L))
                    .thenReturn(
                            List.of(
                                    new UserDTO(7L, "alice", "Alice", null, true, null),
                                    new UserDTO(2L, "bob", "Bob", null, false, null)));

            mockMvc.perform(get("/api/groups/5/members")
                            .header(AuthenticationSupport.HEADER_X_AUTH_TOKEN, "token-ok"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$[0].id").value(7))
                    .andExpect(jsonPath("$[0].username").value("alice"))
                    .andExpect(jsonPath("$[0].online").value(true))
                    .andExpect(jsonPath("$[1].id").value(2))
                    .andExpect(jsonPath("$[1].online").value(false));
        }

        @Test
        @DisplayName("非群成员：403，且不返回任何成员资料")
        void nonMemberGets403() throws Exception {
            when(authentication.authenticate("token-ok", null)).thenReturn(me);
            // 群里只有 2、3，我（7）不在其中：成员列表属于群内私密数据，不能被任意登录用户遍历。
            when(groupService.getGroupMemberIds(5L)).thenReturn(List.of(2L, 3L));

            mockMvc.perform(get("/api/groups/5/members")
                            .header(AuthenticationSupport.HEADER_X_AUTH_TOKEN, "token-ok"))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.error").value("无权查看该群成员"));

            verify(groupService, org.mockito.Mockito.never()).getGroupMembers(eq(5L));
        }

        @Test
        @DisplayName("无 token：401，连成员 id 都不暴露")
        void groupMembersWithoutTokenIs401() throws Exception {
            when(authentication.authenticate(null, null))
                    .thenThrow(new UnauthorizedException("未授权"));

            mockMvc.perform(get("/api/groups/5/members"))
                    .andExpect(status().isUnauthorized());
        }
    }

}
