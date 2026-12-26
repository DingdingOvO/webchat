package com.webchat.config;

import com.webchat.kvstore.EmbeddedStateStore.ChannelMessage;
import com.webchat.websocket.GroupMessageSubscriber;
import com.webchat.websocket.PresenceSubscriber;
import com.webchat.websocket.UserMessageSubscriber;
import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import java.nio.charset.StandardCharsets;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.EventListener;
import org.springframework.data.redis.connection.Message;

/**
 * 内嵌推送总线（webchat.embedded=true）：无 Redis 环境的事件路由。
 *
 * <p>EmbeddedStateStore.publish() 发 {@link ChannelMessage} 进程内事件；
 * 此监听器按频道前缀路由到与 Redis 版相同的三个订阅方——语义与 Redis
 * Pub/Sub 一致（fan-out、同步、单实例）。
 */
@Configuration
@ConditionalOnProperty(name = "webchat.embedded", havingValue = "true")
public class EmbeddedPubSubConfig {

    private final GroupMessageSubscriber groupSubscriber;
    private final UserMessageSubscriber userSubscriber;
    private final PresenceSubscriber presenceSubscriber;

    public EmbeddedPubSubConfig(
            GroupMessageSubscriber groupSubscriber,
            UserMessageSubscriber userSubscriber,
            PresenceSubscriber presenceSubscriber) {
        this.groupSubscriber = groupSubscriber;
        this.userSubscriber = userSubscriber;
        this.presenceSubscriber = presenceSubscriber;
    }

    @Bean
    public Object embeddedBusRouter() {
        return new Object(); // 标记 bean：配置类本身即是监听器，此 bean 保证配置被实例化
    }

    @SuppressFBWarnings(
            value = "CRLF_INJECTION_LOGS",
            justification = "频道名内嵌消息体，仅供路由判断，不写日志")
    @EventListener
    public void onChannelMessage(ChannelMessage event) {
        String channel = event.channel();
        String payload = event.payload();
        // 复用三个订阅方的现有 onMessage 签名（Message 适配层）
        FakeMessage msg = new FakeMessage(channel, payload);
        if (channel.startsWith("group:")) {
            groupSubscriber.onMessage(msg, null);
        } else if ("presence".equals(channel)) {
            presenceSubscriber.onMessage(msg, null);
        } else if (channel.startsWith("user:")) {
            userSubscriber.onMessage(msg, null);
        }
    }

    /** 最小 Message 适配（把 channel/payload 编码成订阅方期望的 byte[] 形态）。 */
    private record FakeMessage(String channel, String payload) implements Message {
        @Override
        public byte[] getChannel() {
            return channel.getBytes(StandardCharsets.UTF_8);
        }

        @Override
        public byte[] getBody() {
            return payload.getBytes(StandardCharsets.UTF_8);
        }
    }
}
