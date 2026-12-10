# ⚡ easy_hijack_avalon_8155

**丰田亚洲龙 8155（SWX157 · 德赛 23MM）车机 · 精简助手 APK + 电脑端分发器 —— 私有仓库**

> 🔒 PRIVATE。本仓承接 `avalon-assistant`（完整版）的裁剪产物与配套桌面工具。
> 与完整版**同包名同签名** → 车机上二者互斥（装这个就覆盖那个）。
> 定位：**白纸车首次装机**。你们自己车始终跑完整版。

## 两件产物

| 产物 | 形态 | 干什么 |
|---|---|---|
| [`lite-apk/`](lite-apk/) | APK · `com.autoai.appstore` · targetSdk 22 · **9.8 MB**（内置沙发管家 11.3 MB） | 三按钮（一键关闭防火墙 / 打开沙发助手 / 打开工程模式）+ 悬浮球（单击=全部应用，长按=返回/主页/沙发助手/中央所有应用）+ **原厂白名单自动提交** + **随包内置沙发管家**（装助手时一起装并授装权） |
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

**当前产物**：`dist/AvalonLite-1.0-code100.apk`（10232757 B · sha256 `9990e65f…` · vc100 · 7 权限 · 6 组件 · 12 个源文件 2,437 行 · 内含 `assets/bundled-apks/shafa-hd-4.9.92.apk`）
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

**一个 Release 三件东西，同一入口下齐：**

| 资产 | 给谁 | 形态 |
|---|---|---|
| `easy_hijack-macos-universal.dmg` | Mac | universal（arm64+x64），挂载即见 `.app` + 「应用程序」软链，拖进去就装 |
| `easy_hijack.exe` | Windows x64 | 裸单文件，无安装器、无压缩包 |
| `AvalonLite-*.apk` | 车机 | 车上同钥签名，内含沙发管家；**不手动装**，拖进桌面端由它生成 install.sh |
| `SHA256SUMS.txt` | 校验 | 三件套的 sha256 清单 |

- **不发 zip**：macOS 只发 `.dmg`（`.app` 是目录，GitHub Release 只能挂文件），Windows 只发裸 `.exe`。
- **自动构建**：push 到 `main` 自动跑 `build-desktop`，刷新滚动 Release `desktop-latest`（同时跑 macOS dmg 与 Windows exe）；打 `v*` tag 出正式 Release；也可手动 `workflow_dispatch`。
- `dist/`、`desktop/build/bin/` 全部在 `.gitignore` 里 —— 构建产物永不入库。

## 三步装到车上（用户视角）

| # | 谁 | 做什么 |
|---|---|---|
| 1 | 电脑 | 从 Release 下载 `easy_hijack-macos-universal.dmg` / `easy_hijack.exe`，打开。macOS 首次右键→打开，Windows 首次「更多信息→仍要运行」；弹「允许接受传入连接」→ 允许 |
| 2 | 电脑 | 把 Release 里那个 `AvalonLite-*.apk` **拖进窗口** —— 软件当场把 `install.sh` 生成到服务根目录，界面上直接给出两条命令 |
| 3 | 车机 | 进「工程模式 → 以太网检测」，把两条命令依次粘贴执行；装完自动打开助手 |

```text
curl -m 900 -o /sdcard/c2/install.sh http://<界面显示的IP>:8090/install.sh
sh /sdcard/c2/install.sh
```

前提只有两条：电脑与车机在同一局域网；系统防火墙放行 8090。
`install.sh` 里做的事（全部自动）：
1. 助手包：尺寸 → sha256 → 流式 `pm install-create/write/commit` → `dumpsys` 回读 versionCode；
2. 钥匙：`pm grant WRITE_SECURE_SETTINGS`（无障碍自开链的前提）；
3. **沙发管家**：从服务根拉 `shafa-hd-4.9.92.apk`（助手 APK 里内置的那份，桌面端自动释放出来）→ 同样校验 + 静默安装 → `appops set … REQUEST_INSTALL_PACKAGES allow` 授装权；
4. `am start` 打开助手。
全程写 `/sdcard/c2/install.log`（纯 ASCII），末尾 `cat` 给结论。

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
