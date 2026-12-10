# ⚡ easy_hijack_avalon_8155

**丰田亚洲龙 8155（SWX157 · 德赛 23MM）车机 · 精简助手 APK + 电脑端分发器 —— 私有仓库**

> 🔒 PRIVATE。本仓承接 `avalon-assistant`（完整版）的裁剪产物与配套桌面工具，
> 与完整版**同包名同签名**，因此在同一台车机上二者互斥（装这个就覆盖那个）。

## 这两件东西是什么

| 产物 | 形态 | 干什么 |
|---|---|---|
| `lite-apk/` | Android APK（`com.autoai.appstore`，targetSdk 22，javac + aapt2 直构） | **白纸车首装专用**。三个按钮（一键关闭防火墙 / 打开沙发助手 / 打开工程模式）+ 悬浮球（单击=全部应用，长按=返回/主页/沙发助手/中央所有应用）+ 原厂白名单自动提交（首启全量 / 新装即入 / 15min 重放） |
| `desktop/` | 单窗口桌面应用（Windows x64 · macOS universal） | 启动即内置 HTTP 服务（默认 8090，局域网），拖入 APK 即刻可下载，按模板生成 `install.sh`；车机工程模式控制台 `curl` 拉取后执行即静默装 |

**零 root、零 daemon、零文件邮箱**：白名单走原厂 normal 权限 binder（装完即工作），防火墙走无障碍代敲工程模式控制台（uid1000）。共 11 类 / ~1,500 行 / 7 项权限。

## 状态

| 项 | 值 |
|---|---|
| 阶段 | **方案 v0.2 参数已定**，等 M0 确认后进入 M1（当前无实现代码） |
| 方案文档 | [`docs/PLAN.md`](docs/PLAN.md)（v0.2，含 11 条决策记录 D1–D11） |
| 基线来源 | `metty777/avalon-assistant` @ `e002493`（code40） |
| 目标环境 | 白纸车 · SWX157 · Android 11 · 你们自己车始终用完整版 |

## 三条铁律（从完整版继承，不可动）

1. **包名恒为 `com.autoai.appstore`** —— 原厂清理白名单与语音「打开应用商店」的既定入口；换名 = 装完被静默卸载。
2. **签名恒用 `probe.jks`**（alias `probe`，CN=Avalon Gateway，指纹 `1efdd947…`）—— 换钥 = 车上覆盖安装 `INSTALL_FAILED_UPDATE_INCOMPATIBLE`。
3. **`targetSdk` 锁定 22，不上调** —— 车机实测唯一可行面；上调会触发运行时权限、分区存储、包可见性三重收紧。

## 目录（按方案落地后）

```
lite-apk/       精简助手源码（manifest + src + res + assets + build.py）
desktop/        桌面端（Go + Wails：内嵌 HTTP 服务 + 单窗口 UI）
tools/          install.sh 模板、打包与发布脚本
docs/           方案 / 验收单 / 回滚记录
.github/        CI：三平台桌面产物 + APK 构建
```

## 回滚

- 车上：装回完整版（同一签名，直接覆盖）——**安装精简版前必须先备份完整版 APK**，见 `docs/PLAN.md` §9。
- 仓库：`gh repo delete metty777/easy_hijack_avalon_8155 --yes`（仅在本仓尚未承担唯一源码职责前有效）。

✍️ made by metty
