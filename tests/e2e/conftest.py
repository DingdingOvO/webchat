"""E2E 专用 fixtures：Playwright 浏览器、页面、注册辅助。

设计意图：浏览器类型和 headless 都可通过环境变量配置，CI 多平台矩阵里
可分别用 chromium / firefox / webkit 跑同一套测试（WEBCHAT_BROWSER）。
"""

import os

import pytest
from playwright.sync_api import sync_playwright

from tests.helpers import TIMEOUT, WEB_URL, register, unique

BROWSER = os.environ.get("WEBCHAT_BROWSER", "chromium").lower()
HEADLESS = os.environ.get("WEBCHAT_HEADLESS", "1") != "0"


@pytest.fixture(scope="session")
def playwright():
    with sync_playwright() as p:
        yield p


@pytest.fixture
def browser(playwright):
    """按 WEBCHAT_BROWSER 选择内核；未安装的浏览器会给出明确错误。"""
    launcher = {
        "chromium": playwright.chromium,
        "firefox": playwright.firefox,
        "webkit": playwright.webkit,
    }.get(BROWSER)
    if launcher is None:
        pytest.skip(f"未知浏览器类型：{BROWSER}")
    try:
        b = launcher.launch(headless=HEADLESS)
    except Exception as exc:  # 浏览器未安装时跳过而非误报功能失败
        pytest.skip(f"浏览器 {BROWSER} 不可用：{exc}")
    yield b
    b.close()


@pytest.fixture
def page(browser):
    ctx = browser.new_context(viewport={"width": 1280, "height": 800})
    # 预置服务器地址，绕过「选择服务器」页（该页在 config.js 未填 serverUrl 时出现）。
    # 指向前端同源地址，由 dev server 的 proxy 转发 /api、/ws 到后端。
    ctx.add_init_script(
        "window.localStorage.setItem('webchat_server_url', " + repr(WEB_URL) + ");"
    )
    pg = ctx.new_page()
    pg.set_default_timeout(TIMEOUT * 1000)
    yield pg
    ctx.close()


def register_via_api(http, base_url: str, nickname: str | None = None) -> dict:
    """E2E 前置：用 API 快速注册账号（UI 注册流程另有专门测试），返回凭据。"""
    username = unique("e2e")
    password = "Passw0rd!"
    r, body = register(http, username, password, nickname or username, base_url=base_url)
    assert r.status_code == 200, f"前置注册失败：{r.text}"
    return {
        "username": username,
        "password": password,
        "nickname": nickname or username,
        "token": body["token"],
        "userId": body["userId"],
    }


def login_via_ui(pg, web_url: str, username: str, password: str):
    """通过登录页 UI 完成登录，等待进入应用（/app/chat）并渲染出聊天页。"""
    pg.goto(f"{web_url}/login")
    pg.locator("#login-username").fill(username)
    pg.locator("#login-password").fill(password)
    pg.get_by_role("button", name="登录").click()
    # 登录后跳到 /app，HomeRoute 再重定向到 /app/chat；等聊天页关键元素出现才算登录完成。
    pg.get_by_placeholder("搜索用户").wait_for(state="visible", timeout=TIMEOUT * 1000)
