"""用户与好友接口：搜索、好友请求、接受/拒绝的需求效果。"""

import pytest

from tests.helpers import BASE_URL, TIMEOUT, register, unique

pytestmark = pytest.mark.api


def _search(http, headers, keyword):
    return http.get(f"{BASE_URL}/api/users/search", params={"q": keyword}, headers=headers, timeout=TIMEOUT)


class TestSearch:
    def test_search_finds_user_by_username(self, http, new_user, auth_headers):
        """效果：按用户名关键字能搜到其他用户。"""
        other = _unique_friend(http)
        r = _search(http, auth_headers, other["username"])
        assert r.status_code == 200
        assert any(u["username"] == other["username"] for u in r.json())

    def test_search_excludes_self(self, http, new_user, auth_headers):
        """效果：搜索结果不包含自己（excludeUserId 生效）。"""
        r = _search(http, auth_headers, new_user["username"])
        assert r.status_code == 200
        assert all(u["id"] != new_user["userId"] for u in r.json())

    def test_search_requires_auth(self, http):
        """效果：未登录不能搜索用户。"""
        r = _search(http, {}, "abc")
        assert r.status_code == 401


class TestFriendRequest:
    def test_send_then_accept_creates_mutual_friendship(self, http, new_user, auth_headers):
        """效果：A 发请求、B 接受后，双方好友列表都出现彼此。"""
        b = _unique_friend(http)
        b_headers = {"X-Auth-Token": b["token"]}

        r = http.post(
            f"{BASE_URL}/api/users/friend-request",
            json={"userId": b["userId"]},
            headers=auth_headers,
            timeout=TIMEOUT,
        )
        assert r.status_code == 200, f"发请求应成功：{r.text}"

        pending = http.get(
            f"{BASE_URL}/api/users/friend-requests/pending", headers=b_headers, timeout=TIMEOUT
        )
        assert pending.status_code == 200
        reqs = [x for x in pending.json() if x.get("fromUserId") == new_user["userId"]]
        assert reqs, "B 的待处理列表应包含 A 的请求"
        req_id = reqs[0]["id"]

        acc = http.post(
            f"{BASE_URL}/api/users/friend-requests/{req_id}/accept",
            headers=b_headers,
            timeout=TIMEOUT,
        )
        assert acc.status_code == 200

        a_friends = http.get(f"{BASE_URL}/api/users/friends", headers=auth_headers, timeout=TIMEOUT)
        b_friends = http.get(f"{BASE_URL}/api/users/friends", headers=b_headers, timeout=TIMEOUT)
        assert any(u["id"] == b["userId"] for u in a_friends.json()), "A 的好友列表应含 B"
        assert any(u["id"] == new_user["userId"] for u in b_friends.json()), "B 的好友列表应含 A"

    def test_cannot_add_self_as_friend(self, http, new_user, auth_headers):
        """效果：不能加自己为好友，返回 400。"""
        r = http.post(
            f"{BASE_URL}/api/users/friend-request",
            json={"userId": new_user["userId"]},
            headers=auth_headers,
            timeout=TIMEOUT,
        )
        assert r.status_code == 400

    def test_duplicate_friend_request_is_rejected(self, http, new_user, auth_headers):
        """效果：重复发同一好友请求被拒绝。"""
        b = _unique_friend(http)
        payload = {"userId": b["userId"]}
        first = http.post(
            f"{BASE_URL}/api/users/friend-request", json=payload, headers=auth_headers, timeout=TIMEOUT
        )
        assert first.status_code == 200
        second = http.post(
            f"{BASE_URL}/api/users/friend-request", json=payload, headers=auth_headers, timeout=TIMEOUT
        )
        assert second.status_code == 400, "重复请求应被拒绝"

    def test_reject_keeps_friendship_absent(self, http, new_user, auth_headers):
        """效果：B 拒绝请求后，双方都不是好友。"""
        b = _unique_friend(http)
        b_headers = {"X-Auth-Token": b["token"]}
        http.post(
            f"{BASE_URL}/api/users/friend-request",
            json={"userId": b["userId"]},
            headers=auth_headers,
            timeout=TIMEOUT,
        )
        pending = http.get(
            f"{BASE_URL}/api/users/friend-requests/pending", headers=b_headers, timeout=TIMEOUT
        ).json()
        req_id = [x for x in pending if x.get("fromUserId") == new_user["userId"]][0]["id"]
        http.post(
            f"{BASE_URL}/api/users/friend-requests/{req_id}/reject",
            headers=b_headers,
            timeout=TIMEOUT,
        )
        friends = http.get(f"{BASE_URL}/api/users/friends", headers=b_headers, timeout=TIMEOUT).json()
        assert all(u["id"] != new_user["userId"] for u in friends)


def _unique_friend(http):
    username = unique("friend")
    r, body = register(http, username)
    assert r.status_code == 200
    return {"username": username, "token": body["token"], "userId": body["userId"]}
