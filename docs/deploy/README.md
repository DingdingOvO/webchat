# 部署指南

WebChat 的部署方式及各自验证程度见 [DEPLOY.md](../../DEPLOY.md)。

---

## 方式总览

| 方式 | 仓库内文件 | 验证程度 | 适用场景 |
|------|------------|----------|----------|
| Docker Compose（全栈） | `docker-compose.yaml` | CI 实跑（test-matrix） | 本地测试、单机起步 |
| 仅数据库容器 + 本机前后端 | `deploy/scripts/docker-db-only.yaml` | 手动启动可复现 | 本地开发 |
| VPS 单端口（Makefile + run_prod.sh） | `Makefile`、`scripts/` | 仅模板，未验证 | VPS |
| Kubernetes / Helm | `deploy/kubernetes/`、`deploy/helm/` | 仅模板，未验证 | 集群 |
| Railway / Nginx 反代 | `railway.toml`、`deploy/nginx/` | 仅模板，未验证 | 云 / 反代 |

> 除 Docker Compose 外，其余路径仓库内仅提供配置模板，需自行按环境调整并验证。

---

## 生产前检查清单

1. `JWT_SECRET` 已注入强随机值（≥64 字符）
2. `MYSQL_PASSWORD` 已覆盖默认值
3. `WEBCHAT_ALLOWED_ORIGINS` 已收敛到你的前端域名（默认 `*` 仅限本地）
4. 网关是否会改写 `Authorization` 头——若是，前端已用 `X-Auth-Token` 主通道
   （详见 [DEPLOY_NOTES.md](../DEPLOY_NOTES.md)）
5. 健康检查用 `/actuator/health`，不要用 `/api/auth/me`（受保护端点必 401）
