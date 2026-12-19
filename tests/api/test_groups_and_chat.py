"""群组与消息接口：建群、列群、成员、历史消息的需求效果。"""

import pytest

from tests.helpers import BASE_URL, TIMEOUT

pytestmark = pytest.mark.api


class TestGroups:
    def test_create_group_then_appears_in_my_groups(self, http, new_user, auth_headers):
        """效果：建群后群出现在「我的群」列表，且创建者是群主。"""
        r = http.post(
            f"{BASE_URL}/api/groups",
            json={"name": "测试群", "memberIds": []},
            headers=auth_headers,
            timeout=TIMEOUT,
        )
        assert r.status_code == 200, f"建群应成功：{r.text}"
        group = r.json()
        assert group["name"] == "测试群"
        assert group["ownerId"] == new_user["userId"]

        mine = http.get(f"{BASE_URL}/api/groups", headers=auth_headers, timeout=TIMEOUT)
        assert any(g["id"] == group["id"] for g in mine.json())

    def test_group_members_include_owner(self, http, new_user, auth_headers):
        """效果：建群后群主自动是成员之一。"""
        group = http.post(
            f"{BASE_URL}/api/groups",
            json={"name": "成员检查群", "memberIds": []},
            headers=auth_headers,
            timeout=TIMEOUT,
        ).json()
        members = http.get(
            f"{BASE_URL}/api/groups/{group['id']}/members", headers=auth_headers, timeout=TIMEOUT
        )
        assert members.status_code == 200
        assert any(u["id"] == new_user["userId"] for u in members.json())

    def test_create_group_requires_auth(self, http):
        """效果：未登录不能建群。"""
        r = http.post(f"{BASE_URL}/api/groups", json={"name": "x", "memberIds": []}, timeout=TIMEOUT)
        assert r.status_code == 401


class TestChatHistory:
    def test_empty_conversation_returns_empty_list(self, http, new_user, auth_headers):
        """效果：从未有过消息的会话，历史为空列表而不是报错。"""
        conv_key = f"p2p:{new_user['userId']}:99999999"
        r = http.get(
            f"{BASE_URL}/api/chat/messages",
            params={"convKey": conv_key},
            headers=auth_headers,
            timeout=TIMEOUT,
        )
        assert r.status_code == 200
        assert isinstance(r.json(), list)

    def test_history_requires_convkey(self, http, new_user, auth_headers):
        """效果：缺少 convKey 参数时返回 400，不能拉全部消息。"""
        r = http.get(f"{BASE_URL}/api/chat/messages", headers=auth_headers, timeout=TIMEOUT)
        assert r.status_code == 400

    def test_history_requires_auth(self, http):
        """效果：未登录不能读聊天记录。"""
        r = http.get(
            f"{BASE_URL}/api/chat/messages", params={"convKey": "p2p:1:2"}, timeout=TIMEOUT
        )
        assert r.status_code == 401
