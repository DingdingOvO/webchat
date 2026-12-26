package com.webchat.kvstore;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 内嵌状态存储（无 Redis 的受限托管环境降级实现）。
 *
 * <p>适用场景：SimpFun 等游戏托管实例——只读文件系统、无外网，无法安装/连接 Redis。
 * 单实例部署下与 Redis 版行为等价（数据在进程内）；多实例场景不支持（同
 * Redis 版的跨实例推送总线依赖 Redis Pub/Sub，此环境不可能跑多实例）。
 *
 * <p>TTL 语义用内存近似：在线状态/热缓存过期由惰性清理承担（读取时校验时间戳），
 * 不起后台线程——受限环境的资源占用最小化。
 */
@Component("embeddedStateStore")
@ConditionalOnProperty(name = "webchat.embedded", havingValue = "true")
public class EmbeddedStateStore implements StateStore {

    /** 事件：频道消息（对齐 Redis Pub/Sub 的 fan-out 语义，由总线配置路由到各订阅方）。 */
    public record ChannelMessage(String channel, String payload) {}

    private final ApplicationEventPublisher events;

    /** 在线状态：userId → 过期时间戳（毫秒）。 */
    private final Map<Long, Long> onlineUntil = new ConcurrentHashMap<>();

    /** 未读：userId → (convKey → 计数)。 */
    private final Map<Long, Map<String, Long>> unread = new ConcurrentHashMap<>();

    /** 正在输入：convKey → 过期时间戳。 */
    private final Map<String, Long> typingUntil = new ConcurrentHashMap<>();

    /** 最近联系人：userId → (convKey → 最后活跃时间戳)。 */
    private final Map<Long, Map<String, Long>> contacts = new ConcurrentHashMap<>();

    /** 热消息：convKey → (json, 过期时间戳) 链表（头为新）。 */
    private final Map<String, LinkedList<HotEntry>> hotMessages = new ConcurrentHashMap<>();

    /** 登录失败计数：username → (次数, 窗口截止)。 */
    private final Map<String, int[]> loginFailures = new ConcurrentHashMap<>();

    private static final long ONLINE_TTL_MS = 120_000;
    private static final long TYPING_TTL_MS = 10_000;
    private static final long HOT_TTL_MS = 7L * 24 * 60 * 60 * 1000;
    private static final int HOT_MAX = 100;
    private static final long LOGIN_WINDOW_MS = 15 * 60 * 1000;
    private static final int LOGIN_LIMIT = 5;

    private record HotEntry(String json, long expiresAt) {}

    public EmbeddedStateStore(ApplicationEventPublisher events) {
        this.events = events;
    }

    // ---------- 在线 ----------

    @Override
    public void setOnline(Long userId) {
        onlineUntil.put(userId, System.currentTimeMillis() + ONLINE_TTL_MS);
    }

    @Override
    public void setOffline(Long userId) {
        onlineUntil.remove(userId);
    }

    @Override
    public boolean isOnline(Long userId) {
        Long until = onlineUntil.get(userId);
        if (until == null) {
            return false;
        }
        if (until < System.currentTimeMillis()) {
            onlineUntil.remove(userId);
            return false;
        }
        return true;
    }

    // ---------- 未读 ----------

    @Override
    public Map<String, Long> getAllUnreadCounts(Long userId) {
        Map<String, Long> m = unread.get(userId);
        return m == null ? Map.of() : new LinkedHashMap<>(m);
    }

    @Override
    public void incrementUnread(Long userId, String conversationKey) {
        unread.computeIfAbsent(userId, k -> new ConcurrentHashMap<>())
                .merge(conversationKey, 1L, Long::sum);
    }

    @Override
    public void resetUnread(Long userId, String conversationKey) {
        Map<String, Long> m = unread.get(userId);
        if (m != null) {
            m.remove(conversationKey);
        }
    }

    // ---------- typing ----------

    @Override
    public void setTyping(Long userId, String conversationKey) {
        typingUntil.put(conversationKey, System.currentTimeMillis() + TYPING_TTL_MS);
    }

    // ---------- 最近联系人 ----------

    @Override
    public void touchContact(Long userId, String conversationKey) {
        contacts.computeIfAbsent(userId, k -> new ConcurrentHashMap<>())
                .put(conversationKey, System.currentTimeMillis());
    }

    @Override
    public Set<String> getRecentContacts(Long userId, int limit) {
        Map<String, Long> m = contacts.get(userId);
        if (m == null || m.isEmpty()) {
            return java.util.Set.of();
        }
        return m.entrySet().stream()
                .sorted(Map.Entry.<String, Long>comparingByValue(Comparator.reverseOrder()))
                .limit(limit)
                .map(Map.Entry::getKey)
                .collect(java.util.stream.Collectors.toCollection(java.util.LinkedHashSet::new));
    }

    // ---------- 热消息 ----------

    @Override
    public void pushHotMessage(String conversationKey, String messageJson) {
        LinkedList<HotEntry> list =
                hotMessages.computeIfAbsent(conversationKey, k -> new LinkedList<>());
        long now = System.currentTimeMillis();
        list.addFirst(new HotEntry(messageJson, now + HOT_TTL_MS));
        while (list.size() > HOT_MAX) {
            list.removeLast();
        }
    }

    @Override
    public List<String> getHotMessages(String conversationKey, int count) {
        LinkedList<HotEntry> list = hotMessages.get(conversationKey);
        if (list == null) {
            return List.of();
        }
        long now = System.currentTimeMillis();
        list.removeIf(e -> e.expiresAt() < now); // 惰性过期清理
        return list.stream().limit(Math.max(count, 0)).map(HotEntry::json).toList();
    }

    // ---------- Pub/Sub（进程内事件路由） ----------

    @Override
    public void publish(String channel, String message) {
        events.publishEvent(new ChannelMessage(channel, message));
    }

    // ---------- 登录限流 ----------

    @Override
    public int getLoginFailures(String username) {
        return loginFailures.getOrDefault(username, new int[] {0, 0})[0];
    }

    @Override
    public void recordLoginFailure(String username) {
        int[] state = loginFailures.computeIfAbsent(username, k -> new int[2]);
        long now = System.currentTimeMillis();
        if (now > state[1]) { // 窗口外重置
            state[0] = 0;
            state[1] = (int) Math.min(now + LOGIN_WINDOW_MS, Integer.MAX_VALUE);
        }
        state[0]++;
    }

    @Override
    public void clearLoginFailures(String username) {
        loginFailures.remove(username);
    }

    @Override
    public boolean isLoginBlocked(String username) {
        return getLoginFailures(username) >= LOGIN_LIMIT;
    }

    // ---------- 群成员缓存 ----------

    private record GroupCache(java.util.List<Long> members, long cachedAt) {}

    private static final long GROUP_CACHE_TTL_MS = 60L * 60 * 1000;

    private final Map<Long, GroupCache> groupCache = new ConcurrentHashMap<>();

    @Override
    public void cacheGroupMembers(Long groupId, java.util.List<Long> memberIds) {
        groupCache.put(groupId, new GroupCache(new ArrayList<>(memberIds), System.currentTimeMillis()));
    }

    @Override
    public java.util.Optional<java.util.List<Long>> getCachedGroupMembers(Long groupId) {
        GroupCache c = groupCache.get(groupId);
        if (c == null) {
            return java.util.Optional.empty();
        }
        if (System.currentTimeMillis() - c.cachedAt() > GROUP_CACHE_TTL_MS) {
            groupCache.remove(groupId);
            return java.util.Optional.empty();
        }
        return java.util.Optional.of(c.members());
    }

    // ---------- 密码版本（改密后旧 token 失效） ----------

    private final Map<Long, Long> passwordVersion = new ConcurrentHashMap<>();

    @Override
    public long getPasswordVersion(Long userId) {
        return passwordVersion.getOrDefault(userId, 0L);
    }

    @Override
    public void bumpPasswordVersion(Long userId) {
        passwordVersion.merge(userId, 1L, Long::sum);
    }

    /** 兼容原 RedisStateStore 的同包工具：清空全部状态（仅测试用）。 */
    void clearAll() {
        onlineUntil.clear();
        unread.clear();
        typingUntil.clear();
        contacts.clear();
        hotMessages.clear();
        loginFailures.clear();
        passwordVersion.clear();
        groupCache.clear();
    }
}
