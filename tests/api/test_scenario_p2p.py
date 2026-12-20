"""双用户完整生命周期场景：从陌生人到互发消息、状态同步、资料变更、账号安全。

场景是一条用户故事而不是单个接口：Alice 与 Bob 相识、聊天、互相看到状态，
最后 Alice 改了密码——旧设备上的 token 立刻作废。每一断言都是用户可见的效果。
"""

import base64
import json
import time

import pytest

from tests.helpers import BASE_URL, TIMEOUT, unique, ws_connect, ws_recv_json

pytestmark = pytest.mark.api


@pytest.fixture
def pair(http):
    """一对刚注册的互不相识用户。"""
    out = {}
    for name in ("alice", "bob"):
        username = unique(name)
        r = http.post(
            f"{BASE_URL}/api/auth/register",
            json={"username": username, "password": "Passw0rd!", "nickname": name.title()},
            timeout=TIMEOUT,
        )
        assert r.status_code == 200, f"注册失败：{r.text}"
        body = r.json()
        out[name] = {"username": username, "password": "Passw0rd!", "nickname": name.title(),
                     "token": body["token"], "userId": body["userId"]}
    return out


def _headers(user):
    return {"X-Auth-Token": user["token"]}


def _make_friends(http, pair):
    """Alice 搜索到 Bob → 发请求 → Bob 接受。"""
    r = http.get(
        f"{BASE_URL}/api/users/search",
        params={"q": pair["bob"]["username"]},
        headers=_headers(pair["alice"]),
        timeout=TIMEOUT,
    )
    assert any(u["id"] == pair["bob"]["userId"] for u in r.json())

    r = http.post(
        f"{BASE_URL}/api/users/friend-request",
        json={"userId": pair["bob"]["userId"]},
        headers=_headers(pair["alice"]),
        timeout=TIMEOUT,
    )
    assert r.status_code == 200, f"发送好友请求失败：{r.text}"

    pending = http.get(
        f"{BASE_URL}/api/users/friend-requests/pending", headers=_headers(pair["bob"]), timeout=TIMEOUT
    ).json()
    req = next(p for p in pending if p["fromUserId"] == pair["alice"]["userId"])
    assert req.get("fromNickname") == "Alice", "好友请求应带发送方昵称（而非裸 id）"

    r = http.post(
        f"{BASE_URL}/api/users/friend-requests/{req['id']}/accept",
        headers=_headers(pair["bob"]),
        timeout=TIMEOUT,
    )
    assert r.status_code == 200


class TestTwoUserChat:
    def test_full_conversation_lifecycle(self, http, pair):
        """效果：好友 → 双向实时消息 → 历史 → 未读 → 已读清零，全链路闭环。"""
        _make_friends(http, pair)
        alice, bob = pair["alice"], pair["bob"]
        conv_key = f"p2p:{min(alice['userId'], bob['userId'])}:{max(alice['userId'], bob['userId'])}"

        # 好友互见
        friends = http.get(f"{BASE_URL}/api/users/friends", headers=_headers(alice), timeout=TIMEOUT).json()
        assert any(f["id"] == bob["userId"] for f in friends)

        # 双端在线：双方都能实时收到对方的消息
        ws_a = ws_connect(alice["token"], BASE_URL)
        ws_b = ws_connect(bob["token"], BASE_URL)

        ws_a.send(json.dumps({"type": "p2p", "receiverId": bob["userId"], "content": "你好 Bob"}))
        frame = ws_recv_json(ws_b, "message", "你好 Bob")
        assert frame is not None, "Bob 应实时收到 Alice 的消息"

        ws_b.send(json.dumps({"type": "p2p", "receiverId": alice["userId"], "content": "你好 Alice"}))
        frame = ws_recv_json(ws_a, "message", "你好 Alice")
        assert frame is not None, "Alice 应实时收到 Bob 的回复"

        # 历史包含双向消息，且按时间升序
        history = http.get(
            f"{BASE_URL}/api/chat/messages", params={"convKey": conv_key}, headers=_headers(alice), timeout=TIMEOUT
        ).json()
        contents = [m["content"] for m in history]
        assert contents == ["你好 Bob", "你好 Alice"], f"历史应含双向消息且有序：{contents}"

        # Bob 未打开会话时未读 +1；发 read 后清零
        unread = http.get(f"{BASE_URL}/api/chat/unread", headers=_headers(bob), timeout=TIMEOUT).json()
        assert unread.get(conv_key, 0) >= 1, f"Bob 应有未读：{unread}"
        ws_b.send(json.dumps({"type": "read", "conversationKey": conv_key}))
        time.sleep(0.5)
        unread = http.get(f"{BASE_URL}/api/chat/unread", headers=_headers(bob), timeout=TIMEOUT).json()
        assert unread.get(conv_key, 0) == 0, f"read 后未读应清零：{unread}"

        # typing：Alice 输入时 Bob 看到提示
        ws_a.send(json.dumps({"type": "typing", "receiverId": bob["userId"]}))
        frame = ws_recv_json(ws_b, "typing")
        assert frame is not None and frame["data"]["typing"] is True, "Bob 应看到「正在输入」提示"

        # presence：Bob 断开后 Alice 收到离线广播
        ws_b.close()
        time.sleep(0.5)
        ws_a.settimeout(2)
        gone = False
        for _ in range(6):
            try:
                frame = json.loads(ws_a.recv())
            except Exception:
                break
            if frame.get("action") == "presence" and frame["data"]["userId"] == bob["userId"] \
                    and frame["data"]["online"] is False:
                gone = True
                break
        assert gone, "Alice 应收到 Bob 的离线广播"
        ws_a.close()

    def test_profile_changes_visible_to_peer(self, http, pair):
        """效果：改头像/改昵称后，对方侧的朋友列表立刻反映新资料。"""
        _make_friends(http, pair)
        alice, bob = pair["alice"], pair["bob"]

        # 上传一张真实 PNG（1x1 像素），头像功能必须能保存与回读
        png = base64.b64decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg=="
        )
        avatar = "data:image/png;base64," + base64.b64encode(png).decode()
        r = http.post(
            f"{BASE_URL}/api/users/profile/avatar",
            json={"avatar": avatar},
            headers=_headers(alice),
            timeout=TIMEOUT,
        )
        assert r.status_code == 200, f"头像上传失败（此前 DB 列宽 VARCHAR(200) 必然失败）：{r.text}"

        friends = http.get(f"{BASE_URL}/api/users/friends", headers=_headers(bob), timeout=TIMEOUT).json()
        me = next(f for f in friends if f["id"] == alice["userId"])
        assert me["avatar"] == avatar, "对方看到的朋友资料应包含新头像"

        # 改昵称
        r = http.put(
            f"{BASE_URL}/api/users/profile/username",
            json={"username": unique("renamed")},
            headers=_headers(alice),
            timeout=TIMEOUT,
        )
        assert r.status_code == 200, f"改用户名失败：{r.text}"

    def test_password_change_invalidates_old_token(self, http, pair):
        """效果：Alice 改密码后，手里的旧 token 立刻作废（401），需重新登录。"""
        alice = pair["alice"]
        r = http.put(
            f"{BASE_URL}/api/users/profile/password",
            json={"oldPassword": "Passw0rd!", "newPassword": "NewPassw0rd!"},
            headers=_headers(alice),
            timeout=TIMEOUT,
        )
        assert r.status_code == 200, f"改密失败：{r.text}"

        r = http.get(f"{BASE_URL}/api/auth/me", headers=_headers(alice), timeout=TIMEOUT)
        assert r.status_code == 401, f"旧 token 应立即失效，实际 {r.status_code}"

        r = http.post(
            f"{BASE_URL}/api/auth/login",
            json={"username": alice["username"], "password": "NewPassw0rd!"},
            timeout=TIMEOUT,
        )
        assert r.status_code == 200 and r.json()["token"], "新密码应能登录"

    def test_login_rate_limit_locks_after_five_failures(self, http, pair):
        """效果：连续输错 5 次后，正确密码也会被限流（429）——暴力枚举被挡住。"""
        alice = pair["alice"]
        for _ in range(5):
            http.post(
                f"{BASE_URL}/api/auth/login",
                json={"username": alice["username"], "password": "wrong-password"},
                timeout=TIMEOUT,
            )
        r = http.post(
            f"{BASE_URL}/api/auth/login",
            json={"username": alice["username"], "password": "Passw0rd!"},
            timeout=TIMEOUT,
        )
        assert r.status_code == 429, f"限流应返回 429，实际 {r.status_code}"

    def test_reconnect_resyncs_missed_messages(self, http, pair):
        """效果：Bob 断线窗口内 Alice 发的消息，Bob 重连后拉历史仍完整（服务端是权威源）。"""
        _make_friends(http, pair)
        alice, bob = pair["alice"], pair["bob"]
        conv_key = f"p2p:{min(alice['userId'], bob['userId'])}:{max(alice['userId'], bob['userId'])}"

        ws_b = ws_connect(bob["token"], BASE_URL)
        ws_b.close()  # 断线
        time.sleep(0.3)

        # 断线窗口内 Alice 发消息（Bob 不在线，实时推送无人接收，但消息必须落库）
        ws_a = ws_connect(alice["token"], BASE_URL)
        ws_a.send(json.dumps({"type": "p2p", "receiverId": bob["userId"], "content": "断线期间的消息"}))
        time.sleep(0.8)
        ws_a.close()

        history = http.get(
            f"{BASE_URL}/api/chat/messages", params={"convKey": conv_key}, headers=_headers(bob), timeout=TIMEOUT
        ).json()
        contents = [m["content"] for m in history]
        assert "断线期间的消息" in contents, f"断线窗口的消息必须可从历史拉回：{contents}"
