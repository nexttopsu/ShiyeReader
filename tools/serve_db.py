#!/usr/bin/env python3
"""把 .db 文件用一条命令分享给手机：起一个临时 HTTP 服务，并在终端打印二维码。

用法：
    python tools/serve_db.py sample/sample-large.db
    python tools/serve_db.py sample/*.db --port 8000

手机与电脑需要连同一个 Wi-Fi；扫描终端里的二维码即可下载。
"""

from __future__ import annotations

import argparse
import functools
import http.server
import os
import socket
import sys
import threading
from pathlib import Path

DEFAULT_PORT = 8000


def detect_lan_ip() -> str:
    """取当前出口网卡的局域网地址；失败时退回 127.0.0.1。"""
    sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    try:
        sock.connect(("8.8.8.8", 80))
        return sock.getsockname()[0]
    except OSError:
        return "127.0.0.1"
    finally:
        sock.close()


def print_qr(url: str) -> None:
    try:
        import qrcode  # type: ignore
    except ImportError:
        print("    提示：pip install qrcode  之后可以在终端直接显示二维码")
        return
    qr = qrcode.QRCode(border=1)
    qr.add_data(url)
    qr.make(fit=True)
    qr.print_ascii(invert=True)


class QuietHandler(http.server.SimpleHTTPRequestHandler):
    """少打点日志，顺便给 .db 一个明确的 Content-Type。"""

    extensions_map = {
        **http.server.SimpleHTTPRequestHandler.extensions_map,
        ".db": "application/x-sqlite3",
        ".sqlite": "application/x-sqlite3",
        ".sqlite3": "application/x-sqlite3",
        ".db3": "application/x-sqlite3",
    }

    def log_message(self, fmt: str, *args) -> None:  # noqa: A003
        sys.stderr.write("    %s\n" % (fmt % args))


def main() -> int:
    parser = argparse.ArgumentParser(
        description="起一个临时 HTTP 服务，把 SQLite 数据库分享给手机（扫码下载）"
    )
    parser.add_argument("files", nargs="+", help="要分享的 .db 文件")
    parser.add_argument("--port", type=int, default=DEFAULT_PORT, help=f"端口，默认 {DEFAULT_PORT}")
    parser.add_argument("--host", default=None, help="二维码里使用的地址，默认自动检测局域网 IP")
    parser.add_argument("--no-qr", action="store_true", help="不打印二维码")
    args = parser.parse_args()

    paths = [Path(f).expanduser().resolve() for f in args.files]
    for path in paths:
        if not path.exists():
            print(f"找不到文件：{path}", file=sys.stderr)
            return 2
        if not path.is_file():
            print(f"不是文件：{path}", file=sys.stderr)
            return 2

    root = paths[0].parent
    host = args.host or detect_lan_ip()
    handler = functools.partial(QuietHandler, directory=str(root))

    try:
        httpd = http.server.ThreadingHTTPServer(("0.0.0.0", args.port), handler)
    except OSError as exc:
        print(f"端口 {args.port} 启动失败：{exc}", file=sys.stderr)
        print("换一个端口试试：--port 8080", file=sys.stderr)
        return 1

    thread = threading.Thread(target=httpd.serve_forever, daemon=True)
    thread.start()

    print()
    print(f"已共享目录：{root}")
    print(f"监听：0.0.0.0:{args.port}")
    print()
    for path in paths:
        import urllib.parse

        rel = path.name
        url = f"http://{host}:{args.port}/{urllib.parse.quote(rel)}"
        print(f"  {path.name}  ->  {url}")
        if not args.no_qr:
            print()
            print_qr(url)
            print()

    print("用手机上的「拾页」→ 数据库 → 右上角 + → 扫码导入")
    print("按 Ctrl+C 停止共享")
    print()

    try:
        thread.join()
    except KeyboardInterrupt:
        print("\n已停止。")
    finally:
        httpd.shutdown()
        httpd.server_close()
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
