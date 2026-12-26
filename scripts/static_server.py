#!/usr/bin/env python3
"""WebChat 前端静态服务器（零依赖，SPA 回退）——分离部署用。

用法：
    python3 scripts/static_server.py [目录] [--port 端口]

- 托管 dist/ 产物：内容哈希命名的 JS/CSS 长缓存（1 年），其余不缓存
- SPA 回退：未知路径回退 index.html（React Router 前端路由）
- 正确的 MIME 与安全 baseline 头（X-Content-Type-Options/nosniff）

典型分离部署（前端静态 + 独立后端直连）：
    # 1. 把 dist/config.js 的 serverUrl 改成你的后端地址（打包后即可改，无需重新构建）
    # 2. python3 scripts/static_server.py packages/frontend/dist --port 3000
    # 3. 后端启动时设 WEBCHAT_ALLOWED_ORIGINS=http://<静态域名>:3000
"""
import argparse
import os
import sys
from http.server import HTTPServer, SimpleHTTPRequestHandler

MIME = {
    ".js": "application/javascript; charset=utf-8",
    ".css": "text/css; charset=utf-8",
    ".html": "text/html; charset=utf-8",
    ".json": "application/json; charset=utf-8",
    ".png": "image/png",
    ".svg": "image/svg+xml",
    ".ico": "image/x-icon",
    ".webmanifest": "application/manifest+json",
    ".txt": "text/plain; charset=utf-8",
}


class SpaHandler(SimpleHTTPRequestHandler):
    def do_GET(self):
        path = self.translate_path(self.path)
        if not os.path.isfile(path):
            # SPA 回退：任何未知路径都交给前端路由（index.html）
            self.path = "/index.html"
        super().do_GET()

    def end_headers(self):
        self.send_header("X-Content-Type-Options", "nosniff")
        self.send_header("Referrer-Policy", "strict-origin-when-cross-origin")
        # 内容哈希产物可长缓存；index/config 每次校验
        if "bundle" in self.path or self.path.startswith("/icons/"):
            self.send_header("Cache-Control", "public, max-age=31536000, immutable")
        else:
            self.send_header("Cache-Control", "no-cache")
        super().end_headers()

    def guess_type(self, path):
        from pathlib import Path

        return MIME.get(Path(path).suffix, "application/octet-stream")


def main():
    parser = argparse.ArgumentParser(description="WebChat 静态服务器（SPA）")
    parser.add_argument("directory", nargs="?", default="packages/frontend/dist")
    parser.add_argument("--port", type=int, default=3000)
    args = parser.parse_args()
    os.chdir(args.directory)
    server = HTTPServer(("0.0.0.0", args.port), SpaHandler)
    print(f"静态前端: http://0.0.0.0:{args.port} ({args.directory}, SPA 回退)", flush=True)
    server.serve_forever()


if __name__ == "__main__":
    sys.exit(main())
