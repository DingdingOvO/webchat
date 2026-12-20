package com.webchat.push;

import nl.martijndwars.webpush.Notification;
import nl.martijndwars.webpush.PushService;
import nl.martijndwars.webpush.Subscription;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Web Push 发送服务：对离线接收方推送通知。
 *
 * <p>VAPID 密钥通过环境变量注入（production 必填）。未配置时 {@link #isEnabled()} 为 false，
 * 推送静默跳过——这是优雅降级：没配推送密钥不该让发消息失败。
 *
 * <p>服务端只发送「有人给你发消息 + 发送者名」这类元数据，<b>不推送消息正文</b>， 降低通知在锁屏上泄漏内容的风险（与 Rocket.Chat「管理员可控制通知透露多少」同思路）。
 */
@Service
@SuppressWarnings({
    "PMD.AvoidCatchingGenericException",
    "PMD.AvoidInstanceofChecksInCatchClause",
    "PMD.DoNotUseThreads",
    "PMD.AvoidInstantiatingObjectsInLoops"
})
public class WebPushService {

    private static final Logger LOG = LoggerFactory.getLogger(WebPushService.class);

    private final PushSubscriptionStore store;
    private final PushService pushService;
    private final boolean enabled;

    public WebPushService(
            PushSubscriptionStore store,
            @Value("${webchat.vapid.public-key:}") String publicKey,
            @Value("${webchat.vapid.private-key:}") String privateKey,
            @Value("${webchat.vapid.subject:mailto:admin@localhost}") String subject) {
        this.store = store;
        boolean configured = !publicKey.isBlank() && !privateKey.isBlank();
        this.enabled = configured;
        if (configured) {
            try {
                this.pushService = new PushService(publicKey, privateKey, subject);
            } catch (java.security.GeneralSecurityException ex) {
                throw new IllegalStateException("VAPID 密钥格式非法，Web Push 无法启动", ex);
            }
        } else {
            this.pushService = null;
            if (LOG.isWarnEnabled()) {
                LOG.warn("Web Push 未启用：未配置 webchat.vapid.public-key/private-key（离线通知不可用，其余功能正常）");
            }
        }
    }

    public boolean isEnabled() {
        return enabled;
    }

    /**
     * 给某用户的所有订阅推送「新消息」通知。
     *
     * @param userId 接收方
     * @param senderName 发送者显示名（不放消息正文）
     * @return 成功送达的订阅数
     */
    public int notifyNewMessage(Long userId, String senderName) {
        if (!enabled) {
            return 0;
        }
        String payload = buildPayload(senderName);
        int delivered = 0;
        for (PushSubscription sub : store.getSubscriptions(userId)) {
            try {
                Subscription subscription =
                        new Subscription(
                                sub.endpoint(),
                                new Subscription.Keys(sub.keys().p256dh(), sub.keys().auth()));
                pushService.send(new Notification(subscription, payload));
                delivered++;
            } catch (Exception ex) {
                // 推送失败（订阅过期 410 / 密钥非法 / 网络故障）不该阻断消息主流程。
                // 失效订阅在真实部署可按需清理，这里保守只记日志。
                if (ex instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                }
                if (LOG.isWarnEnabled()) {
                    LOG.warn(
                            "Web Push 发送失败: userId={}, endpoint={}, 原因={}",
                            userId,
                            maskEndpoint(sub.endpoint()),
                            ex.getMessage());
                }
            }
        }
        return delivered;
    }

    /** 通知 payload：只含标题与发送者，不含正文（隐私保护）。 */
    public static String buildPayload(String senderName) {
        String safe = senderName == null || senderName.isBlank() ? "有人" : senderName;
        // 手工构造 JSON，避免为两个字段引入额外 DTO；转义引号与反斜杠防注入。
        String escaped = safe.replace("\\", "\\\\").replace("\"", "\\\"");
        return "{\"title\":\"WebChat 新消息\",\"body\":\""
                + escaped
                + " 给你发了一条消息\",\"icon\":\"/icons/icon-192.png\"}";
    }

    /** endpoint 是敏感凭据，日志里只保留主机部分。 */
    private static String maskEndpoint(String endpoint) {
        if (endpoint == null) {
            return "(none)";
        }
        try {
            return java.net.URI.create(endpoint).getHost();
        } catch (RuntimeException ex) {
            return "(invalid)";
        }
    }
}
