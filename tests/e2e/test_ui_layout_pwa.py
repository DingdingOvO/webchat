"""E2E：UI 布局与 PWA 行为（视口 / 主题 / Docs / manifest / SW）。"""

import json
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
def logged_in(browser):
    ctx = browser.new_context(viewport={"width": 1280, "height": 800})
    ctx.add_init_script(
        "window.localStorage.setItem('webchat_server_url', " + repr(WEB_URL) + ");"
    )
    pg = ctx.new_page()
    yield pg
    ctx.close()


class TestThemes:
    def test_dark_mode_toggle_persists(self, http, logged_in):
        """切换深色 → data-theme=dark 且刷新后保持（localStorage 持久）。"""
        user = register_via_api(http, BASE_URL)
        login_via_ui(logged_in, WEB_URL, user["username"], user["password"])

        theme = logged_in.evaluate("document.documentElement.getAttribute('data-theme')")
        target = "dark" if theme != "dark" else "light"
        # 切换按钮循环：点到目标态
        for _ in range(3):
            cur = logged_in.evaluate("document.documentElement.getAttribute('data-theme')")
            if cur == target:
                break
            logged_in.get_by_role("button", name="切换主题").click()
            logged_in.wait_for_timeout(300)

        assert logged_in.evaluate("document.documentElement.getAttribute('data-theme')") == target
        logged_in.reload()
        logged_in.wait_for_timeout(800)
        assert logged_in.evaluate("document.documentElement.getAttribute('data-theme')") == target, \
            "刷新后主题必须保持"

    def test_dark_background_pixel_is_dark(self, http, logged_in):
        """深色模式下页面背景像素确为深色（防「假深色」）。"""
        user = register_via_api(http, BASE_URL)
        login_via_ui(logged_in, WEB_URL, user["username"], user["password"])
        for _ in range(3):
            if logged_in.evaluate("document.documentElement.getAttribute('data-theme')") == "dark":
                break
            logged_in.get_by_role("button", name="切换主题").click()
            logged_in.wait_for_timeout(300)
        bg = logged_in.evaluate(
            "getComputedStyle(document.body).backgroundColor"
        )
        # rgb(15, 17, 23) = #0f1117 深底
        assert bg in ("rgb(15, 17, 23)", "rgb(20, 23, 31)"), f"深色模式背景异常：{bg}"


class TestMobileLayout:
    def test_mobile_viewport_full_bleed(self, http, browser):
        """390×844 视口：布局满幅无白边（此前是 327px 悬浮小卡片）。"""
        ctx = browser.new_context(viewport={"width": 390, "height": 844})
        ctx.add_init_script(
            "window.localStorage.setItem('webchat_server_url', " + repr(WEB_URL) + ");"
        )
        pg = ctx.new_page()
        user = register_via_api(http, BASE_URL)
        login_via_ui(pg, WEB_URL, user["username"], user["password"])

        margins = pg.evaluate(
            """() => {
              const el = document.querySelector('[class*="layout"]');
              if (!el) return null;
              const r = el.getBoundingClientRect();
              return {left: r.left, top: r.top, right: window.innerWidth - r.right, width: r.width};
            }"""
        )
        assert margins, "布局元素应存在"
        assert abs(margins["left"]) < 2 and abs(margins["top"]) < 2, \
            f"移动端左右不得留白边：{margins}"
        assert margins["width"] >= 388, f"移动端应满幅：{margins}"
        ctx.close()

    def test_mobile_conversation_overlays_and_back(self, http, browser):
        """移动端点开会话 → 覆盖层展示 → 返回键回到列表。"""
        ctx = browser.new_context(viewport={"width": 390, "height": 844})
        ctx.add_init_script(
            "window.localStorage.setItem('webchat_server_url', " + repr(WEB_URL) + ");"
        )
        pg = ctx.new_page()
        a = register_via_api(http, BASE_URL, "Alice")
        b = register_via_api(http, BASE_URL, "Bob")
        http.post(f"{BASE_URL}/api/users/friend-request", json={"userId": b["userId"]},
                  headers={"X-Auth-Token": a["token"]}, timeout=TIMEOUT)
        pending = http.get(f"{BASE_URL}/api/users/friend-requests/pending",
                           headers={"X-Auth-Token": b["token"]}, timeout=TIMEOUT).json()
        http.post(f"{BASE_URL}/api/users/friend-requests/{pending[0]['id']}/accept",
                  headers={"X-Auth-Token": b["token"]}, timeout=TIMEOUT)
        login_via_ui(pg, WEB_URL, a["username"], a["password"])

        pg.get_by_role("button", name="联系人", exact=True).click()
        pg.get_by_text("Bob", exact=True).first.click()
        pg.get_by_placeholder("输入消息").wait_for(state="visible", timeout=TIMEOUT * 1000)
        # 返回键回到列表视图
        pg.get_by_role("button", name="返回").click()
        pg.get_by_role("button", name="消息", exact=True).wait_for(state="visible", timeout=TIMEOUT * 1000)
        ctx.close()


class TestDocsPage:
    def test_doc_child_links_render_content(self, logged_in):
        """Docs 子链接点击 → 正文渲染该章节内容（回归 #83：永久「加载中」）。"""
        logged_in.goto(f"{WEB_URL}/docs")
        # 点第一个侧栏子项
        first_child = logged_in.locator('[class*="sidebarItem"]').first
        first_child.click()
        logged_in.wait_for_timeout(800)
        # 正文必须不是「加载中...」
        body_text = logged_in.locator('[class*="article"]').inner_text(timeout=TIMEOUT * 1000)
        assert "加载中" not in body_text, f"子链接点击后正文不应停留加载中：{body_text[:60]}"


class TestPwa:
    def test_manifest_reachable_and_valid(self, logged_in):
        """manifest.json 可达且含关键安装字段。"""
        resp = requests.get(f"{WEB_URL}/manifest.json", timeout=TIMEOUT)
        if resp.status_code == 404:
            pytest.skip("dev server 未托管 manifest（生产构建有）")
        manifest = resp.json()
        assert manifest["name"] == "WebChat"
        assert manifest["display"] == "standalone"
        assert manifest["theme_color"] == "#0d9488"
        assert any("192" in i["sizes"] for i in manifest["icons"])

    def test_pwa_meta_tags_present(self, logged_in):
        """index.html 含 PWA 所需 meta（theme-color / apple-touch-icon / manifest link）。"""
        logged_in.goto(WEB_URL)
        assert logged_in.locator('meta[name="theme-color"]').count() >= 1
        assert logged_in.locator('link[rel="manifest"]').count() >= 1
        assert logged_in.locator('link[rel="apple-touch-icon"]').count() >= 1

    def test_icons_reachable(self, logged_in):
        """PWA 图标（192/512）可达。"""
        for size in ("192", "512"):
            resp = requests.get(f"{WEB_URL}/icons/icon-{size}.png", timeout=TIMEOUT)
            if resp.status_code == 404:
                pytest.skip("dev server 未托管 public/icons（生产构建有）")
            assert resp.headers.get("content-type", "").startswith("image/")
            assert len(resp.content) > 100
