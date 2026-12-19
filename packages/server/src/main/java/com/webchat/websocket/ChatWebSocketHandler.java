package com.webchat.websocket;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.webchat.dto.MessageDTO;
import com.webchat.kvstore.RedisStateStore;
import com.webchat.model.User;
import com.webchat.service.AuthService;
import com.webchat.service.ChatService;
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

    public ChatWebSocketHandler(
            AuthService authService,
            ChatService chatService,
            WebSocketSessionManager sessionManager,
            RedisStateStore stateStore,
            ObjectMapper mapper) {
        this.authService = authService;
        this.chatService = chatService;
        this.sessionManager = sessionManager;
        this.stateStore = stateStore;
        this.mapper = mapper;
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
        dispatch(userId, payload, type);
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
    private void dispatch(Long userId, Map<String, Object> payload, String type) {
        switch (type) {
            case "p2p", "group" -> handleChatMessage(userId, payload, type);
            case "typing" -> handleTyping(userId, payload);
            case "read" -> handleRead(userId, payload);
            default -> {
                if (LOG.isWarnEnabled()) {
                    LOG.warn("未知 WS 消息类型: {}", LogSanitizer.safe(type));
                }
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
        long receiverId = Long.parseLong(payload.get(KEY_RECEIVER_ID).toString());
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
        MessageDTO dto = chatService.sendMessage(userId, receiverId, protoType, content);
        try {
            String json = mapper.writeValueAsString(Map.of("action", "message", "data", dto));
            if (GROUP.equals(protoType)) {
                stateStore.publish("group:" + receiverId, json);
            } else {
                sessionManager.sendToUser(receiverId, json);
                sessionManager.sendToUser(userId, json);
            }
        } catch (JsonProcessingException ex) {
            // 消息已落库，仅推送序列化失败。属于本端编码问题，需要 ERROR 级留痕。
            LOG.error("发送消息失败", ex);
        }
    }

    @SuppressFBWarnings(
            value = "CRLF_INJECTION_LOGS",
            justification = "本方法内写日志的异常消息均经 LogSanitizer.safe() 转义")
    private void handleTyping(Long userId, Map<String, Object> payload) {
        long receiverId = Long.parseLong(payload.get(KEY_RECEIVER_ID).toString());
        String convKey = ChatService.conversationKey(P2P, userId, receiverId);
        stateStore.setTyping(userId, convKey);
        try {
            /* @why 与前端统一为 {action, data} 信封格式，字段收进 data，
            并补 typing 布尔量便于前端直接显示/隐藏提示。 */
            sessionManager.sendToUser(
                    receiverId,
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
        if (convKey != null) {
            stateStore.resetUnread(userId, convKey);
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
            sessionManager.broadcastToAll(json);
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
}
