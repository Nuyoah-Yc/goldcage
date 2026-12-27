"""python3 -B tools/hardware/test_collect.py。只读取临时目录里的模拟硬件。"""

import io
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

import collect


class LinuxHardwareTests(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.root = Path(directory.name)
        self.write("proc/cpuinfo", "\n\n".join(
            f"processor: {i}\nmodel name: Example CPU\nphysical id: 0\ncore id: {i // 2}\nSerial: do-not-copy"
            for i in range(4)))
        self.disks = [
            dict(type="disk", rm=True, model="Removable", size=2**32),
            dict(type="disk", rm=False, model="Fixed", size=2**36),
            dict(type="disk", rm=False, model="System", size=str(2**39), serial="do-not-copy",
                 children=[{"type": "part", "children": [{"maj:min": "253:0", "type": "lvm"}]}]),
        ]

    def write(self, path, value):
        dest = self.root / path
        dest.parent.mkdir(parents=True, exist_ok=True)
        dest.write_bytes(value if isinstance(value, bytes) else value.encode())

    def test_topology_and_disk_choices(self):
        data = collect.collect(self.root, self.disks, "253:0")
        self.assertEqual(data, dict(cpuModel="Example CPU", cpuCores=2, threadsPerCore=2,
                                    diskModel="System", diskSizeGb=512, boardVendor="Unknown", boardName="Unknown"))
        self.assertEqual(collect.system_disk(self.disks, "0:0"), dict(diskModel="Fixed", diskSizeGb=64))
        for i, siblings in enumerate(("0-1", "0-1", "2", "3")):
            self.write(f"sys/devices/system/cpu/cpu{i}/topology/thread_siblings_list", siblings)
        self.assertEqual(collect.processor(self.root),
                         dict(cpuModel="Example CPU", cpuCores=3, threadsPerCore=2, logicalProcessors=4))

    def test_skip_unusable_disks_only_when_root_is_unknown(self):
        tiny = {"type": "disk", "rm": False, "size": 374251520, "maj:min": "8:0"}
        disks = [tiny, *self.disks]
        self.assertEqual(collect.system_disk(disks, "0:42"), dict(diskModel="Fixed", diskSizeGb=64))
        with self.assertRaises(ValueError):
            collect.system_disk(disks, "8:0")

    def test_models_do_not_include_identifiers(self):
        self.write("sys/class/dmi/id/board_vendor", "测试厂商")
        self.write("sys/class/dmi/id/board_name", "B" * 200)
        self.write("sys/class/dmi/id/board_serial", "do-not-copy")
        self.write("proc/meminfo", "MemTotal:   8388608 kB\n")
        for num, subtype in enumerate(("020000", "030000")):
            device = f"sys/bus/pci/devices/{num}"
            self.write(f"{device}/class", "0x" + subtype)
            self.write(f"{device}/vendor", "0xabcd")
            self.write(f"{device}/device", f"0x123{num}")
        self.write("usr/share/misc/pci.ids", "abcd  Example\n\t1230  Example LAN\n\t1231  Example GPU\n")
        monitor = "sys/class/drm/card0-HDMI-A-1"
        self.write(f"{monitor}/status", "connected")
        self.write(f"{monitor}/modes", "1920x1080\n1280x720")
        self.write(f"{monitor}/edid", bytes(54) + b"\0\0\0\xff\0do-not-copy  " + b"\0\0\0\xfc\0Example Panel")
        data = collect.collect(self.root, self.disks, "253:0")
        self.assertNotIn("do-not-copy", str(data))
        self.assertEqual(data["memoryMb"], 8192)
        self.assertEqual(data["boardVendor"], "测试厂商")
        self.assertEqual(data["boardName"], "B" * 128)
        self.assertEqual(data["networkAdapters"], ["Example LAN"])
        self.assertEqual(data["gpuModels"], ["Example GPU"])
        self.assertEqual(data["monitors"], ["Example Panel (1920x1080)"])

    def test_missing_or_invalid_numbers_are_rejected(self):
        self.write("proc/cpuinfo", "processor: 0\nmodel name: Unknown\n")
        with self.assertRaises(ValueError):
            collect.processor(self.root)
        for size in (None, 0, 2**51):
            with self.assertRaises(ValueError):
                collect.system_disk([dict(type="disk", rm=False, size=size)], "0:0")

    def test_output_uses_utf8_and_never_overwrites(self):
        target = self.root / "hardware.json"
        data = {"cpuModel": "示例"}
        stdout = io.TextIOWrapper(io.BytesIO())
        with patch.object(collect, "linux_hardware", return_value=data), patch("sys.stdout", stdout):
            with patch("sys.argv", ["collect.py"]):
                collect.main()
                self.assertIn("示例".encode(), stdout.buffer.getvalue())
            with patch("sys.argv", ["collect.py", "--output", str(target)]):
                collect.main()
                self.assertEqual(json.loads(target.read_bytes()), data)
                target.write_bytes(b"keep")
                with self.assertRaises(SystemExit), patch("sys.stderr", io.StringIO()):
                    collect.main()
                self.assertEqual(target.read_bytes(), b"keep")


if __name__ == "__main__":
    unittest.main()
