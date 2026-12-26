package com.webchat.e2ee;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.ListOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

/** 公钥目录测试：只存公钥、一次性预密钥领取后即焚。 */
@ExtendWith(MockitoExtension.class)
class KeyBundleStoreTest {

    @Mock private StringRedisTemplate redis;
    @Mock private ValueOperations<String, String> valueOps;
    @Mock private ListOperations<String, String> listOps;

    private KeyBundleStore store;
    private final ObjectMapper mapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        lenient().when(redis.opsForValue()).thenReturn(valueOps);
        lenient().when(redis.opsForList()).thenReturn(listOps);
        store = new KeyBundleStore(providerOf(redis), mapper);
    }

    private KeyBundle bundle() {
        return new KeyBundle("identity", "spk", "sig", List.of("opk1", "opk2"));
    }

    @Test
    @DisplayName("发布公钥包写入每用户独立的键")
    void publishWritesPerUserKey() {
        store.publish(7L, bundle());

        verify(valueOps).set(org.mockito.ArgumentMatchers.eq("e2ee:bundle:7"), anyString());
    }

    @Test
    @DisplayName("无效公钥包被拒绝（缺签名）")
    void invalidBundleRejected() {
        KeyBundle bad = new KeyBundle("id", "spk", "", List.of());
        assertThatThrownBy(() -> store.publish(7L, bad))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("领取一次性预密钥：用后即焚（leftPop）")
    void consumeOneTimeKeyPops() {
        when(listOps.leftPop("e2ee:opk:7")).thenReturn("opk1", null);

        assertThat(store.consumeOneTimeKey(7L)).isEqualTo("opk1");
        assertThat(store.consumeOneTimeKey(7L)).isNull();
    }

    @Test
    @DisplayName("读取公钥包：无包时返回 null")
    void getBundleNullWhenMissing() {
        when(valueOps.get("e2ee:bundle:7")).thenReturn(null);
        assertThat(store.getBundle(7L)).isNull();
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
