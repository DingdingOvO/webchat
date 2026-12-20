# WebChat

**可自部署的开源即时通讯** · Self-hosted real-time chat

[![English](https://img.shields.io/badge/README-English-teal.svg)](README.md) · [![中文](https://img.shields.io/badge/README-中文-teal.svg)](README.zh.md)

[![CI](https://github.com/DingdingOvO/webchat/actions/workflows/test-matrix.yml/badge.svg)](https://github.com/DingdingOvO/webchat/actions/workflows/test-matrix.yml)
[![Quality](https://github.com/DingdingOvO/webchat/actions/workflows/quality.yml/badge.svg)](https://github.com/DingdingOvO/webchat/actions/workflows/quality.yml)
[![License: MIT](https://img.shields.io/badge/License-MIT-teal.svg)](LICENSE)

![WebChat 界面](.github/screenshots/chat-light.png)

一个单 Compose 就能跑起来的全栈实时 IM：私聊、群聊、图片消息、在线状态、正在输入、未读徽标、头像上传、深浅双主题、移动端自适应与 PWA 安装。消息实时推送，历史分级存储（Redis 热缓存 + MongoDB 权威源）。

## 特性

- 💬 实时私聊 & 群聊（WebSocket + Redis Pub/Sub 推送总线）
- 🏞️ 图片消息（选择/粘贴发送，气泡渲染）
- 🟢 在线状态 / 正在输入 / 未读徽标（刷新不丢，标题栏计数）
- 🖼️ 头像上传（base64 完整闭环）
- 🔐 登录限流、改密后旧 token 立即失效、越权防护
- 📱 移动端满幅布局 + PWA 安装到主屏
- 🌗 深浅双主题（青绿设计语言）

## 快速开始

```bash
git clone https://github.com/DingdingOvO/webchat.git
cd webchat && docker compose up -d --build
# 健康就绪后访问 http://localhost:8080
```

## 测试

**430+ 自动化测试**（TDD 行为导向）：后端 JUnit 201 · 前端 Vitest 149 · Python 场景 75 · 浏览器 E2E（Playwright 三浏览器矩阵）。

## 文档

[快速开始](docs/quickstart/README.md) · [API](docs/api/README.md) · [部署](DEPLOY.md) · [设计语言](docs/design/README.md)

## License

[MIT](LICENSE)
