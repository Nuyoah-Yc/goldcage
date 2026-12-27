#!/bin/bash
# bash tests/desktop-hardware.sh [桌面镜像]，无需运行桌面或挂载宿主机目录。
set -euo pipefail
MSYS_NO_PATHCONV=1 docker run --rm --network none --entrypoint /bin/bash --pull never \
  --read-only --tmpfs /run:nodev,nosuid,mode=0755 --tmpfs /etc/goldcage:nodev,nosuid,mode=0755 \
  -i "${1:-goldcage-desktop:3}" -s <<'TEST'
set -euo pipefail
export LC_ALL=C
umask 022

# 没有配置时不接管查询命令。交互式 Bash 在无终端时会给出作业控制提示。
runuser -u abc -- bash -ic '
  for name in lscpu lsblk dmidecode; do
    if alias "$name" &>/dev/null; then exit 1; fi
  done
' </dev/null 2>/dev/null
if runuser -u abc -- box-hardware --json </dev/null >/dev/null 2>&1; then exit 1; fi
if runuser -u abc -- box-hardware run true </dev/null >/dev/null 2>&1; then exit 1; fi

cat > /etc/goldcage/hardware.json <<'JSON'
{
  "cpuModel":"ACME CPU 6500", "cpuCores":18, "threadsPerCore":2,
  "diskModel":"ACME SSD Pro", "diskSizeGb":1025, "diskSerial":"SSD-123",
  "boardVendor":"ACME Systems", "boardName":"ACME Z900", "boardSerial":"BOARD-001",
  "memoryMb":16384, "networkAdapters":["Ethernet","Wi-Fi"], "gpuModels":["Integrated"], "monitors":["Panel 1920x1080"]
}
JSON
/usr/bin/python3 -I -B /usr/local/lib/goldcage/hardware.py /etc/goldcage/hardware.json /run/goldcage-hardware

runuser -u abc -- /usr/bin/python3 -I - <<'PY'
import json
import os
from pathlib import Path
import subprocess

assert os.getuid() != 0
config = json.loads(Path("/etc/goldcage/hardware.json").read_text())
assert json.loads(subprocess.check_output(["box-hardware", "--json"])) == config
assert subprocess.check_output(["box-hardware", "networkAdapters"], text=True).splitlines() == config["networkAdapters"]
assert subprocess.check_output(["box-hardware", "logicalProcessors"], text=True).strip() == "36"
summary = subprocess.check_output(["box-hardware"], text=True)
assert all(value in summary for value in ("16384 MiB", "Wi-Fi", "Panel 1920x1080", "Integrated"))

def query(command):
    args = command.split()
    output = subprocess.check_output(["box-hardware", *args], text=True)
    shell = subprocess.run(["bash", "-ic", f"alias {args[0]} >/dev/null && {command}"],
                           text=True, capture_output=True)
    assert shell.returncode == 0 and shell.stdout == output, (command, shell.stderr, shell.stdout)
    return output

cpu = {item["field"]: item["data"] for item in json.loads(query("lscpu -J"))["lscpu"]}
assert cpu["Model name:"] == config["cpuModel"] and cpu["CPU(s):"] == "36", cpu
assert cpu["Thread(s) per core:"] == "2" and cpu["Core(s) per socket:"] == "18", cpu
disks = json.loads(query("lsblk -dbJ -o NAME,MODEL,SIZE,SERIAL,TYPE"))["blockdevices"]
assert disks == [{"name": "sda", "model": config["diskModel"], "type": "disk",
                  "size": config["diskSizeGb"] * 1024**3, "serial": config["diskSerial"]}], disks
board = query("dmidecode -t baseboard")
for key in ("boardVendor", "boardName", "boardSerial"):
    assert config[key] in board, board
PY

# 普通进程直接读文件，不依赖交互式别名。带空格和特殊字符的参数要原样传递。
runuser -u abc -- box-hardware run /usr/bin/python3 -I -B - 'ab $(exit 7)' <<'PY'
import json
import os
from pathlib import Path
import sys

assert sys.argv[1:] == ["ab $(exit 7)"]
config = Path(os.environ["GOLDCAGE_HARDWARE_FILE"])
root = Path(os.environ["GOLDCAGE_HARDWARE_ROOT"])
proc = Path(os.environ["HOST_PROC"])
devices = Path(os.environ["HOST_SYS"])
assert proc == root / "proc" and devices == root / "sys"
assert os.environ["HWLOC_FSROOT"] == str(root)
assert not any(os.access(p, os.W_OK) for p in [root, config, *root.rglob("*")])
data = json.loads(config.read_text())
assert (proc / "meminfo").read_text().strip() == f'MemTotal: {data["memoryMb"] * 1024} kB'
assert (proc / "cpuinfo").read_text().count(data["cpuModel"]) == 36
assert (devices / "devices/system/cpu/cpu33/topology/core_cpus_list").read_text().strip() == "32-33"
assert (devices / "devices/virtual/dmi/id/board_name").read_text().strip() == data["boardName"]
assert (devices / "class/block/sda/device/model").read_text().strip() == data["diskModel"]
PY
if runuser -u abc -- box-hardware run </dev/null >/dev/null 2>&1; then exit 1; fi
runuser -u abc -- box-hardware run /usr/bin/node -e '
  const hw = require(process.env.GOLDCAGE_HARDWARE_FILE)
  if (hw.monitors[0] !== "Panel 1920x1080" || hw.gpuModels[0] !== "Integrated" ||
      hw.networkAdapters[1] !== "Wi-Fi") process.exit(1)
'

# 混合架构的单线程核心不能有不存在的同胞线程，未采集的内存不能回填宿主数据。
cat > /etc/goldcage/hybrid.json <<'JSON'
{"cpuModel":"Hybrid","cpuCores":4,"threadsPerCore":2,"logicalProcessors":6,
 "diskModel":"System SSD","diskSizeGb":128,"boardVendor":"Lab","boardName":"Board"}
JSON
/usr/bin/python3 -I -B /usr/local/lib/goldcage/hardware.py /etc/goldcage/hybrid.json /run/hybrid
test ! -e /run/hybrid/proc/meminfo
test "$(grep -c '^processor' /run/hybrid/proc/cpuinfo)" = 6
test "$(cat /run/hybrid/sys/devices/system/cpu/cpu2/topology/thread_siblings_list)" = '2-3'
test "$(cat /run/hybrid/sys/devices/system/cpu/cpu5/topology/core_cpus_list)" = '5'
test ! -e /run/hybrid/sys/devices/system/cpu/cpu6
echo "硬件配置、普通程序直接读取、硬件快照和交互式 Bash 查询测试通过。"
TEST
