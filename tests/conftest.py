"""全局测试配置：把「运行中的服务地址」作为可配置 fixture。

设计意图：测试不写死 localhost，CI 里通过环境变量指向 compose 起的服务，
本地开发可指向任意实例。这样同一套测试在多种环境（多平台矩阵）复用。
公共工具在 helpers.py，避免多个 conftest 同名模块循环导入。
"""

import pytest
import requests

from tests.helpers import TIMEOUT, WEB_URL, unique

BASE_URL = __import__("os").environ.get("WEBCHAT_BASE_URL", "http://localhost:8080").rstrip("/")


@pytest.fixture(scope="session")
def base_url() -> str:
    return BASE_URL


@pytest.fixture(scope="session")
def web_url() -> str:
    return WEB_URL


@pytest.fixture(scope="session")
def http():
    """共享的 requests.Session，复用 TCP 连接。"""
    s = requests.Session()
    yield s
    s.close()


@pytest.fixture
def unique_username():
    return unique("u")
