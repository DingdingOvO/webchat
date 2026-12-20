# WebChat

**可自部署的开源即时通讯** · Self-hosted real-time chat (a tiny alternative to Slack/Discord, in a box)

[![English](https://img.shields.io/badge/README-English-teal.svg)](README.md) · [![中文](https://img.shields.io/badge/README-中文-teal.svg)](README.zh.md)

[![CI](https://github.com/DingdingOvO/webchat/actions/workflows/test-matrix.yml/badge.svg)](https://github.com/DingdingOvO/webchat/actions/workflows/test-matrix.yml)
[![Quality](https://github.com/DingdingOvO/webchat/actions/workflows/quality.yml/badge.svg)](https://github.com/DingdingOvO/webchat/actions/workflows/quality.yml)
[![License: MIT](https://img.shields.io/badge/License-MIT-teal.svg)](LICENSE)
[![PRs Welcome](https://img.shields.io/badge/PRs-welcome-teal.svg)](https://github.com/DingdingOvO/webchat/pulls)

![WebChat 界面](.github/screenshots/chat-light.png)

一个单 Compose 就能跑起来的全栈实时 IM：私聊、群聊、在线状态、正在输入、未读徽标、
头像上传、深浅双主题、移动端自适应。消息毫秒级推送，历史消息分级存储
（Redis 热缓存 + MongoDB 权威源）。

## 特性

- 💬 **实时私聊 & 群聊** — WebSocket 长连接，Redis Pub/Sub 推送总线（多实例部署行为一致）
- 🟢 **在线状态 / 正在输入** — TTL 心跳键，实例崩溃后自动离线，无残留僵尸状态
- 🔔 **未读徽标** — 服务端计数，刷新页面不丢；切换会话自动已读回执
- 🖼️ **头像上传** — base64 存储，真实闭环（上传 → 好友侧可见）
- 🏞️ **图片消息** — 选择/粘贴发送，气泡渲染（HTTP 上传 + 实时推送总线）
- 📦 **热冷分级存储** — MySQL（元数据）+ MongoDB（消息）+ Redis（热缓存/状态）
- 🔐 **账号安全** — 登录限流（429）、改密后旧 token 立即失效（密码版本）
- 🌗 **深浅双主题** — 青绿设计语言，无花哨渐变
- 📱 **移动端自适应** — 100dvh 满幅布局；**PWA 可安装**（manifest + service worker，加到主屏即 App）
- 🛡️ **越权防护** — 会话历史/好友请求/群成员列表全部带归属校验（403 语义）

## 快速开始

```bash
git clone https://github.com/DingdingOvO/webchat.git
cd webchat
docker compose up -d --build
# 健康检查就绪后访问 http://localhost:8080 —— 注册即用
```

三个数据库（MySQL / MongoDB / Redis）都在 Compose 里，无需另装。
其他部署路径（VPS 单端口 / K8s / Railway）见 [DEPLOY.md](DEPLOY.md)。

## 截图

| 深色模式 | 移动端 |
|---|---|
| ![深色](.github/screenshots/chat-dark.png) | ![移动端](.github/screenshots/mobile.png) |

## 技术栈

| 层 | 技术 |
|---|---|
| 前端 | React 19 · TypeScript · Webpack 5 · CSS Modules |
| 后端 | Java 26 · Spring Boot 3.5 · WebSocket · JWT |
| 存储 | MySQL 8（元数据）· MongoDB 8（消息）· Redis 7（实时状态/推送总线） |

架构与数据流详见 [docs/tech/README.md](docs/tech/README.md)。

## 测试

**430+ 个自动化测试**，全部行为导向（TDD：先写预期行为的失败测试，再修实现）：

| 套件 | 数量 | 内容 |
|---|---|---|
| 后端 JUnit | 201 | controller HTTP 层（@WebMvcTest）/ service 状态机 / WebSocket 帧协议 / Redis TTL 行为 |
| 前端 Vitest | 149 | 组件渲染 / Context（WS 重连退避、心跳）/ 纯函数 |
| Python 场景 | 75 | 双用户全生命周期、三用户群聊、越权回归锁、校验矩阵 |

```bash
cd packages/server && mvn test          # 201 用例
npm install && npm run test:frontend     # 149 用例
pytest tests/api/                        # 75 场景（需运行中的服务）
```

## 文档

- [快速开始](docs/quickstart/README.md) · [API 参考](docs/api/README.md)（含 WebSocket 协议）
- [架构概览](docs/overview/README.md) · [设计语言](docs/design/README.md)
- [部署指南](DEPLOY.md)（5 条验证过的路径）· [生产实战笔记](docs/DEPLOY_NOTES.md)
- [客户端打包（桌面/手机）](docs/CLIENTS.md)

## Roadmap

**Supported**：私聊 / 群聊 / 好友 / 在线状态 / typing / 未读 / 头像 / 改密 / 深浅主题 / 移动端
**Planned**：消息撤回与编辑 · 图片/文件消息 · 端到端加密（Signal 协议）· 多端同步 · 通知（邮件/Web Push）

## 参与贡献

发现 bug 或想要新功能？[提 issue](https://github.com/DingdingOvO/webchat/issues) 或直接开 PR——
CI 会跑全部 425 个测试与代码质量门（Checkstyle/PMD/SpotBugs）。

## 社区与保障

- 安全漏洞披露：[SECURITY.md](SECURITY.md)
- 参与贡献：[CONTRIBUTING.md](CONTRIBUTING.md)（开发环境、测试命令、提交规范）

[![Repobeats](https://repobeats.com/embed?commit=&timezone=Asia%2FShanghai&range=30)](https://repobeats.com)

## License

[MIT](LICENSE) — 自由部署、自由改造。
