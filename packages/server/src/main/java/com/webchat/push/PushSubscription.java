package com.webchat.push;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * Web Push 订阅（对应浏览器 PushSubscription.toJSON()）。
 *
 * <p>endpoint 是推送服务的 URL（含订阅 ID，本质上是共享密钥，属敏感数据）； keys.p256dh 与 keys.auth 是客户端公钥与 auth
 * secret，服务端用它加密 payload。 服务端<b>永不</b>保存 VAPID 私钥之外的任何用户密钥材料——p256dh/auth 来自浏览器订阅， 仅用于加密发往该订阅的消息。
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record PushSubscription(String endpoint, Keys keys) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Keys(String p256dh, String auth) {}

    /** 校验订阅字段完整：缺任一字段都无法完成推送，订阅时应拒绝。 */
    public boolean isValid() {
        return endpoint != null
                && !endpoint.isBlank()
                && keys != null
                && keys.p256dh() != null
                && !keys.p256dh().isBlank()
                && keys.auth() != null
                && !keys.auth().isBlank();
    }
}
