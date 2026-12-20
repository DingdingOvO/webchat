# 部署指南

WebChat 的部署路径收敛为 **5 条经过验证的方式**（CI 实跑或公网验收），完整步骤见
[DEPLOY.md](../../DEPLOY.md)。历史上这里曾声称 19 种方式，其中多数从未通过验证或引用
不存在的文件——已于 2026-12 清扫（issue #88）。

---

## 部署方式总览

| 方式 | 验证方式 | 适用场景 | 复杂度 |
|------|----------|---------|--------|
| Docker Compose（全栈） | CI 端到端实跑 | 本地测试、单机生产 | ⭐ |
| 仅数据库容器 + 本机前后端 | quickstart 流程 | 本地开发 | ⭐ |
| Makefile + run_prod.sh（单端口） | 公网全功能验收 | VPS / 最小依赖 | ⭐⭐ |
| Kubernetes + Kustomize | CI 自动 apply | 集群生产 | ⭐⭐⭐⭐ |
| Railway（docker builder） | 配置校验 | 一键云部署 | ⭐ |

---

## 生产前检查清单

1. `JWT_SECRET` 已注入强随机值（≥64 字符）
2. `MYSQL_PASSWORD` 已覆盖默认值
3. `WEBCHAT_ALLOWED_ORIGINS` 已收敛到你的前端域名（默认 `*` 仅限本地）
4. 网关是否会改写 `Authorization` 头——若是，前端已用 `X-Auth-Token` 主通道
   （详见 [DEPLOY_NOTES.md](../DEPLOY_NOTES.md) 的真实事故记录）
5. 健康检查用 `/actuator/health`，不要用 `/api/auth/me`（受保护端点必 401）
