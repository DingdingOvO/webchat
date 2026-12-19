# WebChat 测试套件（pytest）

基于 **pytest** 的跨层测试：后端 HTTP 接口集成测试 + Playwright 端到端测试。
全部测试通过环境变量指向「运行中的服务」，因此本地、CI、多平台矩阵复用同一套代码。

## 目录结构

```
tests/
├── helpers.py              # 公共工具：服务地址、注册、健康检查、唯一名
├── conftest.py             # 全局 fixtures（http session、服务地址）
├── api/                    # 后端接口集成测试（pytest + requests）
│   ├── test_auth.py        # 注册/登录/鉴权
│   ├── test_users.py       # 搜索/好友请求/接受拒绝
│   └── test_groups_and_chat.py  # 建群/成员/历史消息
└── e2e/                    # 端到端测试（pytest + Playwright）
    ├── test_auth_flow.py   # 注册/登录/错误处理
    └── test_chat_flow.py   # 选中会话、发消息、消息气泡
```

## 本地运行

先起全栈（需要 Docker）：

```bash
docker compose up -d --build
```

装依赖并跑测试：

```bash
pip install -r tests/requirements.txt
playwright install chromium

# 全部测试
python -m pytest tests/ -v

# 仅 API / 仅 E2E
python -m pytest tests/api/ -v
WEBCHAT_BROWSER=chromium python -m pytest tests/e2e/ -v
```

后端未就绪时，相关测试会**明确跳过**（而非误报失败），方便只跑单元测试。

## 环境变量

| 变量 | 含义 | 默认 |
|---|---|---|
| `WEBCHAT_BASE_URL` | 后端地址 | `http://localhost:8080` |
| `WEBCHAT_WEB_URL` | 前端地址（E2E） | `http://localhost:3000` |
| `WEBCHAT_TIMEOUT` | 单次请求超时（秒） | `15` |
| `WEBCHAT_WAIT_SEC` | 等服务健康检查的最长等待（秒） | `90` |
| `WEBCHAT_BROWSER` | E2E 浏览器 `chromium/firefox/webkit` | `chromium` |
| `WEBCHAT_HEADLESS` | `0` 时有头模式 | `1`（无头） |

## CI 覆盖

`.github/workflows/test-matrix.yml` 定义三层矩阵：

- **前端**：OS（ubuntu / windows / macos）× Node（20 / 22）——类型检查、vitest 单测、构建
- **API**：compose 起后端，跑 pytest 接口测试
- **E2E**：浏览器矩阵（chromium / firefox / webkit），compose 起全栈，跑 pytest + Playwright

## 已覆盖的真实缺陷

这些测试不是恒真断言，而是描述「需要的效果」；其中几条在编写时抓到了真实 bug：

- 参数校验失败 / 缺参应返回 **400**（原实现落到兜底处理器变成 **500**）——由 `test_short_username_is_rejected` 等抓到并修复
- 注册后昵称留空应回退成用户名——`test_blank_nickname_falls_back_to_username`
- 好友请求接受后双向好友关系成立——`test_send_then_accept_creates_mutual_friendship`
- 真实 WebSocket 发消息后消息气泡呈现——`test_user_can_send_message_to_friend`
