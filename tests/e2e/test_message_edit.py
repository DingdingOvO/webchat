"""E2E：消息编辑闭环——A 编辑 → 双方界面实时变新内容 + 已编辑角标。"""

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
def two_pages(browser):
    contexts = []
    pages = []
    for _ in range(2):
        ctx = browser.new_context(viewport={"width": 1280, "height": 800})
        ctx.add_init_script(
            "window.localStorage.setItem('webchat_server_url', " + repr(WEB_URL) + ");"
        )
        contexts.append(ctx)
        pages.append(ctx.new_page())
    yield (contexts[0], pages[0], contexts[1], pages[1])
    for ctx in contexts:
        ctx.close()


def _pair_friends(http):
    a = register_via_api(http, BASE_URL, "Alice")
    b = register_via_api(http, BASE_URL, "Bob")
    http.post(f"{BASE_URL}/api/users/friend-request", json={"userId": b["userId"]},
              headers={"X-Auth-Token": a["token"]}, timeout=TIMEOUT)
    pend = http.get(f"{BASE_URL}/api/users/friend-requests/pending",
                    headers={"X-Auth-Token": b["token"]}, timeout=TIMEOUT).json()
    http.post(f"{BASE_URL}/api/users/friend-requests/{pend[0]['id']}/accept",
              headers={"X-Auth-Token": b["token"]}, timeout=TIMEOUT)
    return a, b


def _open_conv(page, friend_name):
    page.get_by_role("button", name="联系人", exact=True).click()
    page.get_by_text(friend_name, exact=True).first.click()
    page.get_by_placeholder("输入消息").wait_for(state="visible", timeout=TIMEOUT * 1000)


class TestEditE2E:
    def test_edit_message_shows_on_both_sides_realtime(self, http, two_pages):
        """A 发消息 → 编辑 → 双方界面实时变新内容 + 「已编辑」角标。"""
        _, page_a, _, page_b = two_pages
        a, b = _pair_friends(http)
        login_via_ui(page_a, WEB_URL, a["username"], a["password"])
        login_via_ui(page_b, WEB_URL, b["username"], b["password"])
        _open_conv(page_a, "Bob")
        _open_conv(page_b, "Alice")

        # A 发消息
        page_a.get_by_placeholder("输入消息").fill("原版消息")
        page_a.keyboard.press("Enter")
        page_b.get_by_text("原版消息").first.wait_for(state="visible", timeout=TIMEOUT * 1000)
        page_a.wait_for_timeout(600)

        # A 点编辑
        page_a.get_by_role("button", name="编辑消息").first.click()
        edit_box = page_a.get_by_label("编辑内容")
        edit_box.wait_for(state="visible", timeout=TIMEOUT * 1000)
        edit_box.fill("改口后的消息")
        page_a.get_by_role("button", name="保存").click()

        # 双方实时看到新内容 + 已编辑角标
        page_a.get_by_text("改口后的消息").first.wait_for(state="visible", timeout=TIMEOUT * 1000)
        page_b.get_by_text("改口后的消息").first.wait_for(state="visible", timeout=TIMEOUT * 1000)
        assert page_a.get_by_text("已编辑").count() >= 1, "A 侧应见「已编辑」角标"
        assert page_b.get_by_text("已编辑").count() >= 1, "B 侧应见「已编辑」角标"
        assert page_a.get_by_text("原版消息").count() == 0, "A 侧原文应被替换"
        assert page_b.get_by_text("原版消息").count() == 0, "B 侧原文应被替换"

    def test_edit_bar_cancel_keeps_original(self, http, two_pages):
        """取消编辑：原文保持，无编辑痕迹。"""
        _, page_a, _, _ = two_pages
        a, b = _pair_friends(http)
        login_via_ui(page_a, WEB_URL, a["username"], a["password"])
        _open_conv(page_a, "Bob")
        page_a.get_by_placeholder("输入消息").fill("保持原样")
        page_a.keyboard.press("Enter")
        page_a.wait_for_timeout(800)

        page_a.get_by_role("button", name="编辑消息").first.click()
        page_a.get_by_label("编辑内容").fill("不该出现的改动")
        page_a.get_by_role("button", name="取消").click()
        page_a.wait_for_timeout(600)
        assert page_a.get_by_text("保持原样").count() >= 1, "取消编辑原文保持"
        assert page_a.get_by_text("不该出现的改动").count() == 0, "取消后改动不落库"

class TestMultiDeviceReadSync:
    def test_read_on_one_device_clears_badge_on_other(self, http, browser):
        """多端同步：同一用户双设备，一端已读 → 另一端徽标实时清零。"""
        import time

        a, b = _pair_friends(http)
        ctx1 = browser.new_context(viewport={"width": 1280, "height": 800})
        ctx2 = browser.new_context(viewport={"width": 1280, "height": 800})
        for ctx in (ctx1, ctx2):
            ctx.add_init_script(
                "window.localStorage.setItem('webchat_server_url', " + repr(WEB_URL) + ");"
            )
        pg1, pg2 = ctx1.new_page(), ctx2.new_page()
        login_via_ui(pg1, WEB_URL, a["username"], a["password"])
        login_via_ui(pg2, WEB_URL, a["username"], a["password"])

        from tests.helpers import ws_connect
        import json as _json

        ws_b = ws_connect(b["token"], BASE_URL)
        ws_b.send(_json.dumps({"type": "p2p", "receiverId": a["userId"], "content": "多端同步消息"}))
        time.sleep(1.5)
        ws_b.close()

        pg1.wait_for_timeout(800)
        pg2.wait_for_timeout(800)
        t1 = pg1.evaluate("document.title")
        assert "(1)" in t1, f"端 1 应有未读角标：{t1}"
        t2 = pg2.evaluate("document.title")
        assert "(1)" in t2, f"端 2 应有未读角标：{t2}"

        # 端 1 打开会话（发 read 帧）→ 端 2 徽标实时清零
        pg1.get_by_role("button", name="联系人", exact=True).click()
        pg1.get_by_text("Bob", exact=True).first.click()
        pg1.wait_for_timeout(2000)

        pg2.wait_for_timeout(1500)
        t2_after = pg2.evaluate("document.title")
        assert "(1)" not in t2_after, f"端 2 徽标应实时清零：{t2_after}"
        ctx1.close()
        ctx2.close()

