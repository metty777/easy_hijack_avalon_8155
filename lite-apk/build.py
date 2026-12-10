#!/usr/bin/env python3
"""Build and sign the Avalon Lite APK with the local Android SDK.

链路与完整版一致：aapt2 compile/link → javac（--release 8）→ d8（--min-api 22）
                → zipalign → apksigner。不用 Gradle。
签名必须是 probe.jks（与完整版同钥），否则车上覆盖安装报 INSTALL_FAILED_UPDATE_INCOMPATIBLE。
"""
import os
import re
import shutil
import subprocess
import sys
import tempfile
import zipfile
from pathlib import Path

root = Path(__file__).resolve().parent                      # lite-apk/
repo = root.parent if (root.parent / ".git").is_dir() else root
dist = repo / "dist"
if not dist.is_dir():
    dist.mkdir()

# assets 白名单：名单外的目录 aapt2 -A 会静默丢包，故下面有防呆打印。
# 注意：assets/bundled-apks/ 里放的是沙发管家（第三方安装包）——它会跟着 APK 一起发布。
# 如果不想让它进公开仓库，把该目录从 ASSET_DIRS 摘掉、并在 .gitignore 里挡住即可
# （install.sh 的沙发段是条件式的，没有就会明写 SHAFA_SKIP）。
ASSET_DIRS = ("orbs", "scripts", "bundled-apks")

sdk = Path(os.environ.get("ANDROID_SDK_ROOT") or os.environ.get("ANDROID_HOME")
           or "/opt/homebrew/share/android-commandlinetools")
tools = sdk / "build-tools" / "34.0.0"
android = sdk / "platforms" / "android-34" / "android.jar"

# javac 入口（其余类由 -sourcepath 的隐式编译闭包带进来）
ENTRIES = [
    "cn/metty/avalon/MainActivity",
    "cn/metty/avalon/OverlayService",
    "cn/metty/avalon/AutoService",
    "cn/metty/avalon/StartupReceiver",
    "cn/metty/avalon/RebindReceiver",
    # 语音显式组件名入口（缺它语音「打开应用商店」没反应）
    "com/autoai/appstore/home/ui/MainActivity",
]


def run(*args):
    subprocess.run([str(a) for a in args], check=True)


def shared_project_dir():
    common = subprocess.run(
        ["git", "-C", str(root), "rev-parse", "--path-format=absolute", "--git-common-dir"],
        capture_output=True, text=True, check=False)
    return Path(common.stdout.strip()).parent.parent if common.returncode == 0 else root.parent


def signing_key():
    key_file = os.environ.get("AVALON_SIGNING_KEY")
    pass_word = os.environ.get("AVALON_SIGNING_PASS")
    alias = os.environ.get("AVALON_SIGNING_ALIAS") or "probe"
    if key_file:
        if not pass_word:
            raise ValueError("Provide AVALON_SIGNING_PASS together with AVALON_SIGNING_KEY.")
        return Path(key_file), pass_word, alias
    for candidate in (repo.parent / "android_gateway" / "probe.jks",
                      shared_project_dir() / "android_gateway" / "probe.jks"):
        if candidate.is_file():
            if not pass_word:
                raise SystemExit("需要 AVALON_SIGNING_PASS（仓库不再内置任何默认口令）；"
                                 "本地调试可 export AVALON_SIGNING_PASS=…")
            return candidate, pass_word, alias
    raise FileNotFoundError("probe.jks（找不到就去设置 AVALON_SIGNING_KEY / AVALON_SIGNING_PASS）")


if not android.is_file():
    raise FileNotFoundError(android)

manifest = (root / "AndroidManifest.xml").read_text(encoding="utf-8")
version_code = re.search(r'android:versionCode="(\d+)"', manifest).group(1)

with tempfile.TemporaryDirectory(dir=dist, prefix=".build-") as temp:
    work = Path(temp)
    classes = work / "classes"
    classes.mkdir()
    payload = work / "assets"
    payload.mkdir()
    for name in ASSET_DIRS:
        source = root / "assets" / name
        if not source.is_dir():
            raise FileNotFoundError("assets 白名单目录缺失：assets/%s" % name)
        shutil.copytree(source, payload / name)
    stray = sorted(p.name for p in (root / "assets").iterdir() if p.name not in ASSET_DIRS)
    if stray:
        print("⚠️  assets 白名单外条目不会进包：", ", ".join(stray), file=sys.stderr)

    packed = [p for p in payload.rglob("*") if p.is_file()]
    print("assets payload: %d 个文件 / %.1f KB" % (len(packed), sum(p.stat().st_size for p in packed) / 1024.0))

    run(tools / "aapt2", "compile", "--dir", root / "res", "-o", work / "res.zip")
    run(tools / "aapt2", "link", "-I", android, "--manifest", root / "AndroidManifest.xml",
        "-A", payload, "--java", work / "gen", "-o", work / "raw.apk", work / "res.zip")
    rjava = work / "gen" / "com" / "autoai" / "appstore" / "R.java"
    if not rjava.is_file():
        raise FileNotFoundError("aapt2 没有生成 R.java：%s" % rjava)

    run("javac", "--release", "8", "-Xlint:-options", "-encoding", "UTF-8", "-cp", android,
        "-sourcepath", os.pathsep.join([str(root / "src"), str(work / "gen")]), "-d", classes,
        rjava,
        *[root / "src" / (entry + ".java") for entry in ENTRIES])

    compiled = sorted(p.name for p in classes.rglob("*.class"))
    print("javac 产出 %d 个 class：%s" % (len(compiled), ", ".join(compiled)))

    with zipfile.ZipFile(work / "java.jar", "w") as jar:
        for f in sorted(classes.rglob("*.class")):
            jar.write(f, f.relative_to(classes))

    # D8：优先用 cmdline-tools 里自带的 r8.jar（9.x）——build-tools 34 的 d8(8.2.2) 读不了
    # JDK 26 javac 给内部类构造器生成的「无名 MethodParameters」，会 NPE。
    r8 = Path(os.environ["AVALON_R8_JAR"]) if os.environ.get("AVALON_R8_JAR") else \
        sdk / "cmdline-tools" / "latest" / "lib" / "r8.jar"
    d8 = ["java", "-cp", str(r8), "com.android.tools.r8.D8"] if r8.is_file() else [tools / "d8"]
    run(*d8, "--min-api", "22", "--lib", android, "--output", work, work / "java.jar")

    with zipfile.ZipFile(work / "raw.apk", "a", zipfile.ZIP_DEFLATED) as apk:
        apk.write(work / "classes.dex", "classes.dex")

    run(tools / "zipalign", "-f", "4", work / "raw.apk", work / "aligned.apk")
    key, pass_word, alias = signing_key()
    run(tools / "apksigner", "sign", "--ks", key, "--ks-pass", "pass:" + pass_word,
        "--ks-key-alias", alias, "--v4-signing-enabled", "false",
        "--out", work / "signed.apk", work / "aligned.apk")
    run(tools / "apksigner", "verify", work / "signed.apk")

    out_apk = dist / ("AvalonLite-1.0-code%s.apk" % version_code)
    shutil.move(str(work / "signed.apk"), out_apk)
    print(out_apk)
