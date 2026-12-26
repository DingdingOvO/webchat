# WebChat 部署指南

> 本页只列仓库里**确有其配置文件**的部署方式，并如实标注验证程度。
> 没有 CI 实跑或实测记录的路径一律标为「仅配置模板，未验证」，不冒充"已验证"。
> 历史上曾罗列大量部署方式（含引用不存在文件的条目），已全部移除。

## 路径总览

| # | 路径 | 仓库内对应文件 | 验证程度 |
|---|------|----------------|----------|
| 1 | Docker Compose（全栈） | `docker-compose.yaml`、`Dockerfile`、`packages/frontend/Dockerfile` | CI 实跑（`test-matrix.yml` 用它跑接口/E2E 测试） |
| 2 | 仅数据库容器 + 本机前后端 | `deploy/scripts/docker-db-only.yaml` | 本地开发流程，手动启动可复现 |
| 3 | VPS 单端口（Makefile + `run_prod.sh`） | `Makefile`、`scripts/run_prod.sh`、`scripts/serve.py` | 仅配置模板，未提供自动化验证 |
| 4 | Kubernetes（Kustomize）/ Helm | `deploy/kubernetes/`、`deploy/helm/webchat/` | 仅清单模板，未提供自动化验证 |
| 5 | Railway / Nginx 反代 | `railway.toml`、`deploy/nginx/webchat.conf` | 仅配置模板，未在 CI 实跑 |

> 除路径 1 外，其余方式均需自行按目标环境调整密钥、存储与网络后验证；
> 项目不提供生产 SLA，也不保证这些模板开箱即用。

## 0. 环境要求

- 构建：JDK 26、Node 22+
- 三个存储：MySQL 8 / MongoDB 8 / Redis 7（`docker-compose.yaml` 中均已编排）

生产必须注入的环境变量（`application.properties` 里的默认值仅用于本地开发）：

```bash
MYSQL_HOST / MYSQL_PORT / MYSQL_USER / MYSQL_PASSWORD
MONGO_HOST / MONGO_PORT
REDIS_HOST / REDIS_PORT
JWT_SECRET          # ≥64 字符强随机串（HS512）
WEBCHAT_ALLOWED_ORIGINS   # 前端来源白名单，逗号分隔（默认 * 仅限本地开发）
```

## 1. Docker Compose（唯一 CI 实跑路径）

```bash
docker compose up -d --build
# 健康检查通过后访问前端：http://localhost:3000（后端 API 直连为 8080）
```

Compose 起 5 个服务：mysql / mongo / redis / backend（根 `Dockerfile` 多阶段构建）/ frontend
（nginx 托管前端产物）。`test-matrix.yml` 的 API 与 E2E 任务用同一套 Compose 启停服务。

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

## 3. VPS 单端口（模板，未验证）

```bash
make build-all
./scripts/run_prod.sh
```

`scripts/serve.py` 单端口（默认 3000）承担静态托管 + `/api` 反代 + `/ws` WebSocket 隧道，
后端 8080 仅本机。相关代理踩坑记录见 [docs/DEPLOY_NOTES.md](docs/DEPLOY_NOTES.md)。
`make preview` 可在不启动后端的情况下本机预览前端产物。

## 4. Kubernetes / Helm（模板，未验证）

```bash
kubectl apply -k deploy/kubernetes/
```

另提供 `deploy/helm/webchat/` Helm Chart。`ci-cd.yml` 中的 `deploy-k8s` / `deploy-ssh`
任务只有在配置了对应 Secrets（`KUBE_CONFIG` / `SSH_*`）时才会执行，默认跳过。

## 5. Railway / 反向代理（模板，未验证）

`railway.toml` 已配置 `builder = "docker"`（根 `Dockerfile`）与健康检查 `/actuator/health`
（注意 `/api/auth/me` 需鉴权，会 401，不适合做存活探针）。
`deploy/nginx/webchat.conf` 是前端静态 + `/api`、`/ws` 反代模板，部署在路径 3/4 前做 TLS 时可参考，
需按实际 DNS 调整 `resolver` 并配置证书。

## 6. 分离部署（前端静态托管 + 独立后端，实测）

前后端各自独立部署（真跨域，浏览器从静态源直连后端）：

```bash
# 后端（任意位置）——关键是 allowlist 写上静态前端域名：
WEBCHAT_ALLOWED_ORIGINS=https://<静态域名> \
MYSQL_HOST=... MONGO_HOST=... REDIS_HOST=... JWT_SECRET=... \
java -jar packages/server/target/webchat-server-1.0.0.jar

# 前端（任选其一静态托管 dist/）：
#   - GitHub Pages：仓库自带 workflow（.github/workflows/deploy-frontend.yml）
#   - 对象存储 / 独立 Nginx / 任意静态服务器
#   - 零依赖方案：python3 scripts/static_server.py packages/frontend/dist --port 3000
```

要点（均已实测：静态源 ↔ 跨域后端注册/登录/WS 实时消息全链路）：
- `WEBCHAT_ALLOWED_ORIGINS` 逗号分隔多源；CORS / WebSocket origin / actuator
  健康探活跨域全部按此白名单放行（未知 origin 403）
- 前端指向后端：改 `dist/config.js` 的 `serverUrl`（打包后可改，无需重新构建），
  或用户首次进入「连接服务器」页手填（带探活）
- 静态托管需 SPA 回退（未知路径回 index.html；gh-pages 用 404.html 方案，
  构建产物已自带 404.html）
- gh-pages 子路径形态自动切 hash 路由（`routingMode: 'hash'`）

## 生产检查清单

1. `JWT_SECRET` 已注入强随机值（≥64 字符）
2. `MYSQL_PASSWORD` 已覆盖默认值
3. `WEBCHAT_ALLOWED_ORIGINS` 已收敛到你的前端域名（默认 `*` 仅限本地）
4. 网关是否改写 `Authorization` 头——前端同时发送 `X-Auth-Token`，代理需透传该头
5. 健康检查用 `/actuator/health`，不要用受保护的 `/api/auth/me`
