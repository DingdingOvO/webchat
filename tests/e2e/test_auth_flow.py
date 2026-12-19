"""E2E：认证相关的真实用户流程。"""

import os

import pytest

from tests.e2e.conftest import login_via_ui, register_via_api
from tests.helpers import BASE_URL, TIMEOUT, WEB_URL, unique, wait_healthy

pytestmark = pytest.mark.e2e


@pytest.fixture(scope="session", autouse=True)
def require_services():
    """前端 + 后端都可用才跑 E2E，否则明确跳过。"""
    import requests

    if not wait_healthy(BASE_URL, timeout=float(os.environ.get("WEBCHAT_WAIT_SEC", "90"))):
        pytest.skip(f"后端不可用：{BASE_URL}")
    try:
        r = requests.get(WEB_URL, timeout=5)
        if r.status_code >= 500:
            raise RuntimeError(f"status {r.status_code}")
    except Exception as exc:
        pytest.skip(f"前端不可用：{WEB_URL}（{exc}）")


def test_register_then_login_with_new_account(page, http):
    """效果：注册页建号后直接进入应用；之后用新账号在登录页能再次登录。"""
    username = unique("e2e_reg")
    password = "Passw0rd!"

    # 注册页：三个输入框 + 创建账号按钮
    page.goto(f"{WEB_URL}/register")
    page.get_by_placeholder("3 ~ 50 个字符").fill(username)
    page.get_by_placeholder("默认使用用户名").fill("E2E注册")
    page.get_by_placeholder("至少 4 个字符").fill(password)
    page.get_by_role("button", name="创建账号").click()
    page.get_by_placeholder("搜索用户").wait_for(state="visible", timeout=TIMEOUT * 1000)
    assert "/app" in page.url

    # 用一个全新浏览器上下文（无登录态）验证该账号能登录
    ctx = page.context.browser.new_context()
    ctx.add_init_script(
        "window.localStorage.setItem('webchat_server_url', " + repr(WEB_URL) + ");"
    )
    pg2 = ctx.new_page()
    pg2.goto(f"{WEB_URL}/login")
    pg2.locator("#login-username").fill(username)
    pg2.locator("#login-password").fill(password)
    pg2.get_by_role("button", name="登录").click()
    pg2.get_by_placeholder("搜索用户").wait_for(state="visible", timeout=TIMEOUT * 1000)
    ctx.close()


def test_wrong_password_shows_error_and_stays_on_login(page, http):
    """效果：密码错误时留在登录页并显示错误，不进入应用。"""
    user = register_via_api(http, BASE_URL)
    page.goto(f"{WEB_URL}/login")
    page.locator("#login-username").fill(user["username"])
    page.locator("#login-password").fill("WrongPassword!")
    page.get_by_role("button", name="登录").click()

    # 仍停留在登录页，且出现错误文案
    page.wait_for_timeout(1000)
    assert "/login" in page.url
    assert page.locator("text=用户名或密码错误").count() > 0


def test_logged_in_user_can_open_chat(page, http):
    """效果：登录后进入应用，能看到聊天页的搜索框和消息输入区。"""
    user = register_via_api(http, BASE_URL)
    login_via_ui(page, WEB_URL, user["username"], user["password"])

    # 聊天页关键元素：搜索用户框常驻；未选中会话时右侧显示引导提示
    assert page.get_by_placeholder("搜索用户").count() > 0
    assert page.locator("text=选择一个会话").count() > 0
