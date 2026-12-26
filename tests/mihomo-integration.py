"""Run only in the disposable offline test container described in docs/scripts.md."""
import json
import secrets
import tempfile
import threading
import time
import sys
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from unittest.mock import Mock, patch

sys.path.insert(0, '/app')
import manager as m


class Fixture(BaseHTTPRequestHandler):
    def log_message(self,*args):
        pass

    def do_CONNECT(self):
        # Reply locally to the delay probe. Never connect to another host.
        self.connection.settimeout(4)
        self.wfile.write(b"HTTP/1.1 200 Connection established\r\n\r\n")
        if self.rfile.readline(4096):
            while self.rfile.readline(4096) not in (b"", b"\r\n"):
                pass
            time.sleep(.05)
            self.wfile.write(b"HTTP/1.1 204 No Content\r\nConnection: close\r\n\r\n")

    def do_HEAD(self):
        time.sleep(.05)
        self.send_response(204)
        self.end_headers()

    def do_GET(self):
        if self.path == '/clash':
            body = json.dumps({"proxies": [
                {"name": "Node One", "type":"http", "server":"127.0.0.1", "port":18380},
                {"name": "Node Two", "type":"http", "server":"127.0.0.1", "port":18380},
            ], "rules":["MATCH,DIRECT"], "mode":"direct"}).encode()
            self.send_response(200)
        elif self.path == '/empty':
            body = b'proxies: []'
            self.send_response(200)
        else:
            time.sleep(0.05)
            body = b''
            self.send_response(204)
        self.send_header("Content-Length",str(len(body)))
        self.end_headers()
        self.wfile.write(body)


def check_host_mode(secret):
    # Exercise the manager without contacting a host proxy, subscription or live core.
    def probe(home, cfg):
        provider = cfg["proxy-providers"][m.PROVIDER]
        assert provider["proxy"] == "HOST"
        assert provider["override"]["dialer-proxy"] == "HOST"
        (home / provider["path"]).write_text("offline fixture")
        return Mock(poll=lambda: None)

    node = {"name": "Node One", "alive": True, "history": [{"delay": 10}]}
    response = {"version": "test", "mode": "rule", "now": "AUTO", "proxies": [node]}
    with tempfile.TemporaryDirectory() as tmp, patch.object(m, "HOME", Path(tmp)), \
            patch.object(m, "ACTIVE", Path(tmp) / "active.json"), \
            patch.object(m, "run_core", side_effect=probe), \
            patch.object(m, "socks_ready", return_value=True), \
            patch.object(m.Core, "api", return_value=response):
        gateway = m.Gateway(secret)
        state = gateway.action("/api/subscription", {"url": "https://fixture.invalid/clash", "viaHost": True})
        assert state["viaHost"] is True
        restored = m.Gateway(secret)
        assert restored.sub["via_host"] is True and restored.state()["viaHost"] is True
        provider = m.config(secret, restored.sub)["proxy-providers"][m.PROVIDER]
        assert provider["proxy"] == "HOST" and provider["override"]["dialer-proxy"] == "HOST"


if m.ACTIVE.exists() or Path("/run/secrets/mihomo_secret").exists():
    raise RuntimeError("Use a fresh, isolated container without any mounted configuration")

m.CHECK_URL="http://example.invalid/generate_204"
secret=secrets.token_hex(24)
check_host_mode(secret)
gateway=m.Gateway(secret)
server=ThreadingHTTPServer(("127.0.0.1",18380),Fixture)
threading.Thread(target=server.serve_forever,daemon=True).start()
proc=m.run_core(m.HOME,m.config(secret))
try:
    gateway.core.wait(proc,10)
    assert gateway.state()['selected']=='HOST'
    gateway.subscribe("http://127.0.0.1:18380/clash")
    state=gateway.state()
    print(state)
    assert state['configured'] and state['selected']=='AUTO'
    assert state['viaHost'] is False
    assert state['independent'] and not state['hostAvailable']
    for probe in (True, False):
        cfg=m.config(secret,gateway.sub,probe)
        provider=cfg['proxy-providers'][m.PROVIDER]
        assert provider['proxy']=='DIRECT' and not provider.get('override',{}).get('dialer-proxy')
        assert not cfg['proxies'] and 'host.docker.internal' not in json.dumps(cfg)
        assert cfg['dns']['enable'] and cfg['dns']['proxy-server-nameserver']==m.BOOTSTRAP_DNS
    with patch.object(m, 'socks_ready', side_effect=AssertionError('unexpected host probe')):
        assert gateway.state()['independent']
        try:
            gateway.action('/api/select',{'name':'HOST'})
        except m.Problem:
            pass
        else:
            raise AssertionError('independent mode allowed a host proxy')
    assert 'HOST' not in gateway.core.api('/proxies/' + m.GROUP)['all']
    assert gateway.core.api('/configs')['mode']=='rule'
    assert len(state['nodes'])==2
    assert gateway.action('/api/select',{'name':'Node Two'})['selected']=='Node Two'
    assert gateway.action('/api/refresh',{})['selected']=='Node Two'
    assert gateway.action('/api/test',{})['nodes'][0]['delay']>0
    saved=m.ACTIVE.read_bytes()
    with patch.object(m, "socks_ready", return_value=False), patch.object(m, "run_core") as start:
        try:
            gateway.subscribe("https://fixture.invalid/other", via_host=True)
        except m.Problem:
            pass
        else:
            raise AssertionError("unavailable host proxy was accepted")
        start.assert_not_called()
    assert m.ACTIVE.read_bytes()==saved
    assert gateway.state()['selected']=='Node Two'
    try:
        gateway.subscribe("http://127.0.0.1:18380/empty")
    except (m.Problem, OSError):
        pass
    else:
        raise AssertionError("empty subscription was accepted")
    assert m.ACTIVE.read_bytes()==saved
    state=gateway.state()
    assert state['selected']=='Node Two' and state['viaHost'] is False
    m.shutdown(proc)
    gateway=m.Gateway(secret)
    proc=m.run_core(m.HOME,m.config(secret,gateway.sub))
    gateway.core.wait(proc,10)
    assert gateway.state()['selected']=='Node Two'
    assert gateway.state()['independent'] and 'HOST' not in gateway.core.api('/proxies/' + m.GROUP)['all']
    print("PASS: host mode, subscription, AUTO, selection, refresh, latency test, invalid replacement, restart")
finally:
    m.shutdown(proc)
    server.shutdown()
