# ⚡ easy_hijack_avalon_8155

**丰田亚洲龙 8155（SWX157 · 德赛 23MM）车机 · 精简助手 APK + 电脑端分发器 —— 私有仓库**

> 🔒 PRIVATE。本仓承接 `avalon-assistant`（完整版）的裁剪产物与配套桌面工具。
> 与完整版**同包名同签名** → 车机上二者互斥（装这个就覆盖那个）。
> 定位：**白纸车首次装机**。你们自己车始终跑完整版。

## 两件产物

| 产物 | 形态 | 干什么 |
|---|---|---|
| [`lite-apk/`](lite-apk/) | APK · `com.autoai.appstore` · targetSdk 22 · **377 KB** | 三按钮（一键关闭防火墙 / 打开沙发助手 / 打开工程模式）+ 悬浮球（单击=全部应用，长按=返回/主页/沙发助手/中央所有应用）+ **原厂白名单自动提交** |
| [`desktop/`](desktop/) | Go + Wails 单窗口 · Windows x64 + macOS universal | 启动即在 8090 起局域网 HTTP 服务；**拖入 APK 当场按模板生成 `install.sh` 放进服务根目录**，车机控制台 `curl` 拉取后静默装 |

**零 root、零 daemon、零文件邮箱。** 两条腿都跑在 uid1000：白名单走原厂 normal 权限 binder（装完即工作），防火墙走无障碍代敲工程模式控制台。

## 进度

| 阶段 | 内容 | 状态 |
|---|---|---|
| M0 | 方案确认（D1–D14 决策记录） | ✅ [`docs/PLAN.md`](docs/PLAN.md) v0.3 |
| M1 | 骨架 + 三按钮 + 无障碍代敲链 + install.sh | ✅ vc100 出包 |
| M2 | 悬浮球环 + 4×4 应用页 | ✅ 同批 |
| M3 | 原厂白名单（15min 重放 / 安装触发 / 手动页） | ✅ 同批 |
| M4 | 桌面端 + 三端产物 + CI | ✅ 本机 universal `.app` 端到端已验证；CI 出 Windows/macOS zip |

**当前产物**：`dist/AvalonLite-1.0-code100.apk`（377,696 B · sha256 `36d03516…` · vc100 · 7 权限 · 6 组件 · 12 个源文件 2,437 行）
**桌面端**：`desktop/build/bin/easy_hijack.app`（universal，ad-hoc 签名，本机起服务 + 拉 install.sh 验证通过）

## 构建

```bash
# APK（需要 ANDROID_SDK_ROOT 与 probe.jks）
cd lite-apk && python3 build.py         # → dist/AvalonLite-1.0-code<vc>.apk

# 桌面端（macOS 不依赖 wails CLI）
bash tools/build_macos_app.sh universal
#   → desktop/build/bin/easy_hijack.app
#   → desktop/build/bin/easy_hijack-macos-universal.dmg（Release 只发这个）
# Windows：cd desktop && wails build -platform windows/amd64   → easy_hijack.exe

# 自测
cd desktop && go vet ./... && go test ./... -count=1
python3 tools/check_constants.py        # 13 项常量对账
```

> D8 用 `cmdline-tools/latest/lib/r8.jar`（9.x）：build-tools 34 自带的 d8 8.2.2 读不了
> JDK 26 javac 给内部类生成的「无名 MethodParameters」，会 NPE。

## 发布（仓库只放源码，二进制只进 Release）

| 平台 | 资产 | 形态 |
|---|---|---|
| macOS | `easy_hijack-macos-universal.dmg` | universal（arm64+x64），挂载即见 `.app` + 「应用程序」软链，拖进去就装 |
| Windows | `easy_hijack.exe` | 裸单文件，无安装器、无压缩包 |

- **不发 zip**：macOS 只发 `.dmg`（`.app` 是目录，GitHub Release 只能挂文件），Windows 只发裸 `.exe`。
- **自动构建**：push 到 `main` 自动跑 `build-desktop`，刷新滚动 Release `desktop-latest`（同时跑 macOS dmg 与 Windows exe）；打 `v*` tag 出正式 Release；也可手动 `workflow_dispatch`。
- `dist/`、`desktop/build/bin/` 全部在 `.gitignore` 里 —— 构建产物永不入库。

## 装机（白纸车，两条独立命令）

```text
① 电脑开分发器（同一局域网；系统防火墙放行 8090）
② 车机进「工程模式 → 以太网检测」（控制台 = uid1000）
③ curl -m 900 -o /sdcard/c2/install.sh http://<PC-IP>:8090/install.sh
④ sh /sdcard/c2/install.sh
⑤ 助手首启：自写无障碍列表 → 球出现；白名单自动提交；点按钮 1 → 自动跑一趟 → 回助手
```

`install.sh` 做的事：尺寸 → sha256 → 流式 `pm install-create/write/commit` → `pm grant` 钥匙 →
`am start` → `dumpsys` 回读 versionCode。全程写 `/sdcard/c2/install.log`，末尾 `cat` 给结论。

## 三条铁律

1. **包名恒为 `com.autoai.appstore`** —— 原厂清理白名单与语音「打开应用商店」的既定入口；换名 = 装完被静默卸载。
2. **签名恒用 `probe.jks`**（alias `probe`，CN=Avalon Gateway，指纹 `1efdd947…`）—— 换钥 = 车上覆盖安装 `INSTALL_FAILED_UPDATE_INCOMPATIBLE`。
3. **`targetSdk` 锁定 22，不上调** —— 上调会触发运行时权限、分区存储、包可见性三重收紧，应用列表/沙发/工程模式会同时静默失效。

## 目录

```text
lite-apk/    AndroidManifest.xml · src/(12 java) · res/ · assets/{orbs,scripts} · build.py
desktop/     Go + Wails：internal/hub（HTTP/AXML/模板）+ frontend（无构建步骤）
tools/       install.sh.tmpl · make_install.py · check_constants.py · build_macos_app.sh
docs/        PLAN.md（方案 v0.3）· 验收_M1.md（上车验收单）
.github/     workflows：build-lite-apk.yml · build-desktop.yml
dist/        产物（git 忽略）
```

## 回滚

- **车上**：装回完整版（同签名直接覆盖）——`adb install -r ../AvalonAssistant/dist/Avalon-0.1-beta-code40-native.apk`
- **本仓**：`git revert <commit>`；整仓废弃则 `gh repo delete metty777/easy_hijack_avalon_8155 --yes`

✍️ made by metty
