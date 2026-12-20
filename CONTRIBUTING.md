# 参与贡献

## 开发环境

JDK 26 · Node 22+ · MySQL/Mongo/Redis（`docker compose -f deploy/scripts/docker-db-only.yaml up -d` 只起数据库）。

```bash
npm install                       # 依赖在仓库根（lockfile 在根）
npm run dev:frontend              # 前端（代理到 localhost:8080）
cd packages/server && mvn spring-boot:run   # 后端
```

## 提交前必须全绿

```bash
cd packages/server && mvn test            # 后端 JUnit（当前 257）
npm run test:frontend                     # 前端 Vitest（当前 174）
pytest tests/api/ -q                      # Python API 场景（当前 91，需运行中的服务）
```

提交规范：Conventional Commits（`fix:` / `feat:` / `test:` / `docs:`，中文描述可）。
质量门：Checkstyle / PMD / SpotBugs（CI quality workflow 会跑）。

## 测试哲学（TDD）

测试写**预期行为**，不照实现抄。修 bug 先写一个能复现的失败测试（红），
再修实现让它变绿——测试从此防止回归。参考风格：
`packages/server/src/test/java/com/webchat/service/UserServiceFriendRequestTest.java`。
