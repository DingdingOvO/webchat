package com.webchat.websocket;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.webchat.dto.MessageDTO;
import com.webchat.kvstore.RedisStateStore;
import com.webchat.model.User;
import com.webchat.push.WebPushService;
import com.webchat.service.AuthService;
import com.webchat.service.ChatService;
import com.webchat.service.GroupService;
import com.webchat.util.BusinessException;
import com.webchat.util.LogSanitizer;
import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import java.io.IOException;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

@Component
public class ChatWebSocketHandler extends TextWebSocketHandler {

    private static final Logger LOG = LoggerFactory.getLogger(ChatWebSocketHandler.class);

    private static final String ATTR_USER_ID = "userId";
    private static final String GROUP = "GROUP";
    private static final String P2P = "P2P";
    private static final String KEY_TYPE = "type";
    private static final String KEY_RECEIVER_ID = "receiverId";
    private static final String KEY_CONVERSATION_KEY = "conversationKey";
    private static final String TYPE_AUTH = "auth";

    private final AuthService authService;
    private final ChatService chatService;
    private final WebSocketSessionManager sessionManager;
    private final RedisStateStore stateStore;
    private final ObjectMapper mapper;
    private final WebPushService webPushService;
    private final GroupService groupService;

    public ChatWebSocketHandler(
            AuthService authService,
            ChatService chatService,
            WebSocketSessionManager sessionManager,
            RedisStateStore stateStore,
            ObjectMapper mapper,
            WebPushService webPushService,
            GroupService groupService) {
        this.authService = authService;
        this.chatService = chatService;
        this.sessionManager = sessionManager;
        this.stateStore = stateStore;
        this.mapper = mapper;
        this.webPushService = webPushService;
        this.groupService = groupService;
    }

    /**
     * 建立连接。认证推迟到首帧 auth 完成（见 {@link #handleAuth}）。
     *
     * @why token 不再进 URL query：既避免泄漏到代理/网关日志，也规避 sandbox 路由参数与 token 拼接后被 substring(6)
     *     截错的问题。连接建立时仅登记会话，未认证前不进入 sessionManager、不广播在线状态。
     */
    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        // 未认证会话暂不加入 sessionManager；首帧 auth 成功后再登记。
        if (LOG.isDebugEnabled()) {
            LOG.debug("WS 连接建立，等待首帧认证: sessionId={}", LogSanitizer.safe(session.getId()));
        }
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
        Map<String, Object> payload;
        try {
            payload = parsePayload(message.getPayload());
        } catch (JsonProcessingException ex) {
            // 客户端发来的不是合法 JSON——属于对端协议错误，
            // 记 DEBUG 即可，不该按服务端故障报 ERROR。
            if (LOG.isDebugEnabled()) {
                LOG.debug("WS 收到非法 JSON: {}", LogSanitizer.safe(ex.getMessage()));
            }
            return;
        }

        String type = (String) payload.get(KEY_TYPE);
        if (type == null) {
            return;
        }

        Long userId = (Long) session.getAttributes().get(ATTR_USER_ID);
        if (userId == null) {
            // 未认证：只接受 auth 帧，其余一律拒绝，防止绕过认证调用业务处理。
            if (TYPE_AUTH.equals(type)) {
                handleAuth(session, payload);
            } else {
                close(session, 4001, "未认证");
            }
            return;
        }
        try {
            dispatch(userId, session, payload, type);
        } catch (RuntimeException ex) {
            // 一帧坏消息绝不杀整条连接：异常退化为错误回执帧，其余功能不受影响。
            // 之前的实现里，缺失 receiverId 的 NPE / 非数字 receiverId / 非群成员异常
            // 都会穿透 handleTextMessage，Spring 关闭整个会话——「发一条格式错的
            // 消息 = 全部功能断线」。错误帧同样用于业务拒绝（如越权发群消息）。
            sendErrorFrame(session, reasonOf(ex));
            if (LOG.isWarnEnabled()) {
                LOG.warn("WS 帧处理失败: userId={}, 原因={}", userId, LogSanitizer.safe(ex.getMessage()));
            }
        }
    }

    /** 首帧认证：校验 token 成功后登记会话并广播上线。 */
    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    private void handleAuth(WebSocketSession session, Map<String, Object> payload) {
        Object tokenObj = payload.get("token");
        if (!(tokenObj instanceof String token) || token.isBlank()) {
            close(session, 4001, "缺少 token");
            return;
        }
        User user;
        try {
            user = authService.validateToken(token);
        } catch (RuntimeException ex) {
            // 认证失败原因（过期/签名/用户不存在）对客户端无差别，统一 4001，不泄露内部细节。
            if (LOG.isDebugEnabled()) {
                LOG.debug("WS 认证失败: {}", LogSanitizer.safe(ex.getMessage()));
            }
            close(session, 4001, "无效 token");
            return;
        }
        Long userId = user.getId();
        session.getAttributes().put(ATTR_USER_ID, userId);
        sessionManager.add(userId, session.getId(), session);
        stateStore.setOnline(userId);
        LOG.info("WS 已认证: userId={}", userId);
        broadcastOnlineStatus(userId, user.getNickname(), true);
    }

    /** 解析客户端 JSON 载荷。非法 JSON 直接抛出，由调用方决定如何处理。 */
    private Map<String, Object> parsePayload(String text) throws JsonProcessingException {
        @SuppressWarnings("unchecked")
        Map<String, Object> parsed = mapper.readValue(text, Map.class);
        return parsed;
    }

    /** 按协议 type 字段分发到具体处理器。 */
    private void dispatch(
            Long userId, WebSocketSession session, Map<String, Object> payload, String type) {
        switch (type) {
            case "p2p", "group" -> handleChatMessage(userId, payload, type);
            case "typing" -> handleTyping(userId, payload);
            case "read" -> handleRead(userId, payload);
            // 心跳帧：客户端定期发送，用于刷新 Redis 在线键的 TTL——
            // 实例崩溃（不会触发 afterConnectionClosed）后在线状态最迟 2 分钟自动过期。
            case "ping" -> handlePing(userId, session);
            default -> {
                if (LOG.isWarnEnabled()) {
                    LOG.warn("未知 WS 消息类型: {}", LogSanitizer.safe(type));
                }
            }
        }
    }

    private void handlePing(Long userId, WebSocketSession session) {
        stateStore.setOnline(userId);
        try {
            session.sendMessage(new TextMessage("{\"action\":\"pong\"}"));
        } catch (IOException ex) {
            if (LOG.isDebugEnabled()) {
                LOG.debug("回 pong 失败: {}", LogSanitizer.safe(ex.getMessage()));
            }
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        Long userId = (Long) session.getAttributes().get(ATTR_USER_ID);
        if (userId != null) {
            sessionManager.remove(userId, session.getId());
            if (!sessionManager.hasSession(userId)) {
                stateStore.setOffline(userId);
                broadcastOnlineStatus(userId, null, false);
            }
        }
    }

    private void handleChatMessage(Long userId, Map<String, Object> payload, String type) {
        Object receiverObj = payload.get(KEY_RECEIVER_ID);
        if (receiverObj == null) {
            throw new BusinessException("消息缺少 receiverId");
        }
        long receiverId = Long.parseLong(receiverObj.toString());
        String content = (String) payload.get("content");
        if (content == null || content.isBlank()) {
            return;
        }

        // 协议字段是 ASCII，来自前端固定的小写枚举（"p2p" / "group"）。
        // 这里按字面量精确匹配，不做任何大小写转换：比 toUpperCase /
        // equalsIgnoreCase 更安全也更清晰，既避开了默认 locale 的
        // Turkish-I 陷阱，也不引入 Unicode 大小写映射的歧义。
        String protoType =
                switch (type) {
                    case "p2p" -> P2P;
                    case "group" -> GROUP;
                    default -> type;
                };
        /* @ 提及：群消息帧可携带 mentions（用户 id 列表）与 mentionAll（@全体成员）。
           校验（成员身份/群主权限）由 service 统一执行。 */
        Object mentionsObj = payload.get("mentions");
        Object mentionAllObj = payload.get("mentionAll");
        boolean hasMentions = GROUP.equals(protoType)
                && (mentionsObj instanceof java.util.List<?> || Boolean.TRUE.equals(mentionAllObj));
        MessageDTO dto = hasMentions
                ? chatService.sendMessageWithMentions(
                        userId,
                        receiverId,
                        protoType,
                        content,
                        toLongList(mentionsObj),
                        Boolean.TRUE.equals(mentionAllObj))
                : chatService.sendMessage(userId, receiverId, protoType, content);
        try {
            String json = mapper.writeValueAsString(Map.of("action", "message", "data", dto));
            // 所有推送一律走 Redis Pub/Sub：发布方不再直接投递本实例会话，
            // 由 user:*/group:*/presence 频道的订阅方（各实例上都注册）做本地投递。
            // 这样 replicas>1 时消息不再「只送到发送方所在实例」，typing/presence 同理。
            if (GROUP.equals(protoType)) {
                stateStore.publish("group:" + receiverId, json);
            } else {
                stateStore.publish("user:" + receiverId, json);
                stateStore.publish("user:" + userId, json);
            }
        } catch (JsonProcessingException ex) {
            // 消息已落库，仅推送序列化失败。属于本端编码问题，需要 ERROR 级留痕。
            LOG.error("发送消息失败", ex);
        }
        // 离线通知：给接收方（群聊=全体成员）推送。Web Push 未配置时内部静默跳过。
        // 推送失败不影响已成功落库并实时推送的消息。
        if (GROUP.equals(protoType)) {
            for (Long memberId : groupService.getGroupMemberIds(receiverId)) {
                if (!memberId.equals(userId)) {
                    /* @ 定向提醒：被 @ 者的推送文案带「@我」，比普通群消息更醒目 */
                    String pushName =
                            dto.mentions() != null && dto.mentions().contains(memberId)
                                    ? dto.senderName() + "（@我）"
                                    : dto.senderName();
                    webPushService.notifyNewMessage(memberId, pushName);
                }
            }
        } else {
            webPushService.notifyNewMessage(receiverId, dto.senderName());
        }
    }

    @SuppressFBWarnings(
            value = "CRLF_INJECTION_LOGS",
            justification = "本方法内写日志的异常消息均经 LogSanitizer.safe() 转义")
    private void handleTyping(Long userId, Map<String, Object> payload) {
        Object receiverObj = payload.get(KEY_RECEIVER_ID);
        if (receiverObj == null) {
            throw new BusinessException("typing 帧缺少 receiverId");
        }
        long receiverId = Long.parseLong(receiverObj.toString());
        String convKey = ChatService.conversationKey(P2P, userId, receiverId);
        stateStore.setTyping(userId, convKey);
        try {
            /* @why 与前端统一为 {action, data} 信封格式，字段收进 data，
            并补 typing 布尔量便于前端直接显示/隐藏提示。
            走 user:{receiverId} 频道跨实例路由（与消息推送同构）。 */
            stateStore.publish(
                    "user:" + receiverId,
                    mapper.writeValueAsString(
                            Map.of(
                                    "action",
                                    "typing",
                                    "data",
                                    Map.of(
                                            "userId",
                                            userId,
                                            KEY_CONVERSATION_KEY,
                                            convKey,
                                            "typing",
                                            true))));
        } catch (JsonProcessingException ex) {
            // 「正在输入」是尽力而为的瞬时提示，失败不影响消息本身，
            // 因此不向上抛。但要留痕：否则前端表现为「对方一直不显示输入中」，
            // 排查时无从下手。DEBUG 级别加守卫，避免关闭调试日志时仍付出
            // 参数求值（LogSanitizer 遍历整串）的开销。
            if (LOG.isDebugEnabled()) {
                LOG.debug(
                        "转发 typing 事件失败: userId={}, 原因={}",
                        userId,
                        LogSanitizer.safe(ex.getMessage()));
            }
        }
    }

    private void handleRead(Long userId, Map<String, Object> payload) {
        String convKey = (String) payload.get(KEY_CONVERSATION_KEY);
        if (convKey == null) {
            return;
        }
        stateStore.resetUnread(userId, convKey);
        /* 多端同步：read 事件同时广播到该用户的 user: 频道——同一用户的其他端
        （手机+电脑）收到后同步清徽标。不做这步，一端已读、另一端徽标仍在。 */
        try {
            String json =
                    mapper.writeValueAsString(
                            Map.of(
                                    "action",
                                    "message-read",
                                    "data",
                                    Map.of("userId", userId, KEY_CONVERSATION_KEY, convKey)));
            stateStore.publish("user:" + userId, json);
        } catch (JsonProcessingException ex) {
            if (LOG.isWarnEnabled()) {
                LOG.warn("已读事件广播失败: userId={}", userId, ex);
            }
        }
    }

    @SuppressFBWarnings(
            value = "CRLF_INJECTION_LOGS",
            justification = "本方法内写日志的异常消息均经 LogSanitizer.safe() 转义")
    private void broadcastOnlineStatus(Long userId, String nickname, boolean online) {
        try {
            /* @why 协议必须与前端 WebSocketContext.subscribe('presence') 及 ChatPage 读取的 msg.data 对齐：
            action 固定为 presence，业务字段收进 data。离线广播时 nickname 为 null，Map.of 不接受 null，
            故用空串兜底。此前发往 ws:online 频道但无订阅者，且 action/字段均不匹配，导致在线状态从未送达前端。 */
            String json =
                    mapper.writeValueAsString(
                            Map.of(
                                    "action",
                                    "presence",
                                    "data",
                                    Map.of(
                                            "userId",
                                            userId,
                                            "nickname",
                                            nickname == null ? "" : nickname,
                                            "online",
                                            online)));
            // presence 走广播频道跨实例路由，各实例的订阅方负责本地广播。
            stateStore.publish("presence", json);
        } catch (JsonProcessingException ex) {
            // 在线状态广播失败不阻断主流程，但需留痕以便排查
            // 「部分用户看不到某人上线」这类问题。
            if (LOG.isDebugEnabled()) {
                LOG.debug("广播在线状态失败: userId={}, 原因={}", userId, LogSanitizer.safe(ex.getMessage()));
            }
        }
    }

    private void close(WebSocketSession session, int code, String reason) {
        try {
            session.close(new CloseStatus(code, reason));
        } catch (IOException ex) {
            // 关闭时对端可能已断开，属于正常竞态，DEBUG 留痕即可。
            if (LOG.isDebugEnabled()) {
                LOG.debug("关闭 WS 会话失败: {}", LogSanitizer.safe(ex.getMessage()));
            }
        }
    }

    /** 一帧处理失败时的错误回执：业务异常回显业务原因，未预期异常回通用文案（不泄漏内部细节）。 */
    private void sendErrorFrame(WebSocketSession session, String reason) {
        try {
            String json =
                    mapper.writeValueAsString(
                            Map.of("action", "error", "data", Map.of("reason", reason)));
            session.sendMessage(new TextMessage(json));
        } catch (IOException | RuntimeException ex) {
            // 回执本身失败通常意味着连接已在关闭中，无需处理。
            if (LOG.isDebugEnabled()) {
                LOG.debug("发送错误帧失败: {}", LogSanitizer.safe(String.valueOf(ex.getMessage())));
            }
        }
    }

    private static java.util.List<Long> toLongList(Object raw) {
        if (!(raw instanceof java.util.List<?> list)) {
            return java.util.List.of();
        }
        java.util.List<Long> out = new java.util.ArrayList<>();
        for (Object o : list) {
            try {
                out.add(Long.parseLong(o.toString()));
            } catch (NumberFormatException ex) {
                throw new BusinessException("mentions 必须是用户 id 列表");
            }
        }
        return out;
    }

    private static String reasonOf(RuntimeException ex) {
        if (ex instanceof BusinessException business) {
            return business.getMessage();
        }
        if (ex instanceof NumberFormatException) {
            return "消息格式错误：receiverId 必须是数字";
        }
        return "消息处理失败";
    }
}
