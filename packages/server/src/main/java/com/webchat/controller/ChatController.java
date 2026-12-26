package com.webchat.controller;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.webchat.dto.EditMessageRequest;
import com.webchat.dto.FileMessageRequest;
import com.webchat.dto.ImageMessageRequest;
import com.webchat.dto.MessageDTO;
import com.webchat.kvstore.StateStore;
import com.webchat.model.User;
import com.webchat.service.ChatService;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/chat")
public class ChatController {

    private static final Logger LOG = LoggerFactory.getLogger(ChatController.class);

    private final ChatService chatService;
    private final AuthenticationSupport authentication;
    private final StateStore stateStore;
    private final ObjectMapper mapper;

    public ChatController(
            ChatService chatService,
            AuthenticationSupport authentication,
            StateStore stateStore,
            ObjectMapper mapper) {
        this.chatService = chatService;
        this.authentication = authentication;
        this.stateStore = stateStore;
        this.mapper = mapper;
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

    /**
     * 发送图片消息（HTTP 路径）。
     *
     * <p>图片 ~700KB base64 塞不进 64KB 的 WS 文本帧——改走 HTTP 上传，落库后由推送总线 广播 message 事件（与 WS
     * 文本消息的事件同构），发送方与接收方都能实时收到。
     */
    @PostMapping("/messages/image")
    public MessageDTO sendImage(
            @Valid @RequestBody ImageMessageRequest body,
            @RequestHeader(value = AuthenticationSupport.HEADER_X_AUTH_TOKEN, required = false)
                    String xAuth,
            @RequestHeader(value = AuthenticationSupport.HEADER_AUTHORIZATION, required = false)
                    String auth) {
        User me = authentication.authenticate(xAuth, auth);
        MessageDTO dto =
                chatService.sendMessageImage(
                        me.getId(), body.receiverId(), body.type(), body.content());
        broadcastImageMessage(dto);
        return dto;
    }

    /** 图片落库后向会话频道广播事件（群走 group:，私聊走两个 user: 频道——与 WS 路径一致）。 */
    private void broadcastImageMessage(MessageDTO dto) {
        try {
            String json = mapper.writeValueAsString(Map.of("action", "message", "data", dto));
            if ("GROUP".equals(dto.type())) {
                stateStore.publish("group:" + dto.receiverId(), json);
            } else {
                stateStore.publish("user:" + dto.receiverId(), json);
                stateStore.publish("user:" + dto.senderId(), json);
            }
        } catch (JsonProcessingException ex) {
            // 消息已落库，仅广播失败：留 ERROR 供排查（表现为「对方要刷新才能看到图片」）。
            LOG.error("图片消息广播失败", ex);
        }
    }

    /** 撤回消息：仅发送者本人、2 分钟窗口内（窗口与越权由 service 校验）。 */
    @org.springframework.web.bind.annotation.DeleteMapping("/messages/{id}")
    public org.springframework.http.ResponseEntity<?> recall(
            @org.springframework.web.bind.annotation.PathVariable String id,
            @RequestHeader(value = AuthenticationSupport.HEADER_X_AUTH_TOKEN, required = false)
                    String xAuth,
            @RequestHeader(value = AuthenticationSupport.HEADER_AUTHORIZATION, required = false)
                    String auth) {
        User me = authentication.authenticate(xAuth, auth);
        chatService.recallMessage(id, me.getId());
        return org.springframework.http.ResponseEntity.ok(Map.of("ok", true));
    }

    /** 文件本体存储目录（docker 卷挂载点；文件名 UUID 防路径穿越）。 */
    private static final String FILE_DIR =
            java.nio.file.Paths.get(System.getProperty("user.dir"), "data", "files").toString();

    /**
     * 上传文件本体（multipart）→ 返回元数据（kind/name/size/mime/storedName）。 前端拿到元数据后再调 /messages/file
     * 发「文件消息」——本体与消息分离， 消息 content 保持轻量（历史读取不需要拉文件流）。
     */
    @org.springframework.web.bind.annotation.PostMapping("/files")
    public Map<String, Object> uploadFile(
            @org.springframework.web.bind.annotation.RequestParam("file")
                    org.springframework.web.multipart.MultipartFile file,
            @RequestHeader(value = AuthenticationSupport.HEADER_X_AUTH_TOKEN, required = false)
                    String xAuth,
            @RequestHeader(value = AuthenticationSupport.HEADER_AUTHORIZATION, required = false)
                    String auth)
            throws java.io.IOException {
        authentication.authenticate(xAuth, auth);
        if (file.getSize() > 2 * 1024 * 1024) {
            throw new com.webchat.util.BusinessException("文件过大（上限 2MB）");
        }
        String original = file.getOriginalFilename() == null ? "file" : file.getOriginalFilename();
        String safe = original.replaceAll("[^\\w.\\-一-鿿]", "_");
        String storedName = java.util.UUID.randomUUID() + "-" + safe;
        java.nio.file.Path dir = java.nio.file.Paths.get(FILE_DIR);
        java.nio.file.Files.createDirectories(dir);
        java.nio.file.Path target = dir.resolve(storedName).normalize();
        if (!target.startsWith(dir)) {
            throw new com.webchat.util.BusinessException("文件名非法");
        }
        file.transferTo(target);
        return Map.of(
                "kind",
                "file",
                "name",
                original,
                "size",
                file.getSize(),
                "mime",
                file.getContentType() == null ? "application/octet-stream" : file.getContentType(),
                "storedName",
                storedName);
    }

    /** 下载文件本体：storedName 是 UUID 前缀（不可枚举，防路径穿越与直链遍历）。 */
    @org.springframework.web.bind.annotation.GetMapping("/files/{storedName}")
    public org.springframework.http.ResponseEntity<byte[]> downloadFile(
            @org.springframework.web.bind.annotation.PathVariable String storedName,
            @RequestHeader(value = AuthenticationSupport.HEADER_X_AUTH_TOKEN, required = false)
                    String xAuth,
            @RequestHeader(value = AuthenticationSupport.HEADER_AUTHORIZATION, required = false)
                    String auth)
            throws java.io.IOException {
        authentication.authenticate(xAuth, auth);
        if (!storedName.matches("[0-9a-f-]{36}-[\\w.一-鿿-]+")) {
            throw new com.webchat.util.BusinessException("文件名非法");
        }
        java.nio.file.Path dir = java.nio.file.Paths.get(FILE_DIR);
        java.nio.file.Path target = dir.resolve(storedName).normalize();
        if (!target.startsWith(dir) || !java.nio.file.Files.isRegularFile(target)) {
            throw new com.webchat.util.BusinessException("文件不存在");
        }
        byte[] bytes = java.nio.file.Files.readAllBytes(target);
        return org.springframework.http.ResponseEntity.ok()
                .header("Content-Disposition", "attachment; filename=\"" + storedName + "\"")
                .body(bytes);
    }

    /** 发送文件消息（content 为元数据 JSON；事件与图片共用 message 通道）。 */
    @PostMapping("/messages/file")
    public MessageDTO sendFileMessage(
            @jakarta.validation.Valid @RequestBody FileMessageRequest body,
            @RequestHeader(value = AuthenticationSupport.HEADER_X_AUTH_TOKEN, required = false)
                    String xAuth,
            @RequestHeader(value = AuthenticationSupport.HEADER_AUTHORIZATION, required = false)
                    String auth) {
        User me = authentication.authenticate(xAuth, auth);
        MessageDTO dto =
                chatService.sendMessageFile(
                        me.getId(), body.receiverId(), body.type(), body.content());
        broadcastImageMessage(dto);
        return dto;
    }

    /** 编辑消息：仅发送者本人、2 分钟窗口（窗口与越权由 service 校验）。 */
    @org.springframework.web.bind.annotation.PutMapping("/messages/{id}")
    public MessageDTO editMessage(
            @org.springframework.web.bind.annotation.PathVariable String id,
            @jakarta.validation.Valid @RequestBody EditMessageRequest body,
            @RequestHeader(value = AuthenticationSupport.HEADER_X_AUTH_TOKEN, required = false)
                    String xAuth,
            @RequestHeader(value = AuthenticationSupport.HEADER_AUTHORIZATION, required = false)
                    String auth) {
        User me = authentication.authenticate(xAuth, auth);
        return chatService.editMessage(id, me.getId(), body.content());
    }

    /**
     * 会话内消息搜索：按关键词检索当前用户有权访问的某个会话。
     *
     * <p>归属校验在 service 层完成（非参与者直接 403），撤回消息不返回， 结果条数有硬上限——「搜索」不能变成拖库接口。
     */
    @GetMapping("/search")
    public List<MessageDTO> search(
            @RequestParam("q") String keyword,
            @RequestParam("convKey") String convKey,
            @RequestParam(value = "limit", defaultValue = "50") int limit,
            @RequestHeader(value = AuthenticationSupport.HEADER_X_AUTH_TOKEN, required = false)
                    String xAuth,
            @RequestHeader(value = AuthenticationSupport.HEADER_AUTHORIZATION, required = false)
                    String auth) {
        User me = authentication.authenticate(xAuth, auth);
        return chatService.searchMessages(keyword, me.getId(), convKey, limit);
    }

    /** 「@我的」聚合：提到我的全部消息（跳转定位由前端完成）。 */
    @GetMapping("/mentions/me")
    public List<MessageDTO> mentionsMe(
            @RequestHeader(value = AuthenticationSupport.HEADER_X_AUTH_TOKEN, required = false)
                    String xAuth,
            @RequestHeader(value = AuthenticationSupport.HEADER_AUTHORIZATION, required = false)
                    String auth) {
        User me = authentication.authenticate(xAuth, auth);
        return chatService.getMentionsForMe(me.getId());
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
