"""GoldCage subscription UI. Mihomo alone parses, caches and refreshes providers."""
import base64
import hmac
import json
import os
from pathlib import Path
import secrets
import signal
import socket
import subprocess
import sys
import tempfile
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import quote, urlsplit
from urllib.request import build_opener, ProxyHandler, Request

NATIVE = sys.platform == "win32"
RUNTIME = Path(__file__).resolve().parents[1] / ".runtime" / "mihomo"
HOME = RUNTIME / "data" if NATIVE else Path("/data")
ENGINE = RUNTIME / "mihomo.exe" if NATIVE else Path("/usr/local/bin/mihomo")
MIXED_PORT = 17890 if NATIVE else 7890
ACTIVE = HOME / "active.json"
WEB = Path(__file__).parent / "web"
HOST_PORT = int(os.getenv("HOST_PROXY_PORT", "7897"))
PANEL_PORT = int(os.getenv("PANEL_PORT", "9091"))
DASHBOARD_PORT = int(os.getenv("DASHBOARD_PORT", "9092"))
TOKEN = Path("/run/secrets/mihomo_secret")
PROVIDER = "Clash"
GROUP = "GoldCage"
CHECK_URL = "https://www.gstatic.com/generate_204"
INTERVAL = 12 * 3600
BOOTSTRAP_DNS = ["https://1.1.1.1/dns-query", "https://8.8.8.8/dns-query"]
# Physical adapter for outbound connections, set by native.py. Without it a host TUN
# proxy captures the node connections and every request is tunnelled twice.
INTERFACE = None
# Once bound, DNS leaves through the local network, where the servers above can be slow.
# Mihomo queries all of them at once and uses the first answer.
LOCAL_DNS = "https://223.5.5.5/dns-query"
LOCK = threading.Lock()
LOCAL = build_opener(ProxyHandler({}))


class Problem(Exception):
    """Only these fixed messages are safe to send to the browser."""


def subscription_url(value):
    if not isinstance(value, str) or not 1 <= len(value) <= 8192:
        raise Problem("请填写有效的 HTTPS 订阅链接。")
    try:
        url = urlsplit(value)
        if (url.scheme != "https" or not url.hostname or url.username is not None
                or url.fragment or "\\" in value or url.port == 0
                or any(ord(c) < 33 or ord(c) == 127 for c in value)):
            raise ValueError
    except ValueError:
        raise Problem("请使用 HTTPS 订阅地址，不要包含空格或用户名、密码。") from None
    return value


def independent(sub):
    return NATIVE or (bool(sub) and not sub.get("via_host", False))


def config(secret, sub=None, probe=False):
    if NATIVE and sub and sub.get("via_host"):
        raise Problem("Windows 独立模式不支持通过宿主机代理连接。")
    host = {"name": "HOST", "type": "socks5", "server": "host.docker.internal",
            "port": HOST_PORT, "udp": True}
    standalone = independent(sub)
    options = [] if standalone else ["HOST"]
    if not sub and standalone:
        options.append("REJECT")  # No direct desktop traffic before a verified subscription.
    selector = {"name": GROUP, "type": "select", "proxies": options,
                "empty-fallback": "REJECT"}
    controller = f"127.0.0.1:{DASHBOARD_PORT}" if NATIVE else "0.0.0.0:9090"
    doc = {
        "mode": "rule", "log-level": "silent", "allow-lan": not (probe or NATIVE),
        "mixed-port": 0 if probe else MIXED_PORT, "bind-address": "127.0.0.1" if NATIVE else "*", "ipv6": False,
        "external-controller": "127.0.0.1:19090" if probe else controller,
        "secret": secret, "profile": {"store-selected": not probe},
        "external-controller-cors": {"allow-origins": [
            f"http://127.0.0.1:{DASHBOARD_PORT}", f"http://localhost:{DASHBOARD_PORT}"]},
        "proxies": [] if standalone else [host], "proxy-groups": [selector],
        "rules": [f"MATCH,{GROUP}", "MATCH,REJECT"],
    }
    if not probe:
        doc["external-ui"] = "dashboard" if NATIVE else "/opt/dashboard"
    if standalone:
        # Bootstrap both the provider and node hostnames without Docker's system
        # resolver (which may return a host TUN's synthetic addresses).
        dns = [LOCAL_DNS, *BOOTSTRAP_DNS] if INTERFACE else BOOTSTRAP_DNS
        doc["dns"] = {
            "enable": True, "ipv6": False, "enhanced-mode": "redir-host",
            "respect-rules": False, "nameserver": dns,
            "proxy-server-nameserver": dns,
        }
    if INTERFACE:
        doc["interface-name"] = INTERFACE
    if sub:
        # Only use proxy entries. Remote rules, ports and API settings are not imported.
        via_host = sub.get("via_host", False)
        provider = {
            "type": "http", "url": sub["url"], "path": "./" + sub["cache"],
            # The provider must not depend on the group it populates.
            "proxy": "HOST" if via_host else "DIRECT",
            "interval": INTERVAL, "size-limit": 16 * 1024 * 1024,
            "exclude-type": "direct|compatible|pass|pass-rule|reject|reject-drop|dns|rematch",
            "exclude-filter": "^(HOST|AUTO|GoldCage|DIRECT|REJECT|GLOBAL|COMPATIBLE|PASS|DNS)$",
            "health-check": {"enable": True, "url": CHECK_URL, "expected-status": 204,
                             "timeout": 25000 if via_host else 12000, "interval": 600, "lazy": False},
        }
        if via_host:
            # Let the SOCKS server resolve node names, too. A host TUN may return
            # synthetic addresses that are unreachable from the Docker network.
            provider["override"] = {"dialer-proxy": "HOST"}
        doc["proxy-providers"] = {PROVIDER: provider}
        selector["proxies"].insert(0, "AUTO")
        selector["use"] = [PROVIDER]
        doc["proxy-groups"].append({
            "name": "AUTO", "type": "url-test", "use": [PROVIDER], "url": CHECK_URL,
            "interval": 600, "tolerance": 75, "empty-fallback": "REJECT",
        })
    return doc


def write_json(path, obj):
    tmp = path.with_suffix(".new")
    tmp.write_text(json.dumps(obj, ensure_ascii=False), encoding="utf-8")
    tmp.replace(path)


def run_core(home, cfg):
    target = home / "config.yaml"
    write_json(target, cfg)
    return subprocess.Popen(
        [str(ENGINE), "-d", str(home), "-f", str(target)],
        stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL,
        creationflags=subprocess.CREATE_NO_WINDOW if NATIVE else 0,
    )


def shutdown(proc):
    if proc.poll() is None:
        proc.terminate()
        try:
            proc.wait(timeout=5)
        except subprocess.TimeoutExpired:
            proc.kill()
            proc.wait()


def socks_ready(host, port):
    try:
        with socket.create_connection((host, port), timeout=2) as sock:
            sock.sendall(b"\x05\x01\x00")
            return sock.recv(2) == b"\x05\x00"
    except OSError:
        return False


class Core:
    def __init__(self, token, port=None):
        self.token = token
        self.port = port or (DASHBOARD_PORT if NATIVE else 9090)

    def api(self, path, method="GET", data=None, timeout=6):
        headers = {"Authorization": "Bearer " + self.token, "Content-Type": "application/json"}
        body = json.dumps(data).encode() if data is not None else None
        req = Request(f"http://127.0.0.1:{self.port}{path}", body, headers, method=method)
        with LOCAL.open(req, timeout=timeout) as response:
            payload = response.read()
        return json.loads(payload) if payload else {}

    def wait(self, process, timeout=60):
        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline and process.poll() is None:
            try:
                if self.api("/version", timeout=2).get("version"):
                    return
            except OSError:
                pass
            time.sleep(.4)
        raise Problem("Mihomo 启动或订阅读取超时，请检查订阅格式和连接。")

    def provider(self):
        return self.api("/providers/proxies/" + PROVIDER)

    def wait_provider(self, cache, timeout=30):
        # The controller starts accepting requests before the first provider download finishes.
        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline:
            try:
                if cache.is_file() and self.provider().get("proxies"):
                    return
            except OSError:
                pass
            time.sleep(.4)
        if cache.is_file():
            raise Problem("已找到订阅缓存，但内核未加载可用节点。请检查订阅格式和节点类型。")
        raise Problem("未能下载或解析 Clash 订阅。请检查链接、连接方式和订阅格式。")

    def test(self, *, require_alive=False):
        if not self.provider().get("proxies"):
            raise Problem("订阅里没有可用的代理节点。请检查订阅格式或到期时间。")
        try:
            self.api(f"/providers/proxies/{PROVIDER}/healthcheck", timeout=120)
        except OSError:
            raise Problem("已读取订阅，但节点测速未完成。请检查网络后重试。") from None
        if require_alive:
            # A native check may already be in flight. Do not assume alive=true
            # without a completed measurement, or reject a slow first sample.
            deadline = time.monotonic() + 45
            while True:
                nodes = self.provider().get("proxies", [])
                if any(n.get("alive") and n.get("history")
                       and n["history"][-1].get("delay", 0) > 0 for n in nodes):
                    return
                if all(n.get("history") for n in nodes) or time.monotonic() >= deadline:
                    raise Problem(f"已下载订阅并解析出 {len(nodes)} 个节点，均未通过连通性测试。"
                                  "请检查节点或更换连接方式，当前出口未切换。")
                time.sleep(.5)

    def select(self, name):
        self.api("/proxies/" + GROUP, "PUT", {"name": name})

    def reload(self, cfg):
        self.api("/configs?force=true", "PUT", {"payload": json.dumps(cfg)}, timeout=75)


class Gateway:
    def __init__(self, token):
        self.core = Core(token)
        self.sub = json.loads(ACTIVE.read_text(encoding="utf-8")) if ACTIVE.exists() else None

    def state(self):
        version = self.core.api("/version")["version"]
        mode = self.core.api("/configs").get("mode", "").lower()
        selected = self.core.api("/proxies/" + GROUP)["now"]
        provider = self.core.provider() if self.sub else {}
        nodes = []
        for item in provider.get("proxies", []):
            history = item.get("history") or [{}]
            nodes.append({"name": item["name"], "delay": history[-1].get("delay") or None,
                          "alive": bool(item.get("alive", False))})
        standalone = independent(self.sub)
        host_up = not standalone and socks_ready("host.docker.internal", HOST_PORT)
        via_host = bool(self.sub and self.sub.get("via_host"))
        error = None
        if mode != "rule":
            error = "MetaCubeXD 已更改路由模式，请切回规则模式。"
        elif standalone and selected == "HOST":
            error = "独立模式的出口配置异常，请检查 Mihomo 配置。"
        elif via_host and not host_up:
            error = "此订阅通过宿主机代理下载并连接节点，请启动宿主机代理。"
        elif selected == "HOST" and not host_up:
            error = "宿主代理不可用，请启动代理或填写可直接下载的订阅。"
        elif self.sub and not nodes:
            error = "当前订阅没有可用节点，请更新或更换订阅。"
        return {"version": version, "configured": bool(self.sub), "viaHost": via_host,
                "independent": standalone, "standaloneOnly": NATIVE,
                "mode": "host" if selected == "HOST" else "subscription" if self.sub else "pending",
                "selected": selected,
                "nodes": nodes, "updated": provider.get("updatedAt"), "error": error,
                "dashboard": f"http://127.0.0.1:{DASHBOARD_PORT}/ui/", "hostAvailable": host_up}

    def subscribe(self, url, *, via_host=False):
        if not isinstance(via_host, bool):
            raise Problem("无效的订阅连接方式。")
        if NATIVE and via_host:
            raise Problem("Windows 独立模式不使用宿主机代理，请刷新管理页。")
        if via_host and not socks_ready("host.docker.internal", HOST_PORT):
            raise Problem("宿主机代理不可用。请先启动代理，或取消勾选后尝试直连。")
        # Validate in a temporary core with no proxy listener. A failed subscription
        # cannot replace the active provider, its on-disk cache or the selected node.
        new = {"url": url, "cache": "nodes-" + secrets.token_hex(10) + ".yaml",
               "via_host": via_host}
        probe = Core(secrets.token_hex(24), 19090)
        with tempfile.TemporaryDirectory(dir=HOME, prefix=".verify-") as tmp:
            staging = Path(tmp)
            proc = run_core(staging, config(probe.token, new, probe=True))
            try:
                probe.wait(proc)
                probe.wait_provider(staging / new["cache"])
                probe.test(require_alive=True)
            finally:
                shutdown(proc)
            (staging / new["cache"]).replace(HOME / new["cache"])

        previous = self.sub
        selected = self.core.api("/proxies/" + GROUP)["now"]
        cfg = config(self.core.token, new)
        try:
            self.core.reload(cfg)
            self.core.wait_provider(HOME / new["cache"], timeout=10)
            self.core.select("AUTO")
            if self.core.api("/proxies/" + GROUP)["now"] != "AUTO":
                raise Problem("未能切换到订阅节点，已保留原配置。")
            write_json(HOME / "config.yaml", cfg)
            write_json(ACTIVE, new)
            self.sub = new
        except Exception:
            old = config(self.core.token, previous)
            self.core.reload(old)
            self.core.select(selected)
            write_json(HOME / "config.yaml", old)
            (HOME / new["cache"]).unlink(missing_ok=True)
            raise
        if previous:
            (HOME / previous["cache"]).unlink(missing_ok=True)

    def rebind(self):
        """Apply a changed INTERFACE and keep the selected node."""
        selected = self.core.api("/proxies/" + GROUP)["now"]
        cfg = config(self.core.token, self.sub)
        self.core.reload(cfg)
        if self.sub:
            self.core.wait_provider(HOME / self.sub["cache"], timeout=10)
        self.core.select(selected)
        write_json(HOME / "config.yaml", cfg)

    def action(self, path, data):
        if path == "/api/subscription":
            self.subscribe(subscription_url(data.get("url")), via_host=data.get("viaHost", False))
        elif path == "/api/select":
            name = data.get("name")
            if name == "HOST" and independent(self.sub):
                raise Problem("独立模式下已禁用宿主机代理。")
            if name == "HOST" and not socks_ready("host.docker.internal", HOST_PORT):
                raise Problem("宿主机 SOCKS5 代理未启动，未切换出口。")
            if name not in self.core.api("/proxies/" + GROUP)["all"]:
                raise Problem("节点不可用，请刷新列表后重试。")
            self.core.select(name)
        elif path in ("/api/test", "/api/refresh") and self.sub:
            if path == "/api/refresh":
                try:
                    self.core.api(f"/providers/proxies/{PROVIDER}", "PUT", timeout=75)
                except OSError:
                    raise Problem("订阅更新失败。请检查链接、网络和订阅格式。") from None
            self.core.test()
        else:
            raise Problem("请先填写订阅地址。")
        return self.state()


class Panel(BaseHTTPRequestHandler):
    server_version = "GoldCage"
    sys_version = ""

    def log_message(self, *args):
        # Do not log paths or request headers. Subscription URLs and credentials are private.
        pass

    def reply(self, status, data, mime="application/json; charset=utf-8"):
        if not isinstance(data, bytes):
            data = json.dumps(data, ensure_ascii=False).encode()
        self.send_response(status)
        if status == 401:
            self.send_header("WWW-Authenticate", 'Basic realm="GoldCage Mihomo"')
        self.send_header("Content-Type", mime)
        self.send_header("Content-Length", str(len(data)))
        self.send_header("Cache-Control", "no-store")
        self.send_header("Referrer-Policy", "no-referrer")
        self.send_header("X-Content-Type-Options", "nosniff")
        self.send_header("Content-Security-Policy",
                         "default-src 'self'; base-uri 'none'; frame-ancestors 'none'; form-action 'self'; object-src 'none'")
        self.end_headers()
        self.wfile.write(data)

    def authorized(self):
        host = self.headers.get("Host", "").lower()
        if (host not in (f"127.0.0.1:{PANEL_PORT}", f"localhost:{PANEL_PORT}")
                or self.headers.get("Origin", "http://" + host) != "http://" + host):
            self.reply(403, {"error": "请从本机打开订阅管理页。"})
            return False
        if not hmac.compare_digest(self.headers.get("Authorization", "").encode(), self.server.auth):
            self.reply(401, {"error": "请使用管理账号登录。"})
            return False
        return True

    def do_GET(self):
        if not self.authorized():
            return
        pages = {"/": ("index.html", "text/html; charset=utf-8"),
                 "/logo.svg": ("logo.svg", "image/svg+xml"),
                 "/style.css": ("style.css", "text/css; charset=utf-8"),
                 "/app.js": ("app.js", "text/javascript; charset=utf-8")}
        if self.path in pages:
            name, mime = pages[self.path]
            return self.reply(200, (WEB / name).read_bytes(), mime)
        if self.path == "/api/state":
            try:
                result = self.server.gateway.state()
            except Exception:
                return self.reply(503, {"error": "Mihomo 正在启动或不可用。"})
            return self.reply(200, result)
        self.reply(404, {})

    def do_POST(self):
        if not self.authorized():
            return
        if self.headers.get("X-GoldCage") != "1" or self.headers.get_content_type() != "application/json":
            return self.reply(403, {"error": "无效的请求。"})
        try:
            length = int(self.headers.get("Content-Length", "0"))
            if not 0 < length <= 16384:
                raise ValueError
            self.connection.settimeout(10)
            data = json.loads(self.rfile.read(length))
            if not isinstance(data, dict):
                raise ValueError
        except (ValueError, OSError):
            return self.reply(400, {"error": "请求内容无效。"})
        if not LOCK.acquire(blocking=False):
            return self.reply(409, {"error": "正在处理上一项操作，请稍后刷新。"})
        try:
            result = self.server.gateway.action(self.path, data)
        except Problem as err:
            return self.reply(400, {"error": str(err)})
        except Exception:
            return self.reply(502, {"error": "操作未成功，请检查订阅有效期、格式和网络，然后刷新状态。"})
        finally:
            LOCK.release()
        self.reply(200, result)


def main():
    os.umask(0o077)
    token = TOKEN.read_text().strip()
    if len(token) < 24 or not token.isascii():
        raise SystemExit("请设置独立的 MIHOMO_SECRET，至少 24 位 ASCII 字符。")
    if "--check" in sys.argv:
        try:
            ok = Core(token).api("/version", timeout=2).get("version")
            with socket.create_connection(("127.0.0.1", 9080), timeout=2):
                pass
            if ok and socks_ready("127.0.0.1", MIXED_PORT):
                return
        except OSError:
            pass
        raise SystemExit(1)
    serve(token)


def serve(token, stop_requested=lambda: False, interface_changed=lambda: False):
    gateway = Gateway(token)
    proc = run_core(HOME, config(token, gateway.sub))
    def stop(*args):
        raise SystemExit(0)
    signal.signal(signal.SIGTERM, stop)
    try:
        gateway.core.wait(proc)
        address = ("127.0.0.1", PANEL_PORT) if NATIVE else ("0.0.0.0", 9080)
        with ThreadingHTTPServer(address, Panel) as server:
            server.gateway = gateway
            server.auth = b"Basic " + base64.b64encode(("admin:" + token).encode())
            server.timeout = 1
            print("GoldCage 订阅管理和 Mihomo 代理已启动。", flush=True)
            pending, retry_at = False, 0
            while proc.poll() is None:
                if stop_requested() and not LOCK.locked():
                    return
                pending = interface_changed() or pending
                if pending and time.monotonic() >= retry_at and LOCK.acquire(blocking=False):
                    try:
                        gateway.rebind()
                        pending = False
                    except (OSError, Problem):
                        retry_at = time.monotonic() + 15
                    finally:
                        LOCK.release()
                server.handle_request()
            raise SystemExit("Mihomo 已退出。")
    finally:
        shutdown(proc)


if __name__ == "__main__":
    main()
