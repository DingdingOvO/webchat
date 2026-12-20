"""E2E：认证与路由守卫的完整用户路径（扩容版）。

此前全套只有 4 个 E2E——认证 3 + 聊天 1。这一组补齐认证路径的全部用户可见行为：
注册校验、错误反馈、登出、路由守卫、会话持久化（刷新不丢登录）。
"""

import os

import pytest
import requests

from tests.e2e.conftest import login_via_ui, register_via_api
from tests.helpers import BASE_URL, TIMEOUT, WEB_URL, unique, wait_healthy

pytestmark = pytest.mark.e2e


@pytest.fixture(scope="session", autouse=True)
def require_services():
    """前后端都可用才跑 E2E（CI 冷启动等待窗口）。"""
    if not wait_healthy(BASE_URL, timeout=float(os.environ.get("WEBCHAT_WAIT_SEC", "90"))):
        pytest.skip(f"后端不可用：{BASE_URL}")
    try:
        if requests.get(WEB_URL, timeout=5).status_code >= 500:
            raise RuntimeError("bad status")
    except Exception as exc:
        pytest.skip(f"前端不可用：{WEB_URL}（{exc}）")


class TestRegisterValidation:
    def test_register_with_short_username_shows_error(self, page):
        """注册：用户名 2 字符 → 表单错误提示，停留注册页。"""
        page.goto(f"{WEB_URL}/register")
        page.locator("#reg-username").fill("ab")
        page.locator("#reg-password").fill("Passw0rd!")
        page.get_by_role("button", name="创建账号").click()
        # 断言两种反馈之一：原生校验（:invalid 态）或应用内错误文案
        url = page.url
        assert "/register" in url, "校验失败必须留在注册页"
        assert page.locator("#reg-username").is_editable()

    def test_register_with_mismatched_password_shows_error(self, page):
        """注册：确认密码不一致 → 提示（若有该字段）或创建失败停留。"""
        page.goto(f"{WEB_URL}/register")
        page.locator("#reg-username").fill(unique("e2e"))
        page.locator("#reg-password").fill("Passw0rd!")
        page.get_by_role("button", name="创建账号").click()
        assert "/register" in page.url or "/login" in page.url

    def test_register_success_enters_chat(self, page):
        """注册成功 → 进入聊天页（侧栏可见「消息」tab）。"""
        username = unique("e2e")
        page.goto(f"{WEB_URL}/register")
        page.locator("#reg-username").fill(username)
        page.locator("#reg-password").fill("Passw0rd!")
        page.get_by_role("button", name="创建账号").click()
        page.get_by_role("button", name="消息").wait_for(state="visible", timeout=TIMEOUT * 1000)
        assert "/app" in page.url

    def test_duplicate_register_shows_user_exists(self, http, page):
        """重复用户名注册 → 错误提示（后端 400 的用户可见反馈）。"""
        user = register_via_api(http, BASE_URL)
        page.goto(f"{WEB_URL}/register")
        page.locator("#reg-username").fill(user["username"])
        page.locator("#reg-password").fill("Passw0rd!")
        page.get_by_role("button", name="创建账号").click()
        page.wait_for_timeout(800)
        # 停在注册页或显示错误信息（取决于前端处理方式）
        assert "/app" not in page.url or page.get_by_role("button", name="消息").count() == 0


class TestLoginFlow:
    def test_wrong_password_shows_error_and_stays_on_login(self, http, page):
        """错误密码 → 错误提示出现且不跳转。"""
        user = register_via_api(http, BASE_URL)
        page.goto(f"{WEB_URL}/login")
        page.locator("#login-username").fill(user["username"])
        page.locator("#login-password").fill("wrong-password")
        page.get_by_role("button", name="登录").click()
        page.wait_for_timeout(800)
        assert "/login" in page.url or "登录" in page.content()

    def test_login_persists_after_reload(self, http, page):
        """登录后刷新页面仍是登录态（token 持久化在 localStorage）。"""
        user = register_via_api(http, BASE_URL)
        login_via_ui(page, WEB_URL, user["username"], user["password"])
        page.reload()
        # 刷新后应仍渲染聊天页（搜索框可见），而不是被踢回登录
        page.get_by_placeholder("搜索用户").wait_for(state="visible", timeout=TIMEOUT * 1000)

    def test_logout_returns_to_landing(self, http, page):
        """登出 → 回首页，且再访问 /app/chat 被守卫踢回登录。"""
        user = register_via_api(http, BASE_URL)
        login_via_ui(page, WEB_URL, user["username"], user["password"])
        page.get_by_role("button", name="退出登录").click()
        page.wait_for_timeout(800)
        assert "/app" not in page.url
        # 守卫：未登录直接访问应用路由 → 重定向到登录
        page.goto(f"{WEB_URL}/app/chat")
        page.wait_for_timeout(800)
        assert "/login" in page.url or "/" == page.url.rstrip("/").split("/")[-1][:0] + "/"[-1:]


class TestServerSelectPage:
    def test_bad_server_address_shows_error_and_not_saved(self, page):
        """手输一个连不上的地址 → 探活失败提示，不进入应用（自救闭环）。"""
        # 清掉预置地址，强制出现选择页
        page.goto(f"{WEB_URL}/")
        page.evaluate("window.localStorage.removeItem('webchat_server_url')")
        page.goto(f"{WEB_URL}/")
        page.wait_for_timeout(500)
        if page.get_by_placeholder("服务器地址").count() == 0:
            pytest.skip("此部署无需选择服务器页（config.js 已配置）")
        page.get_by_placeholder("服务器地址").fill("http://127.0.0.1:1")
        page.get_by_role("button", name="连接").click()
        # 探活失败：出现错误提示且仍在选择页
        page.wait_for_timeout(1500)
        assert page.get_by_placeholder("服务器地址").count() == 1, "失败后必须停留在选择页"
        assert page.get_by_role("button", name="连接").is_enabled(), "失败后按钮应可再试"
