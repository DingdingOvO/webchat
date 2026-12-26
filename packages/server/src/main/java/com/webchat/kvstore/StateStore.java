package com.webchat.kvstore;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 自研 KV 实时状态层接口。
 *
 * <p>职责：在线状态（带 TTL 心跳语义）、未读数、正在输入、最近联系人、热消息缓存、Pub/Sub 发布，
 * 以及两项账号安全状态：登录失败计数（限流）与密码版本（改密后旧 token 失效）。
 */
public interface StateStore {

    // ---- 在线状态（每用户一个键，带 TTL：实例崩溃后最迟 TTL 到期自动离线） ----
    void setOnline(Long userId);

    void setOffline(Long userId);

    boolean isOnline(Long userId);

    // ---- 未读消息数 ----
    Map<String, Long> getAllUnreadCounts(Long userId);

    void incrementUnread(Long userId, String conversationKey);

    void resetUnread(Long userId, String conversationKey);

    // ---- 正在输入 ----
    void setTyping(Long userId, String conversationKey);

    // ---- 最近联系人（ZSet，按最后活跃时间排序） ----
    void touchContact(Long userId, String conversationKey);

    Set<String> getRecentContacts(Long userId, int limit);

    // ---- 热消息缓存（List，保留最近 N 条，带过期） ----
    void pushHotMessage(String conversationKey, String messageJson);

    List<String> getHotMessages(String conversationKey, int count);

    // ---- Pub/Sub 频道（user:*/group:*/presence 的发布方） ----
    void publish(String channel, String message);

    // ---- 登录失败计数（限流） ----
    int getLoginFailures(String username);

    void recordLoginFailure(String username);

    void clearLoginFailures(String username);

    boolean isLoginBlocked(String username);

    // ---- 群成员列表缓存（GroupService 专用；Redis 带 TTL，内嵌版进程内 Map） ----
    void cacheGroupMembers(Long groupId, java.util.List<Long> memberIds);

    java.util.Optional<java.util.List<Long>> getCachedGroupMembers(Long groupId);

    // ---- 密码版本（修改密码后旧 token 失效） ----
    long getPasswordVersion(Long userId);

    void bumpPasswordVersion(Long userId);
}
