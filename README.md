<div align="center">

# ⚡ Avalon 精简版助手

**丰田亚洲龙 8155 车机（德赛 23MM · SWX157）一键装机包 —— 小白照做就行**

[![car](https://img.shields.io/badge/car-Toyota%20Avalon%202024%20%C2%B7%20SA8155P-EF4444?style=flat-square)](#)
[![android](https://img.shields.io/badge/Android-11%20%C2%B7%20DSV%2023MM-3B82F6?style=flat-square)](#)
[![root](https://img.shields.io/badge/root-not%20required-8B98A5?style=flat-square)](#-三件套是怎么工作的)
[![apk](https://img.shields.io/badge/apk-vc100%20%C2%B7%209.8%20MB-F97316?style=flat-square)](../../releases)
[![desktop](https://img.shields.io/badge/desktop-Windows%20x64%20%C2%B7%20macOS%20universal-22C55E?style=flat-square)](desktop/README.md)
[![license](https://img.shields.io/badge/license-MIT-0EA5E9?style=flat-square)](LICENSE)

</div>

<div align="center">

> ### 📖 请务必把这份 README 读完再动手
> 不是客套话 —— 下面有 **3 个「不照做就一定失败」的坑**：车机键盘打不出冒号、电脑防火墙要放行、两条命令必须分开跑。
> 全篇不长，读一遍 5 分钟，能省你半小时。

> 🐞 **卡住了就开 [Issue](../../issues/new)**，把 `cat /sdcard/c2/install.log` 最后 30 行贴上。
> 别在别的群里问 —— 消息会被刷走，Issue 不会。

</div>

> 🎯 给车机装一个**只做三件事**的助手：关防火墙、开沙发管家、开工程模式；外加一个常驻悬浮球。
> 🧰 配套一个**电脑端小工具**：把 APK 拖进去，它自己在电脑上开个下载服务，车机两条命令就装完。
> 🚗 只针对 **SWX157 固件**；不 root、不刷机、不动系统分区。

> ⚠️ **本项目目前处于测试阶段（test），尚未完成真车实测。**
> 代码、装机脚本、白名单与无障碍代敲链路都在验证中 —— 能装、能跑的是逻辑闭环，**不代表你以为的那台车一定成**。
> 上车请按 [docs/验收_M1.md](docs/验收_M1.md) 逐条过，任何一步红了就开 Issue 把 `install.log` 贴上来。

<img src="docs/img/home.png" alt="助手主页" width="100%">

## 📑 目录

- [🚀 三步装到车上](#-三步装到车上)
- [📸 长什么样](#-长什么样)
- [🩹 出问题了怎么办](#-出问题了怎么办排障表)
- [🧩 三件套是怎么工作的](#-三件套是怎么工作的)
- [📦 仓库里有什么](#-仓库里有什么)
- [🔐 三条铁律](#-三条铁律)
- [🛠 想自己构建](#-想自己构建)
- [☕ 请作者喝杯咖啡](#-请作者喝杯咖啡)
- [📄 版本与校验](#-版本与校验)

## 🚀 三步装到车上

### 0. 先下载三件套

打开 [**Releases**](../../releases/latest)，这一页里的东西**都要下**：

| 下载 | 给谁用 | 大小 |
|---|---|---|
| `easy_hijack-macos-universal.dmg` | Mac（Intel / Apple Silicon 通吃） | ~21 MB |
| `easy_hijack.exe` | Windows 64 位 | ~10 MB |
| `AvalonLite-1.0-code101.apk` | 车机装的那个包（**别自己点安装**，交给第 2 步） | ~10 MB |

### 1. 电脑上打开分发工具

- **Mac**：双击 dmg → 把 `easy_hijack.app` 拖进「应用程序」→ 双击打开。
  第一次会被系统拦一下：**右键 → 打开**（或 系统设置 → 隐私与安全性 → 仍要打开）。
- **Windows**：双击 `easy_hijack.exe`。SmartScreen 拦的时候点 **更多信息 → 仍要运行**。

打开后会弹两个系统授权，**都点允许**：

- macOS：「是否允许 easy_hijack 接受传入网络连接？」→ **允许**
- Windows Defender 防火墙：「是否允许此应用通信」→ 勾 **专用网络** → 允许

窗口顶部会显示一个类似 `192.168.1.10:8090` 的地址 —— 那就是后面车机要连的地方。

### 2. 把 APK 拖进去，然后去车机上跑两条命令

把刚下的 `AvalonLite-1.0-code101.apk` **拖进窗口**，窗口里立刻会出现：

- `install.sh`（工具自动生成好的安装脚本）
- 沙发管家 apk（从助手包里自动拆出来的）
- 卡片里两条命令（可一键复制）

然后让车机连到**同一个 Wi-Fi / 热点**（和电脑同一个局域网），进 **工程模式 → 以太网检测**，把两条命令**一条一条**粘贴执行：

```sh
curl -m 900 -o /sdcard/install.sh http://192.168.1.10:8090/install.sh
sh /sdcard/install.sh
```

> 第一条是「把脚本下到车机」，第二条才是「执行脚本」。**别用 `&&` 连成一条** —— 这台车的控制台一条命令一个进程，连起来会失败。

> ### ⚠️ 车机键盘打不出冒号 —— 必须切手写到输入框里写
>
> 第一条命令里有两个 `:`：`http:` 和 `192.168.1.10:8090` 的那个冒号。
> **车机自带的键盘打不出英文冒号**，所以：
>
> 1. 把控制台输入法的键盘切成 **手写**；
> 2. 用**手写**写一个英文冒号 `:`（不是中文全角「：」）；
> 3. 其余字符照常打，输完检查一眼地址是 `http://IP:端口` 的样子，再回车。
>
> 第二条命令 `sh /sdcard/c2/install.sh` 里没有冒号，正常打就行。
> **这一步是新手最容易卡住的地方，卡住了不是你操作错了，是键盘的问题。**

脚本会自己做完这些，大约 1–2 分钟：

```text
下助手包 → 校验 → 静默安装 → 给助手「钥匙」权限
         → 下沙发管家 → 校验 → 静默安装 → 给沙发装权
         → 打开助手
```

看到最后一行是 **`LITE_OK vc=100`** 就成了。

### 3. 完事后点一下按钮

在助手界面点 **「一键关闭防火墙」**：它会自己进工程模式跑一趟、约 10 秒后回到助手，状态行变成 **「外网已通（HTTP 204）」**。

之后随便用：

- 悬浮球：**单击**弹所有应用，**长按**弹环形菜单（上=主页 / 左下=返回 / 右下=沙发助手 / 中央=所有应用）；可以拖着走，松手自动吸边。
- 「打开沙发助手」「打开工程模式」直接点。

## 📸 长什么样

<table>
<tr>
<td width="50%"><img src="docs/img/apps.png" alt="所有应用"><br><sub><b>单击悬浮球</b>：4×4 全部应用（多了能横滑翻页）</sub></td>
<td width="50%"><img src="docs/img/ring.png" alt="环形菜单"><br><sub><b>长按悬浮球</b>：主页 / 所有应用 / 返回 / 沙发助手</sub></td>
</tr>
<tr>
<td width="50%"><img src="docs/img/whitelist.png" alt="白名单页"><br><sub><b>应用白名单</b>：自动提交给原厂管家</sub></td>
<td width="50%"><img src="docs/img/ball.png" alt="桌面常驻"><br><sub><b>球常驻在桌面</b>：不在助手里也能随时点</sub></td>
</tr>
</table>

> 图是在一台普通 Android 手机上截的（方便截图）。车机上唯一的不同：**「应用白名单」会显示绿色「已确认 N 项」**；手机上找不到原厂管家服务，所以显示「不可用」。

## 🩹 出问题了怎么办（排障表）

通用套路：**所有修复都在「工程模式 → 以太网检测」的输入框里跑，一个框一条命令，回车执行。**

| 症状 | 原因 | 怎么修 |
|---|---|---|
| **命令输不进去 / 冒号打不出来** | 车机键盘没有英文冒号键 | 输入法切 **手写**，手写一个 `:`（英文半角）；详见上面「🚀 三步装到车上」第 2 步里的 ⚠️ 提示 |
| **沙发管家装应用时弹「未知来源」/点安装没反应** | 沙发缺「安装未知应用」权限 | 控制台跑 `appops set com.shafa.markethd REQUEST_INSTALL_PACKAGES allow`，回沙发再点安装 |
| 沙发管家压根没装上 | 脚本里沙发那步失败 | 看日志有没有 `SHAFA_ABSENT`；控制台跑 `sh /sdcard/c2/install.sh --shafa` 只补装沙发（不动助手本体，幂等），再跑上面那条 appops |
| 点「一键关闭防火墙」没反应 / 提示「本机还没有钥匙」 | 钥匙 `WRITE_SECURE_SETTINGS` 没授上 | 控制台跑 `pm grant com.autoai.appstore android.permission.WRITE_SECURE_SETTINGS`，回助手再点一次 |
| 提示「无障碍开关是开的但系统没挂上」 | 升级/重装后系统没重连无障碍服务 | 再点一次按钮 1（它会自动重挂）；或跑 `settings get secure enabled_accessibility_services` 看里面有没有 `cn.metty.avalon.AutoService` |
| 悬浮球不见了 | 悬浮窗权限被关 / 服务被杀 | 控制台跑 `appops set com.autoai.appstore SYSTEM_ALERT_WINDOW allow`，再打开一次助手 |
| 状态行「应用白名单 · 不可用」 | 找不到原厂管家 `com.desaysv.vehiclemonitor` | 控制台跑 `dumpsys package com.desaysv.vehiclemonitor \| head -5` 确认服务在 |
| **`cmd failure calling service package: Failed transaction 2147483636`** | 本 ROM 的 SELinux 不允许 system_server 经 binder 接收 `/sdcard`（FUSE）上的文件描述符；`pm` / `appops` / `am` 这类命令的输出一旦被重定向到 `/sdcard` 文件就必现 | 用 vc100 的 `install.sh`（已把所有 `cmd` 系命令改成走管道）；自己手敲命令时也别 `pm ... >> /sdcard/xxx`，要写成 `pm ... \| cat` |
| `curl: (23) Failed writing body` / 报错里带 `install.sh` 写不进去 | 车机上 `/sdcard/c2` 这个目录**还不存在**（新车常见） | 别存到 `/sdcard/c2/`，改成存到 `/sdcard/install.sh` 再 `sh /sdcard/install.sh`（脚本自己会建 `/sdcard/c2`） |
| 脚本报 `SIZE_BAD` / `SHA_BAD` | 下载不完整，或电脑端换过包而脚本没重生成 | 回电脑端重新下 `install.sh`（它是现算的），再重跑两条命令 |
| 车机 `curl` 连不上电脑 | 不在同一局域网 / 防火墙拦了 | 车机换个热点；电脑防火墙放行 8090；命令里的 IP 换成窗口显示的那个 |
| 端口 8090 被占用 | 电脑上别的服务占了 | 工具会自动顺延到 8091…，**以窗口显示的端口为准** |
| 全都不对 | —— | 控制台跑 `cat /sdcard/c2/install.log`，把最后 30 行发 Issue |

> 🧨 **一个容易踩的坑**：这台车的控制台**不能直接跑 `pm install xxx.apk`**（一次性安装会失败）。
> 必须用 `pm install-create` → `pm install-write` → `pm install-commit` 这条流式会话——这正是 `install.sh` 存在的原因。
> 所以"补装某个包"也别手输 `pm install`，用 `sh /sdcard/c2/install.sh --shafa`（只补沙发）或重跑整个 `install.sh`（幂等）。

## 🧩 三件套是怎么工作的

```text
你的电脑                                    车机（uid1000 控制台）
┌──────────────────────────┐              ┌───────────────────────────┐
│ easy_hijack（窗口）       │              │ 工程模式 → 以太网检测      │
│  ├ HTTP 服务 :8090        │  ←─ 局域网 ─→ │ curl 拉 install.sh         │
│  ├ /install.sh（现算）    │              │ sh install.sh              │
│  ├ /f/助手.apk            │              │  ├ pm install 助手         │
│  ├ /f/沙发管家.apk        │              │  ├ pm grant 钥匙           │
│  └ 拖入即生成            │              │  ├ pm install 沙发 + 授装权 │
└──────────────────────────┘              │  └ am start 打开助手        │
                                          └───────────────────────────┘
```

小白只需要知道三句：

1. **不需要 root**。工程模式那个控制台本来就是 uid1000 系统身份，装包、授权、改属性它都能干。
2. **包名和签名不能改**。包名固定 `com.autoai.appstore`（原厂清理白名单认它），签名固定一把钥匙 —— 改了就会「装完 10 秒被静默卸载」或「覆盖安装失败」。
3. **沙发管家塞在助手包里**，电脑端会把它拆出来单独装 —— 因为 Android 不能直接安装「另一个 APK 里面的 APK」。

## 📦 仓库里有什么

| 目录 | 内容 |
|---|---|
| [`lite-apk/`](lite-apk/) | 车机助手源码（Java · 无 Gradle · `build.py` 直构）+ 内置沙发管家 |
| [`desktop/`](desktop/) | 电脑端（Go + Wails 单窗口）：HTTP 服务、拖拽、`install.sh` 生成 |
| [`tools/`](tools/) | `install.sh.tmpl` 模板、`make_install.py`、`check_constants.py`、`build_macos_app.sh` |
| [`docs/`](docs/) | 方案 `PLAN.md`、上车验收单 `验收_M1.md`、截图 |

## 🔐 三条铁律

1. 包名恒为 `com.autoai.appstore`；
2. 签名恒用同一把钥匙（换钥 = 覆盖安装失败）；
3. `targetSdk` 锁 22 不上调（上调会让悬浮窗、应用列表、存储权限全部变样）。

## 🛠 想自己构建

```bash
# 车机 APK（需要 ANDROID_SDK_ROOT 与 probe.jks）
cd lite-apk && AVALON_SIGNING_PASS=你的口令 python3 build.py

# 电脑端（macOS，不依赖 wails CLI）
bash tools/build_macos_app.sh universal          # → .app + .dmg
# Windows：cd desktop && wails build -platform windows/amd64

# 自测
cd desktop && go test ./... && cd .. && python3 tools/check_constants.py
```

## ☕ 请作者喝杯咖啡

这是车主在业余时间、和 AI 一点点磨出来的东西。装机包、电脑端工具、源码全部免费开源，没有任何收费版或阉割版。如果它帮到了你，欢迎请作者喝杯咖啡 —— 不是必须的，但每一杯都会变成继续把这件事做下去（真车实测、更多固件版本）的动力。

<table>
  <tr>
    <td align="center" width="50%"><img src="docs/img/reward-wechat.jpeg" alt="微信收款码" width="260"><br><b>微信</b></td>
    <td align="center" width="50%"><img src="docs/img/reward-alipay.jpeg" alt="支付宝收款码" width="260"><br><b>支付宝</b></td>
  </tr>
</table>

**请过咖啡的朋友可以留个名。** 联系作者，把付款时用的昵称和想出现在名单上的名字告诉作者，作者按收款记录核对之后，会把你写进下面的「特别感谢名单」。联系的办法任选其一：打赏时直接在备注里写上想留的名字；没写的，事后开一个 Issue 说明也可以。名单不按金额排序，不用发付款截图。不想留名的话，什么都不用做。

### 🙏 特别感谢名单

名单与同一作者的前一个仓库 [desay-23mm-headunit](https://github.com/metty777/desay-23mm-headunit) 共用：

- 冻柠不加冰
- 单吊一筒_

---

## 📄 版本、校验与许可

项目代码以 **MIT** 许可开源（见 [LICENSE](LICENSE)），版权归 **metty**。

> 注意：`lite-apk/assets/bundled-apks/` 里的**沙发管家**是第三方软件，版权归其原作者，本项目只随包携带以便在车上安装，不在 MIT 覆盖范围内。如果版权方有异议，删掉那个文件、改用自己下载的沙发管家即可（`install.sh` 的沙发段是条件式的，会打印 `SHAFA_SKIP`）。



当前 Release：**vc100 · `AvalonLite-1.0-code101.apk` · 10,232,757 B**
校验值以 Release 页里的 `SHA256SUMS.txt` 为准（每次构建都会变，因为 APK 里有时间戳）。

<div align="center">
<sub>✍️ made by metty · 只在 SWX157 上实测过，别的固件不敢保证</sub>
</div>
