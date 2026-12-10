# ⚡ easy_hijack_avalon_8155

**丰田亚洲龙 8155（SWX157 · 德赛 23MM）车机 · 精简助手 APK + 电脑端分发器 —— 私有仓库**

> 🔒 PRIVATE。本仓承接 `avalon-assistant`（完整版）的裁剪产物与配套桌面工具，
> 与完整版**同包名同签名**，因此在同一台车机上二者互斥（装这个就覆盖那个）。
> 定位：**白纸车首次装机**。你们自己车始终跑完整版。

## 这两件东西是什么

| 产物 | 形态 | 干什么 |
|---|---|---|
| `lite-apk/` | Android APK（`com.autoai.appstore`，targetSdk 22，javac + aapt2 直构） | 三个按钮（一键关闭防火墙 / 打开沙发助手 / 打开工程模式）+ 悬浮球（单击=全部应用，长按=返回/主页/沙发助手/中央所有应用）+ 原厂白名单自动提交 |
| `desktop/` | 单窗口桌面应用（Windows x64 · macOS universal） | 启动即内置 HTTP 服务（默认 8090，局域网），拖入 APK 即刻可下载，按模板生成 `install.sh`；车机工程模式控制台 `curl` 拉取后执行即静默装 |

**零 root、零 daemon、零文件邮箱**：白名单走原厂 normal 权限 binder（装完即工作），防火墙走无障碍代敲工程模式控制台（uid1000）。

## 进度

| 阶段 | 内容 | 状态 |
|---|---|---|
| M1 | 骨架 + 三按钮 + 无障碍代敲链 + install.sh 模板 | ✅ **已完成，可上车**（vc100 / 369 KB / 7 权限 / 5 组件） |
| M2 | 悬浮球环 + 4×4 应用页 | ✅ 同批完成（球/环/列表都在 vc100 里） |
| M3 | 原厂白名单（WhitelistClient + GuardianService + 页面） | ⏳ 待做 |
| M4 | 桌面端（Wails）+ 三端产物 + CI | ⏳ 待做 |
| M0 | 方案确认 | ✅ [`docs/PLAN.md`](docs/PLAN.md) v0.3（D1–D14 决策记录） |

## 构建

```bash
cd lite-apk && python3 build.py
# 产物：dist/AvalonLite-1.0-code<vc>.apk
```

依赖：`ANDROID_SDK_ROOT`（build-tools 34.0.0 + platforms/android-34）、`probe.jks`
（默认找 `../android_gateway/probe.jks`，可用 `AVALON_SIGNING_KEY/PASS` 覆盖）。

> D8 用 `cmdline-tools/latest/lib/r8.jar`（9.x）：build-tools 34 自带的 d8 8.2.2
> 读不了 JDK 26 javac 给内部类生成的「无名 MethodParameters」，会 NPE。

## 装机（白纸车）

```text
① 电脑开分发器（同一局域网，防火墙放行 8090）
② 车机进「工程模式 → 以太网检测」（控制台 = uid1000）
③ 两条独立命令，不要拼接：
     curl -m 900 -o /sdcard/c2/install.sh http://<PC-IP>:8090/install.sh
     sh /sdcard/c2/install.sh
④ 脚本：尺寸/校验值 → 流式 pm install → pm grant 钥匙 → am start
⑤ 助手首启：自写无障碍列表 → 球出现；点「一键关闭防火墙」→ 自动跑一趟 → 回助手
```

本地自测出 `install.sh`（不需要桌面端）：

```bash
python3 tools/make_install.py --base http://192.168.1.10:8090 \
    --apk dist/AvalonLite-1.0-code100.apk
python3 tools/check_constants.py     # 13 项常量对账，必须全绿
```

## 三条铁律（从完整版继承，不可动）

1. **包名恒为 `com.autoai.appstore`** —— 原厂清理白名单与语音「打开应用商店」的既定入口；换名 = 装完被静默卸载。
2. **签名恒用 `probe.jks`**（alias `probe`，CN=Avalon Gateway，指纹 `1efdd947…`）—— 换钥 = 车上覆盖安装 `INSTALL_FAILED_UPDATE_INCOMPATIBLE`。
3. **`targetSdk` 锁定 22，不上调** —— 车机实测唯一可行面；上调会触发运行时权限、分区存储、包可见性三重收紧，应用列表/沙发/工程模式会同时静默失效。

## 目录

```
lite-apk/       AndroidManifest.xml · src/(9 java, 1,746 行) · res/ · assets/{orbs,scripts} · build.py
desktop/        桌面端（Go + Wails，M4）
tools/          install.sh.tmpl · make_install.py · check_constants.py
docs/           PLAN.md（方案 v0.3）
dist/           产物（git 忽略）
```

## 回滚

- **车上**：装回完整版（同签名直接覆盖）——
  `adb install -r ../AvalonAssistant/dist/Avalon-0.1-beta-code40-native.apk`（或控制台 `pm install`）。
- **本仓**：`git revert <commit>`；整仓废弃则 `gh repo delete metty777/easy_hijack_avalon_8155 --yes`。

✍️ made by metty
