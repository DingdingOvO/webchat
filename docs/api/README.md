# API 参考

所有 API（除注册/登录外）需要在 HTTP Header 中携带 JWT token：

```
Authorization: Bearer <token>
```

---

## 认证

### 注册

```
POST /api/auth/register
```

**Request Body:**
```json
{
  "username": "alice",      // 必填，3-50 字符
  "password": "1234",        // 必填，4-100 字符
  "nickname": "爱丽丝"       // 可选
}
```

**Response 200:**
```json
{
  "token": "eyJhbGciOiJIUzUxMiJ9...",
  "userId": 1,
  "username": "alice",
  "nickname": "爱丽丝"
}
```

### 登录

```
POST /api/auth/login
```

**Request Body:**
```json
{
  "username": "alice",
  "password": "1234"
}
```

**Response 200:**
```json
{
  "token": "eyJhbGciOiJIUzUxMiJ9...",
  "userId": 1,
  "username": "alice",
  "nickname": "爱丽丝"
}
```

### 当前用户信息

```
GET /api/auth/me
```

**Response 200:**
```json
{
  "id": 1,
  "username": "alice",
  "nickname": "爱丽丝",
  "avatar": ""
}
```

---

## 用户与好友

### 搜索用户

```
GET /api/users/search?q=关键字
```

**Response 200:**
```json
[
  {
    "id": 2,
    "username": "bob",
    "nickname": "鲍勃",
    "online": true,
    "avatar": null
  }
]
```

### 好友列表

```
GET /api/users/friends
```

### 发送好友请求

```
POST /api/users/friend-request
```

```json
{ "userId": 2 }
```

### 查看待处理请求

```
GET /api/users/friend-requests/pending
```

### 接受好友请求

```
POST /api/users/friend-requests/{id}/accept
```

### 拒绝好友请求

```
POST /api/users/friend-requests/{id}/reject
```

### 最近联系人

```
GET /api/users/contacts
```

返回最近交互过的**会话键**集合（上限 50 条；p2p 键含两个用户 id，群键含群 id），
按最近活跃时间倒序。

---

## 群组

### 创建群组

```
POST /api/groups
```

```json
{
  "name": "技术部群聊",
  "memberIds": [1, 2, 3]
}
```

**Response 200:**
```json
{
  "id": 1,
  "name": "技术部群聊",
  "ownerId": 1,
  "createdAt": "2026-07-07T12:00:00Z"
}
```

### 我的群组列表

```
GET /api/groups
```

### 群成员列表

```
GET /api/groups/{id}/members
```

---

## 消息

### 获取历史消息

```
GET /api/chat/messages?convKey=X
```

`convKey` 是会话键，格式为：
- `p2p:{minUserId}:{maxUserId}` — 私聊（小的用户 ID 在前）
- `group:{groupId}` — 群聊

消息优先从 Redis 热缓存读取，未命中则回源 MongoDB。

**Response 200:**
```json
[
  {
    "id": "66f1a...",
    "senderId": 1,
    "senderName": "爱丽丝",
    "receiverId": 2,
    "type": "P2P",
    "content": "你好",
    "conversationKey": "P2P:1-2",
    "createdAt": "2026-07-07T12:00:00Z"
  }
]
```

---

## 设置

### 修改用户名

```
PUT /api/users/profile/username
```

```json
{ "username": "new-alice" }
```

### 上传头像

```
POST /api/users/profile/avatar
```

```json
{ "avatar": "data:image/png;base64,..." }
```

base64 编码图像，大小限制 512KB。

### 修改密码

```
PUT /api/users/profile/password
```

```json
{
  "oldPassword": "1234",
  "newPassword": "5678"
}
```

---

## WebSocket

### 连接与认证

```
ws://host:port/ws/chat
```

认证走**首帧**（token 不进 URL——避免泄漏到代理/网关日志）：

```json
{ "type": "auth", "token": "<jwt_token>" }
```

认证失败（伪造/过期 token）或未认证就发业务帧：连接以 **4001** 关闭。

### 发送消息（Client → Server）

```json
// 私聊
{ "type": "p2p",  "receiverId": 2, "content": "你好" }

// 群聊
{ "type": "group", "receiverId": 1, "content": "大家好" }

// 输入状态
{ "type": "typing", "receiverId": 2 }

// 已读回执（会话键格式见下方说明）
{ "type": "read", "conversationKey": "p2p:1:2" }

// 心跳（建议每 45s 一次：刷新在线 TTL，也防代理掐空闲连接）
{ "type": "ping" }
```

**会话键（conversationKey）格式**：私聊 `p2p:<小id>:<大id>`（小写、冒号分隔、
id 归一化排序）；群聊 `group:<群id>`。发送方与接收方同键。

### 接收消息（Server → Client）

所有推送统一为 `{action, data}` 信封格式：

```json
// 新消息（发送方与接收方都会收到本帧）
{
  "action": "message",
  "data": {
    "id": "6b272de9…", "senderId": 1, "senderName": "爱丽丝",
    "receiverId": 2, "type": "P2P",
    "content": "你好",
    "createdAt": "2026-07-07T12:00:00Z"
  }
}

// 在线状态变更（上线/下线都广播）
{ "action": "presence", "data": { "userId": 2, "nickname": "鲍勃", "online": true } }

// 正在输入（仅私聊，键为归一化会话键）
{ "action": "typing", "data": { "userId": 2, "conversationKey": "p2p:1:2", "typing": true } }

// 心跳回执
{ "action": "pong" }

// 帧级错误回执：一帧坏消息只失败这一帧，连接保持存活
{ "action": "error", "data": { "reason": "消息缺少 receiverId" } }
```

### WebSocket 事件汇总

| 方向 | Type/Action | 说明 |
|------|-------------|------|
| C→S | `auth` | 首帧认证（必经） |
| C→S | `p2p` / `group` | 发消息（content 上限 4000 字符） |
| C→S | `typing` | 输入状态提示 |
| C→S | `read` | 已读回执（清未读） |
| C→S | `ping` | 心跳（回 pong） |
| S→C | `message` | 新消息推送（发送方也收到） |
| S→C | `presence` | 用户上线/下线广播 |
| S→C | `typing` | 对方正在输入 |
| S→C | `pong` | 心跳回执 |
| S→C | `error` | 帧级错误回执（连接不断） |

---

## 错误处理

| 状态码 | 含义 | 说明 |
|--------|------|------|
| `200` | 成功 | 请求正常处理 |
| `400` | 请求参数错误 | 缺少字段、格式错误、会话键非法、业务规则拒绝（重复请求/已是好友等） |
| `401` | 未授权 | Token 缺失、无效或已随改密失效 |
| `403` | 越权 | 已登录但访问不属于自己的资源（他人会话历史/他人好友请求/他人群成员表） |
| `404` | 路径不存在 | 拼错的接口路径 |
| `429` | 限流 | 连续登录失败（15 分钟窗口 5 次） |
| `500` | 服务器内部错误 | 通用文案，细节只进日志（不回传内部异常消息） |

错误响应体格式：

```json
{ "error": "用户名已被使用" }
```
