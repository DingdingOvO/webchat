"""WebSocket 帧级协议行为：认证门槛、帧级容错、心跳、消息长度上限。

这一层对客户端的承诺是「坏帧不杀连接」——任何一帧格式错误都退化为 error 回执，
其他功能（包括这条连接本身）不受牵连。曾发生：缺 receiverId 的 NPE 会穿透
handleTextMessage，把用户的整条长连接杀掉。
"""

import json
import time

import pytest

from tests.helpers import BASE_URL, TIMEOUT, unique, ws_connect, ws_recv_json

pytestmark = pytest.mark.api

from websocket import create_connection


def _ws_url():
    return BASE_URL.replace("http://", "ws://", 1) + "/ws/chat"


class TestAuthGate:
    def test_business_frame_before_auth_closes_with_4001(self):
        """未认证就发业务帧：连接被 4001 关闭，不得进入业务处理。"""
        ws = create_connection(_ws_url(), timeout=8)
        ws.send(json.dumps({"type": "p2p", "receiverId": 1, "content": "x"}))
        opcode, data = ws.recv_data()  # 收到关闭帧：opcode=8，payload 前 2 字节是关闭码
        assert opcode == 8, f"应以关闭帧回应，实际 opcode={opcode}"
        close_code = int.from_bytes(data[:2], "big")
        assert close_code == 4001, f"未认证业务帧应以 4001 关闭，实际 {close_code}"

    def test_bad_token_closes_with_4001(self):
        """伪造 token：4001 关闭。"""
        ws = create_connection(_ws_url(), timeout=8)
        ws.send(json.dumps({"type": "auth", "token": "forged-token"}))
        opcode, data = ws.recv_data()
        assert opcode == 8, f"应以关闭帧回应，实际 opcode={opcode}"
        close_code = int.from_bytes(data[:2], "big")
        assert close_code == 4001, f"伪造 token 应以 4001 关闭，实际 {close_code}"

    def test_valid_token_keeps_connection_alive(self, new_user):
        """合法 token：连接保持。"""
        ws = ws_connect(new_user["token"], BASE_URL)
        ws.send(json.dumps({"type": "ping"}))
        frame = ws_recv_json(ws, "pong")
        assert frame is not None, "认证成功后连接应存活（ping 有 pong 回执）"
        ws.close()


class TestFrameLevelTolerance:
    def test_missing_receiver_id_returns_error_frame_not_close(self, new_user):
        """缺 receiverId 的消息帧：error 回执 + 连接存活（曾是 NPE 杀连接）。"""
        ws = ws_connect(new_user["token"], BASE_URL)
        ws.send(json.dumps({"type": "p2p", "content": "没有接收者"}))
        frame = ws_recv_json(ws, "error")
        assert frame is not None and "receiverId" in frame["data"]["reason"], \
            f"缺 receiverId 应有可读 error 回执：{frame}"
        assert ws.connected, "坏帧不得杀连接"
        # 连接还能继续正常用（发 ping 有响应）
        ws.send(json.dumps({"type": "ping"}))
        assert ws_recv_json(ws, "pong") is not None, "坏帧之后连接应可继续工作"
        ws.close()

    def test_non_numeric_receiver_id_returns_error_frame(self, new_user):
        """receiverId 非数字：error 回执指明格式问题。"""
        ws = ws_connect(new_user["token"], BASE_URL)
        ws.send(json.dumps({"type": "p2p", "receiverId": "abc", "content": "x"}))
        frame = ws_recv_json(ws, "error")
        assert frame is not None and "数字" in frame["data"]["reason"]
        assert ws.connected
        ws.close()

    def test_malformed_json_frame_is_ignored(self, new_user):
        """非 JSON 帧：静默忽略，连接存活。"""
        ws = ws_connect(new_user["token"], BASE_URL)
        ws.send("this is not json")
        time.sleep(0.3)
        ws.send(json.dumps({"type": "ping"}))
        assert ws_recv_json(ws, "pong") is not None, "非法 JSON 后连接应可继续工作"
        ws.close()

    def test_unknown_type_is_ignored(self, new_user):
        """未知 type：忽略不崩。"""
        ws = ws_connect(new_user["token"], BASE_URL)
        ws.send(json.dumps({"type": "unknown-type", "whatever": 1}))
        time.sleep(0.3)
        ws.send(json.dumps({"type": "ping"}))
        assert ws_recv_json(ws, "pong", frames=80) is not None
        ws.close()

    def test_oversized_content_returns_error_frame(self, new_user):
        """超长消息（>4000 字符）：error 回执，连接存活。"""
        ws = ws_connect(new_user["token"], BASE_URL)
        ws.send(json.dumps({"type": "p2p", "receiverId": 99999, "content": "x" * 4001}))
        frame = ws_recv_json(ws, "error")
        assert frame is not None and "过长" in frame["data"]["reason"]
        assert ws.connected
        ws.close()


class TestHeartbeat:
    def test_ping_replies_pong(self, new_user):
        """心跳帧有 pong 回执（前端 45s 心跳的依赖）。"""
        ws = ws_connect(new_user["token"], BASE_URL)
        ws.send(json.dumps({"type": "ping"}))
        assert ws_recv_json(ws, "pong", frames=80) is not None
        ws.close()

    def test_ping_refreshes_online_ttl(self, http, new_user):
        """ping 会刷新在线 TTL：其他用户搜到该用户时看到「在线」。"""
        import requests as _rq

        ws = ws_connect(new_user["token"], BASE_URL)
        ws.send(json.dumps({"type": "ping"}))
        ws_recv_json(ws, "pong")
        time.sleep(0.3)
        # 搜索接口排除请求者自己——用旁观者视角查询
        observer = unique("observer")
        reg = http.post(f"{BASE_URL}/api/auth/register",
                        json={"username": observer, "password": "Passw0rd!"}, timeout=TIMEOUT)
        observer_token = reg.json()["token"]
        r = _rq.get(f"{BASE_URL}/api/users/search", params={"q": new_user["username"]},
                    headers={"X-Auth-Token": observer_token}, timeout=TIMEOUT)
        me = next((u for u in r.json() if u["id"] == new_user["userId"]), None)
        assert me is not None and me["online"] is True, "心跳后用户应在线（TTL 键已刷新）"
        ws.close()
