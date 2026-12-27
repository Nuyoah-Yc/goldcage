"""为支持自定义数据目录的软件和查询工具生成硬件快照。"""

import json
import sys
import tempfile
from pathlib import Path
from struct import pack


def mask(bits: int) -> str:
    # Linux CPU 掩码每 32 位分组，高位在前。
    highest = (bits.bit_length() - 1) // 32 * 32
    return ",".join(f"{bits >> shift & 0xffffffff:08x}" for shift in range(highest, -1, -32)) + "\n"


def write_cpu(root: Path, hardware: dict) -> None:
    cores = hardware["cpuCores"]
    threads = hardware["threadsPerCore"]
    if not (1 <= cores <= 256 and threads in (1, 2)):
        raise ValueError("CPU 核心数或每核线程数无效")
    count = hardware.get("logicalProcessors", cores * threads)
    if not cores <= count <= cores * threads:
        raise ValueError("逻辑处理器数量无效")
    # 混合架构只在部分核心上启用双线程。先排列双线程核心，再排列单线程核心。
    pairs = count - cores
    cpus = root / "sys/devices/system/cpu"
    cpus.mkdir(parents=True)
    for name in ("possible", "present", "online"):
        (cpus / name).write_text(f"0-{count - 1}\n")
    (root / "proc").mkdir()
    package = mask((1 << count) - 1)
    with (root / "proc/cpuinfo").open("w", encoding="utf-8") as info:
        for cpu in range(count):
            dual = cpu < 2 * pairs
            core = cpu // 2 if dual else cpu - pairs
            info.write(
                f"processor\t: {cpu}\nmodel name\t: {hardware['cpuModel']}\n"
                f"physical id\t: 0\ncore id\t\t: {core}\ncpu cores\t: {cores}\nsiblings\t: {count}\n\n"
            )
            topology = cpus / f"cpu{cpu}/topology"
            topology.mkdir(parents=True)
            (topology / "core_id").write_text(f"{core}\n")
            (topology / "physical_package_id").write_text("0\n")
            siblings = mask(3 << (core * 2) if dual else 1 << cpu)
            cpu_list = f"{core * 2}-{core * 2 + 1}" if dual else str(cpu)
            for key in ("thread_siblings", "core_cpus"):
                (topology / key).write_text(siblings)
                (topology / f"{key}_list").write_text(cpu_list + "\n")
            for key in ("core_siblings", "package_cpus"):
                (topology / key).write_text(package)
                (topology / f"{key}_list").write_text(f"0-{count - 1}\n")


def write_disk(root: Path, hardware: dict) -> None:
    disk = root / "sys/block/sda"
    (disk / "device").mkdir(parents=True)
    (disk / "dev").write_text("8:0\n", encoding="ascii")
    # sysfs 的 size 以 512 字节扇区计，配置的单位是 GiB。
    sectors = hardware["diskSizeGb"] * (1024**3 // 512)
    (disk / "size").write_text(f"{sectors}\n", encoding="ascii")
    (disk / "device/model").write_text(hardware["diskModel"] + "\n", encoding="utf-8")
    if serial := hardware.get("diskSerial"):
        (disk / "device/serial").write_text(serial + "\n", encoding="utf-8")

    devices = root / "sys/dev/block"
    devices.mkdir(parents=True, exist_ok=True)
    (devices / "8:0").symlink_to("../../block/sda")
    block = root / "sys/class/block"
    block.mkdir(parents=True)
    (block / "sda").symlink_to("../../block/sda")
    # lsblk 在 --sysroot 的 dev/ 下读取普通属性文件，无需创建设备节点。
    (root / "dev").mkdir(exist_ok=True)
    (root / "dev/sda").write_text("DEVTYPE=disk\n", encoding="ascii")


def write_board(root: Path, hardware: dict) -> None:
    # 给 10-identity 的 DMI 覆盖层保留原始文本。dmidecode 只显示可打印的 ASCII 字符。
    dmi = root / "sys/class/dmi/id"
    dmi.mkdir(parents=True)
    virtual = root / "sys/devices/virtual/dmi"
    virtual.mkdir(parents=True)
    (virtual / "id").symlink_to("../../../class/dmi/id")
    for name, key in (("board_vendor", "boardVendor"), ("board_name", "boardName"), ("board_serial", "boardSerial")):
        (dmi / name).write_text((hardware.get(key) or "") + "\n", encoding="utf-8")

    # Type 2 的字符串索引从 1 开始，0 表示未指定。
    strings = [hardware["boardVendor"], hardware["boardName"]]
    serial = hardware.get("boardSerial")
    if serial:
        strings.append(serial)
    board = bytes((
        2, 15, 2, 0,                     # 类型、长度、句柄
        1, 2, 0, 3 if serial else 0, 0,  # 厂商、型号、版本、序列号、资产标签
        1, 0, 0xff, 0xff, 10, 0,         # 主板、无位置和机箱引用、Motherboard、无子项
    ))
    table = board + "\0".join(strings).encode("utf-8") + b"\0\0"
    table += pack("<BBH2x", 127, 4, 0xffff)  # End of Table

    # SMBIOS 3 入口占 24 字节，dmidecode 的快照格式把结构表放在文件偏移 0x20。
    entry = bytearray(pack("<5sx6BIQ", b"_SM3_", 24, 3, 0, 0, 1, 0, len(table), 0x20))
    entry[5] = -sum(entry) & 0xff
    (root / "smbios.bin").write_bytes(entry.ljust(0x20, b"\0") + table)


def build(config: Path, destination: Path) -> None:
    # 同一容器的配置不变，改动后后台会重建容器。避免重启时留下半份快照。
    if destination.is_dir():
        return
    hardware = json.loads(config.read_text(encoding="utf-8"))
    with tempfile.TemporaryDirectory(dir=destination.parent) as directory:
        root = Path(directory)
        write_cpu(root, hardware)
        # 只提供静态总容量，空闲量、缓存和负载不能从配置中得出。
        if hardware.get("memoryMb") is not None:
            (root / "proc/meminfo").write_text(f"MemTotal: {hardware['memoryMb'] * 1024} kB\n")
        write_disk(root, hardware)
        write_board(root, hardware)
        root.chmod(0o755)
        root.rename(destination)


if __name__ == "__main__":
    build(Path(sys.argv[1]), Path(sys.argv[2]))
