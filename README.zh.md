# WebChat

**可自部署的开源即时通讯** · Self-hosted real-time chat

[![English](https://img.shields.io/badge/README-English-teal.svg)](README.md) [![中文](https://img.shields.io/badge/README-中文-teal.svg)](README.zh.md)

[![CI](https://github.com/DingdingOvO/webchat/actions/workflows/test-matrix.yml/badge.svg)](https://github.com/DingdingOvO/webchat/actions/workflows/test-matrix.yml)
[![Quality](https://github.com/DingdingOvO/webchat/actions/workflows/quality.yml/badge.svg)](https://github.com/DingdingOvO/webchat/actions/workflows/quality.yml)
[![License: MIT](https://img.shields.io/badge/License-MIT-teal.svg)](LICENSE)
[![PRs Welcome](https://img.shields.io/badge/PRs-welcome-teal.svg)](https://github.com/DingdingOvO/webchat/pulls)

> 一条 `docker compose up` 跑起来的全栈实时 IM：私聊 / 群聊 / 图片 / 文件 / 端到端加密 / 离线通知 / 消息搜索。

![WebChat 桌面界面](.github/screenshots/chat-light.png)

## 为什么选择 WebChat

- **真正可自部署**：MySQL + MongoDB + Redis 全部编排进单个 Compose，CI 实跑起停；另提供 K8s / Helm / 单端口 VPS 等配置模板（未逐一验证）。
- **实时且健壮**：WebSocket + Redis Pub/Sub，多实例行为一致；断线重连退避、心跳保活、崩溃自动离线。
- **隐私可控**：端到端加密（X3DH + 棘轮，服务端只见密文）、撤回等价于删除、越权防护。
- **现代体验**：深浅双主题、PWA、移动端满幅、正在输入、未读徽标、多端同步、离线通知。
- **TDD 驱动**：500+ 行为导向测试，覆盖 controller / service / WS 协议 / 浏览器 E2E。

## 特性

| 分类 | 能力 |
|---|---|
| 消息 | 实时私聊 & 群聊、图片消息、文件消息、编辑与撤回（2 分钟窗口） |
| 搜索 | 会话内关键词全文检索（归属校验、撤回不可见） |
| 安全 | JWT、登录限流、改密后旧 token 失效、归属校验（403） |
| 隐私 | 端到端加密（X3DH + 对称棘轮，服务端只存公钥/密文） |
| 通知 | 未读徽标（刷新不丢）、系统通知、Web Push 离线通知（VAPID） |
| 体验 | 深浅双主题、PWA、移动端满幅、正在输入、在线状态、多端同步 |
| 存储 | MySQL（元数据）+ MongoDB（消息）+ Redis（热缓存/状态/总线） |

## 快速开始

```bash
git clone https://github.com/DingdingOvO/webchat.git
cd webchat && docker compose up -d --build
# 就绪后访问 http://localhost:3000，注册即用
```

其他部署路径见 [DEPLOY.md](DEPLOY.md)。

| 深色模式 | 移动端 |
|---|---|
| ![深色](.github/screenshots/chat-dark.png) | ![移动端](.github/screenshots/mobile.png) |

## 测试

| 套件 | 数量 | 命令 |
|---|---|---|
| 后端 JUnit | 257 | `cd packages/server && mvn test` |
| 前端 Vitest | 174 | `npm run test:frontend` |
| Python API 场景 | 91 | `pytest tests/api/`（需服务运行） |
| 浏览器 E2E | Playwright | `pytest tests/e2e/`（需服务运行） |

> 构建需 JDK 26、Node 22+。

## 文档

[快速开始](docs/quickstart/README.md) · [API](docs/api/README.md) · [部署](DEPLOY.md) · [设计语言](docs/design/README.md) · [Web Push 配置](docs/PUSH.md) · [端到端加密](docs/E2EE.md)

## Roadmap

**已支持**：私聊 / 群聊 / 好友 / 在线状态 / 正在输入 / 未读 / 头像 / 图片 / 文件 / 编辑 / 撤回 / 多端同步 / 双主题 / PWA / 消息搜索 / 端到端加密（私聊）/ Web Push 离线通知

**计划中**：群聊端到端加密（Sender Keys）· 邮件通知 · 跨实例联邦 · 音视频通话

## License

[MIT](LICENSE)
