# WebChat 部署指南

> 本文只保留**经过验证、随仓库 CI 演进**的部署路径。历史上这里曾罗列「19 种部署方式」，
> 其中 7 种引用了不存在的文件或安装不存在的包、4 种属于重复注水——已于 2026-12 清扫，
> 过程记录见 issue #88。每条路径标注了它被谁验证（CI = GitHub Actions 实跑；公网 = 真实
> 公网部署并完成全功能验收）。

## 路径总览

| # | 路径 | 验证方式 | 适合 |
|---|------|----------|------|
| 1 | Docker Compose（全栈） | CI（test-matrix 每次跑） | 一台机器 5 分钟起步 |
| 2 | 仅数据库容器 + 本机前后端 | quickstart 手动启动 | 本地开发 |
| 3 | Makefile + scripts/run_prod.sh（单端口公网） | 公网全功能验收 | VPS / 最小依赖部署 |
| 4 | Kubernetes + Kustomize | CI（ci-cd 自动 apply） | 集群 |
| 5 | Railway（builder=docker） | 配置校验 | 一键云部署 |

生产实战经验（唯一一次公网端到端验收）沉淀在 [docs/DEPLOY_NOTES.md](docs/DEPLOY_NOTES.md)——
先读它再部署。

## 0. 环境要求

- JDK 26、Node 22+（构建）、Docker（路径 1/2/4）
- 三个存储：MySQL 8 / MongoDB 8 / Redis 7（Compose 里都有）

生产必须注入的环境变量（`application.properties` 里的默认值只用于本地开发）：

```bash
MYSQL_HOST / MYSQL_PORT / MYSQL_USER / MYSQL_PASSWORD
MONGO_HOST / MONGO_PORT
REDIS_HOST / REDIS_PORT
JWT_SECRET          # ≥64 字符强随机串（HS512）
WEBCHAT_ALLOWED_ORIGINS   # 前端来源白名单，逗号分隔（默认 * 仅限本地开发）
```

## 1. Docker Compose（推荐起步）

```bash
docker compose up -d --build
# 健康检查通过后：http://localhost:8080
```

Compose 起 5 个服务：mysql / mongo / redis / backend（根 Dockerfile 多阶段构建）/ frontend
（nginx 托管 `packages/frontend`）。CI 的 test-matrix workflow 用同一条命令做端到端测试。

仅数据库（后端本机跑，便于断点调试）：

```bash
docker compose -f deploy/scripts/docker-db-only.yaml up -d
```

## 2. 本地开发（手动启动）

```bash
# 前端依赖在仓库根安装（lockfile 在根）
npm install
npm run dev:frontend            # webpack-dev-server，热更新

# 后端在 packages/server（不要在仓库根跑 mvn）
cd packages/server
mvn spring-boot:run
```

前端 dev-server 代理 `/api` 与 `/ws` 到 `http://localhost:8080`。首次注册即用。

## 3. VPS 单端口公网部署（已验证）

```bash
make build-all       # 前端 dist + 后端 jar
./scripts/run_prod.sh
```

`scripts/serve.py` 单端口（默认 3000）承担静态托管 + `/api` 反代 + `/ws` WebSocket 隧道；
后端 8080 仅本机。这是唯一在公网完成注册/登录/实时消息/持久化全验收的路径
（详见 docs/DEPLOY_NOTES.md，含网关改写 Authorization 的真实事故与修复）。

`make preview` 可在本机不写后端的情况下预览前端产物。

## 4. Kubernetes（Kustomize）

```bash
kubectl apply -k deploy/kubernetes/
```

清单含 mysql/mongo/redis/backend/frontend + configmap/secret 接线，`ci-cd.yml` 在
`deploy` 事件下自动 `kubectl apply -k`。需要一组真实 secret（见 configmap.yaml 注释）。

## 5. Railway

`railway.toml` 已配置 `builder = "docker"`（用根 Dockerfile）与健康检查
`/actuator/health`（注意 `/api/auth/me` 会 401，不适合做存活探针——railway.toml 里有
注释解释这个陷阱）。Railway 提供的 MySQL/Redis 地址填入对应环境变量即可，MongoDB 需
外部托管（如 Atlas）。

## 反向代理（可选）

`deploy/nginx/webchat.conf`：前端静态 + `/api`、`/ws` 反代模板（部署在路径 3/4 前面
做 TLS 时用）。注意 resolver 指向运行环境 DNS（Docker 内嵌 127.0.0.11 / 集群 kube-dns），
证书先用自签占位再切换 Let's Encrypt，否则 nginx 起不来。

## 已移除的部署方式（勿再引入）

docker-compose-prod / Swarm / Ansible / Systemd / Supervisor / DevContainer / Fly.io /
Render / Heroku / Zeabur / nixpacks / 根目录 pom.xml——它们或引用不存在的文件与包，
或与保留路径重复。完整审计结论见 issue #88。
