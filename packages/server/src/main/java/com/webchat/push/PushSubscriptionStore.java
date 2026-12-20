package com.webchat.push;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.HashSet;
import java.util.Set;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * Web Push 订阅存储（Redis Set，每用户一个键）。
 *
 * <p>用 Set 天然去重：同一浏览器重复订阅不会产生多条；多端（手机+电脑）各有一条。 订阅是「尽力而为」的通知通道——Redis 不可用不应影响消息主流程，因此写入失败
 * 只记录日志、向上抛出由 Controller 决定，绝不阻断发消息。
 */
@Component
public class PushSubscriptionStore {

    private static final String KEY = "push:subs:%d";

    private final StringRedisTemplate redis;
    private final ObjectMapper mapper;

    public PushSubscriptionStore(StringRedisTemplate redis, ObjectMapper mapper) {
        this.redis = redis;
        this.mapper = mapper;
    }

    /** 新增/覆盖订阅（按 endpoint 去重：先移除同 endpoint 的旧值再加）。 */
    public void subscribe(Long userId, PushSubscription sub) {
        String json = toJson(sub);
        Set<String> existing = getRaw(userId);
        // 按 endpoint 去重：同一 endpoint 的旧订阅（可能 keys 更新了）先删再加。
        existing.removeIf(s -> endpointOf(s).equals(sub.endpoint()));
        existing.add(json);
        String key = KEY.formatted(userId);
        redis.delete(key);
        if (!existing.isEmpty()) {
            redis.opsForSet().add(key, existing.toArray(String[]::new));
        }
    }

    public void unsubscribe(Long userId, String endpoint) {
        String key = KEY.formatted(userId);
        getRaw(userId).stream()
                .filter(s -> endpointOf(s).equals(endpoint))
                .forEach(s -> redis.opsForSet().remove(key, s));
    }

    /** 读取用户全部有效订阅。损坏的 JSON 跳过（不留痕也能自愈：下次订阅覆盖）。 */
    public Set<PushSubscription> getSubscriptions(Long userId) {
        Set<PushSubscription> out = new HashSet<>();
        for (String raw : getRaw(userId)) {
            try {
                PushSubscription sub = mapper.readValue(raw, PushSubscription.class);
                if (sub.isValid()) {
                    out.add(sub);
                }
            } catch (JsonProcessingException ignored) {
                // 脏数据跳过
            }
        }
        return out;
    }

    private Set<String> getRaw(Long userId) {
        Set<String> members = redis.opsForSet().members(KEY.formatted(userId));
        return members == null ? new HashSet<>() : new HashSet<>(members);
    }

    private String toJson(PushSubscription sub) {
        try {
            return mapper.writeValueAsString(sub);
        } catch (JsonProcessingException ex) {
            throw new IllegalArgumentException("订阅序列化失败", ex);
        }
    }

    private String endpointOf(String json) {
        try {
            PushSubscription sub = mapper.readValue(json, PushSubscription.class);
            return sub.endpoint() == null ? "" : sub.endpoint();
        } catch (JsonProcessingException ex) {
            return "";
        }
    }
}
