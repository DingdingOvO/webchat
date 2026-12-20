package com.webchat.websocket;

import com.webchat.util.LogSanitizer;
import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

/** WebSocket 会话管理器：维护 userId → WebSocketSession 映射（本实例内存态）。 */
@Component
public class WebSocketSessionManager {

    private static final Logger LOG = LoggerFactory.getLogger(WebSocketSessionManager.class);

    /** 外层按 userId、内层按 sessionId 索引，支持同一用户多端同时在线。 */
    private final Map<Long, Map<String, WebSocketSession>> sessions = new ConcurrentHashMap<>();

    public void add(Long userId, String sessionId, WebSocketSession session) {
        sessions.computeIfAbsent(userId, key -> new ConcurrentHashMap<>()).put(sessionId, session);
    }

    public void remove(Long userId, String sessionId) {
        Map<String, WebSocketSession> userSessions = sessions.get(userId);
        if (userSessions != null) {
            userSessions.remove(sessionId);
            if (userSessions.isEmpty()) {
                // remove(key, value)：只有外层映射仍指向「这同一个实例」时才移除。
                // 快速重连场景下，旧会话 A 的清理与重连会话 B 的 add() 并发交错时，
                // B 可能已经把新条目放进了同一个内层 map（isEmpty 已不成立，不会走到这），
                // 也可能已在外层挂上一个全新的 map——此时绝不能把 B 的新 map 连带删掉。
                // 条件移除保证本线程只删除自己清空的那个实例。
                sessions.remove(userId, userSessions);
            }
        }
    }

    /**
     * 取该用户当前可用的会话。
     *
     * <p>返回的是管理器长期持有的<b>共享</b>会话对象，由 WebSocket 容器在连接结束时统一关闭， 调用方不得 close。若在此处 close，会直接掐断用户的在线连接。
     */
    public WebSocketSession getSession(Long userId) {
        Map<String, WebSocketSession> userSessions = sessions.get(userId);
        if (userSessions == null || userSessions.isEmpty()) {
            return null;
        }
        return userSessions.values().stream()
                .filter(WebSocketSession::isOpen)
                .findFirst()
                .orElse(null);
    }

    /**
     * 向指定用户的在线会话推送文本。
     *
     * <p>PMD 的 CloseResource 与 AvoidCatchingGenericException 在此均属误报/必要： 会话是共享资源不做 close（见 {@link
     * #getSession(Long)}）；而 {@code sendMessage} 在不同容器实现下
     * 抛出的类型并不统一（IOException、IllegalStateException 等），此处按「推送失败」这一业务语义统一兜住。
     */
    @SuppressWarnings({"PMD.CloseResource", "PMD.AvoidCatchingGenericException"})
    @SuppressFBWarnings(
            value = "CRLF_INJECTION_LOGS",
            justification = "异常消息已经 LogSanitizer.safe() 转义后再写入日志")
    public void sendToUser(Long userId, String message) {
        /* 投递该用户的全部在线会话（多端：手机 + 电脑同时收）。
        此前只投第一个 open 会话——同用户第二个端的推送静默丢失，
        表现为「电脑收到、手机没收到」。 */
        Map<String, WebSocketSession> userSessions = sessions.get(userId);
        if (userSessions == null || userSessions.isEmpty()) {
            return;
        }
        TextMessage text = new TextMessage(message);
        for (WebSocketSession session : userSessions.values()) {
            if (session == null || !session.isOpen()) {
                continue;
            }
            try {
                session.sendMessage(text);
            } catch (Exception ex) {
                // 不能静默吞掉：推送失败意味着该用户（该端）收不到这条消息。
                if (LOG.isWarnEnabled()) {
                    LOG.warn(
                            "推送消息失败: userId={}, sessionId={}, 原因={}",
                            userId,
                            LogSanitizer.safe(session.getId()),
                            LogSanitizer.safe(ex.getMessage()));
                }
            }
        }
    }

    public boolean hasSession(Long userId) {
        Map<String, WebSocketSession> userSessions = sessions.get(userId);
        return userSessions != null && !userSessions.isEmpty();
    }

    /**
     * 向当前所有在线会话广播同一条文本。
     *
     * @why 在线状态变更需要即时通知全部在线端。走 Redis Pub/Sub 需新增订阅类并解决「广播给谁」的二次分发，
     *     而本管理器本就是单实例内存映射（见类注释），直接遍历与架构现状一致，不引入多实例假承诺。
     * @side-effect 单个会话推送失败只留痕、不影响其余会话，语义与 {@link #sendToUser(Long, String)} 一致。
     */
    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    public void broadcastToAll(String message) {
        TextMessage text = new TextMessage(message);
        sessions.values().stream()
                .flatMap(userSessions -> userSessions.values().stream())
                .filter(WebSocketSession::isOpen)
                .forEach(
                        session -> {
                            try {
                                session.sendMessage(text);
                            } catch (Exception ex) {
                                // 广播是尽力而为：一个端推送失败不该中断对其他端的通知。
                                if (LOG.isWarnEnabled()) {
                                    LOG.warn(
                                            "广播消息失败: sessionId={}, 原因={}",
                                            LogSanitizer.safe(session.getId()),
                                            LogSanitizer.safe(ex.getMessage()));
                                }
                            }
                        });
    }
}
