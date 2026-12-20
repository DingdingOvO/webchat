package com.webchat.controller;

import com.webchat.model.User;
import com.webchat.push.PushSubscription;
import com.webchat.push.PushSubscriptionStore;
import com.webchat.push.WebPushService;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Web Push 订阅管理：前端拿到 PushSubscription 后注册到服务端。 */
@RestController
@RequestMapping("/api/push")
public class PushController {

    private final PushSubscriptionStore store;
    private final WebPushService pushService;
    private final AuthenticationSupport authentication;

    @Value("${webchat.vapid.public-key:}")
    private String vapidPublicKey;

    public PushController(
            PushSubscriptionStore store,
            WebPushService pushService,
            AuthenticationSupport authentication) {
        this.store = store;
        this.pushService = pushService;
        this.authentication = authentication;
    }

    /** 是否启用 Web Push + 前端订阅需要的 VAPID applicationServerKey。 */
    @GetMapping("/config")
    public Map<String, Object> config() {
        return Map.of("enabled", pushService.isEnabled(), "publicKey", vapidPublicKey);
    }

    /** 注册订阅。缺字段返回 400。 */
    @org.springframework.web.bind.annotation.PostMapping("/subscribe")
    public ResponseEntity<?> subscribe(
            @RequestBody PushSubscription sub,
            @RequestHeader(value = AuthenticationSupport.HEADER_X_AUTH_TOKEN, required = false)
                    String xAuth,
            @RequestHeader(value = AuthenticationSupport.HEADER_AUTHORIZATION, required = false)
                    String auth) {
        User me = authentication.authenticate(xAuth, auth);
        if (!sub.isValid()) {
            throw new com.webchat.util.BusinessException("订阅信息不完整");
        }
        store.subscribe(me.getId(), sub);
        return ResponseEntity.ok(Map.of("ok", true));
    }

    /** 取消订阅（登出 / 用户主动关闭通知）。 */
    @DeleteMapping("/subscribe")
    public ResponseEntity<?> unsubscribe(
            @RequestParam("endpoint") String endpoint,
            @RequestHeader(value = AuthenticationSupport.HEADER_X_AUTH_TOKEN, required = false)
                    String xAuth,
            @RequestHeader(value = AuthenticationSupport.HEADER_AUTHORIZATION, required = false)
                    String auth) {
        User me = authentication.authenticate(xAuth, auth);
        store.unsubscribe(me.getId(), endpoint);
        return ResponseEntity.ok(Map.of("ok", true));
    }
}
