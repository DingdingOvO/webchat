"""E2E：消息撤回的完整用户路径——A 发消息 → 撤回 → A、B 双方界面实时变「已撤回」。"""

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


class TestRecallE2E:
    def test_sender_recalls_and_both_see_recalled(self, http, two_pages):
        """A 发消息并撤回：A 侧点撤回按钮 → 双方界面都实时显示「消息已撤回」。"""
        _, page_a, _, page_b = two_pages
        a, b = _pair_friends(http)
        login_via_ui(page_a, WEB_URL, a["username"], a["password"])
        login_via_ui(page_b, WEB_URL, b["username"], b["password"])
        _open_conv(page_a, "Bob")
        _open_conv(page_b, "Alice")

        # A 发消息
        page_a.get_by_placeholder("输入消息").fill("这条会被撤回")
        page_a.keyboard.press("Enter")
        page_b.get_by_text("这条会被撤回").first.wait_for(state="visible", timeout=TIMEOUT * 1000)
        page_a.wait_for_timeout(600)

        # A 侧点击「撤回」按钮
        recall_btn = page_a.get_by_role("button", name="撤回消息").first
        assert recall_btn.count() >= 1 or page_a.get_by_role("button", name="撤回消息").count() >= 1, \
            "自己的消息在窗口内应有撤回按钮"
        recall_btn.click()

        # 双方界面都实时变为「消息已撤回」，原文消失
        page_a.get_by_text("消息已撤回").first.wait_for(state="visible", timeout=TIMEOUT * 1000)
        page_b.get_by_text("消息已撤回").first.wait_for(state="visible", timeout=TIMEOUT * 1000)
        assert page_a.get_by_text("这条会被撤回").count() == 0, "A 侧原文必须消失"
        assert page_b.get_by_text("这条会被撤回").count() == 0, "B 侧原文必须消失"

    def test_recipient_cannot_recall(self, http, two_pages):
        """B（接收方）没有撤回按钮（UI 不提供越权入口）。"""
        _, page_a, _, page_b = two_pages
        a, b = _pair_friends(http)
        login_via_ui(page_a, WEB_URL, a["username"], a["password"])
        login_via_ui(page_b, WEB_URL, b["username"], b["password"])
        _open_conv(page_a, "Bob")
        _open_conv(page_b, "Alice")

        page_a.get_by_placeholder("输入消息").fill("对方的消息")
        page_a.keyboard.press("Enter")
        page_b.get_by_text("对方的消息").first.wait_for(state="visible", timeout=TIMEOUT * 1000)
        page_b.wait_for_timeout(600)

        # B 侧是接收方：别人的消息不显示撤回按钮
        assert page_b.get_by_role("button", name="撤回消息").count() == 0, \
            "他人的消息不应有撤回按钮"
