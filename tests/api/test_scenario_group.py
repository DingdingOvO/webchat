"""三用户群聊场景：建群 → 群发实时可达 → 未读/已读 → 越权与非法输入全被拒。

群聊是 IM 的第二主场景：消息要同时实时到达所有在线成员，边界（非成员/坏输入）
要有清晰的拒绝语义，而不是静默吞掉或断开连接。
"""

import json
import time

import pytest

from tests.helpers import BASE_URL, TIMEOUT, unique, ws_connect, ws_recv_json

pytestmark = pytest.mark.api


@pytest.fixture
def trio(http):
    """三个互不相识的用户，两两成为好友（建群拉人需要可搜索的用户存在即可）。"""
    out = {}
    for name in ("ga", "gb", "gc"):
        username = unique(name)
        r = http.post(
            f"{BASE_URL}/api/auth/register",
            json={"username": username, "password": "Passw0rd!", "nickname": name.upper()},
            timeout=TIMEOUT,
        )
        assert r.status_code == 200, f"注册失败：{r.text}"
        body = r.json()
        out[name] = {"username": username, "token": body["token"], "userId": body["userId"]}
    return out


def _headers(user):
    return {"X-Auth-Token": user["token"]}


class TestGroupChatScenario:
    def test_full_group_chat_lifecycle(self, http, trio):
        """效果：建群拉三人 → 群消息实时到达全部成员 → 历史完整 → 未读与已读闭环。"""
        ga, gb, gc = trio["ga"], trio["gb"], trio["gc"]
        member_ids = [gb["userId"], gc["userId"]]

        r = http.post(
            f"{BASE_URL}/api/groups",
            json={"name": "场景测试群", "memberIds": member_ids},
            headers=_headers(ga),
            timeout=TIMEOUT,
        )
        assert r.status_code == 200, f"建群失败：{r.text}"
        group = r.json()
        assert group["memberCount"] == 3

        # 三人都看到该群
        for u in (ga, gb, gc):
            mine = http.get(f"{BASE_URL}/api/groups", headers=_headers(u), timeout=TIMEOUT).json()
            assert any(g["id"] == group["id"] for g in mine), f"{u['userId']} 应看到群"

        # 三人全部在线
        conns = {name: ws_connect(trio[name]["token"], BASE_URL) for name in ("ga", "gb", "gc")}

        # 群消息实时到达另两名成员
        conns["ga"].send(json.dumps({"type": "group", "receiverId": group["id"], "content": "大家好"}))
        for name in ("gb", "gc"):
            frame = ws_recv_json(conns[name], "message", "大家好")
            assert frame is not None, f"{name} 应实时收到群消息"

        # 未读：gb 没打开会话 → 计数 ≥1；打开（read）后清零
        conv_key = f"group:{group['id']}"
        unread = http.get(f"{BASE_URL}/api/chat/unread", headers=_headers(gb), timeout=TIMEOUT).json()
        assert unread.get(conv_key, 0) >= 1, f"gb 应有群未读：{unread}"
        conns["gb"].send(json.dumps({"type": "read", "conversationKey": conv_key}))
        time.sleep(0.5)
        unread = http.get(f"{BASE_URL}/api/chat/unread", headers=_headers(gb), timeout=TIMEOUT).json()
        assert unread.get(conv_key, 0) == 0

        # 历史对成员完整可见
        history = http.get(
            f"{BASE_URL}/api/chat/messages", params={"convKey": conv_key}, headers=_headers(gc), timeout=TIMEOUT
        ).json()
        assert any(m["content"] == "大家好" for m in history)

        for ws in conns.values():
            ws.close()

    def test_group_boundaries_rejected_cleanly(self, http, trio, new_user):
        """效果：非成员读群 403、非成员列表 403、非成员发言收 error 回执、坏输入 400。"""
        ga, gb = trio["ga"], trio["gb"]
        outsider = new_user  # conftest 提供的独立用户

        r = http.post(
            f"{BASE_URL}/api/groups",
            json={"name": "边界测试群", "memberIds": [gb["userId"]]},
            headers=_headers(ga),
            timeout=TIMEOUT,
        )
        group = r.json()
        conv_key = f"group:{group['id']}"

        # 先让成员发一条（有数据的会话），非成员读取必须 403
        ws_a = ws_connect(ga["token"], BASE_URL)
        ws_a.send(json.dumps({"type": "group", "receiverId": group["id"], "content": "群里的一条"}))
        time.sleep(0.8)

        r = http.get(
            f"{BASE_URL}/api/chat/messages",
            params={"convKey": conv_key},
            headers=_headers(outsider),
            timeout=TIMEOUT,
        )
        assert r.status_code == 403, f"非成员读群历史应 403，实际 {r.status_code}"

        r = http.get(f"{BASE_URL}/api/groups/{group['id']}/members", headers=_headers(outsider), timeout=TIMEOUT)
        assert r.status_code == 403, f"非成员看成员列表应 403，实际 {r.status_code}"

        # 非成员发言：收到 error 回执，连接保持存活（一帧坏消息绝不杀整条连接）
        ws_o = ws_connect(outsider["token"], BASE_URL)
        ws_o.send(json.dumps({"type": "group", "receiverId": group["id"], "content": "硬闯"}))
        frame = ws_recv_json(ws_o, "error")
        assert frame is not None, "非成员发言应收到 error 回执"
        assert "成员" in frame["data"]["reason"]
        assert ws_o.connected, "收到 error 回执后连接必须保持存活"

        # 坏输入建群
        r = http.post(f"{BASE_URL}/api/groups", json={"memberIds": []}, headers=_headers(ga), timeout=TIMEOUT)
        assert r.status_code == 400, "缺 name 应 400"
        # 数字 name 会被 Jackson 宽松转换为字符串（合法行为，记录而非误报 400）
        r = http.post(f"{BASE_URL}/api/groups", json={"name": 12345}, headers=_headers(ga), timeout=TIMEOUT)
        assert r.status_code == 200 and r.json()["name"] == "12345", "数字 name 应宽松转换为字符串群名"
        # 结构性错乱（name 为数组）：400，绝不 500
        r = http.post(f"{BASE_URL}/api/groups", json={"name": [1, 2]}, headers=_headers(ga), timeout=TIMEOUT)
        assert r.status_code == 400, f"name 传数组应 400，实际 {r.status_code}"
        r = http.post(
            f"{BASE_URL}/api/groups",
            json={"name": "x" * 101, "memberIds": []},
            headers=_headers(ga),
            timeout=TIMEOUT,
        )
        assert r.status_code == 400, "name 超 100 字符应 400"

        # 幽灵成员拒绝
        r = http.post(
            f"{BASE_URL}/api/groups",
            json={"name": "幽灵", "memberIds": [99999999]},
            headers=_headers(ga),
            timeout=TIMEOUT,
        )
        assert r.status_code == 400 and "不存在" in r.json()["error"], f"幽灵成员应拒绝：{r.text}"

        ws_a.close()
        ws_o.close()

    def test_ws_message_content_limit_enforced(self, http, trio):
        """效果：超长内容收到可读错误回执，连接与账号不受影响（4000 字符上限）。"""
        ga = trio["ga"]
        gb = trio["gb"]
        r = http.post(
            f"{BASE_URL}/api/groups",
            json={"name": "长度群", "memberIds": [gb["userId"]]},
            headers=_headers(ga),
            timeout=TIMEOUT,
        )
        group = r.json()

        ws = ws_connect(ga["token"], BASE_URL)
        ws.send(json.dumps({"type": "group", "receiverId": group["id"], "content": "x" * 4001}))
        frame = ws_recv_json(ws, "error")
        assert frame is not None and "过长" in frame["data"]["reason"], "超长消息应有可读错误回执"
        assert ws.connected, "收到错误回执后连接必须存活"
        ws.close()
