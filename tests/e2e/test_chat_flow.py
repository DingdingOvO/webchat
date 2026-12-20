"""E2E：核心聊天流程——选中会话、发送消息、消息气泡呈现。"""

import os

import pytest

from tests.e2e.conftest import login_via_ui, register_via_api
from tests.helpers import BASE_URL, TIMEOUT, WEB_URL, register, unique, wait_healthy

pytestmark = pytest.mark.e2e


@pytest.fixture(scope="session", autouse=True)
def require_services():
    """前端 + 后端都可用才跑 E2E。"""
    import requests

    if not wait_healthy(BASE_URL, timeout=float(os.environ.get("WEBCHAT_WAIT_SEC", "90"))):
        pytest.skip(f"后端不可用：{BASE_URL}")
    try:
        if requests.get(WEB_URL, timeout=5).status_code >= 500:
            raise RuntimeError("bad status")
    except Exception as exc:
        pytest.skip(f"前端不可用：{WEB_URL}（{exc}）")


def _befriend(http, a: dict, b: dict):
    """让 a、b 成为双向好友：a 发请求，b 接受。"""
    sent = http.post(
        f"{BASE_URL}/api/users/friend-request",
        json={"userId": b["userId"]},
        headers={"X-Auth-Token": a["token"]},
        timeout=TIMEOUT,
    )
    assert sent.status_code == 200, f"发好友请求失败：{sent.text}"
    pending = http.get(
        f"{BASE_URL}/api/users/friend-requests/pending",
        headers={"X-Auth-Token": b["token"]},
        timeout=TIMEOUT,
    ).json()
    req_id = [x for x in pending if x.get("fromUserId") == a["userId"]][0]["id"]
    http.post(
        f"{BASE_URL}/api/users/friend-requests/{req_id}/accept",
        headers={"X-Auth-Token": b["token"]},
        timeout=TIMEOUT,
    )


def test_user_can_send_message_to_friend(page, http):
    """效果：A 与 B 是好友，A 登录后能在消息列表点开 B，发送文本并看到消息气泡。"""
    b_nick = unique("好友")
    a = register_via_api(http, BASE_URL)
    b = register_via_api(http, BASE_URL, nickname=b_nick)
    _befriend(http, a, b)

    login_via_ui(page, WEB_URL, a["username"], a["password"])

    # 刚成为好友还没消息，会话不在「消息」列表，需切到「联系人」tab 点开
    page.get_by_role("button", name="联系人", exact=True).click()
    page.get_by_text(b_nick, exact=True).first.click()

    # 选中会话后出现消息输入框
    box = page.get_by_placeholder("输入消息…")
    box.wait_for(state="visible", timeout=TIMEOUT * 1000)
    msg = f"你好 E2E {unique('msg')}"
    box.fill(msg)
    page.get_by_role("button", name="发送", exact=True).click()

    # 消息气泡出现
    page.get_by_text(msg, exact=True).wait_for(state="visible", timeout=TIMEOUT * 1000)
