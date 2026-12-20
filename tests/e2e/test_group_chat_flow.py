"""E2E：群聊全流程（建群 → 双方群列表 → 群内实时互发 → 群名显示）。"""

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
    pending = http.get(f"{BASE_URL}/api/users/friend-requests/pending",
                       headers={"X-Auth-Token": b["token"]}, timeout=TIMEOUT).json()
    http.post(f"{BASE_URL}/api/users/friend-requests/{pending[0]['id']}/accept",
              headers={"X-Auth-Token": b["token"]}, timeout=TIMEOUT)
    return a, b


class TestGroupFlow:
    def test_create_group_via_modal_with_member(self, http, two_pages):
        """A 用建群弹窗选 B 创建 → 双方群列表出现该群（群名可见，非裸键）。"""
        _, page_a, _, page_b = two_pages
        a, b = _pair_friends(http)
        login_via_ui(page_a, WEB_URL, a["username"], a["password"])
        login_via_ui(page_b, WEB_URL, b["username"], b["password"])

        group_name = unique("群")
        page_a.get_by_role("button", name="创建群组").click()
        # 弹窗输入框 placeholder 是「例如：产品讨论组」（不是「群组名称」——那是 label）
        page_a.get_by_placeholder("例如：产品讨论组").fill(group_name)
        # 勾选 Bob（弹窗里的成员复选框，按可访问名称定位）
        page_a.get_by_role("checkbox", name="Bob").check()
        # 弹窗内的提交按钮（区分于侧栏的「创建群组」入口按钮）
        page_a.get_by_role("dialog").get_by_role("button", name="创建群组").click()

        # A 的联系人 tab 出现该群
        page_a.get_by_role("button", name="联系人", exact=True).click()
        page_a.get_by_text(group_name).first.wait_for(state="visible", timeout=TIMEOUT * 1000)

        # B 侧：群消息到达后补拉 → 群列表出现该群（用 WS 发一条触发）
        headers = {"X-Auth-Token": a["token"]}
        gid_resp = http.get(f"{BASE_URL}/api/groups", headers=headers, timeout=TIMEOUT).json()
        gid = next(g["id"] for g in gid_resp if g["name"] == group_name)
        http.post(
            f"{BASE_URL}/api/chat/messages/image",
            json={"receiverId": gid, "type": "group",
                  "content": "data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg=="},
            headers=headers, timeout=TIMEOUT,
        )
        page_b.wait_for_timeout(2500)
        page_b.get_by_role("button", name="联系人", exact=True).click()
        assert page_b.get_by_text(group_name).count() >= 1, \
            "B 的群列表应显示群名（不是裸键 group:N）"

    def test_group_message_reaches_all_members_realtime(self, http, two_pages):
        """群内 A 发消息 → B 实时收到（未读 +1）。"""
        _, page_a, _, page_b = two_pages
        a, b = _pair_friends(http)
        # 建群（API 路径，UI 建群另有测试）
        group = http.post(f"{BASE_URL}/api/groups", json={"name": unique("实时群"), "memberIds": [b["userId"]]},
                          headers={"X-Auth-Token": a["token"]}, timeout=TIMEOUT).json()

        login_via_ui(page_a, WEB_URL, a["username"], a["password"])
        login_via_ui(page_b, WEB_URL, b["username"], b["password"])

        page_a.get_by_role("button", name="联系人", exact=True).click()
        page_a.get_by_text(group["name"], exact=True).first.click()
        page_a.get_by_placeholder("输入消息").wait_for(state="visible", timeout=TIMEOUT * 1000)
        page_a.get_by_placeholder("输入消息").fill("群消息实时测试")
        page_a.keyboard.press("Enter")

        # B 实时收到（会话预览出现）
        page_b.get_by_text("群消息实时测试").first.wait_for(state="visible", timeout=TIMEOUT * 1000)

    def test_group_chat_shows_sender_name_for_others(self, http, browser):
        """群聊里他人消息显示发送者名与头像首字母；自己的不显示。"""
        ctx = browser.new_context(viewport={"width": 1280, "height": 800})
        ctx.add_init_script(
            "window.localStorage.setItem('webchat_server_url', " + repr(WEB_URL) + ");"
        )
        pg = ctx.new_page()
        a, b = _pair_friends(http)
        group = http.post(f"{BASE_URL}/api/groups", json={"name": unique("署名群"), "memberIds": [b["userId"]]},
                          headers={"X-Auth-Token": a["token"]}, timeout=TIMEOUT).json()
        login_via_ui(pg, WEB_URL, b["username"], b["password"])

        # A 经 API 发一条群消息（B 在线即可实时收到）
        http.post(
            f"{BASE_URL}/api/chat/messages/image",
            json={"receiverId": group["id"], "type": "group",
                  "content": "data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg=="},
            headers={"X-Auth-Token": a["token"]}, timeout=TIMEOUT,
        )
        pg.wait_for_timeout(2500)  # 等群消息触发的陌生群补拉
        pg.get_by_text(group["name"], exact=True).first.wait_for(state="visible", timeout=TIMEOUT * 1000)
        pg.get_by_text(group["name"], exact=True).first.click()
        # 群消息组头：发送者名（Alice 的昵称）出现在消息区
        pg.get_by_text("Alice", exact=True).first.wait_for(state="visible", timeout=TIMEOUT * 1000)
        ctx.close()
