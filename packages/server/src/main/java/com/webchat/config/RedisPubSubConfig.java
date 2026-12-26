package com.webchat.config;

import com.webchat.websocket.GroupMessageSubscriber;
import com.webchat.websocket.PresenceSubscriber;
import com.webchat.websocket.UserMessageSubscriber;
import org.springframework.context.annotation.Bean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.PatternTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

/**
 * 实时推送的总线接线。
 *
 * <p>三条频道组成本项目的推送总线，发布方（ChatWebSocketHandler）一律只 publish，投递全部由
 * 各实例上的订阅方完成——单实例与多实例行为因此完全一致：
 *
 * <ul>
 *   <li>group:* 群消息：GroupMessageSubscriber → 群内成员的本地会话；
 *   <li>user:* 定向推送：UserMessageSubscriber → 该用户的本地会话（p2p 消息、typing）；
 *   <li>presence 广播：PresenceSubscriber → 本实例全部会话。
 * </ul>
 */
@Configuration
@ConditionalOnProperty(name = "webchat.embedded", havingValue = "false", matchIfMissing = true)
public class RedisPubSubConfig {

    @Bean
    public RedisMessageListenerContainer realtimeContainer(
            RedisConnectionFactory factory,
            GroupMessageSubscriber groupSubscriber,
            UserMessageSubscriber userSubscriber,
            PresenceSubscriber presenceSubscriber) {
        RedisMessageListenerContainer container = new RedisMessageListenerContainer();
        container.setConnectionFactory(factory);
        container.addMessageListener(groupSubscriber, new PatternTopic("group:*"));
        container.addMessageListener(userSubscriber, new PatternTopic("user:*"));
        container.addMessageListener(presenceSubscriber, new ChannelTopic("presence"));
        return container;
    }
}
