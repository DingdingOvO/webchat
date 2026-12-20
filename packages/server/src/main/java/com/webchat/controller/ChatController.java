package com.webchat.controller;

import com.webchat.dto.MessageDTO;
import com.webchat.model.User;
import com.webchat.service.ChatService;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/chat")
public class ChatController {

    private final ChatService chatService;
    private final AuthenticationSupport authentication;

    public ChatController(ChatService chatService, AuthenticationSupport authentication) {
        this.chatService = chatService;
        this.authentication = authentication;
    }

    @GetMapping("/messages")
    public List<MessageDTO> messages(
            @RequestParam("convKey") String convKey,
            @RequestHeader(value = AuthenticationSupport.HEADER_X_AUTH_TOKEN, required = false)
                    String xAuth,
            @RequestHeader(value = AuthenticationSupport.HEADER_AUTHORIZATION, required = false)
                    String auth) {
        // @why 不能丢弃 authenticate 的返回值：读取会话历史必须知道「是谁在读」，
        // 否则任何登录用户都能枚举 convKey 越权读取他人会话（IDOR）。
        User me = authentication.authenticate(xAuth, auth);
        return chatService.getMessages(convKey, me.getId());
    }

    /** 未读数回填：前端刷新页面后从服务端恢复徽标（此前徽标是纯前端会话态，刷新即丢）。 */
    @GetMapping("/unread")
    public Map<String, Long> unread(
            @RequestHeader(value = AuthenticationSupport.HEADER_X_AUTH_TOKEN, required = false)
                    String xAuth,
            @RequestHeader(value = AuthenticationSupport.HEADER_AUTHORIZATION, required = false)
                    String auth) {
        User me = authentication.authenticate(xAuth, auth);
        return chatService.getUnreadCounts(me.getId());
    }
}
