/**
 * Web Push 前端工具：VAPID 公钥转换、订阅注册、取消订阅。
 *
 * 设计要点：
 * - 所有操作都做特性检测（Notification / PushManager / serviceWorker），浏览器不支持时安静降级。
 * - applicationServerKey（VAPID 公钥）是 base64url 字符串，需转成 Uint8Array 才能传给 pushManager.subscribe。
 * - 只把 subscription 的 endpoint + keys 提交给后端；消息正文不经过通知通道以外的路径。
 */

export interface PushConfig {
  enabled: boolean;
  publicKey: string;
}

export interface SubscriptionPayload {
  endpoint: string;
  keys: { p256dh: string; auth: string };
}

/** base64url → Uint8Array（VAPID 公钥用 URL-safe base64，可能没有 padding）。 */
export function urlBase64ToUint8Array(base64url: string): Uint8Array<ArrayBuffer> {
  const padding = '='.repeat((4 - (base64url.length % 4)) % 4);
  const base64 = (base64url + padding).replace(/-/g, '+').replace(/_/g, '/');
  const raw = atob(base64);
  const out = new Uint8Array(new ArrayBuffer(raw.length));
  for (let i = 0; i < raw.length; i++) out[i] = raw.charCodeAt(i);
  return out;
}

/** 当前浏览器是否支持 Web Push 的完整链路。 */
export function isPushSupported(): boolean {
  return (
    typeof window !== 'undefined' && 'Notification' in window && 'serviceWorker' in navigator && 'PushManager' in window
  );
}

/** PushSubscription → 可 JSON 化的订阅载荷。 */
export function toPayload(sub: PushSubscription): SubscriptionPayload | null {
  const json = sub.toJSON();
  if (!json.endpoint || !json.keys?.p256dh || !json.keys?.auth) return null;
  return { endpoint: json.endpoint, keys: { p256dh: json.keys.p256dh, auth: json.keys.auth } };
}
