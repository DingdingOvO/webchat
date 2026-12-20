package com.webchat.push;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Web Push payload 构造测试：验证「不含正文 + 转义安全」。 */
class WebPushServiceTest {

    @SuppressWarnings("unchecked")
    private Map<String, String> parse(String payload) throws Exception {
        return new ObjectMapper().readValue(payload, Map.class);
    }

    @Test
    @DisplayName("payload 只含标题与发送者，不含消息正文")
    void payloadHasNoMessageBody() throws Exception {
        String json = WebPushService.buildPayload("张三");
        Map<String, String> obj = parse(json);

        assertThat(obj).containsOnlyKeys("title", "body", "icon");
        assertThat(obj.get("body")).contains("张三").doesNotContain("机密内容");
    }

    @Test
    @DisplayName("发送者名含引号被转义，payload 仍是合法 JSON")
    void senderNameIsEscaped() throws Exception {
        String json = WebPushService.buildPayload("A\"B\\C");
        Map<String, String> obj = parse(json);

        assertThat(obj.get("body")).contains("A\"B\\C");
    }

    @Test
    @DisplayName("空发送者名回退为「有人」")
    void blankSenderFallsBack() throws Exception {
        assertThat(parse(WebPushService.buildPayload("  ")).get("body")).contains("有人");
    }

    @Test
    @DisplayName("VAPID 未配置时服务处于禁用态，优雅降级")
    void disabledWhenNoVapidKeys() {
        PushSubscriptionStore store =
                new PushSubscriptionStore(
                        org.mockito.Mockito.mock(
                                org.springframework.data.redis.core.StringRedisTemplate.class),
                        new ObjectMapper());
        WebPushService svc = new WebPushService(store, "", "", "mailto:test@local");

        assertThat(svc.isEnabled()).isFalse();
        assertThat(svc.notifyNewMessage(1L, "x")).isZero();
    }
}
