package com.webchat.kvstore;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.ListOperations;
import org.springframework.data.redis.core.ZSetOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

/**
 * Redis 状态层键位与 TTL 行为测试。
 *
 * <p>键名与 TTL 是与「实例崩溃恢复」的约定：在线键带 TTL，实例挂掉（无人刷新）后用户最迟
 * 2 分钟自动离线；热缓存/登录计数带 TTL，Redis 内存不随时间无限累积。
 */
@ExtendWith(MockitoExtension.class)
class RedisStateStoreTest {

    @Mock private StringRedisTemplate redis;
    @Mock private ValueOperations<String, String> valueOps;
    @Mock private HashOperations<String, Object, Object> hashOps;
    @Mock private ListOperations<String, String> listOps;
    @Mock private ZSetOperations<String, String> zSetOps;

    private RedisStateStore store;

    @BeforeEach
    void setUp() {
        lenient().when(redis.opsForValue()).thenReturn(valueOps);
        lenient().when(redis.opsForHash()).thenReturn(hashOps);
        lenient().when(redis.opsForList()).thenReturn(listOps);
        lenient().when(redis.opsForZSet()).thenReturn(zSetOps);
        store = new RedisStateStore(redis, new com.fasterxml.jackson.databind.ObjectMapper());
    }

    @Test
    @DisplayName("上线写入带 TTL 的每用户键（实例崩溃后自动过期离线）")
    void setOnlineWritesPerUserKeyWithTtl() {
        store.setOnline(5L);

        verify(valueOps).set("ws:online:5", "1", Duration.ofSeconds(120));
    }

    @Test
    @DisplayName("下线删除键")
    void setOfflineDeletesKey() {
        store.setOffline(5L);

        verify(redis).delete("ws:online:5");
    }

    @Test
    @DisplayName("在线判定 = 键存在")
    void isOnlineChecksKeyExistence() {
        when(redis.hasKey("ws:online:5")).thenReturn(true);
        assertThat(store.isOnline(5L)).isTrue();

        when(redis.hasKey("ws:online:6")).thenReturn(false);
        assertThat(store.isOnline(6L)).isFalse();
    }

    @Test
    @DisplayName("未读数哈希：读全部、自增、按会话清零")
    void unreadHashOperations() {
        when(hashOps.entries("ws:unread:5"))
                .thenReturn(Map.of("p2p:1:2", "3", "group:9", "1"));

        Map<String, Long> counts = store.getAllUnreadCounts(5L);

        assertThat(counts).containsEntry("p2p:1:2", 3L).containsEntry("group:9", 1L);
        store.incrementUnread(5L, "p2p:1:2");
        verify(hashOps).increment("ws:unread:5", "p2p:1:2", 1);
        store.resetUnread(5L, "p2p:1:2");
        verify(hashOps).delete("ws:unread:5", "p2p:1:2");
    }

    @Test
    @DisplayName("typing 键带 10 秒 TTL（瞬时状态不残留）")
    void typingKeyExpires() {
        store.setTyping(1L, "p2p:1:2");

        verify(valueOps).set("ws:typing:p2p:1:2", "1", Duration.ofSeconds(10));
    }

    @Test
    @DisplayName("热消息写入后 trim 到上限并带 7 天过期")
    void hotMessagesAreTrimmedAndExpired() {
        store.pushHotMessage("p2p:1:2", "{}");

        verify(listOps).leftPush("ws:hot:p2p:1:2", "{}");
        verify(listOps).trim("ws:hot:p2p:1:2", 0, 99);
        verify(redis).expire("ws:hot:p2p:1:2", Duration.ofDays(7));
    }

    @Test
    @DisplayName("登录失败计数：首次写入设置 15 分钟窗口")
    void loginFailureCounterGetsWindowOnFirstIncrement() {
        when(valueOps.increment("ws:loginfail:alice")).thenReturn(1L);

        store.recordLoginFailure("alice");

        verify(redis).expire("ws:loginfail:alice", Duration.ofMinutes(15));
    }

    @Test
    @DisplayName("达到 5 次失败后判定锁定")
    void loginBlockedAfterFiveFailures() {
        when(valueOps.get("ws:loginfail:alice")).thenReturn("5");
        assertThat(store.isLoginBlocked("alice")).isTrue();

        when(valueOps.get("ws:loginfail:alice")).thenReturn("4");
        assertThat(store.isLoginBlocked("alice")).isFalse();
    }

    @Test
    @DisplayName("登录成功清零失败计数")
    void clearLoginFailures() {
        store.clearLoginFailures("alice");

        verify(redis).delete("ws:loginfail:alice");
    }

    @Test
    @DisplayName("密码版本：无记录按 0，bump 后递增")
    void passwordVersionDefaultsToZeroAndBumps() {
        when(valueOps.get("ws:pwdver:5")).thenReturn(null);
        assertThat(store.getPasswordVersion(5L)).isZero();

        store.bumpPasswordVersion(5L);
        verify(valueOps).increment("ws:pwdver:5");
    }

    @Test
    @DisplayName("Pub/Sub 发布走 convertAndSend")
    void publishUsesConvertAndSend() {
        store.publish("user:5", "{}");

        verify(redis).convertAndSend("user:5", "{}");
    }

    @Test
    @DisplayName("最近联系人 ZSet 按活跃时间写入并倒序读取")
    void contactsAreZsetOrderedByRecency() {
        store.touchContact(5L, "p2p:1:2");
        verify(redis.opsForZSet())
                .add(anyString(), anyString(), org.mockito.ArgumentMatchers.anyDouble());
        store.getRecentContacts(5L, 50);
        verify(redis.opsForZSet()).reverseRange(anyString(), org.mockito.ArgumentMatchers.eq(0L), org.mockito.ArgumentMatchers.eq(49L));
    }
}
