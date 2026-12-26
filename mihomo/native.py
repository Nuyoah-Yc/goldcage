"""Run the GoldCage gateway on Windows without changing the system proxy."""
import argparse
import json
import msvcrt
import os
from pathlib import Path
import socket
import subprocess
import sys
import time

import manager as m
from install_windows import EXE_SHA256, sha256

ROOT = Path(__file__).resolve().parents[1]
STOP = m.RUNTIME / "stop.request"
# The connected hardware adapter with the best default route. Virtual adapters
# (TUN proxies, VMware, ZeroTier, Hyper-V) are never physical.
FIND_ADAPTER = """
[Console]::OutputEncoding = [Text.Encoding]::UTF8
$up = @(Get-NetAdapter -Physical | Where-Object Status -eq 'Up')
Get-NetRoute -DestinationPrefix '0.0.0.0/0' -ErrorAction SilentlyContinue |
  Where-Object { $_.ifIndex -in $up.ifIndex } |
  Sort-Object { $_.RouteMetric + $_.InterfaceMetric } | Select-Object -First 1 | ForEach-Object {
    $ip = Get-NetIPAddress -InterfaceIndex $_.ifIndex -AddressFamily IPv4 | Select-Object -First 1
    @{ name = $_.InterfaceAlias; ip = $ip.IPAddress } | ConvertTo-Json -Compress
  }
"""


def find_adapter():
    try:
        output = subprocess.run(
            ["powershell.exe", "-NoProfile", "-NonInteractive", "-Command", FIND_ADAPTER],
            stdin=subprocess.DEVNULL, capture_output=True, timeout=30,
            creationflags=subprocess.CREATE_NO_WINDOW).stdout
        found = json.loads(output.decode("utf-8-sig"))
        return found["name"], found["ip"]
    except (OSError, ValueError, KeyError, subprocess.TimeoutExpired):
        return None


class Adapter:
    """Keep m.INTERFACE on a connected adapter, e.g. after moving from cable to Wi-Fi."""

    def __init__(self):
        self.ip = None
        self.check_at = 0
        self.changed()

    def connected(self):
        # Windows only accepts addresses that are currently assigned. This is cheap
        # enough to run every second, unlike the PowerShell query.
        try:
            with socket.socket() as sock:
                sock.bind((self.ip, 0))
            return True
        except OSError:
            return False

    def changed(self):
        if self.ip and self.connected() or time.monotonic() < self.check_at:
            return False
        self.check_at = time.monotonic() + (15 if self.ip else 60)
        found = find_adapter()
        if not found:
            return False  # Offline. Keep the last adapter until another one connects.
        previous = m.INTERFACE
        m.INTERFACE, self.ip = found
        return m.INTERFACE != previous


def settings():
    values = {}
    for line in (ROOT / ".env").read_text(encoding="utf-8-sig").splitlines():
        key, sep, value = line.partition("=")
        if sep and key in ("MIHOMO_PANEL_PORT", "MIHOMO_DASHBOARD_PORT", "MIHOMO_SECRET"):
            values[key] = value.strip().strip("\"'")
    # 与 Compose 一致：留空等于使用默认端口。
    m.PANEL_PORT = int(values.get("MIHOMO_PANEL_PORT") or 9091)
    m.DASHBOARD_PORT = int(values.get("MIHOMO_DASHBOARD_PORT") or 9092)
    token = values.get("MIHOMO_SECRET", "")
    if len(token) < 24 or not token.isascii():
        raise SystemExit("请在 .env 设置独立的 MIHOMO_SECRET，至少 24 位 ASCII 字符。")
    return token


def acquire():
    # The OS releases this project-local lock even if the manager crashes.
    handle = (m.RUNTIME / "manager.lock").open("a+b")
    handle.seek(0)
    try:
        msvcrt.locking(handle.fileno(), msvcrt.LK_NBLCK, 1)
        return handle
    except OSError:
        handle.close()
        return None


def running():
    handle = acquire()
    if handle is None:
        return True
    handle.close()
    return False


def ready(token):
    if not running():
        return False
    try:
        with socket.create_connection(("127.0.0.1", m.PANEL_PORT), timeout=1):
            pass
        return (m.Core(token).api("/version", timeout=1).get("version")
                and m.socks_ready("127.0.0.1", m.MIXED_PORT))
    except OSError:
        return False


def preflight():
    # Never attach to a different local core or reuse its controller.
    for port in (m.PANEL_PORT, m.DASHBOARD_PORT, m.MIXED_PORT, 19090):
        with socket.socket() as sock:
            sock.setsockopt(socket.SOL_SOCKET, socket.SO_EXCLUSIVEADDRUSE, 1)
            try:
                sock.bind(("127.0.0.1", port))
            except OSError:
                raise SystemExit(f"端口 {port} 已被其他程序占用，请关闭该程序，或在 .env 修改 Mihomo 的端口。") from None
    if sha256(m.ENGINE) != EXE_SHA256:
        raise SystemExit("Mihomo 内核与当前版本不符或已损坏，请重新运行 python -B mihomo/install_windows.py。")


def serve(token):
    lock = acquire()
    if lock is None:
        return
    with lock:
        STOP.unlink(missing_ok=True)
        preflight()
        for name in ("ALL_PROXY", "HTTP_PROXY", "HTTPS_PROXY"):
            os.environ.pop(name, None)
        m.serve(token, STOP.exists, Adapter().changed)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("action", choices=("start", "stop", "status", "serve"))
    action = parser.parse_args().action
    if action == "stop":
        if not m.RUNTIME.is_dir() or not running():
            return
        STOP.touch()
        for _ in range(100):
            if not running():
                STOP.unlink(missing_ok=True)
                print("GoldCage Mihomo 已停止。")
                return
            time.sleep(.2)
        raise SystemExit("Mihomo 正在处理请求，关闭尚未完成。")

    if not m.ENGINE.is_file() or not (m.HOME / "dashboard" / "index.html").is_file():
        raise SystemExit("请先运行 python -B mihomo/install_windows.py 安装项目内核和面板。")
    token = settings()
    if action == "serve":
        serve(token)
        return
    if action == "start" and not running():
        # The child has no console. Report the reason here instead of a generic timeout.
        preflight()
        child = subprocess.Popen(
            [sys.executable, "-B", "-X", "utf8", str(Path(__file__).resolve()), "serve"],
            cwd=ROOT, stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL,
            creationflags=subprocess.CREATE_NO_WINDOW,
        )
        for _ in range(75):
            if ready(token) or child.poll() is not None:
                break
            time.sleep(.2)
    if not ready(token):
        raise SystemExit("Mihomo 未就绪，请检查端口、内核文件和管理密钥。")
    print(f"GoldCage Mihomo 独立运行中  http://127.0.0.1:{m.PANEL_PORT}/")
    if not m.ACTIVE.exists():
        print("尚未添加订阅，桌面网络出口已关闭。请在管理页验证并启用订阅。")


if __name__ == "__main__":
    main()
