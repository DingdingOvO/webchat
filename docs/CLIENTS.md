# 客户端与多平台部署（PWA）

WebChat 的客户端形态是 **PWA（Progressive Web App）**——同一份前端产物在
浏览器、桌面、手机上都能"装"成独立应用，不需要为每个平台维护单独的工程：

| 平台 | 安装方式 | 说明 |
|---|---|---|
| 桌面（Chrome/Edge/Chromium 系） | 地址栏安装图标，或站内「安装」横幅 | 独立窗口运行，支持 Web Push 离线通知 |
| Android（Chrome 系 WebView） | 菜单 →「安装应用」，或站内「安装」横幅 | 全屏 standalone，桌面图标 |
| iOS / iPadOS（Safari） | 分享 →「添加到主屏幕」（Safari 不支持安装横幅，手动一次） | 主屏图标，全屏运行 |

安装的应用具备离线应用壳（缓存静态资源，断网打开不白屏）、Web Push
离线通知（需后端配置 VAPID 密钥）。

## 服务器地址：一份产物指向任意后端

所有网络请求（HTTP `/api`、WebSocket `/ws/chat`）的地址由运行时配置决定：

1. **同源部署**（前端与后端同一域名）：`packages/frontend/public/config.js`
   保持 `serverUrl: ''`，走相对路径。
2. **分离部署**（前端在任意静态托管、后端独立）：两种方式二选一
   - 打包后直接改 `dist/config.js` 的 `serverUrl` 为后端地址（无需重新构建）：
     ```js
     window.__WEBCHAT_CONFIG__ = { serverUrl: 'https://chat.example.com' };
     ```
   - 或不配置，用户首次进入时在「连接服务器」页手填（带健康探活校验），
     存于本设备 localStorage，设置页可重选。

> 不要把密钥写进 `config.js`——它随产物分发、对所有人可见。

## 分离部署的两种形态

**A. 静态托管 + 独立后端（前后端各自部署）**

- 前端：GitHub Pages（仓库含自动发布 workflow，见下）/ 对象存储 /
  独立 Nginx / `scripts/static_server.py`（零依赖 SPA 静态服务器）
- 后端：任意位置（compose / VPS / 云），启动时配置
  `WEBCHAT_ALLOWED_ORIGINS=https://<静态域名>`（CORS 与 WS origin 白名单，
  逗号可分隔多个；`actuator` 的跨域探活已同步放行）
- 已实测验证的形态：纯静态源 ↔ 跨域后端直连（注册/登录/实时消息全链路，
  见仓库 E2E 证据）

**B. 同源单进程**（后端托管前端产物）：见 DEPLOY.md「方式 1/3」。

## GitHub Pages 自动发布

`.github/workflows/deploy-frontend.yml` 在 main 分支前端有改动时自动把
构建产物发布到 GitHub Pages（`https://<owner>.github.io/webchat/`）：

- 404.html SPA 回退（gh-pages 官方方案）
- 相对基址 + hash 路由适配子路径（`config.js` 注入 `routingMode: 'hash'`，
  根域名部署仍是 history 路由）
- 用户首次进入「连接服务器」页填自建后端地址，后端 allowlist 加上
  `https://<owner>.github.io`

## 相关实现与测试

- `src/config/runtimeConfig.ts`：`getRoutingMode()`（hash/history）
- `src/index.tsx`：beforeinstallprompt 捕获、online/offline 状态
- `src/App.tsx`：`InstallBanner`（可安装时显示）、`OfflineBar`（离线提示）
- `runtimeConfig.test.ts`（14 例）等前端测试全绿
- 浏览器 E2E：manifest/meta/图标可达断言（tests/e2e/test_ui_layout_pwa.py）
