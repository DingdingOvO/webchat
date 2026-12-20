# Web Push 离线通知配置

WebChat 支持 Web Push：用户即使关闭页面，也能收到新消息的系统通知。

## 原理

- 浏览器生成一对订阅密钥，把 `endpoint + keys` 注册到服务端（`/api/push/subscribe`）。
- 服务端保存订阅；消息到达时向订阅推送一条**只含发送者名**的通知（不推送正文，保护隐私）。
- 通知由 Service Worker（`public/sw.js`）接收并显示；点击可打开应用。
- 服务端用 VAPID 密钥对签名，证明"是本站发的推送"。

## 生成 VAPID 密钥对

需要一对 ECDSA P-256 密钥（base64url 编码）。用 Node 生成：

```bash
node -e "
const { generateKeyPairSync } = require('crypto');
const { publicKey, privateKey } = generateKeyPairSync('ec', { namedCurve: 'prime256v1' });
const pub = publicKey.export({ format: 'jwk' });
const priv = privateKey.export({ format: 'jwk' });
const b64 = (o) => Buffer.from(JSON.stringify(o)).toString('base64url');
console.log('VAPID_PUBLIC_KEY=' + b64(pub));
console.log('VAPID_PRIVATE_KEY=' + b64(priv));
"
```

> 也可用 [`web-push`](https://www.npmjs.com/package/web-push) CLI：`npx web-push generate-vapid-keys`。

## 配置

后端通过环境变量读取（留空则 Web Push 禁用，其余功能正常）：

```bash
export VAPID_PUBLIC_KEY="..."    # 上一步生成的公钥
export VAPID_PRIVATE_KEY="..."   # 私钥，敏感！不要提交到仓库
export VAPID_SUBJECT="mailto:admin@example.com"  # 联系方式，推送服务要求
```

在 `docker-compose.yaml` / K8s ConfigMap 中按同样方式注入。**私钥只能通过 Secret / 环境变量注入，绝不可写进镜像或仓库。**

前端从 `GET /api/push/config` 拿到 `enabled` 和 `publicKey`，用户在「设置 → 离线通知」开启即可订阅。

## 验证

1. 配置密钥并重启后端。
2. 浏览器打开应用 → 设置 → 开启消息通知（允许通知权限）。
3. 关闭页面，用另一账号发消息 —— 应收到系统通知；点击通知能打开应用。

## 隐私说明

推送 payload 只含标题、发送者名与图标，**不含消息正文**。这样锁屏通知不会泄漏聊天内容。
端到端加密会话的消息本身是密文，服务端无法读取，更不会通过推送泄漏。

## 已知限制

- Web Push 目前由 WebSocket 文本消息路径触发；图片/文件消息走 HTTP 上传路径，暂不触发离线推送（在线时仍能实时收到）。
- 群聊推送会给每个成员各发一条通知（不聚合）。

## 故障排查

- `GET /api/push/config` 返回 `enabled: false` → 后端没配 VAPID 密钥。
- 浏览器不支持 → 确认 HTTPS（localhost 除外）与浏览器支持 Push API。
- 订阅成功但收不到 → 检查推送服务是否可达、VAPID 私钥是否与公钥匹配、订阅是否已过期（过期订阅会在发送日志中留痕）。
