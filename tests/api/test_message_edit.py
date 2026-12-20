"""消息编辑场景：改口的全链路——双方视角同步、边界全拒绝。"""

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
    http.post(f"{BASE_URL}/api/users/friend-request", json={"userId": out["bob"]["userId"]},
              headers={"X-Auth-Token": out["alice"]["token"]}, timeout=TIMEOUT)
    pend = http.get(f"{BASE_URL}/api/users/friend-requests/pending",
                    headers={"X-Auth-Token": out["bob"]["token"]}, timeout=TIMEOUT).json()
    http.post(f"{BASE_URL}/api/users/friend-requests/{pend[0]['id']}/accept",
              headers={"X-Auth-Token": out["bob"]["token"]}, timeout=TIMEOUT)
    return out


def _send(http, sender, receiver_id):
    ws = ws_connect(sender["token"], BASE_URL)
    ws.send(json.dumps({"type": "p2p", "receiverId": receiver_id, "content": "编辑前的原文"}))
    time.sleep(0.8)
    ws.close()
    conv_key = f"p2p:{min(sender['userId'], receiver_id)}:{max(sender['userId'], receiver_id)}"
    history = http.get(f"{BASE_URL}/api/chat/messages", params={"convKey": conv_key},
                       headers={"X-Auth-Token": sender["token"]}, timeout=TIMEOUT).json()
    return next(m for m in history if m["content"] == "编辑前的原文"), conv_key


class TestEdit:
    def test_edit_updates_both_views_and_broadcasts(self, http, pair):
        """编辑：双方历史一致显示新内容 + edited 标记；接收方实时收到编辑事件。"""
        alice, bob = pair["alice"], pair["bob"]
        msg, conv_key = _send(http, alice, bob["userId"])

        ws_b = ws_connect(bob["token"], BASE_URL)
        r = http.put(f"{BASE_URL}/api/chat/messages/{msg['id']}",
                     json={"content": "编辑后的新内容"},
                     headers={"X-Auth-Token": alice["token"]}, timeout=TIMEOUT)
        assert r.status_code == 200, f"编辑失败：{r.text}"
        assert r.json()["edited"] is True

        frame = ws_recv_json(ws_b, "message-edited")
        assert frame is not None and frame["data"]["content"] == "编辑后的新内容", \
            "接收方应实时收到编辑事件"
        ws_b.close()

        for who in (alice, bob):
            history = http.get(f"{BASE_URL}/api/chat/messages", params={"convKey": conv_key},
                               headers={"X-Auth-Token": who["token"]}, timeout=TIMEOUT).json()
            m = [x for x in history if x["id"] == msg["id"]][0]
            assert m["content"] == "编辑后的新内容", f"{who['username']} 视角应为新内容"
            assert m["edited"] is True

    def test_only_sender_can_edit(self, http, pair):
        """接收方编辑被拒：403 且原文不变。"""
        alice, bob = pair["alice"], pair["bob"]
        msg, conv_key = _send(http, alice, bob["userId"])

        r = http.put(f"{BASE_URL}/api/chat/messages/{msg['id']}",
                     json={"content": "篡改"},
                     headers={"X-Auth-Token": bob["token"]}, timeout=TIMEOUT)
        assert r.status_code == 403, f"非发送者编辑应 403，实际 {r.status_code}"

        history = http.get(f"{BASE_URL}/api/chat/messages", params={"convKey": conv_key},
                           headers={"X-Auth-Token": alice["token"]}, timeout=TIMEOUT).json()
        m = [x for x in history if x["id"] == msg["id"]][0]
        assert m["content"] == "编辑前的原文"

    def test_blank_edit_rejected(self, http, pair):
        """空内容编辑被拒（编辑不是删除）。"""
        alice, bob = pair["alice"], pair["bob"]
        msg, _ = _send(http, alice, bob["userId"])
        r = http.put(f"{BASE_URL}/api/chat/messages/{msg['id']}",
                     json={"content": "   "},
                     headers={"X-Auth-Token": alice["token"]}, timeout=TIMEOUT)
        assert r.status_code == 400

    def test_oversize_edit_rejected(self, http, pair):
        """超长编辑与发送同口径拒绝。"""
        alice, bob = pair["alice"], pair["bob"]
        msg, _ = _send(http, alice, bob["userId"])
        r = http.put(f"{BASE_URL}/api/chat/messages/{msg['id']}",
                     json={"content": "x" * 4001},
                     headers={"X-Auth-Token": alice["token"]}, timeout=TIMEOUT)
        # DTO @Size(max=4000) 或 service 上限先拦——同为 400 参数错误语义
        assert r.status_code == 400, f"超长编辑应 400，实际 {r.status_code}" 

    def test_recalled_message_cannot_be_edited(self, http, pair):
        """已撤回消息不能编辑（撤回是终结态）。"""
        alice, bob = pair["alice"], pair["bob"]
        msg, _ = _send(http, alice, bob["userId"])
        http.delete(f"{BASE_URL}/api/chat/messages/{msg['id']}",
                     headers={"X-Auth-Token": alice["token"]}, timeout=TIMEOUT)
        r = http.put(f"{BASE_URL}/api/chat/messages/{msg['id']}",
                     json={"content": "救回来"},
                     headers={"X-Auth-Token": alice["token"]}, timeout=TIMEOUT)
        assert r.status_code == 400 and "撤回" in r.json()["error"]

    def test_edit_requires_auth(self, http, pair):
        """匿名编辑 401。"""
        alice, bob = pair["alice"], pair["bob"]
        msg, _ = _send(http, alice, bob["userId"])
        r = http.put(f"{BASE_URL}/api/chat/messages/{msg['id']}",
                     json={"content": "x"}, timeout=TIMEOUT)
        assert r.status_code == 401
