package com.webchat.websocket;

import com.webchat.util.LogSanitizer;
import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import java.nio.charset.StandardCharsets;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.stereotype.Component;

/**
 * Redis Pub/Sub 订户：监听 presence 频道，把在线状态变更广播到本实例的全部会话。
 *
 * <p>上线/下线事件由 ChatWebSocketHandler 发布到 presence 频道（而非直接本地广播），
 * 各实例订阅后各自向本地会话广播——多实例下所有在线用户都能收到 presence，不再局限于
 * 事件发生时所在的那一个实例。
 */
@Component
public class PresenceSubscriber implements MessageListener {

    private static final Logger LOG = LoggerFactory.getLogger(PresenceSubscriber.class);

    private static final String CHANNEL = "presence";

    private final WebSocketSessionManager sessionManager;

    public PresenceSubscriber(WebSocketSessionManager sessionManager) {
        this.sessionManager = sessionManager;
    }

    /**
     * Redis Pub/Sub 回调。
     *
     * <p>PMD 的 AvoidCatchingGenericException 在此为有意为之：此方法运行在 Redis 订阅线程上，
     * 异常逃逸会导致订阅链路断开（表现为「在线状态广播停止」），必须就地兜住并留痕。
     */
    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    @SuppressFBWarnings(
            value = "CRLF_INJECTION_LOGS",
            justification = "channel 已经 LogSanitizer.safe() 转义后再写入日志")
    @Override
    public void onMessage(Message message, byte[] pattern) {
        String channel = new String(message.getChannel(), StandardCharsets.UTF_8);
        if (!CHANNEL.equals(channel)) {
            return;
        }
        String body = new String(message.getBody(), StandardCharsets.UTF_8);
        try {
            sessionManager.broadcastToAll(body);
        } catch (RuntimeException ex) {
            if (LOG.isErrorEnabled()) {
                LOG.error("广播在线状态失败: {}", LogSanitizer.safe(body));
            }
        }
    }
}
