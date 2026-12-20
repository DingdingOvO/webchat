package com.webchat.kvstore;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.data.redis.core.ListOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

@Component
public class RedisStateStore implements StateStore {

    /** 在线状态键：每用户一个键而非一个集合——TTL 是键级的，集合 TTL 会把全部在线状态一起过期。 */
    private static final String KEY_ONLINE = "ws:online:%d";

    /** 在线键 TTL：客户端 ping 每 45s 刷新一次；实例崩溃（无人刷新）后最迟 120s 内自动离线。 */
    private static final Duration ONLINE_TTL = Duration.ofSeconds(120);

    private static final String KEY_UNREAD = "ws:unread:%d";
    private static final String KEY_TYPING = "ws:typing:%s";
    private static final String KEY_CONTACTS = "ws:contacts:%d";
    private static final String KEY_HOT_MSG = "ws:hot:%s";
    private static final int HOT_MSG_MAX = 100;
    /** 热消息缓存 TTL：纯缓存，过期后由 MongoDB 权威数据兜底。 */
    private static final Duration HOT_MSG_TTL = Duration.ofDays(7);

    private static final String KEY_LOGIN_FAILURES = "ws:loginfail:%s";
    /** 登录失败计数 TTL：15 分钟窗口。 */
    private static final Duration LOGIN_FAILURE_TTL = Duration.ofMinutes(15);
    private static final int LOGIN_FAILURE_LIMIT = 5;

    private static final String KEY_PWD_VERSION = "ws:pwdver:%d";

    private final StringRedisTemplate redis;

    public RedisStateStore(StringRedisTemplate redis) {
        this.redis = redis;
    }

    // ========== 在线状态 ==========

    @Override
    public void setOnline(Long userId) {
        redis.opsForValue().set(key(KEY_ONLINE, userId), "1", ONLINE_TTL);
    }

    @Override
    public void setOffline(Long userId) {
        redis.delete(key(KEY_ONLINE, userId));
    }

    @Override
    public boolean isOnline(Long userId) {
        return Boolean.TRUE.equals(redis.hasKey(key(KEY_ONLINE, userId)));
    }

    // ========== 未读消息数 ==========

    @Override
    public Map<String, Long> getAllUnreadCounts(Long userId) {
        Map<Object, Object> entries = redis.opsForHash().entries(key(KEY_UNREAD, userId));
        Map<String, Long> result = new LinkedHashMap<>();
        entries.forEach((k, v) -> result.put((String) k, Long.parseLong(v.toString())));
        return result;
    }

    @Override
    public void incrementUnread(Long userId, String conversationKey) {
        redis.opsForHash().increment(key(KEY_UNREAD, userId), conversationKey, 1);
    }

    @Override
    public void resetUnread(Long userId, String conversationKey) {
        redis.opsForHash().delete(key(KEY_UNREAD, userId), conversationKey);
    }

    // ========== 正在输入 ==========

    @Override
    public void setTyping(Long userId, String conversationKey) {
        redis.opsForValue()
                .set(
                        String.format(KEY_TYPING, conversationKey),
                        userId.toString(),
                        Duration.ofSeconds(10));
    }

    // ========== 最近联系人 ==========

    @Override
    public void touchContact(Long userId, String conversationKey) {
        redis.opsForZSet()
                .add(
                        key(KEY_CONTACTS, userId),
                        conversationKey,
                        System.currentTimeMillis());
    }

    @Override
    public Set<String> getRecentContacts(Long userId, int limit) {
        return redis.opsForZSet().reverseRange(key(KEY_CONTACTS, userId), 0, limit - 1);
    }

    // ========== 热消息缓存 ==========

    @Override
    public void pushHotMessage(String conversationKey, String messageJson) {
        ListOperations<String, String> list = redis.opsForList();
        String key = String.format(KEY_HOT_MSG, conversationKey);
        list.leftPush(key, messageJson);
        list.trim(key, 0, HOT_MSG_MAX - 1);
        // 缓存键带过期：避免会话数增长时 Redis 内存无限累积。
        redis.expire(key, HOT_MSG_TTL);
    }

    @Override
    public List<String> getHotMessages(String conversationKey, int count) {
        return redis.opsForList().range(String.format(KEY_HOT_MSG, conversationKey), 0, count - 1);
    }

    // ========== Pub/Sub ==========

    @Override
    public void publish(String channel, String message) {
        redis.convertAndSend(channel, message);
    }

    // ========== 登录失败计数（限流） ==========

    @Override
    public int getLoginFailures(String username) {
        String val = redis.opsForValue().get(String.format(KEY_LOGIN_FAILURES, username));
        return val == null ? 0 : Integer.parseInt(val);
    }

    @Override
    public void recordLoginFailure(String username) {
        String key = String.format(KEY_LOGIN_FAILURES, username);
        Long count = redis.opsForValue().increment(key);
        if (count != null && count == 1) {
            redis.expire(key, LOGIN_FAILURE_TTL);
        }
    }

    @Override
    public void clearLoginFailures(String username) {
        redis.delete(String.format(KEY_LOGIN_FAILURES, username));
    }

    /** 供 AuthService 判定是否锁定：连续失败达到上限后拒绝继续尝试。 */
    @Override
    public boolean isLoginBlocked(String username) {
        return getLoginFailures(username) >= LOGIN_FAILURE_LIMIT;
    }

    // ========== 密码版本 ==========

    @Override
    public long getPasswordVersion(Long userId) {
        String val = redis.opsForValue().get(key(KEY_PWD_VERSION, userId));
        return val == null ? 0 : Long.parseLong(val);
    }

    @Override
    public void bumpPasswordVersion(Long userId) {
        redis.opsForValue().increment(key(KEY_PWD_VERSION, userId));
    }

    private static String key(String pattern, Long userId) {
        return String.format(pattern, userId);
    }
}
