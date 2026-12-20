package com.webchat.websocket;

import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.data.redis.connection.Message;

/** user:* 频道订阅方的行为：频道名 → 目标用户 → 本地投递。 */
class UserMessageSubscriberTest {

    private static Message message(String channel, String body) {
        Message message = mock(Message.class);
        Mockito.when(message.getChannel()).thenReturn(channel.getBytes(StandardCharsets.UTF_8));
        Mockito.when(message.getBody()).thenReturn(body.getBytes(StandardCharsets.UTF_8));
        return message;
    }

    @Test
    @DisplayName("user:5 频道的推送投递给用户 5")
    void deliversToUserParsedFromChannel() {
        WebSocketSessionManager manager = mock(WebSocketSessionManager.class);
        UserMessageSubscriber subscriber = new UserMessageSubscriber(manager);

        subscriber.onMessage(message("user:5", "{\"action\":\"message\"}"), null);

        verify(manager).sendToUser(eq(5L), eq("{\"action\":\"message\"}"));
    }

    @Test
    @DisplayName("非法频道名（user:abc）不投递、不抛出——订阅线程绝不能被异常杀死")
    void malformedChannelIsIgnored() {
        WebSocketSessionManager manager = mock(WebSocketSessionManager.class);
        UserMessageSubscriber subscriber = new UserMessageSubscriber(manager);

        subscriber.onMessage(message("user:abc", "{}"), null);

        verify(manager, never()).sendToUser(anyLong(), anyString());
    }

    @Test
    @DisplayName("非 user: 前缀的频道（如 group:5）不属于本订阅方，忽略")
    void foreignChannelIsIgnored() {
        WebSocketSessionManager manager = mock(WebSocketSessionManager.class);
        UserMessageSubscriber subscriber = new UserMessageSubscriber(manager);

        subscriber.onMessage(message("group:5", "{}"), null);

        verify(manager, never()).sendToUser(anyLong(), anyString());
    }

    @Test
    @DisplayName("投递抛出的异常被吞掉并留痕（订阅链路不能断）")
    void deliveryExceptionDoesNotEscape() {
        WebSocketSessionManager manager = mock(WebSocketSessionManager.class);
        Mockito.doThrow(new RuntimeException("boom"))
                .when(manager)
                .sendToUser(Mockito.anyLong(), Mockito.anyString());
        UserMessageSubscriber subscriber = new UserMessageSubscriber(manager);

        subscriber.onMessage(message("user:5", "{}"), null); // 不抛出即通过
    }
}
