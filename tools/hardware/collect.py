"""在 Linux 本机运行 python3 tools/hardware/collect.py [--output hardware.json]。"""

import argparse
import json
import os
from pathlib import Path
import re
import subprocess
import sys


def read(path):
    try:
        return path.read_text(encoding="utf-8", errors="replace").strip()
    except OSError:
        return ""


def model(value):
    value = re.sub(r"[\x00-\x1f\x7f-\x9f]", " ", value or "").strip()
    # 后台按 UTF-16 计数。
    return value.encode("utf-16-le")[:256].decode("utf-16-le", errors="ignore").strip() or "Unknown"


def processor(root):
    cores = set()
    logical = 0
    name = ""
    for block in re.split(r"\n\s*\n", read(root / "proc/cpuinfo")):
        fields = {k.strip(): v.strip() for k, _, v in (line.partition(":") for line in block.splitlines())
                  if k.strip() in ("processor", "model name", "physical id", "core id", "Processor")}
        name = name or fields.get("model name") or fields.get("Processor")
        cpu = fields.get("processor", "")
        if not cpu.isdecimal():
            continue
        logical += 1
        topology = root / f"sys/devices/system/cpu/cpu{cpu}/topology"
        # 相同的线程列表表示同一物理核，跨插槽也能区分。
        siblings = read(topology / "thread_siblings_list")
        if siblings:
            cores.add(siblings)
        elif "core id" in fields:
            cores.add((fields.get("physical id"), fields["core id"]))
        else:
            raise ValueError("无法读取 CPU 物理核心拓扑")
    count = len(cores)
    if not 1 <= count <= 256 or not count <= logical <= count * 2:
        raise ValueError("无法取得有效 CPU 核心数或线程数")
    result = dict(cpuModel=model(name), cpuCores=count, threadsPerCore=1 if count == logical else 2)
    if logical % count:
        result["logicalProcessors"] = logical
    return result


def system_disk(devices, root_device):
    def contains_root(item):
        return item.get("maj:min") == root_device or any(contains_root(child) for child in item.get("children", []))

    def size_gib(item):
        return (int(item.get("size") or 0) + 2**29) // 2**30

    disks = [d for d in devices if d.get("type") == "disk" and not d.get("kname", "").startswith(("zram", "ram"))]
    disk = next((d for d in disks if contains_root(d)), None)
    if disk is None:
        # 叠加文件系统可能找不到根设备，跳过容量不符合配置要求的小型辅助盘。
        disk = next((d for d in disks if d.get("rm") in (False, "0") and 1 <= size_gib(d) <= 1_048_576), None)
    if not disk:
        raise ValueError("找不到系统盘或容量有效的固定硬盘")
    size = size_gib(disk)
    if not 1 <= size <= 1_048_576:
        raise ValueError("无法取得有效硬盘容量")
    return dict(diskModel=model(disk.get("model")), diskSizeGb=size)


def pci_models(root):
    # 只查询 PCI 网卡和显示控制器，不读网络接口名、地址或设备序列号。
    devices = []
    for path in sorted((root / "sys/bus/pci/devices").glob("*")):
        category = {"0x02": "networkAdapters", "0x03": "gpuModels"}.get(read(path / "class")[:4])
        if category:
            devices.append((category, read(path / "vendor")[2:], read(path / "device")[2:]))
    if not devices:
        return {}
    names = {}
    wanted = {(v, d) for _, v, d in devices}
    for db in ("hwdata", "misc", "pciutils"):
        data = read(root / f"usr/share/{db}/pci.ids")
        if not data:
            continue
        vendor = ""
        for line in data.splitlines():
            if re.match(r"^[0-9a-f]{4}  ", line):
                vendor = line[:4]
            elif line.startswith("\t") and (vendor, line[1:5]) in wanted:
                names[vendor, line[1:5]] = model(line[5:])
        break
    result = {}
    for category, vendor, device in devices:
        items = result.setdefault(category, [])
        if len(items) < 16:
            items.append(names.get((vendor, device), "Unknown"))
    return result


def monitor_name(path):
    # EDID 基础块的四个描述符中仅读取型号 (0xfc)，跳过序列号描述符和头部。
    try:
        with path.open("rb", buffering=0) as edid:
            for offset in (54, 72, 90, 108):
                edid.seek(offset)
                if edid.read(5) == b"\x00\x00\x00\xfc\x00":
                    return model(edid.read(13).decode("ascii", errors="replace"))
    except OSError:
        pass
    return "Unknown"


def collect(root, devices, root_device):
    data = processor(root)
    data.update(system_disk(devices, root_device))
    dmi = root / "sys/class/dmi/id"
    data["boardVendor"] = model(read(dmi / "board_vendor"))
    data["boardName"] = model(read(dmi / "board_name"))
    memory = re.search(r"^MemTotal:\s+(\d+)\s+kB", read(root / "proc/meminfo"), re.M)
    if memory:
        data["memoryMb"] = int(memory[1]) // 1024
        if not 1 <= data["memoryMb"] <= 2**31 - 1:
            raise ValueError("无法取得有效内存容量")
    data.update(pci_models(root))
    monitors = []
    for path in sorted((root / "sys/class/drm").glob("card*-*")):
        if read(path / "status") == "connected":
            name = monitor_name(path / "edid")
            mode = read(path / "modes").partition("\n")[0]
            monitors.append(f"{name} ({mode})" if re.fullmatch(r"\d{1,5}x\d{1,5}", mode) else name)
            if len(monitors) == 16:
                break
    if monitors:
        data["monitors"] = monitors
    return data


def linux_hardware():
    if not sys.platform.startswith("linux"):
        raise ValueError("请在 Linux 主机上运行此工具")
    root_device = os.stat("/").st_dev
    disks = subprocess.run(
        ["lsblk", "--json", "--bytes", "--tree", "--output", "KNAME,TYPE,MAJ:MIN,SIZE,RM,MODEL"],
        check=True, capture_output=True, timeout=15,
    )
    return collect(Path("/"), json.loads(disks.stdout)["blockdevices"],
                   f"{os.major(root_device)}:{os.minor(root_device)}")


def main():
    parser = argparse.ArgumentParser(description="采集本机 Linux 硬件型号和规格，输出 GoldCage 硬件配置")
    parser.add_argument("--output", type=Path, help="写入新文件，默认输出到终端")
    args = parser.parse_args()
    try:
        raw = (json.dumps(linux_hardware(), ensure_ascii=False, indent=2) + "\n").encode("utf-8")
        if args.output:
            with args.output.open("xb") as output:
                output.write(raw)
        else:
            sys.stdout.buffer.write(raw)
    except FileExistsError:
        parser.error("目标文件已存在，请另选文件名")
    except (OSError, ValueError, subprocess.SubprocessError) as exc:
        parser.error(str(exc))


if __name__ == "__main__":
    main()
