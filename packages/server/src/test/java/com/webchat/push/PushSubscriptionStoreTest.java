package com.webchat.push;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.StringRedisTemplate;

/** PushSubscriptionStore 的键位与去重行为测试。 */
@ExtendWith(MockitoExtension.class)
class PushSubscriptionStoreTest {

    @Mock private StringRedisTemplate redis;
    @Mock private SetOperations<String, String> setOps;

    private ObjectMapper mapper;
    private PushSubscriptionStore store;

    private static final PushSubscription SUB =
            new PushSubscription(
                    "https://push.example.com/sub/1",
                    new PushSubscription.Keys("p256dh-key", "auth-secret"));

    @BeforeEach
    void setUp() {
        mapper = new ObjectMapper().registerModule(new JavaTimeModule());
        lenient().when(redis.opsForSet()).thenReturn(setOps);
        store = new PushSubscriptionStore(providerOf(redis), mapper);
    }

    @Test
    @DisplayName("订阅写入每用户独立的 Redis 键")
    void subscribeUsesPerUserKey() {
        when(setOps.members(anyString())).thenReturn(new HashSet<>());

        store.subscribe(7L, SUB);

        verify(redis).delete("push:subs:7");
        ArgumentCaptor<String> key = ArgumentCaptor.forClass(String.class);
        verify(setOps).add(eq("push:subs:7"), any(String[].class));
    }

    @Test
    @DisplayName("读取订阅：损坏 JSON 被跳过，有效订阅返回")
    void getSubscriptionsSkipsCorrupt() {
        String good = json(SUB);
        when(setOps.members("push:subs:7")).thenReturn(new HashSet<>(Set.of(good, "not-json")));

        Set<PushSubscription> result = store.getSubscriptions(7L);

        assertThat(result).hasSize(1);
        assertThat(result.iterator().next().endpoint()).isEqualTo(SUB.endpoint());
    }

    @Test
    @DisplayName("无效订阅（缺字段）被过滤")
    void invalidSubscriptionsAreFiltered() {
        PushSubscription bad = new PushSubscription("", new PushSubscription.Keys(null, "x"));
        when(setOps.members("push:subs:7")).thenReturn(new HashSet<>(Set.of(json(bad))));

        assertThat(store.getSubscriptions(7L)).isEmpty();
    }

    @Test
    @DisplayName("取消订阅：只移除匹配 endpoint 的订阅")
    void unsubscribeRemovesMatchingEndpoint() {
        PushSubscription other =
                new PushSubscription(
                        "https://push.example.com/sub/2", new PushSubscription.Keys("k", "a"));
        String s1 = json(SUB);
        String s2 = json(other);
        when(setOps.members("push:subs:7")).thenReturn(new HashSet<>(Set.of(s1, s2)));

        store.unsubscribe(7L, SUB.endpoint());

        verify(setOps).remove("push:subs:7", s1);
    }

    private String json(PushSubscription sub) {
        try {
            return mapper.writeValueAsString(sub);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static org.springframework.beans.factory.ObjectProvider<org.springframework.data.redis.core.StringRedisTemplate> providerOf(
            org.springframework.data.redis.core.StringRedisTemplate template) {
        return new org.springframework.beans.factory.ObjectProvider<>() {
            @Override
            public org.springframework.data.redis.core.StringRedisTemplate getObject() {
                return template;
            }
            @Override
            public org.springframework.data.redis.core.StringRedisTemplate getIfAvailable() {
                return template;
            }
        };
    }
}
