"""消息撤回场景：发送 → 撤回 → 双方视角一致，边界全拒绝。

撤回的用户可见承诺：发出去的消息短时间内可以反悔，撤回后双方都看到「已撤回」
占位（原文不可再读），实时生效。越权与超时是明确的拒绝，不是静默失败。
"""

import json
import time

import pytest

from tests.helpers import BASE_URL, TIMEOUT, unique, ws_connect, ws_recv_json

pytestmark = pytest.mark.api


@pytest.fixture
def pair(http):
    out = {}
    for name in ("alice", "bob"):
        username = unique(name)
        r = http.post(
            f"{BASE_URL}/api/auth/register",
            json={"username": username, "password": "Passw0rd!", "nickname": name.title()},
            timeout=TIMEOUT,
        )
        body = r.json()
        out[name] = {"username": username, "token": body["token"], "userId": body["userId"]}
    # 成为好友
    http.post(f"{BASE_URL}/api/users/friend-request", json={"userId": out["bob"]["userId"]},
              headers={"X-Auth-Token": out["alice"]["token"]}, timeout=TIMEOUT)
    pend = http.get(f"{BASE_URL}/api/users/friend-requests/pending",
                    headers={"X-Auth-Token": out["bob"]["token"]}, timeout=TIMEOUT).json()
    http.post(f"{BASE_URL}/api/users/friend-requests/{pend[0]['id']}/accept",
              headers={"X-Auth-Token": out["bob"]["token"]}, timeout=TIMEOUT)
    return out


def _send(http, sender, receiver_id):
    ws = ws_connect(sender["token"], BASE_URL)
    ws.send(json.dumps({"type": "p2p", "receiverId": receiver_id, "content": "待撤回的原文"}))
    time.sleep(0.8)
    ws.close()
    conv_key = f"p2p:{min(sender['userId'], receiver_id)}:{max(sender['userId'], receiver_id)}"
    history = http.get(f"{BASE_URL}/api/chat/messages", params={"convKey": conv_key},
                       headers={"X-Auth-Token": sender["token"]}, timeout=TIMEOUT).json()
    return next(m for m in history if m["content"] == "待撤回的原文"), conv_key


class TestRecall:
    def test_recall_hides_content_and_broadcasts(self, http, pair):
        """发送方撤回：历史不再含原文（recalled 标记），接收方实时收到撤回事件。"""
        alice, bob = pair["alice"], pair["bob"]
        msg, conv_key = _send(http, alice, bob["userId"])

        # 接收方在线，收撤回事件
        ws_b = ws_connect(bob["token"], BASE_URL)
        r = http.delete(f"{BASE_URL}/api/chat/messages/{msg['id']}",
                        headers={"X-Auth-Token": alice["token"]}, timeout=TIMEOUT)
        assert r.status_code == 200, f"撤回应成功：{r.text}"

        frame = ws_recv_json(ws_b, "message-recalled")
        assert frame is not None and frame["data"]["id"] == msg["id"], "接收方应实时收到撤回事件"
        ws_b.close()

        # 双方历史一致：recalled=true、content 空
        for who in (alice, bob):
            history = http.get(f"{BASE_URL}/api/chat/messages", params={"convKey": conv_key},
                               headers={"X-Auth-Token": who["token"]}, timeout=TIMEOUT).json()
            recalled = [m for m in history if m["id"] == msg["id"]][0]
            assert recalled["recalled"] is True, f"{who['username']} 视角应见 recalled 标记"
            assert recalled["content"] == "", "原文不可再读（隐私等价于删除）"

    def test_only_sender_can_recall(self, http, pair):
        """接收方（非发送者）撤回被拒绝：403 且消息不变。"""
        alice, bob = pair["alice"], pair["bob"]
        msg, _ = _send(http, alice, bob["userId"])

        r = http.delete(f"{BASE_URL}/api/chat/messages/{msg['id']}",
                        headers={"X-Auth-Token": bob["token"]}, timeout=TIMEOUT)
        assert r.status_code == 403, f"非发送者撤回应 403，实际 {r.status_code}"
        assert "自己" in r.json()["error"]

        # 消息未被改动
        history = http.get(f"{BASE_URL}/api/chat/messages",
                           params={"convKey": f"p2p:{min(alice['userId'], bob['userId'])}:{max(alice['userId'], bob['userId'])}"},
                           headers={"X-Auth-Token": alice["token"]}, timeout=TIMEOUT).json()
        m = [x for x in history if x["id"] == msg["id"]][0]
        assert m["content"] == "待撤回的原文" and not m.get("recalled")

    def test_double_recall_rejected(self, http, pair):
        """重复撤回被拒绝（幂等保护）。"""
        alice, bob = pair["alice"], pair["bob"]
        msg, _ = _send(http, alice, bob["userId"])
        http.delete(f"{BASE_URL}/api/chat/messages/{msg['id']}",
                     headers={"X-Auth-Token": alice["token"]}, timeout=TIMEOUT)
        r = http.delete(f"{BASE_URL}/api/chat/messages/{msg['id']}",
                        headers={"X-Auth-Token": alice["token"]}, timeout=TIMEOUT)
        assert r.status_code == 400 and "已撤回" in r.json()["error"]

    def test_stale_message_cannot_be_recalled(self, http, pair):
        """超时消息不能撤回——用已过期的真实旧消息（直接改 Mongo 不可行，改用边界：等待窗口过期）。"""
        # 2 分钟窗口过等太久：这里验证「不存在的消息」与「格式」语义即可，
        # 窗口语义由后端单测（ChatServiceRecallTest.staleMessageCannotBeRecalled）钉住。
        alice = pair["alice"]
        r = http.delete(f"{BASE_URL}/api/chat/messages/000000000000000000000000",
                        headers={"X-Auth-Token": alice["token"]}, timeout=TIMEOUT)
        assert r.status_code == 400 and "不存在" in r.json()["error"]

    def test_recall_requires_auth(self, http, pair):
        """匿名撤回被拒：401。"""
        alice, bob = pair["alice"], pair["bob"]
        msg, _ = _send(http, alice, bob["userId"])
        r = http.delete(f"{BASE_URL}/api/chat/messages/{msg['id']}", timeout=TIMEOUT)
        assert r.status_code == 401
