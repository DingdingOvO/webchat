"""E2E：多好友聊天页渲染（防 friendName TDZ 回归）。

背景（真实事故）：sortedFriends 的 sort 比较器引用了声明在后的 friendName——
好友 ≥2 时 sort 调比较器触发 TDZ，整页崩到 ErrorBoundary。此前所有 E2E
场景都只有 1 个好友，比较器从不被调用，bug 静默通过。
"""

import os

import pytest
import requests

from tests.e2e.conftest import login_via_ui, register_via_api
from tests.helpers import BASE_URL, TIMEOUT, WEB_URL, wait_healthy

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
def page(browser):
    ctx = browser.new_context(viewport={"width": 1280, "height": 800})
    ctx.add_init_script(
        "window.localStorage.setItem('webchat_server_url', " + repr(WEB_URL) + ");"
    )
    pg = ctx.new_page()
    yield pg
    ctx.close()


def _make_friends(http, main: dict, count: int) -> list:
    """给 main 制造 count 个好友。"""
    out = []
    for i in range(count):
        other = register_via_api(http, BASE_URL, f"多友{i}")
        http.post(
            f"{BASE_URL}/api/users/friend-request",
            json={"userId": other["userId"]},
            headers={"X-Auth-Token": main["token"]},
            timeout=TIMEOUT,
        )
        pend = http.get(
            f"{BASE_URL}/api/users/friend-requests/pending",
            headers={"X-Auth-Token": other["token"]},
            timeout=TIMEOUT,
        ).json()
        http.post(
            f"{BASE_URL}/api/users/friend-requests/{pend[0]['id']}/accept",
            headers={"X-Auth-Token": other["token"]},
            timeout=TIMEOUT,
        )
        out.append(other)
    return out


class TestMultiFriendChat:
    def test_chat_page_renders_with_multiple_friends(self, http, page):
        """两个以上好友：联系人列表正常渲染（≥2 好友时 sort 比较器执行——TDZ 回归在此暴露）。"""
        main = register_via_api(http, BASE_URL, "多友主")
        _make_friends(http, main, 2)

        login_via_ui(page, WEB_URL, main["username"], main["password"])
        # 联系人 tab 必须渲染出全部好友（而不是崩溃到 ErrorBoundary）
        page.get_by_role("button", name="联系人", exact=True).click()
        names = [page.get_by_text(n["nickname"], exact=True).count() for n in [main]]
        assert "出了点问题" not in page.content(), "多好友下聊天页崩溃（friendName TDZ 回归）"
        friend_rows = page.locator('[class*="friendRow"], [class*="row"]').count()
        assert friend_rows >= 2, f"应渲染 ≥2 个好友行，实际 {friend_rows}"

    def test_error_boundary_not_triggered(self, http, page):
        """常规聊天页（多好友）加载不出错误页。"""
        main = register_via_api(http, BASE_URL, "多友乙")
        _make_friends(http, main, 3)
        login_via_ui(page, WEB_URL, main["username"], main["password"])
        page.get_by_placeholder("搜索用户").wait_for(state="visible", timeout=TIMEOUT * 1000)
        assert "出了点问题" not in page.content()
