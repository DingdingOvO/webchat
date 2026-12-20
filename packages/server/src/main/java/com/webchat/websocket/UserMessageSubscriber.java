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
 * Redis Pub/Sub 订户：监听 user:* 频道，把发给该用户的推送（p2p 消息、typing 提示）投递到本实例的
 * WebSocket 会话。
 *
 * <p>这是多实例部署的关键一环：消息发布方不再直接调用本实例的 sessionManager，而是统一发到
 * user:{userId} 频道——每个实例都订阅该模式频道，各自向本地会话投递。这样用户 A 连在实例 1、
 * 用户 B 连在实例 2 时，A→B 的私聊消息与 typing 提示都能实时到达（replicas&gt;1 必需）。
 */
@Component
public class UserMessageSubscriber implements MessageListener {

    private static final Logger LOG = LoggerFactory.getLogger(UserMessageSubscriber.class);

    private static final String CHANNEL_PREFIX = "user:";

    private final WebSocketSessionManager sessionManager;

    public UserMessageSubscriber(WebSocketSessionManager sessionManager) {
        this.sessionManager = sessionManager;
    }

    /**
     * Redis Pub/Sub 回调。
     *
     * <p>PMD 的 AvoidCatchingGenericException 在此为有意为之：此方法运行在 Redis 订阅线程上，
     * 任何异常逃逸都会导致订阅链路断开（表现为「所有 p2p 推送停止」），因此必须就地兜住并留痕。
     */
    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    @SuppressFBWarnings(
            value = "CRLF_INJECTION_LOGS",
            justification = "channel 已经 LogSanitizer.safe() 转义后再写入日志")
    @Override
    public void onMessage(Message message, byte[] pattern) {
        // 必须显式指定 UTF-8：Redis 里存的 JSON 是 UTF-8 编码，
        // 依赖平台默认字符集会在非 UTF-8 容器里把中文解成乱码。
        String channel = new String(message.getChannel(), StandardCharsets.UTF_8);
        String body = new String(message.getBody(), StandardCharsets.UTF_8);
        if (!channel.startsWith(CHANNEL_PREFIX)) {
            return;
        }
        String rawUserId = channel.substring(CHANNEL_PREFIX.length());
        try {
            if (LOG.isInfoEnabled()) {
                LOG.info("用户频道投递: channel={}, body前80={}", LogSanitizer.safe(channel), body.length() > 80 ? body.substring(0, 80) : body);
            }
            sessionManager.sendToUser(Long.parseLong(rawUserId), body);
        } catch (NumberFormatException ex) {
            // 频道名不是 user:<数字>，属于非预期频道，记录后忽略。
            if (LOG.isWarnEnabled()) {
                LOG.warn("用户推送频道名异常: {}", LogSanitizer.safe(channel));
            }
        } catch (RuntimeException ex) {
            // Redis 回调线程里绝不能抛出：异常逃逸会导致订阅链路断开。
            if (LOG.isErrorEnabled()) {
                LOG.error("转发用户推送失败 channel={}", LogSanitizer.safe(channel), ex);
            }
        }
    }
}
