"""输入校验矩阵：坏输入一律 400 + 可读错误，绝不 500 / 断连 / 脏数据入库。

此前群/好友/头像路径全是 Map 手工解析：name 传数字直接 ClassCastException→500，
memberIds 混入字符串连请求都发不进去。现在全部走 DTO + @Valid + 业务校验。
"""

import base64

import pytest

from tests.helpers import BASE_URL, TIMEOUT, unique

pytestmark = pytest.mark.api


def _headers(user):
    return {"X-Auth-Token": user["token"]}


class TestRegisterValidation:
    def test_register_missing_username_400(self, http):
        r = http.post(f"{BASE_URL}/api/auth/register", json={"password": "Passw0rd!"}, timeout=TIMEOUT)
        assert r.status_code == 400

    def test_register_short_username_400(self, http):
        r = http.post(f"{BASE_URL}/api/auth/register",
                      json={"username": "ab", "password": "Passw0rd!"}, timeout=TIMEOUT)
        assert r.status_code == 400

    def test_register_long_username_400(self, http):
        r = http.post(f"{BASE_URL}/api/auth/register",
                      json={"username": "u" * 51, "password": "Passw0rd!"}, timeout=TIMEOUT)
        assert r.status_code == 400

    def test_register_short_password_400(self, http):
        r = http.post(f"{BASE_URL}/api/auth/register",
                      json={"username": unique("v"), "password": "abc"}, timeout=TIMEOUT)
        assert r.status_code == 400

    def test_register_long_password_400(self, http):
        r = http.post(f"{BASE_URL}/api/auth/register",
                      json={"username": unique("v"), "password": "p" * 101}, timeout=TIMEOUT)
        assert r.status_code == 400

    def test_register_malformed_body_400(self, http):
        """非 JSON / 类型错乱：400 而不是 500。"""
        r = http.post(f"{BASE_URL}/api/auth/register", data="not-json",
                      headers={"Content-Type": "application/json"}, timeout=TIMEOUT)
        assert r.status_code == 400


class TestGroupValidation:
    def test_group_missing_name_400(self, http, new_user):
        r = http.post(f"{BASE_URL}/api/groups", json={"memberIds": []},
                      headers=_headers(new_user), timeout=TIMEOUT)
        assert r.status_code == 400

    def test_group_numeric_name_coerced(self, http, new_user):
        """数字 name 被 Jackson 宽松转换为字符串「12345」（合法宽松绑定，非 500）。"""
        r = http.post(f"{BASE_URL}/api/groups", json={"name": 12345},
                      headers=_headers(new_user), timeout=TIMEOUT)
        assert r.status_code == 200 and r.json()["name"] == "12345", \
            f"数字 name 应宽松转换为字符串，实际 {r.status_code}: {r.text}"

    def test_group_array_name_400(self, http, new_user):
        """结构错乱（name 为数组）必须 400，不是 500。"""
        r = http.post(f"{BASE_URL}/api/groups", json={"name": [1, 2]},
                      headers=_headers(new_user), timeout=TIMEOUT)
        assert r.status_code == 400, f"数组 name 应 400，实际 {r.status_code}"

    def test_group_oversized_name_400(self, http, new_user):
        r = http.post(f"{BASE_URL}/api/groups", json={"name": "x" * 101},
                      headers=_headers(new_user), timeout=TIMEOUT)
        assert r.status_code == 400

    def test_group_missing_member_user_400(self, http, new_user):
        r = http.post(f"{BASE_URL}/api/groups",
                      json={"name": "ok-name", "memberIds": [99999999]},
                      headers=_headers(new_user), timeout=TIMEOUT)
        assert r.status_code == 400 and "不存在" in r.json()["error"]

    def test_group_self_invite_is_deduped(self, http, new_user):
        """建群时 memberIds 含自己：去重后成员数仍正确（不报错也不重复）。"""
        r = http.post(f"{BASE_URL}/api/groups",
                      json={"name": "自邀请群", "memberIds": [new_user["userId"]]},
                      headers=_headers(new_user), timeout=TIMEOUT)
        assert r.status_code == 200
        assert r.json()["memberCount"] == 1


class TestFriendRequestValidation:
    def test_friend_request_missing_userid_400(self, http, new_user):
        """缺 userId 字段（曾为 null 落库 → DB 异常外泄）。"""
        r = http.post(f"{BASE_URL}/api/users/friend-request", json={},
                      headers=_headers(new_user), timeout=TIMEOUT)
        assert r.status_code == 400

    def test_friend_request_unknown_user_400(self, http, new_user):
        r = http.post(f"{BASE_URL}/api/users/friend-request", json={"userId": 99999999},
                      headers=_headers(new_user), timeout=TIMEOUT)
        assert r.status_code == 400 and "不存在" in r.json()["error"]

    def test_friend_request_self_400(self, http, new_user):
        r = http.post(f"{BASE_URL}/api/users/friend-request",
                      json={"userId": new_user["userId"]},
                      headers=_headers(new_user), timeout=TIMEOUT)
        assert r.status_code == 400 and "自己" in r.json()["error"]

    def test_friend_request_unknown_request_400(self, http, new_user):
        r = http.post(f"{BASE_URL}/api/users/friend-requests/99999999/accept",
                      headers=_headers(new_user), timeout=TIMEOUT)
        assert r.status_code == 400 and "不存在" in r.json()["error"]


class TestProfileValidation:
    def test_username_too_short_400(self, http, new_user):
        r = http.put(f"{BASE_URL}/api/users/profile/username", json={"username": "ab"},
                     headers=_headers(new_user), timeout=TIMEOUT)
        assert r.status_code == 400

    def test_username_too_long_400(self, http, new_user):
        """51 字符（曾为无上限 → DB 违约 → 原始 SQL 异常外泄）。"""
        r = http.put(f"{BASE_URL}/api/users/profile/username", json={"username": "u" * 51},
                     headers=_headers(new_user), timeout=TIMEOUT)
        assert r.status_code == 400, f"超长用户名应 400，实际 {r.status_code}"

    def test_password_too_short_400(self, http, new_user):
        r = http.put(f"{BASE_URL}/api/users/profile/password",
                     json={"oldPassword": "Passw0rd!", "newPassword": "abc"},
                     headers=_headers(new_user), timeout=TIMEOUT)
        assert r.status_code == 400

    def test_password_too_long_400(self, http, new_user):
        r = http.put(f"{BASE_URL}/api/users/profile/password",
                     json={"oldPassword": "Passw0rd!", "newPassword": "p" * 101},
                     headers=_headers(new_user), timeout=TIMEOUT)
        assert r.status_code == 400

    def test_password_wrong_old_400(self, http, new_user):
        r = http.put(f"{BASE_URL}/api/users/profile/password",
                     json={"oldPassword": "wrong-old", "newPassword": "NewPassw0rd!"},
                     headers=_headers(new_user), timeout=TIMEOUT)
        assert r.status_code == 400 and "原密码" in r.json()["error"]

    def test_avatar_wrong_prefix_400(self, http, new_user):
        r = http.post(f"{BASE_URL}/api/users/profile/avatar", json={"avatar": "data:text/plain;base64,xxx"},
                     headers=_headers(new_user), timeout=TIMEOUT)
        assert r.status_code == 400 and "图片" in r.json()["error"]

    def test_avatar_oversized_400(self, http, new_user):
        r = http.post(f"{BASE_URL}/api/users/profile/avatar",
                      json={"avatar": "data:image/png;base64," + "x" * 512_001},
                      headers=_headers(new_user), timeout=TIMEOUT)
        assert r.status_code == 400 and "过大" in r.json()["error"]

    def test_avatar_real_png_roundtrip_200(self, http, new_user):
        """真实 PNG 的完整闭环：上传 → 对方侧可见（曾为列宽 200 必然失败）。"""
        png = base64.b64decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg=="
        )
        avatar = "data:image/png;base64," + base64.b64encode(png).decode()
        r = http.post(f"{BASE_URL}/api/users/profile/avatar", json={"avatar": avatar},
                      headers=_headers(new_user), timeout=TIMEOUT)
        assert r.status_code == 200, f"真实头像上传应成功：{r.text}"

        me = http.get(f"{BASE_URL}/api/auth/me", headers=_headers(new_user), timeout=TIMEOUT).json()
        assert me["avatar"] == avatar, "头像应完整回读"


class TestConversationKeyValidation:
    def test_malformed_convkey_400(self, http, new_user):
        for bad in ["garbage", "p2p:1", "p2p:1:2:3", "group:", "group:abc", "p2p:", ""]:
            r = http.get(f"{BASE_URL}/api/chat/messages", params={"convKey": bad},
                         headers=_headers(new_user), timeout=TIMEOUT)
            assert r.status_code == 400, f"convKey='{bad}' 应 400，实际 {r.status_code}"
