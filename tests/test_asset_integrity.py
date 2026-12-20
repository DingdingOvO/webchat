"""资源完整性回归锁：防止 README / PWA 再次引用不存在的图片。

背景：项目曾出现 README 三张截图与 PWA 图标全部引用但文件不存在（破图），
这类问题不会被任何功能测试捕获。此测试扫描文档与配置里的图片引用，
确保每个路径都指向真实文件。
"""
import re
from pathlib import Path

import pytest

ROOT = Path(__file__).resolve().parent.parent


def _markdown_image_paths(md_file: str) -> list[str]:
    text = (ROOT / md_file).read_text(encoding="utf-8")
    # 匹配 ![alt](path) 里的 path，排除 http(s)
    return [p for p in re.findall(r"!\[[^\]]*\]\(([^)]+)\)", text) if not p.startswith("http")]


@pytest.mark.parametrize("md", ["README.md", "README.zh.md"])
def test_readme_images_exist(md: str):
    for rel in _markdown_image_paths(md):
        target = ROOT / rel
        assert target.is_file(), f"{md} 引用的图片不存在: {rel}"


def test_pwa_icons_exist():
    import json

    manifest = json.loads((ROOT / "packages/frontend/public/manifest.json").read_text(encoding="utf-8"))
    for icon in manifest.get("icons", []):
        target = ROOT / "packages/frontend/public" / icon["src"].lstrip("/")
        assert target.is_file(), f"manifest 引用的图标不存在: {icon['src']}"


def test_index_html_icon_exists():
    html = (ROOT / "packages/frontend/public/index.html").read_text(encoding="utf-8")
    for rel in re.findall(r'href="(/icons/[^"]+)"', html):
        target = ROOT / "packages/frontend/public" / rel.lstrip("/")
        assert target.is_file(), f"index.html 引用的图标不存在: {rel}"


def test_screenshots_are_nonempty():
    shots = ROOT / ".github/screenshots"
    for name in ["chat-light.png", "chat-dark.png", "mobile.png"]:
        f = shots / name
        assert f.is_file() and f.stat().st_size > 1000, f"截图缺失或过小: {name}"
