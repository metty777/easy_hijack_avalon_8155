#!/usr/bin/env python3
"""check_constants.py —— install.sh 与 APK 的常量对账（发布前必跑，红一项就停手）。

用法：python3 tools/check_constants.py [--apk dist/xxx.apk] [--script dist/install.sh]
退出码 0 = 全绿；1 = 有红项。
"""
import argparse
import hashlib
import os
import re
import subprocess
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SDK = Path(os.environ.get("ANDROID_SDK_ROOT") or os.environ.get("ANDROID_HOME")
           or "/opt/homebrew/share/android-commandlinetools")

ok_all = True


def check(name: str, ok: bool, detail: str = "") -> None:
    global ok_all
    if not ok:
        ok_all = False
    print("%s %-28s %s" % ("✓" if ok else "✗", name, detail))


def sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            digest.update(chunk)
    return digest.hexdigest()


def badging(apk: Path) -> dict:
    aapt = SDK / "build-tools" / "34.0.0" / "aapt"
    out = subprocess.run([str(aapt), "dump", "badging", str(apk)],
                         capture_output=True, text=True).stdout
    info = {"permissions": []}
    for line in out.splitlines():
        if line.startswith("package:"):
            for token in line.split():
                if token.startswith("versionCode="):
                    info["vc"] = token.split("=", 1)[1].strip("'")
                if token.startswith("name="):
                    info["pkg"] = token.split("=", 1)[1].strip("'")
        elif line.startswith("targetSdkVersion:"):
            info["target"] = line.split(":", 1)[1].strip().strip("'")
        elif line.startswith("uses-permission:"):
            m = re.search(r"name='([^']+)'", line)
            if m:
                info["permissions"].append(m.group(1))
    return info


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--apk", default=None, help="默认取 dist/ 里最新的 AvalonLite-*.apk")
    ap.add_argument("--script", default="dist/install.sh")
    a = ap.parse_args()

    if a.apk:
        apk = Path(a.apk) if Path(a.apk).is_absolute() else ROOT / a.apk
    else:
        candidates = sorted((ROOT / "dist").glob("AvalonLite-*.apk"), key=lambda p: p.stat().st_mtime)
        if not candidates:
            raise SystemExit("dist/ 里没有 AvalonLite-*.apk")
        apk = candidates[-1]
    script = Path(a.script) if Path(a.script).is_absolute() else ROOT / a.script
    if not apk.is_file():
        raise SystemExit("APK 不存在：%s" % apk)
    if not script.is_file():
        raise SystemExit("install.sh 不存在：%s" % script)

    text = script.read_text(encoding="utf-8")
    info = badging(apk)

    def field(name: str) -> str:
        m = re.search(r'^%s="?([^"\n]*)"?\s*$' % name, text, re.M)
        return m.group(1).strip() if m else ""

    # 1-3 三组常量对账
    check("EXPECT_SIZE", field("SZ") == str(apk.stat().st_size),
          "%s vs %d" % (field("SZ"), apk.stat().st_size))
    check("EXPECT_SHA", field("SHA").lower() == sha256(apk),
          "%s… vs %s…" % (field("SHA")[:12], sha256(apk)[:12]))
    check("EXPECT_VC", field("VC") == info.get("vc"),
          "%s vs %s" % (field("VC"), info.get("vc")))

    # 4 落地文件名一致
    check("APK_NAME", field("APK") == apk.name, "%s vs %s" % (field("APK"), apk.name))

    # 5 包名一致（车上身份铁律）
    check("PKG", field("PKG") == "com.autoai.appstore" == info.get("pkg"),
          "%s / %s" % (field("PKG"), info.get("pkg")))

    # 6 targetSdk 锁 22（本方案铁律）
    check("targetSdk==22", info.get("target") == "22", "target=%s" % info.get("target"))

    # 7 权限恰好 7 项、且不含被删掉的危险项
    banned = {"android.permission.QUERY_ALL_PACKAGES", "android.permission.REQUEST_INSTALL_PACKAGES",
              "android.permission.INTERNET", "android.permission.ACCESS_NETWORK_STATE"}
    leaked = banned & set(info["permissions"])
    check("perms=7", len(info["permissions"]) == 7, "实际 %d 项" % len(info["permissions"]))
    check("no-banned-perm", not leaked, "泄漏：%s" % ", ".join(sorted(leaked)) if leaked else "")

    # 8 BASE 不能是回环地址（车机连不上）
    base = field("BASE")
    loopback = any(h in base for h in ("127.0.0.1", "localhost", "0.0.0.0"))
    check("BASE 非回环", not loopback, base)

    # 9 下载路径走 /f/（服务端协议）
    check("URL 用 /f/", "/f/" in text and "$APK" in text, "")

    # 10 不用 && / ||（控制台一条命令一个进程，本项目硬规则）
    has_and = "&&" in text
    check("no &&", not has_and, "出现 && " if has_and else "")

    # 11 行尾 LF
    check("LF only", "\r" not in text, "")

    # 12 有 shebang 且会 cat 日志
    check("shebang+cat", text.startswith("#!/system/bin/sh") and 'cat "$L"' in text, "")

    # 13 随包内置沙发管家：APK 里要有，install.sh 里要带上它的 sha
    import zipfile
    bundled = []
    try:
        with zipfile.ZipFile(apk) as bundle:
            bundled = [n for n in bundle.namelist()
                       if n.startswith("assets/bundled-apks/") and n.lower().endswith(".apk")]
    except zipfile.BadZipFile:
        pass
    check("内置沙发管家", len(bundled) == 1, ", ".join(bundled) or "APK 里没有 assets/bundled-apks/*.apk")
    shafa_line = [ln for ln in text.splitlines() if ln.startswith("SHAFA_SHA=")]
    shafa_ok = False
    if bundled and shafa_line:
        with zipfile.ZipFile(apk) as bundle:
            data = bundle.read(bundled[0])
        digest = hashlib.sha256(data).hexdigest()
        shafa_ok = shafa_line[0].split("=", 1)[1].strip().strip('"') == digest
    check("SHAFA 常量", shafa_ok, shafa_line[0] if shafa_line else "install.sh 缺 SHAFA_SHA")

    print()
    print("✓ 全部通过" if ok_all else "✗ 有红项，按上面逐条排查")
    raise SystemExit(0 if ok_all else 1)


if __name__ == "__main__":
    main()
