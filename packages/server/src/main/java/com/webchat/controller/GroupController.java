package com.webchat.controller;

import com.webchat.dto.CreateGroupRequest;
import com.webchat.dto.GroupDTO;
import com.webchat.dto.UserDTO;
import com.webchat.model.User;
import com.webchat.service.GroupService;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/groups")
public class GroupController {

    private final GroupService groupService;
    private final AuthenticationSupport authentication;

    public GroupController(GroupService groupService, AuthenticationSupport authentication) {
        this.groupService = groupService;
        this.authentication = authentication;
    }

    @PostMapping
    public GroupDTO createGroup(
            @Valid @RequestBody CreateGroupRequest body,
            @RequestHeader(value = AuthenticationSupport.HEADER_X_AUTH_TOKEN, required = false)
                    String xAuth,
            @RequestHeader(value = AuthenticationSupport.HEADER_AUTHORIZATION, required = false)
                    String auth) {
        User me = authentication.authenticate(xAuth, auth);
        // 群名与成员列表的形状/长度由 @Valid 挡在门外；成员 id 数值合法性（存在性）由 service 校验。
        return groupService.createGroup(body.name(), me.getId(), body.memberIds());
    }

    @GetMapping
    public List<GroupDTO> myGroups(
            @RequestHeader(value = AuthenticationSupport.HEADER_X_AUTH_TOKEN, required = false)
                    String xAuth,
            @RequestHeader(value = AuthenticationSupport.HEADER_AUTHORIZATION, required = false)
                    String auth) {
        User me = authentication.authenticate(xAuth, auth);
        return groupService.getUserGroups(me.getId());
    }

    /** 群成员列表只对群内成员可见：任意登录用户不该能遍历任意群的用户资料（越权）。 */
    @GetMapping("/{id}/members")
    public ResponseEntity<?> groupMembers(
            @PathVariable Long id,
            @RequestHeader(value = AuthenticationSupport.HEADER_X_AUTH_TOKEN, required = false)
                    String xAuth,
            @RequestHeader(value = AuthenticationSupport.HEADER_AUTHORIZATION, required = false)
                    String auth) {
        User me = authentication.authenticate(xAuth, auth);
        if (!groupService.getGroupMemberIds(id).contains(me.getId())) {
            return ResponseEntity.status(403).body(Map.of("error", "无权查看该群成员"));
        }
        return ResponseEntity.ok(groupService.getGroupMembers(id));
    }
}
