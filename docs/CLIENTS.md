# 客户端打包与服务器地址配置

WebChat 的同一份前端产物可用于 Web、桌面端和手机端。所有网络请求（HTTP `/api` 与 WebSocket `/ws/chat`）的地址都来自一处配置，不再写死相对路径。

## 配置项：serverUrl

打包时编辑 `packages/frontend/public/config.js`：

```js
window.__WEBCHAT_CONFIG__ = {
  // 填后端地址，产物会固定连到该服务器
  serverUrl: 'https://chat.example.com',
};
```

- **Web 部署**：保持 `serverUrl: ''`（空）。应用走同源相对路径，行为与之前完全一致。
- **桌面端 / 手机端打包**：填成后端地址（带协议，如 `https://...` 或 `http://192.168.1.9:8080`）。产物会固定连到该服务器。

`config.js` 在 `index.html` 中于应用脚本之前加载，并被 webpack 原样复制到 `dist/config.js`。**打包完成后仍可直接修改 `dist/config.js` 里的 `serverUrl` 而无需重新构建前端**——这是给壳程序填地址用的。

> 不要把密钥写进 `config.js`，它会被打进产物、对所有人可见。

## 选择服务器（配置为空时）

当 `serverUrl` 为空、且本地也没有保存过地址时（典型场景：桌面/手机壳首次启动），应用会显示「连接服务器」页，让用户手动输入服务器地址。

- 用户输入后存到浏览器/壳的 `localStorage`（键 `webchat_server_url`），之后自动连接。
- 地址会统一归一化：去尾斜杠、无协议时补 `https://`。
- 想重新选择：清除该 localStorage 键即可。

Web 端因为通常走同源或已在 `config.js` 填好地址，一般不会看到这个页面。

## 地址是如何生效的

1. `src/config/runtimeConfig.ts`：归一化地址、拼 API/WS URL 的纯函数。
2. `src/config/apiClient.ts`：`apiFetch()` / `wsUrl()` 统一入口。所有页面的 HTTP 调用都走 `apiFetch`，WebSocket 走 `wsUrl`。
3. `src/context/ServerContext.tsx`：启动时解析配置，决定是否显示「选择服务器」页。

新增网络调用时，请用 `apiFetch(path, init)` 而不是原生 `fetch`，否则桌面/手机端会连错地址。

## 相关测试

- `runtimeConfig.test.ts`：地址归一化、配置优先级、API/WS URL 拼接（14 例）
- `useIsMobile.test.ts`：桌面/手机断点与 resize 切换（7 例）
