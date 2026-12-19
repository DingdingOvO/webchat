"""认证接口：注册、登录、身份校验的需求效果。"""

import pytest

from tests.helpers import BASE_URL, TIMEOUT, register, unique

pytestmark = pytest.mark.api


class TestRegister:
    def test_register_returns_token_and_user_id(self, http):
        """效果：合法注册返回 token 与 userId，后续接口可据此鉴权。"""
        r, body = register(http, _u(), nickname="小明")
        assert r.status_code == 200
        assert body["token"]
        assert isinstance(body["userId"], int)
        assert body["username"]

    def test_duplicate_username_is_rejected(self, http, new_user):
        """效果：用户名唯一，重复注册必须失败，不能生成第二个账号。"""
        r, _ = register(http, new_user["username"])
        assert r.status_code >= 400, "重复用户名应被拒绝"

    def test_short_username_is_rejected(self, http):
        """效果：用户名少于 3 字符被校验拦截（与 @Size(min=3) 契约一致）。"""
        r, _ = register(http, "ab")
        assert r.status_code == 400, "2 字符用户名应触发校验失败"

    def test_short_password_is_rejected(self, http):
        """效果：密码少于 4 字符被校验拦截。"""
        r, _ = register(http, _u(), password="abc")
        assert r.status_code == 400

    def test_blank_nickname_falls_back_to_username(self, http):
        """效果：nickname 留空/纯空白时回退成用户名，而不是存成空昵称。"""
        username = _u()
        r, body = register(http, username, nickname="   ")
        assert r.status_code == 200
        assert body["nickname"] == username, "空白昵称应回退成用户名"


class TestLogin:
    def test_login_with_correct_password_returns_token(self, http, new_user):
        """效果：注册后用正确密码登录，拿到可用的 token。"""
        r = http.post(
            f"{BASE_URL}/api/auth/login",
            json={"username": new_user["username"], "password": new_user["password"]},
            timeout=TIMEOUT,
        )
        assert r.status_code == 200
        assert r.json()["token"]

    def test_login_with_wrong_password_fails(self, http, new_user):
        """效果：密码错误登录失败，不能签发 token。"""
        r = http.post(
            f"{BASE_URL}/api/auth/login",
            json={"username": new_user["username"], "password": "WrongPass!"},
            timeout=TIMEOUT,
        )
        assert r.status_code >= 400, "错误密码不应登录成功"

    def test_login_unknown_user_fails(self, http):
        """效果：不存在的用户登录失败。"""
        r = http.post(
            f"{BASE_URL}/api/auth/login",
            json={"username": _u(), "password": "Passw0rd!"},
            timeout=TIMEOUT,
        )
        assert r.status_code >= 400


class TestMe:
    def test_me_without_token_is_unauthorized(self, http):
        """效果：未带 token 访问 /me 返回 401，受保护接口不能裸访问。"""
        r = http.get(f"{BASE_URL}/api/auth/me", timeout=TIMEOUT)
        assert r.status_code == 401

    def test_me_with_token_returns_current_user(self, http, new_user, auth_headers):
        """效果：带 token 访问 /me 返回当前用户身份，字段与注册时一致。"""
        r = http.get(f"{BASE_URL}/api/auth/me", headers=auth_headers, timeout=TIMEOUT)
        assert r.status_code == 200
        body = r.json()
        assert body["username"] == new_user["username"]
        assert body["nickname"] == new_user["nickname"]
        assert body["id"] == new_user["userId"]

    def test_me_with_bearer_header_also_works(self, http, new_user):
        """效果：Authorization: Bearer 头作为回退方式同样能鉴权。"""
        r = http.get(
            f"{BASE_URL}/api/auth/me",
            headers={"Authorization": f"Bearer {new_user['token']}"},
            timeout=TIMEOUT,
        )
        assert r.status_code == 200
        assert r.json()["username"] == new_user["username"]


def _u():
    return unique("reg")
