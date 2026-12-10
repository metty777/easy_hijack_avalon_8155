#!/usr/bin/env python3
"""make_install.py —— 从模板生成 install.sh（本地自测/手工装机用）。

桌面端（M4）会用 Go 做同样的事；这个脚本保证在没有桌面端时也能出包自测。

用法：
  python3 tools/make_install.py --base http://192.168.1.10:8090 \
      --apk dist/AvalonLite-1.0-code100.apk [--out dist/install.sh]
"""
import argparse
import hashlib
import os
import subprocess
import sys
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
TEMPLATE = ROOT / "tools" / "install.sh.tmpl"
SDK = Path(os.environ.get("ANDROID_SDK_ROOT") or os.environ.get("ANDROID_HOME")
           or "/opt/homebrew/share/android-commandlinetools")


def version_code(apk: Path) -> str:
    aapt = SDK / "build-tools" / "34.0.0" / "aapt"
    if aapt.is_file():
        out = subprocess.run([str(aapt), "dump", "badging", str(apk)],
                             capture_output=True, text=True).stdout
        for line in out.splitlines():
            if line.startswith("package:"):
                for token in line.split():
                    if token.startswith("versionCode="):
                        return token.split("=", 1)[1].strip("'")
    raise SystemExit("拿不到 versionCode：请设置 ANDROID_SDK_ROOT 以使用 aapt")


def bundled_shafa(apk: Path):
    """从助手 APK 里取随包内置的沙发管家：返回 (名字, 字节数, sha256)。"""
    try:
        with zipfile.ZipFile(apk) as bundle:
            for info in bundle.infolist():
                name = info.filename
                if not name.startswith("assets/bundled-apks/") or not name.lower().endswith(".apk"):
                    continue
                data = bundle.read(info)
                base = os.path.basename(name)
                return base, len(data), hashlib.sha256(data).hexdigest()
    except (zipfile.BadZipFile, KeyError, OSError):
        pass
    return "", 0, ""


def sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            digest.update(chunk)
    return digest.hexdigest()


def main() -> None:
    ap = argparse.ArgumentParser(description="生成 install.sh")
    ap.add_argument("--base", required=True, help="车机能访问到的电脑地址，如 http://192.168.1.10:8090")
    ap.add_argument("--apk", required=True, help="APK 路径（相对仓库根或绝对）")
    ap.add_argument("--out", help="输出路径，默认 dist/install.sh")
    a = ap.parse_args()

    apk = Path(a.apk)
    if not apk.is_absolute():
        apk = ROOT / apk
    if not apk.is_file():
        raise SystemExit("APK 不存在：%s" % apk)

    template = TEMPLATE.read_text(encoding="utf-8")
    shafa_name, shafa_size, shafa_sha = bundled_shafa(apk)
    values = {
        "__BASE__": a.base.rstrip("/"),
        "__APK__": apk.name,
        "__SZ__": str(apk.stat().st_size),
        "__SHA__": sha256(apk),
        "__VC__": version_code(apk),
        "__SHAFA__": shafa_name,
        "__SHAFA_SZ__": str(shafa_size),
        "__SHAFA_SHA__": shafa_sha,
    }
    for key, value in values.items():
        template = template.replace(key, value)

    out = Path(a.out) if a.out else ROOT / "dist" / "install.sh"
    if not out.is_absolute():
        out = ROOT / out
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text(template, encoding="utf-8")
    out.chmod(0o755)

    print("APK    : %s (%d B, vc=%s)" % (apk.name, apk.stat().st_size, values["__VC__"]))
    print("SHA256 : %s" % values["__SHA__"])
    print("BASE   : %s" % values["__BASE__"])
    print("沙发管家: %s (%s B)" % (values["__SHAFA__"] or "未内置", values["__SHAFA_SZ__"]))
    print("install: %s" % out)
    print()
    print("车机控制台两条命令：")
    print("  curl -m 900 -o /sdcard/install.sh %s/install.sh" % values["__BASE__"])
    print("  sh /sdcard/install.sh   # 注意：白纸车可能没有 /sdcard/c2，别下到那里去")


if __name__ == "__main__":
    main()
