"""API 测试专用 fixtures：注册真实用户、构造鉴权头。"""

import os

import pytest

from tests.helpers import BASE_URL, TIMEOUT, register, unique, wait_healthy


@pytest.fixture(scope="session", autouse=True)
def require_backend():
    """整个 api 测试集运行前先确认后端健康，否则明确跳过（而非误报失败）。"""
    if not wait_healthy(BASE_URL, timeout=float(os.environ.get("WEBCHAT_WAIT_SEC", "90"))):
        pytest.skip(f"后端不可用：{BASE_URL}/actuator/health 未就绪")


@pytest.fixture
def new_user(http):
    """注册一个新用户，返回带 token 的字典。每个测试拿到独立账号。"""
    username = unique("api")
    password = "Passw0rd!"
    nickname = "测试用户"
    r, body = register(http, username, password, nickname)
    assert r.status_code == 200, f"注册应成功，实际 {r.status_code}: {r.text}"
    assert body.get("token"), "注册响应必须返回 token"
    return {
        "username": username,
        "password": password,
        "nickname": nickname,
        "token": body["token"],
        "userId": body["userId"],
    }


@pytest.fixture
def auth_headers(new_user):
    """新用户的鉴权头（X-Auth-Token，与后端主校验头一致）。"""
    return {"X-Auth-Token": new_user["token"]}
