"""测试公共工具：服务地址、超时、唯一名、健康检查、注册辅助。

单独成模块而非放 conftest，是因为 pytest 的多个 conftest.py 会被当成同名模块
（无 __init__.py 时），互相 import 会触发循环导入。
"""

import os
import time
import uuid

import requests

BASE_URL = os.environ.get("WEBCHAT_BASE_URL", "http://localhost:8080").rstrip("/")
WEB_URL = os.environ.get("WEBCHAT_WEB_URL", "http://localhost:3000").rstrip("/")
TIMEOUT = float(os.environ.get("WEBCHAT_TIMEOUT", "15"))


def unique(prefix: str) -> str:
    """生成唯一用户名，避免多次测试运行之间互相污染数据库。"""
    return f"{prefix}_{uuid.uuid4().hex[:12]}"


def wait_healthy(url: str, path: str = "/actuator/health", timeout: float = 60.0) -> bool:
    """轮询健康检查端点，直到服务 UP 或超时。CI 冷启动需要等待。"""
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        try:
            r = requests.get(url + path, timeout=3)
            if r.status_code == 200 and r.json().get("status") == "UP":
                return True
        except (requests.RequestException, ValueError):
            pass
        time.sleep(1.0)
    return False


def register(http, username: str, password: str = "Passw0rd!", nickname: str | None = None, base_url: str = BASE_URL):
    """调用注册接口，返回 (response, body)。"""
    payload = {"username": username, "password": password}
    if nickname is not None:
        payload["nickname"] = nickname
    r = http.post(f"{base_url}/api/auth/register", json=payload, timeout=TIMEOUT)
    body = r.json() if r.headers.get("content-type", "").startswith("application/json") else {}
    return r, body


def ws_connect(token: str, base_url: str = BASE_URL, timeout: float = 8.0):
    """建立 WebSocket 连接并完成首帧认证，返回已认证的连接。

    协议（与实现一致，非文档旧写法）：先连 /ws/chat，再发 {type:"auth", token}。
    认证失败由调用方通过后续 recv 的关闭码（4001）判定。
    """
    import json as _json

    from websocket import create_connection

    ws_url = base_url.replace("http://", "ws://", 1) + "/ws/chat"
    ws = create_connection(ws_url, timeout=timeout)
    ws.send(_json.dumps({"type": "auth", "token": token}))
    ws.settimeout(timeout)
    return ws


def ws_recv_json(ws, want_action: str | None = None, content: str | None = None, frames: int = 40):
    """读帧直到目标 action（可选按 content 过滤），跳过 presence 等噪声帧，返回帧或 None。

    content 过滤用于「发送方也会收到自己消息回环」的推送总线设计：
    先到的可能是自己发的那条，得继续读直到内容匹配的那帧。
    """
    import json as _json

    for _ in range(frames):
        try:
            frame = _json.loads(ws.recv())
        except Exception:
            return None
        if want_action is not None and frame.get("action") != want_action:
            continue
        if content is not None and content not in str(frame.get("data", {}).get("content", "")):
            continue
        return frame
    return None
