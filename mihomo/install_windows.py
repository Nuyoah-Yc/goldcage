"""Install the pinned Windows x64 Mihomo and MetaCubeXD locally with Python 3.13+."""
import argparse
import hashlib
from pathlib import Path
import shutil
import sys
import tarfile
import tempfile
from urllib.request import urlopen
import zipfile


ROOT = Path(__file__).resolve().parents[1] / ".runtime" / "mihomo"
CORE_URL = "https://github.com/MetaCubeX/mihomo/releases/download/v1.19.35/mihomo-windows-amd64-v1.19.35.zip"
ZIP_SHA256 = "802bfedf75c9ae55dbf8140941467dffb38750e802a2332dc3f6ad66fc436a18"
EXE_SHA256 = "ae3ac5ffb692123e0ab06a0a2620a73381d945a5222ed9c3a843038e0c203db0"
UI_URL = "https://github.com/MetaCubeX/metacubexd/releases/download/v1.281.1/compressed-dist.tgz"
UI_SHA256 = "fc9da9bdeebfad817584379cb955d38188417a961e3ba2f0a345de1cdf9b0b1e"
UI_CONFIG = 'window.__METACUBEXD_CONFIG__ = { defaultBackendURL: window.location.origin, githubToken: "" };\n'


def sha256(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def get_archive(url, target, expected, local=None):
    # Verify a private copy so the file being extracted cannot change under us.
    with (local.open("rb") if local else urlopen(url, timeout=90)) as src, target.open("xb") as dst:
        shutil.copyfileobj(src, dst)
    if sha256(target) != expected:
        raise SystemExit(f"{target.name} 的 SHA-256 校验失败，已取消解压。")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--dashboard-archive", type=Path, help="使用本地 MetaCubeXD 压缩包（.tgz）")
    args = parser.parse_args()
    if sys.version_info < (3, 13):
        parser.error("请使用 Python 3.13 或更高版本。")

    ROOT.mkdir(mode=0o700, parents=True, exist_ok=True)
    data = ROOT / "data"
    data.mkdir(mode=0o700, exist_ok=True)
    exe = ROOT / "mihomo.exe"
    dashboard = data / "dashboard"
    with tempfile.TemporaryDirectory(dir=ROOT) as tmp:
        work = Path(tmp)
        if not exe.is_file() or sha256(exe) != EXE_SHA256:
            archive = work / "mihomo.zip"
            get_archive(CORE_URL, archive, ZIP_SHA256)
            candidate = work / "mihomo.exe"
            with zipfile.ZipFile(archive) as package:
                with package.open("mihomo-windows-amd64.exe") as src, candidate.open("xb") as dst:
                    shutil.copyfileobj(src, dst)
            if sha256(candidate) != EXE_SHA256:
                raise SystemExit("mihomo.exe 的 SHA-256 校验失败，未替换内核。")
            candidate.replace(exe)

        if not dashboard.exists():
            archive = work / "metacubexd.tgz"
            get_archive(UI_URL, archive, UI_SHA256, args.dashboard_archive)
            candidate = work / "dashboard"
            candidate.mkdir(mode=0o700)
            with tarfile.open(archive, "r:gz") as package:
                package.extractall(candidate, filter="data")
            index = candidate / "index.html"
            if not index.is_file() or not index.stat().st_size:
                raise SystemExit("MetaCubeXD 压缩包缺少有效的 index.html。")
            (candidate / "config.js").write_text(UI_CONFIG, encoding="utf-8", newline="\n")
            candidate.rename(dashboard)
        elif not (dashboard / "index.html").is_file():
            raise SystemExit("已有 dashboard 缺少 index.html，已保留原目录，请检查。")

    print(f"Mihomo 与 MetaCubeXD 已就绪：{ROOT}")


if __name__ == "__main__":
    main()
