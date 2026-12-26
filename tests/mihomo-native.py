"""Run on Windows with python -B tests/mihomo-native.py. Never starts Mihomo or changes the network."""
import json
from pathlib import Path
import socket
import sys
import tempfile
import unittest
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "mihomo"))
import manager as m
import native

LOOPBACK = "127.0.0.1"
MISSING = "192.0.2.1"  # Reserved for documentation, never assigned.


class AdapterTests(unittest.TestCase):
    def setUp(self):
        self.addCleanup(setattr, m, "INTERFACE", None)

    def test_detects_a_real_adapter(self):
        found = native.find_adapter()
        if found is None:
            self.skipTest("no physical adapter with a default route")
        adapter = native.Adapter()
        self.assertEqual((m.INTERFACE, adapter.ip), found)
        self.assertTrue(adapter.connected())
        self.assertFalse(adapter.changed())

    def test_follows_network_changes(self):
        with patch.object(native, "find_adapter", return_value=("Ethernet", LOOPBACK)) as find, \
                patch.object(native.time, "monotonic", return_value=1000) as now:
            adapter = native.Adapter()
            self.assertEqual(m.INTERFACE, "Ethernet")
            now.return_value = 5000
            self.assertFalse(adapter.changed())
            self.assertEqual(find.call_count, 1)  # Connected: no further PowerShell calls.

            adapter.ip = MISSING
            find.return_value = None
            self.assertFalse(adapter.changed())
            self.assertEqual(m.INTERFACE, "Ethernet")  # Offline: keep the last adapter.
            now.return_value += 5
            self.assertFalse(adapter.changed())
            self.assertEqual(find.call_count, 2)

            now.return_value += 15
            find.return_value = ("Wi-Fi", LOOPBACK)
            self.assertTrue(adapter.changed())
            self.assertEqual(m.INTERFACE, "Wi-Fi")
            self.assertFalse(adapter.changed())

            adapter.ip = MISSING
            now.return_value += 15
            self.assertFalse(adapter.changed())  # Same adapter, new DHCP address.
            self.assertEqual(adapter.ip, LOOPBACK)

    def test_startup_problems_are_explained(self):
        with tempfile.TemporaryDirectory() as folder:
            (Path(folder) / ".env").write_text("MIHOMO_PANEL_PORT=\nMIHOMO_SECRET=" + "x" * 24, encoding="utf-8")
            with patch.object(native, "ROOT", Path(folder)):
                native.settings()  # 留空等于默认端口，不会报错。
        self.assertEqual(m.PANEL_PORT, 9091)
        with socket.socket() as taken:
            taken.bind((LOOPBACK, 0))
            port = taken.getsockname()[1]
            with patch.object(m, "PANEL_PORT", port), self.assertRaisesRegex(SystemExit, f"端口 {port} 已被其他程序占用"):
                native.preflight()

    def test_config(self):
        sub = {"url": "https://fixture.invalid/clash", "cache": "nodes-test.yaml"}
        for name in (None, "以太网"):
            for current, probe in ((None, False), (sub, False), (sub, True)):
                with self.subTest(interface=name, probe=probe):
                    m.INTERFACE = name
                    cfg = json.loads(json.dumps(m.config("x" * 24, current, probe)))
                    self.assertEqual(cfg.get("interface-name"), name)
                    servers = cfg["dns"]["proxy-server-nameserver"]
                    self.assertEqual(servers, ([m.LOCAL_DNS] if name else []) + m.BOOTSTRAP_DNS)
                    self.assertEqual(cfg["rules"], ["MATCH,GoldCage", "MATCH,REJECT"])

    def test_rebind_keeps_the_selected_node(self):
        calls = []

        def api(core, path, method="GET", data=None, timeout=6):
            calls.append((method, path, data))
            return {"now": "Node Two"}
        with patch.object(m.Core, "api", api), patch.object(m, "write_json"), \
                patch.object(m.Core, "wait_provider"):
            gateway = m.Gateway.__new__(m.Gateway)
            gateway.core = m.Core("x" * 24, 1)
            gateway.sub = {"url": "https://fixture.invalid/clash", "cache": "nodes-test.yaml"}
            m.INTERFACE = "Wi-Fi"
            gateway.rebind()
        reload, select = calls[1:]
        self.assertEqual(json.loads(reload[2]["payload"])["interface-name"], "Wi-Fi")
        self.assertEqual(select, ("PUT", "/proxies/" + m.GROUP, {"name": "Node Two"}))


if __name__ == "__main__":
    unittest.main()
