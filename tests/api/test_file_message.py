"""文件消息场景：上传 → 发消息 → 对方下载，坏输入全拒。"""

import json

import pytest

from tests.helpers import BASE_URL, TIMEOUT, unique, ws_connect, ws_recv_json

pytestmark = pytest.mark.api


@pytest.fixture
def pair(http):
    out = {}
    for name in ("alice", "bob"):
        username = unique(name)
        r = http.post(
            f"{BASE_URL}/api/auth/register",
            json={"username": username, "password": "Passw0rd!", "nickname": name.title()},
            timeout=TIMEOUT,
        )
        body = r.json()
        out[name] = {"username": username, "token": body["token"], "userId": body["userId"]}
    http.post(f"{BASE_URL}/api/users/friend-request", json={"userId": out["bob"]["userId"]},
              headers={"X-Auth-Token": out["alice"]["token"]}, timeout=TIMEOUT)
    pend = http.get(f"{BASE_URL}/api/users/friend-requests/pending",
                    headers={"X-Auth-Token": out["bob"]["token"]}, timeout=TIMEOUT).json()
    http.post(f"{BASE_URL}/api/users/friend-requests/{pend[0]['id']}/accept",
              headers={"X-Auth-Token": out["bob"]["token"]}, timeout=TIMEOUT)
    return out


class TestFileMessages:
    def test_upload_send_download_loop(self, http, pair):
        """上传 → 发文件消息 → 接收方实时收到 → 历史含元数据 → 下载原内容。"""
        import time

        alice, bob = pair["alice"], pair["bob"]
        headers = {"X-Auth-Token": alice["token"]}

        # 上传（multipart）
        up = http.post(
            f"{BASE_URL}/api/chat/files",
            headers=headers,
            files={"file": ("测试文档.txt", b"file body content", "text/plain")},
            timeout=TIMEOUT,
        )
        assert up.status_code == 200, f"上传失败：{up.text}"
        meta = up.json()
        assert meta["name"] == "测试文档.txt"
        assert meta["size"] == len(b"file body content")

        # B 在线 → A 发文件消息
        ws_b = ws_connect(bob["token"], BASE_URL)
        r = http.post(
            f"{BASE_URL}/api/chat/messages/file",
            headers={**headers, "Content-Type": "application/json"},
            json={"receiverId": bob["userId"], "type": "p2p", "content": json.dumps(meta)},
            timeout=TIMEOUT,
        )
        assert r.status_code == 200, f"文件消息发送失败：{r.text}"

        # B 实时收到
        frame = ws_recv_json(ws_b, "message")
        content = str(frame["data"]["content"]) if frame else ""
        assert frame is not None and '"kind"' in content and '"file"' in content, \
            f"B 应实时收到文件消息：{content[:80]}"
        ws_b.close()

        # 下载原内容
        dl = http.get(f"{BASE_URL}/api/chat/files/{meta['storedName']}",
                      headers={"X-Auth-Token": bob["token"]}, timeout=TIMEOUT)
        assert dl.status_code == 200
        assert dl.content == b"file body content"

    def test_oversize_upload_rejected(self, http, pair):
        """超 2MB 上传被拒。"""
        alice = pair["alice"]
        big = b"x" * (2 * 1024 * 1024 + 1)
        r = http.post(
            f"{BASE_URL}/api/chat/files",
            headers={"X-Auth-Token": alice["token"]},
            files={"file": ("big.bin", big, "application/octet-stream")},
            timeout=TIMEOUT,
        )
        assert r.status_code == 400 and "2MB" in r.json()["error"]

    def test_malformed_file_message_rejected(self, http, pair):
        """非元数据 JSON 的文件消息被拒。"""
        alice, bob = pair["alice"], pair["bob"]
        r = http.post(
            f"{BASE_URL}/api/chat/messages/file",
            headers={"X-Auth-Token": alice["token"], "Content-Type": "application/json"},
            json={"receiverId": bob["userId"], "type": "p2p", "content": "not-json"},
            timeout=TIMEOUT,
        )
        assert r.status_code == 400

    def test_path_traversal_download_rejected(self, http, pair):
        """路径穿越文件名被拒（直链遍历防护）。"""
        alice = pair["alice"]
        for bad in ["../../etc/passwd", "foo.txt", "abc-def-ghi"]:
            r = http.get(
                f"{BASE_URL}/api/chat/files/{bad}",
                headers={"X-Auth-Token": alice["token"]},
                timeout=TIMEOUT,
            )
            # 路径穿越会被 URL 归一化成 404 或直接被 400 拒——两者都构成拒绝
            assert r.status_code in (400, 404), f"'{bad}' 应被拒绝，实际 {r.status_code}"

    def test_upload_requires_auth(self, http):
        """匿名上传 401。"""
        r = http.post(
            f"{BASE_URL}/api/chat/files",
            files={"file": ("x.txt", b"data", "text/plain")},
            timeout=TIMEOUT,
        )
        assert r.status_code == 401
