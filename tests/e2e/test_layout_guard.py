"""E2E：布局回归防护（issue #106）。

背景（#102）：气泡坍缩到 24px 宽、文字竖排成坨——现有 E2E 只断「文本可见」，
竖排文本同样「可见」，布局坍缩类回归全部静默通过。这一组把几何尺寸变成一等断言。
"""

import os

import pytest
import requests

from tests.e2e.conftest import login_via_ui, register_via_api
from tests.helpers import BASE_URL, TIMEOUT, WEB_URL, unique, wait_healthy

pytestmark = pytest.mark.e2e


@pytest.fixture(scope="session", autouse=True)
def require_services():
    if not wait_healthy(BASE_URL, timeout=float(os.environ.get("WEBCHAT_WAIT_SEC", "90"))):
        pytest.skip(f"后端不可用：{BASE_URL}")
    try:
        if requests.get(WEB_URL, timeout=5).status_code >= 500:
            raise RuntimeError("bad status")
    except Exception as exc:
        pytest.skip(f"前端不可用：{WEB_URL}（{exc}）")


@pytest.fixture
def chat_page(browser):
    ctx = browser.new_context(viewport={"width": 1280, "height": 800})
    ctx.add_init_script(
        "window.localStorage.setItem('webchat_server_url', " + repr(WEB_URL) + ");"
    )
    pg = ctx.new_page()
    yield pg
    ctx.close()


def _open_friend_chat(http, pg):
    """建一对好友，pg 登录 Alice 并打开与 Bob 的会话。"""
    a = register_via_api(http, BASE_URL, "Alice")
    b = register_via_api(http, BASE_URL, "Bob")
    http.post(f"{BASE_URL}/api/users/friend-request", json={"userId": b["userId"]},
              headers={"X-Auth-Token": a["token"]}, timeout=TIMEOUT)
    pend = http.get(f"{BASE_URL}/api/users/friend-requests/pending",
                    headers={"X-Auth-Token": b["token"]}, timeout=TIMEOUT).json()
    http.post(f"{BASE_URL}/api/users/friend-requests/{pend[0]['id']}/accept",
              headers={"X-Auth-Token": b["token"]}, timeout=TIMEOUT)
    login_via_ui(pg, WEB_URL, a["username"], a["password"])
    pg.get_by_role("button", name="联系人", exact=True).click()
    pg.get_by_text("Bob", exact=True).first.click()
    pg.get_by_placeholder("输入消息…").wait_for(state="visible", timeout=TIMEOUT * 1000)
    return a, b


class TestBubbleGeometry:
    def test_normal_text_bubble_has_sane_width_and_height(self, http, chat_page):
        """正常文本消息：气泡宽 >100px、高 <100px（坍缩回归曾把宽度压到 24px、高度 2700px+）。"""
        import time

        _, _ = _open_friend_chat(http, chat_page)
        box = chat_page.get_by_placeholder("输入消息…")
        box.fill("这是一条中等长度的消息用来验证气泡形状是正常横向布局")
        box.press("Enter")
        time.sleep(1.2)

        bubbles = chat_page.evaluate(
            """() => Array.from(document.querySelectorAll('[class*="msgStack"] > div'))
                .map(e => { const r = e.getBoundingClientRect(); return {w: r.width, h: r.height}; })"""
        )
        assert bubbles, "应存在消息气泡"
        main = max(bubbles, key=lambda b: b["w"])
        assert main["w"] > 100, f"气泡宽度必须 >100px（坍缩回归=24px）：{main}"
        assert main["h"] < 100, f"单行文本气泡高度必须 <100px（竖排坍缩=数百至数千px）：{main}"

    def test_bubble_grows_with_content_not_height(self, http, chat_page):
        """更长的消息先变宽再换行：高度与宽度呈反比节奏，不出现「窄而极高」形态。"""
        import time

        _, _ = _open_friend_chat(http, chat_page)
        box = chat_page.get_by_placeholder("输入消息…")
        box.fill("短")
        box.press("Enter")
        time.sleep(0.8)
        box.fill("这一条消息明显更长一些，用来验证气泡是横向延展的而不是把每个字压成一列竖排的形态")
        box.press("Enter")
        time.sleep(1.2)

        dims = chat_page.evaluate(
            """() => Array.from(document.querySelectorAll('[class*="msgStack"] > div'))
                .map(e => { const r = e.getBoundingClientRect(); return [r.width, r.height]; })"""
        )
        assert len(dims) >= 2, f"应有两条消息气泡：{dims}"
        short_w, short_h = dims[-2]
        long_w, long_h = dims[-1]
        # 长消息应显著宽于短消息（横排本质），且两行内（不是竖排一列）
        assert long_w > short_w * 3, f"长消息宽度应数倍于短消息：short={short_w} long={long_w}"
        assert long_h < 100, f"长消息高度应在两行内（<100px），实际 {long_h}"

    def test_layout_regions_have_nonzero_rect(self, http, chat_page):
        """关键布局区域（侧栏/会话区/输入区）矩形非零——防整块坍缩。"""
        _open_friend_chat(http, chat_page)
        rects = chat_page.evaluate(
            """() => {
              const pick = (sel) => { const e = document.querySelector(sel);
                if (!e) return null; const r = e.getBoundingClientRect();
                return [Math.round(r.width), Math.round(r.height)]; };
              return {
                sidebar: pick('[class*="sidebar"]'),
                main: pick('[class*="main"]'),
                composer: pick('[class*="composer"]'),
              };
            }"""
        )
        for name, rect in rects.items():
            assert rect, f"{name} 区域应存在"
            w, h = rect
            assert w > 100 and h > 40, f"{name} 区域几何坍缩：{rect}"
