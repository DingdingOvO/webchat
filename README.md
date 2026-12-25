# WebChat

**自托管的开源即时通讯** · Self-hosted real-time chat — a small alternative to Slack/Discord, in a box.

[![English](https://img.shields.io/badge/README-English-teal.svg)](README.md) [![中文](https://img.shields.io/badge/README-中文-teal.svg)](README.zh.md)

[![CI](https://github.com/DingdingOvO/webchat/actions/workflows/test-matrix.yml/badge.svg)](https://github.com/DingdingOvO/webchat/actions/workflows/test-matrix.yml)
[![Quality](https://github.com/DingdingOvO/webchat/actions/workflows/quality.yml/badge.svg)](https://github.com/DingdingOvO/webchat/actions/workflows/quality.yml)
[![License: MIT](https://img.shields.io/badge/License-MIT-teal.svg)](LICENSE)
[![PRs Welcome](https://img.shields.io/badge/PRs-welcome-teal.svg)](https://github.com/DingdingOvO/webchat/pulls)
[![Java 26](https://img.shields.io/badge/Java-26-teal.svg)](packages/server/pom.xml)
[![React 19](https://img.shields.io/badge/React-19-teal.svg)](packages/frontend/package.json)

> 一条 `docker compose up` 跑起来的全栈实时 IM：私聊 / 群聊 / 图片 / 文件 / 端到端加密 / 离线通知 / 消息搜索。

![WebChat 桌面界面（浅色）](.github/screenshots/chat-light.png)

## 为什么选择 WebChat

- **真正可自部署**：MySQL + MongoDB + Redis 全部编排进单个 Compose，CI 实跑起停；另提供 VPS 单端口 / K8s / Helm / Railway 配置模板（未逐一验证）。
- **实时且健壮**：WebSocket + Redis Pub/Sub 推送总线，多实例部署行为一致；断线重连退避、心跳保活、崩溃后在线状态自动过期。
- **隐私可控**：支持端到端加密（X3DH + 对称棘轮，服务端只见密文）、撤回（等价于删除）、越权防护（403 语义）。
- **现代体验**：深浅双主题、PWA 可安装、移动端满幅布局、正在输入、未读徽标、多端同步、离线通知。
- **TDD 驱动**：500+ 行为导向测试，覆盖 controller / service 状态机 / WS 帧协议 / 浏览器 E2E。

## 特性

| 分类 | 能力 |
|---|---|
| 消息 | 实时私聊 & 群聊、图片消息（粘贴/选择）、文件消息（2MB）、消息编辑与撤回（2 分钟窗口） |
| 搜索 | 会话内关键词全文检索（大小写不敏感、归属校验、撤回不可见） |
| 安全 | JWT 登录、登录限流、改密后旧 token 失效、会话/好友/群成员归属校验 |
| 隐私 | 端到端加密（X3DH + Double Ratchet 对称棘轮，服务端只存公钥/密文） |
| 通知 | 未读徽标（刷新不丢）、前台系统通知、Web Push 离线通知（VAPID） |
| 体验 | 深浅双主题、PWA 安装、移动端 100dvh 满幅、正在输入、在线状态、多端未读同步 |
| 存储 | MySQL（元数据）+ MongoDB（消息权威源）+ Redis（热缓存 / 实时状态 / 推送总线） |

## 快速开始

```bash
git clone https://github.com/DingdingOvO/webchat.git
cd webchat
docker compose up -d --build
# 健康检查就绪后访问 http://localhost:3000 —— 注册即用
```

三个数据库都在 Compose 里，无需另装。其他部署路径见 [DEPLOY.md](DEPLOY.md)。

## 截图

| 深色模式 | 移动端 |
|---|---|
| ![深色](.github/screenshots/chat-dark.png) | ![移动端](.github/screenshots/mobile.png) |

## 技术栈

| 层 | 技术 |
|---|---|
| 前端 | React 19 · TypeScript · Webpack 5 · CSS Modules · Vitest |
| 后端 | Java 26 · Spring Boot 3.5 · WebSocket · JWT · Maven |
| 存储 | MySQL 8 · MongoDB 8 · Redis 7 |
| 部署 | Docker Compose（CI 实跑）· Kubernetes / Helm / Nginx / Railway（模板） |
| 安全 | Web Crypto（X25519 / AES-GCM / HKDF）· Web Push（VAPID） |

架构与数据流详见 [docs/tech/README.md](docs/tech/README.md)。

## 测试

所有测试都是**行为导向**的（TDD：先写预期行为的失败测试，再修实现）。下表数量为当前实测值，随 CI 变化：

| 套件 | 数量 | 命令 |
|---|---|---|
| 后端 JUnit | 257 | `cd packages/server && mvn test` |
| 前端 Vitest | 174 | `npm run test:frontend` |
| Python API 场景 | 91 | `pytest tests/api/`（需运行中的服务） |
| 浏览器 E2E | Playwright 三浏览器 | `pytest tests/e2e/`（需运行中的服务） |

> 构建需 JDK 26（`pom.xml` 声明 `Java 26`）；Node 22+。CI 另跑 Checkstyle / PMD / SpotBugs / Biome 质量门。

## 文档

- [快速开始](docs/quickstart/README.md) · [API 参考](docs/api/README.md)（含 WebSocket 协议）
- [架构概览](docs/overview/README.md) · [设计语言](docs/design/README.md)
- [部署指南](DEPLOY.md) · [单端口代理踩坑记录](docs/DEPLOY_NOTES.md)
- [客户端打包（桌面/手机）](docs/CLIENTS.md) · [Web Push 配置](docs/PUSH.md) · [端到端加密](docs/E2EE.md)

## Roadmap

**Supported**：私聊 / 群聊 / 好友 / 在线状态 / 正在输入 / 未读徽标 / 头像 / 图片消息 / 文件消息 / 消息编辑 / 消息撤回 / 多端同步 / 深浅主题 / PWA / 消息搜索 / 端到端加密（私聊）/ Web Push 离线通知

**Planned**：端到端加密群聊（Sender Keys）· 邮件通知 · 跨实例联邦 · 语音/视频通话 · 多 signatures 密钥透明审计

> 每项功能都以 GitHub Issue 跟踪（见 [Issues](https://github.com/DingdingOvO/webchat/issues)），完成后关闭。

## 参与贡献

发现 bug 或想要新功能？[提 issue](https://github.com/DingdingOvO/webchat/issues) 或直接开 PR——CI 会跑全部测试与代码质量门。提交前请读 [CONTRIBUTING.md](CONTRIBUTING.md)。

## 社区与保障

- 安全漏洞披露：[SECURITY.md](SECURITY.md)
- 参与贡献：[CONTRIBUTING.md](CONTRIBUTING.md)

## License

[MIT](LICENSE) — 自由部署、自由改造。
