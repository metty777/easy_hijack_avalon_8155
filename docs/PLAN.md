# 精简版车机助手 + 电脑端分发器 · 初步方案

> 版本 v0.1（2026-12-10）· 状态：**待确认，无实现代码**
> 基线：`metty777/avalon-assistant` @ `e002493`（code40，74 文件 / 31 类 / 9,450 行）

---

## 0. 结论摘要（先看这五条）

1. **仓库已建好并验证私有**：`metty777/easy_hijack_avalon_8155`（`visibility=PRIVATE`、匿名 API 返回 404），初始 commit `21e1d61`，本地在 `助手工程/easy_hijack_avalon_8155`。本步没有触碰任何既有仓库与车机，回滚 = 一条 `gh repo delete`。

2. **精简版可裁到 6 个类 / 约 1,000 行 / 3 项权限**（完整版 31 类 / 9,450 行 / 23 权限），而且**悬浮球不需要重写**：完整版 `OverlayService`（672 行）里三块直接可用——`measureUsableArea()`（拿真实 WM 坐标空间，规避 SWX157「全屏 1920×720」假象）、`Orb`（拖拽/吸边/位置持久化）、`buildRing`+`buildGrid`（环形菜单与 4×4 应用页）。裁掉的边界很干净：车辆数据、遥测、白名单、商店/自更新、无障碍自愈、守护脚本，六条腿全去。

3. **三个按钮里只有「一键关闭防火墙」有真实权限门槛**：`setprop vendor.sviptables.clear` 必须 uid1000 或 root；另外两个（沙发助手、工程模式）走普通 `startActivity`，零权限。所以精简版的成败**取决于车机是否有 su**。没有 su 就必须把完整版的 cmd2 + daemon 链搬回来（体积与复杂度约翻三倍），这是唯一的架构分叉点。

4. **电脑端选 Go + Wails v2**（单二进制 + WebView2/WKWebView），不用 Electron。理由：本项目核心就是「内置 HTTP 服务 + 拖拽 + 生成 install.sh」，Go 的 `net/http`+`embed` 正是基线仓库的惯用法；产物约 15 MB/端（Electron 约 150 MB）；三端产物全部在 GitHub Actions 原生 runner 上出（`windows-latest` / `macos-13`=Intel / `macos-14`=arm64），本机零 Go/Rust 也能出包（本机实测：无 go、无 rustc，有 node 22、python 3.15、Xcode 27.2）。

5. **两个必须先拍的钉子**：① 精简版是否**沿用 `com.autoai.appstore` + `probe.jks`**——沿用即覆盖完整版（二选一，车上互斥），换包名会被原厂清理白名单静默卸载；② 车机 **Android 10 还是 11**——代码注释写 10，`publish.py` 的 UA 写 11，本方案按你说的 11 为准，但全表相关行标了「待验证」。另有一个安全项：完整版的 `/sdcard/c2/cmd2` 文件邮箱**任何 app 都能写**（FUSE 权限），等于 uid1000 任意命令执行，精简版不用它就应该主动停掉旧循环。

---

## 1. 第一步执行记录（已完成，可回滚）

| 动作 | 命令 | 结果 |
|---|---|---|
| 建本地目录与仓 | `mkdir -p 助手工程/easy_hijack_avalon_8155 && git init -b main` | 空仓 |
| README 骨架 + .gitignore | 手写（含三条铁律、目录预告、回滚指引） | 2 文件 |
| 初始 commit | `git commit -m "init: 仓库骨架与精简版定位（方案待确认，无实现代码）"` | `21e1d61` |
| 建私有远端并推 | `gh repo create easy_hijack_avalon_8155 --private --source=. --remote=origin --push` | `metty777/easy_hijack_avalon_8155` |
| 可见性验证 | `gh repo view … --json isPrivate,visibility` | `isPrivate=true` / `PRIVATE` |
| 匿名访问验证 | `curl -o /dev/null -w "%{http_code}" api.github.com/repos/…` | **404**（私有生效） |

**备份**：本步只新建，不改任何既有文件（`avalon-assistant` 工作树 `git status` 仍为空、HEAD 仍 `e002493`），因此无需备份。
**回滚**：
```bash
gh repo delete metty777/easy_hijack_avalon_8155 --yes
rm -rf "/Users/metty/亚洲龙 8155 研究/助手工程/easy_hijack_avalon_8155"
```
（回滚仅在「本仓尚未成为唯一源码」时代表零损失；一旦精简版源码只存在于本仓，回滚前先 `git clone` 到本地别处。）

---

## 2. 第二步：源码通读 → 裁剪依据

### 2.1 悬浮球：能直接搬的三块 + 必须改的一处

| 模块 | 位置 | 精简版处理 |
|---|---|---|
| 可用区测量（临时透明窗口拿真实 WM 坐标、`getWindowVisibleDisplayFrame`、`getRootWindowInsets`、SWX157 特判 `intersect(120,90,1920,720)`） | `OverlayService.java:206-263` | **原样搬**。这段是整仓最贵的经验：没有它，悬浮球会滑到原厂左导航栏底下或被状态栏盖住 |
| `Orb`（58dp 图标、触摸 slop、长按 500ms haptic、拖动夹紧、松手吸边到左右、位置存 `orb.right`/`orb.height`） | `OverlayService.java:306-361` | **原样搬**，只换皮肤资源路径 |
| 环形菜单几何（六边形排布：`radius=min(90dp, min((w-cell)/2,(h-cell)/2))`、`dx=r·0.866`、`dy=r·0.5`、四项坐标 `(dx,r)` 中央 / `(dx,0)` 正上 / `(0,r+dy)` 左下 / `(2dx,r+dy)` 右下） | `OverlayService.java:442-472` | **原样搬**，只换第四个入口：工具 → 沙发助手。中央天然就是「所有应用」，与你要的布局**逐位吻合，一行几何都不用重算** |
| 4×4 应用页 + 横滑分页（每页 16、`PageStrip` 只保留当前±1 页的 View、`fling` 交给翻页接管） | `OverlayService.java:500-616` | **原样搬**；应用来源仍用 `queryIntentActivities(LAUNCHER)` 且过滤系统应用与自身 |
| 前台服务 + 通知（channel `avalon_overlay`、id 1051、`TYPE_APPLICATION_OVERLAY`/`TYPE_PHONE` 双分支） | `OverlayService.java:71,94-151` | **原样搬**，去掉与 `MainActivity.visible` 的联动，开关改为常开 |
| 夜间主题监听（`desaysv_display_theme_color` + `uiMode` 兜底） | `OverlayService.java:174-194` | **原样搬**（车机昼夜切换一定要跟） |

**必须改的一处**：`sync()` 目前由 `MainActivity.onStart/onStop` 驱动（助手可见就收球）。精简版主页永远不可与球共存的需求没有，改成「开机后常驻、主页可见时球依然显示」，删掉 `assistantVisible` 分支，避免出现「关掉助手球也没了」的死角。

### 2.2 完整版 23 项权限逐项去留（这就是第四步的底表）

| # | 权限 | 声明位置 | 完整版用途 | 精简版 | 缺失/误配后果 | 备选方案 |
|---|---|---|---|---|---|---|
| 1 | `WRITE_SECURE_SETTINGS` | Manifest:11 | 自写无障碍列表、切输入法 | ❌ 删 | 无（精简版不碰 secure 设置） | 需要时一次性 `pm grant` |
| 2 | `ACCESS_WIFI_STATE` | Manifest:12 | 网络页显示 Wi-Fi 状态 | ❌ 删 | 无 | — |
| 3 | `ACCESS_NETWORK_STATE` | Manifest:13 | 遥测联网判定 | ❌ 删 | 无 | — |
| 4 | `READ_EXTERNAL_STORAGE` | Manifest:14 | 扫 /sdcard 安装包、读心跳文件 | ⚠️ 可选 | 缺失：读 `/sdcard` 抛 EACCES，`扫描目录` 失效 | 需读车机 U 盘装包时保留；`targetSdk 22` 下安装即授，无运行时弹窗 |
| 5-11 | `CAR_INFO` `CAR_POWERTRAIN` `CAR_EXTERIOR_ENVIRONMENT` `CAR_ENERGY_PORTS` `READ_CAR_DISPLAY_UNITS` `CAR_SPEED` `CAR_ENERGY` | Manifest:15-21 | 读车速/挡位/油耗 | ❌ 全删 | 无 | — |
| 12 | `desaysv.permission.PLATFORM_CARINFO_SERVICE` | Manifest:23 | 德赛 CarInfoService binder | ❌ 删 | 无 | — |
| 13 | `INTERNET` | Manifest:24 | 遥测/取证/商店/远程桥 | ❌ 删 | 无（装机拉取由控制台 curl 完成，不走 app） | 若要保留自更新则加回 |
| 14 | `WRITE_EXTERNAL_STORAGE` | Manifest:25 | 写 `/sdcard/c2` 命令邮箱 | ❌ 删 | 无（精简版不发命令） | — |
| 15 | `com.desaysv.vehiclemonitor.WHITE_APPS_SERVICE` | Manifest:26 | 调原厂白名单服务 | ❌ 删 | 无 | — |
| 16 | `QUERY_ALL_PACKAGES` | Manifest:27 | 与 targetSdk 无关的「全包可见」声明 | ❌ 删（技术上无效，见 §4.3） | 无（targetSdk 22 本就不受包可见性过滤） | 上调 targetSdk 时才必须补 |
| 17 | `PACKAGE_USAGE_STATS` | Manifest:28 | 后台清理列表 | ❌ 删 | 无 | — |
| 18 | `KILL_BACKGROUND_PROCESSES` | Manifest:29 | 后台清理 | ❌ 删 | 无 | — |
| 19 | `SYSTEM_ALERT_WINDOW` | Manifest:30 | 悬浮球 | ✅ **保留** | 缺失：`wm.addView` 抛 `SecurityException`，**悬浮球直接不可见**（本方案核心功能） | `targetSdk 22` 安装即授；见 §4.4 待验证项 |
| 20 | `FOREGROUND_SERVICE` | Manifest:31 | 常驻前台服务 | ✅ **保留** | 缺失：8.0+ `startForegroundService` 后 5s 内没 `startForeground` → **ANR/崩溃**，悬浮球挂不住 | 退化为 Activity 内浮层（保活差，不推荐） |
| 21 | `RECEIVE_BOOT_COMPLETED` | Manifest:32 | 开机拉起 | ✅ **保留**（可选） | 缺失：重启后球不自动出现，要手点一次 | Magisk `service.d` 脚本 `am start`（需 root） |
| 22 | `REQUEST_INSTALL_PACKAGES` | Manifest:33 | 走系统安装器 | ❌ 删（改 su 静默装） | 若误依赖：8.0+ 未开「安装未知应用」→ 安装器不弹、静默失败 | `su -c pm install`（本方案）；或 `appops set … REQUEST_INSTALL_PACKAGES allow` |
| 23 | `REQUEST_DELETE_PACKAGES` | Manifest:34 | 卸载界面 | ❌ 删 | 无 | — |

**结论：23 → 3（可选 4）**。另需删掉完整版 Manifest 里 9 个组件中的 6 个（两个 provider、Guardian、AutoService、RebindReceiver、语音入口空壳），只留 `MainActivity` + `OverlayService` + `StartupReceiver`。

### 2.3 root 侧（不在 APK 里声明，但方案依赖）

| 能力 | 位置 | 用途 | 缺失后果 | 备选 |
|---|---|---|---|---|
| `su`（Magisk/超级用户） | 系统侧 | 静默装、`setprop`、杀进程、读 `/data/adb` | **按钮 1 与静默安装全部失效** | 完整版 cmd2+daemon（uid1000，需工程模式手跑一次） |
| `pm install -r --user 0` | su 会话内 | 静默覆盖安装 | 版本不变，需人工装 | `pm install-create/write/commit` 流式（完整版 install.sh 已实证） |
| `setprop vendor.sviptables.clear 0/1` | su 会话内 | 触发 init 的 `firewall_clear` | 防火墙不放行 → 第三方 app（B 站等）无网 | 等旧 daemon 30s 周期重放；或重启 |
| `/data/adb/service.d/*.sh` | Magisk | 开机自启 app / 内置 httpd | 开机要手动打开 app | `RECEIVE_BOOT_COMPLETED`（受 Magisk 自启开关约束） |
| `curl`（busybox/toybox） | 车机 shell | install.sh 拉包 | 脚本跑不动 | `wget`/`nc` 兜底 |

> ⚠️ **root 授权本身无法自动化**：首次 `su` 会弹 Magisk 授权框，必须人工点一次「允许」。装机顺序因此固定为：装 APK → 打开 app → 点按钮 1 → Magisk 弹窗点允许 → 之后全自动。

### 2.4 包可见性现状（完整版做法与精简版结论）

完整版把 `QUERY_ALL_PACKAGES`（Manifest:27）当保险丝，但 **Android 11 的包可见性过滤只作用于 `targetSdk ≥ 30` 的应用**；`targetSdk 22` 属于「旧目标」，系统不做过滤，`getInstalledApplications` / `queryIntentActivities` 全量可见。所以精简版**整条删掉**，`<queries>` 也不用写。反过来，一旦有人把 `targetSdk` 上调过 30（本方案禁止），应用列表、沙发助手、工程模式会**同时变空**，而且不报错——这正是「升级 targetSdk 看起来没事、实际功能全瞎」的经典事故形态。

---

## 3. 第三步：精简版 APK 界定

### 3.1 交互（逐项钉死）

**主页**：顶部品牌条（沿用 `NativeUi.brand()` 的 A 标 + "Avalon 精简版"），下面三张全宽卡片按钮，视觉沿用完整版 `ui.card()`（`panel` 底、`line` 描边、18dp 圆角、Ripple）：

| 按钮 | 行为 | 成功判据 |
|---|---|---|
| 一键关闭防火墙 | `su -c 'setprop vendor.sviptables.clear 0; setprop vendor.sviptables.clear 1'` → `su -c 'curl -m 4 -s -o /dev/null -w %{http_code} http://connect.rom.miui.com/generate_204'` | 返回 `204` → 卡片转绿显示「外网已通」；非 204 → 红字「未放行（检查 root 授权）」 |
| 打开沙发助手 | `getLaunchIntentForPackage("com.shafa.markethd")` | 未装 → 提示「用 install.sh 装沙发管家」 |
| 打开工程模式 | `getLaunchIntentForPackage("com.desaysv.dsvengmode")`，缺省 `setClassName(...,activity.MainActivity)` | 同完整版 `NativeTools.openEngMode()` |

**悬浮球**（长按展开，布局与完整版**逐位一致**，只换第四个入口）：

```text
            ┌──────────┐
            │  主页     │   ← 正上 (dx, 0)
            └──────────┘
   ┌────────┐ ┌────────┐ ┌────────┐
   │ 返回    │ │所有应用 │ │沙发助手 │   ← 左下 (0, r+dy) / 中央 (dx, r) / 右下 (2dx, r+dy)
   └────────┘ └────────┘ └────────┘
```

- 单击球 → 直接弹 4×4 全部应用（跳过环形）；
- 长按球 → 上环；点空白处收起（沿用 `stage.setOnClickListener(close)`）；
- 球可拖、松手吸左/右边缘、位置跨重启记忆；
- 球常驻（助手在前台时也显示），随车机昼夜主题换色。

### 3.2 类清单（6 个文件，目标 ~1,000 行）

| 文件 | 职责 | 源 | 预估行数 |
|---|---|---|---|
| `MainActivity.java` | 三按钮 + 状态回显 + su 授权引导 | 新写（`NativeUi` 裁剪版） | ~200 |
| `OverlayService.java` | 球 + 环 + 应用页 | 从完整版 672 行裁到 | ~430 |
| `UiKit.java` | `dp/text/bold/col/row/shape/press/card` | `NativeUi` 裁剪 | ~90 |
| `RootShell.java` | `su -c` 执行、超时、输出回读、`hasRoot()` | 新写 | ~100 |
| `Prefs.java` | 球位置/皮肤/首启标记 | 新写或用 SharedPreferences 直取 | ~30 |
| `StartupReceiver.java` | BOOT_COMPLETED → 起球 | 精简版已有 | ~15 |
| `app/AndroidManifest.xml` | 3 组件 / 3 权限 / versionCode 100 起 | 重写 | 25 |
| `app/res/` | `styles.xml`（沿用 `AssistantTheme`）、`strings.xml`、`ic_avalon.xml` | 抄 | 3 文件 |
| `app/assets/orbs/1-4.png` | 四款球皮肤 | 抄完整版 | 4 文件 |
| `app/build.py` | 同完整版链路（aapt2→javac→d8→zipalign→apksigner），javac 入口只列 4 个类 | 抄改 | ~120 |

**体积预估**：完整版 10.7 MB 里约 10.2 MB 是 `assets/bundled-apks/shafa-hd-4.9.92.apk` + 车辆配图，精简版不带 → **APK 约 150–250 KB**。

**版本号策略**：`versionCode` 从 **100** 起（车上现有 35/36/40，必须更高才能 `pm install -r` 覆盖；降级要 `-d`，不在方案内），`versionName` `1.0-lite`。

### 3.3 与完整版共存问题（同包名覆盖的三条后遗症）

| 后遗症 | 现象 | 处理 |
|---|---|---|
| 旧 uid1000 守护仍在跑 | 每 30s 无条件重放防火墙清除 + 消费 `/sdcard/c2/cmd2` | 精简版首启检测 `/sdcard/c2d/daemon_hb` 新鲜度，提示并提供「停止旧守护」（`su -c 'kill -9 $(cat /sdcard/c2d/pid)'`）。**建议默认停**：文件邮箱任何 app 可写 = uid1000 任意命令执行 |
| 完整版遗留 SharedPreferences | 无害 | 不读不写 |
| 完整版装过的沙发管家 | 保留 | 正好给按钮 2 用 |

---

## 4. 第四步：权限与系统适配（差异说明）

### 4.1 为什么 `targetSdk` 必须锁 22（逐档上调会发生什么）

| 上调到 | 立刻发生的事 | 对本项目的影响 |
|---|---|---|
| 23 | 运行时权限模型生效：`SYSTEM_ALERT_WINDOW` 改为 appop 需用户允许；危险权限安装后不授 | 悬浮球首次要人工去设置页开「显示在其他应用上层」 |
| 26 | `REQUEST_INSTALL_PACKAGES` 变 appop；`startForegroundService` 5s 规则 | 装包路径全改 |
| 29/30 | 分区存储强制；包可见性过滤生效（`targetSdk≥30`） | `/sdcard/c2` 直写失效；应用列表/沙发/工程模式**静默变空** |
| 31+ | 通知需 `POST_NOTIFICATIONS`；精确闹钟；`PendingIntent` 必须标可变性 | 悬浮球前台通知被吞；`RebindReceiver` 式闹钟写法全废 |
| 33/34 | 通知运行时授权；FGS 类型强制（`specialUse` 要申报） | 必须申报 FGS 类型，否则启动即崩 |

结论：`minSdk 22 + targetSdk 22` 是本车唯一「装完即全功能」的组合，与完整版一致，**不上调**。

### 4.2 运行时权限 / 分区存储 / 前台服务 / 通知 在新系统上的差异

- **运行时权限**：`targetSdk 22` 下危险权限（存储类）**安装即授**，无弹窗。所以精简版即便保留 `READ_EXTERNAL_STORAGE` 也不会打扰用户。（待验证：本车 ROM 是否做过「强制运行时权限」的定制——用 `pm list permissions -g -d` 与实装一次看有无弹窗。）
- **分区存储**：Android 11 对 `targetSdk ≤ 29` 的应用维持 legacy 视图，`/sdcard` 直读直写可用（完整版 code40 实测一直在写 `/sdcard/c2`）。若哪天被迫上调 targetSdk，需 `requestLegacyExternalStorage`（仅 29 有效）或用 `MANAGE_EXTERNAL_STORAGE`（需系统设置授权）。
- **前台服务**：`targetSdk 22` 不触发 Android 14 的 FGS 类型校验，`startForeground(id, notification)` 即可；通知**无需任何权限**（`POST_NOTIFICATIONS` 只对 `targetSdk ≥ 33` 强制）。
- **`SYSTEM_ALERT_WINDOW`**：`targetSdk 22` 属 pre-M 目标，安装时按 `MODE_ALLOWED` 授予，`Settings.canDrawOverlays()` 应直接返回 true（完整版 Manifest 里这条从未靠人工授权，是其长期可用的实证）。**待验证**：本车 ROM 若把 SAW 当成需要「悬浮窗权限」的 appops 强校验，则装完要人工开一次。
- **`REQUEST_INSTALL_PACKAGES`**：本方案不用（su 直装），删掉可少一个用户可见开关。

### 4.3 包可见性

见 §2.4：`targetSdk 22` → 不过滤 → 无需 `QUERY_ALL_PACKAGES`、无需 `<queries>`。这是一条**因果绑定**：谁动了 targetSdk，必须同步补可见性声明，否则功能静默失效。

### 4.4 待验证清单（上真车前必须逐条过）

| # | 待验证项 | 验证命令 |
|---|---|---|
| V1 | 车机 Android 版本 | `adb shell getprop ro.build.version.release` / `getprop ro.build.version.sdk` |
| V2 | 是否有 su、Magisk 版本 | `adb shell su -c id` / `adb shell magisk -v` |
| V3 | `SYSTEM_ALERT_WINDOW` 是否装完即授 | 装后 `adb shell appops get com.autoai.appstore SYSTEM_ALERT_WINDOW` |
| V4 | `setprop vendor.sviptables.clear` 的实效 | `su -c 'setprop vendor.sviptables.clear 0; setprop … 1'` 后 `curl -m4 -o /dev/null -w %{http_code} http://connect.rom.miui.com/generate_204` |
| V5 | `pm install` 在 su 下的返回码语义 | `su -c 'pm install -r /data/local/tmp/x.apk; echo rc=$?'` |
| V6 | 沙发/工程模式的启动 intent 是否仍解析 | `pm resolve-activity --brief com.shafa.markethd` / `com.desaysv.dsvengmode` |

---

## 5. 第五步：电脑端（单窗口 + 内置 HTTP）

### 5.1 结构

```text
desktop/
├─ main.go            Wails 启动、窗口参数（1200×780、深色、无原生标题栏装饰）
├─ server.go          net/http：监听、路由、端口探测、状态
├─ store.go           服务根目录（APK / install.sh）、文件列表、落盘与去重
├─ install_tmpl.go    编译期 embed 的 install.sh 模板 + 变量注入
├─ app.go             前端可调方法（GetState / SetPort / OpenFolder / GenerateInstall）
└─ frontend/
   ├─ index.html      单页，无框架
   ├─ app.css         对齐精简助手：夜 `#12232b/#1c3039/#a9dfcf`、昼 `#efefed/#fafaf8/#205e57`
   └─ app.js          WebSocket/事件桥 + 拖拽
```

### 5.2 启动即服务

| 项 | 规格 |
|---|---|
| 端口 | 默认 **8090**；被占用则自动试 8091…8099，UI 顶部显示实际端口；用户可改并持久化到 `prefs.json` |
| 监听 | 默认 `0.0.0.0`（车机要连），可在设置里改 `127.0.0.1` 仅供本机调试 |
| 路由 | `GET /` 文件列表（HTML）；`GET /f/<name>` 下载；`GET /install.sh` 按当前文件即时生成；`GET /healthz`；`GET /api/state`（UI 用 JSON） |
| 服务根 | macOS `~/Library/Application Support/easy_hijack/www/`；Windows `%APPDATA%\easy_hijack\www\`；可在 UI 里改 |
| 无认证 | 局域网一次性装机场景，不做鉴权；exe 只在「用户点开启服务」时监听（默认启动即开，符合需求） |

### 5.3 拖拽即发布

- 拖入 `.apk` → 复制进服务根 → 解析出 `pkg/versionCode/versionName/size/sha256`（Go 侧读 APK 的 `AndroidManifest` 二进制或用随包 `aapt`？**不依赖外部工具**：用 Go 解析 APK zip 里的 `AndroidManifest.xml`（二进制 XML）拿 `versionCode`；sha256 自己算）→ 列表即时多一行「可下载」。
- 拖入 `.sh` → 存为模板覆盖项（高级用法），默认仍用内置模板生成。
- 同名文件 → 覆盖前备份为 `<name>.bak-<时间戳>`（**先备份后变更**原则在桌面端也落实）。
- 拖拽路径获取：Wails v2 `runtime.OnFileDrop` 给绝对路径（v2.5+）。**待验证**：当前 Wails 版本是否满足；不满足则退回「HTML5 drop + 原生『选择文件』按钮」（同一实现内的降级，不是第二套架构）。

### 5.4 `install.sh` 模板（生成时注入）

```text
变量：BASE_URL(当前 IP:端口) / APK_NAME / EXPECT_SIZE / EXPECT_SHA / EXPECT_VC / PKG / INSTALL_MODE(su|pm)
流程：探测 curl → 下载 → 尺寸校验 → sha256 校验（有 sha256sum 才做，否则明告）→
      su 静默装（缺失则回落 pm install-create/write/commit）→ dumpsys 回读 versionCode →
      am start 打开助手 → 打印 WSS/RC 结论行
用法：curl -m 900 -o /sdcard/c2/install.sh http://<PC>:8090/install.sh && sh /sdcard/c2/install.sh
      sh /sdcard/c2/install.sh http://<PC>:8090     # 手动覆盖 BASE_URL
```

- 生成时机：每次下载 `install.sh` 时**现算**（IP 变了不用手改）；
- 失败语义：任何一关红都打印 `XXX_BAD` 并 `exit 1`，绝不静默「假通过」（这是完整版 install.sh 用 8 组常量换来的教训）。

### 5.5 界面（三区单页）

1. **状态条**：`● 服务运行中 · 192.168.1.10:8090`（点按复制 URL）、端口输入框、服务开关；
2. **投放区**：大号虚线框「把 APK / install.sh 拖到这里」，下面文件列表（名/大小/版本/可下载链接）；
3. **底部**：`install.sh` 预览（折叠）+「下载 install.sh」+「打开服务根目录」。

---

## 6. 第六步：三端产物

| | Windows x64 | macOS Apple Silicon | macOS Intel |
|---|---|---|---|
| 构建 | `wails build -platform windows/amd64` | `wails build -platform darwin/arm64` | `wails build -platform darwin/amd64` |
| 产物 | `easy_hijack.exe`（单文件，无安装器） | `easy_hijack.app`（zip 分发） | `easy_hijack.app`（zip 分发） |
| 签名 | 默认**不签**（SmartScreen 黄条：更多信息→仍要运行） | 默认 **ad-hoc** `codesign --force --deep -s -` | 同左 |
| 公证 | 需 Azure Trusted Signing / EV 证书（待确认） | 需 Developer ID 证书 + `notarytool`（**待确认**，本机只有 Apple Development 证书） | 同左 |
| 首次运行 | 解压即用；若被拦截：属性→解除锁定 | 右键→打开；或 `xattr -dr com.apple.quarantine easy_hijack.app` | 同左 |
| 卸载 | 删 exe + `%APPDATA%\easy_hijack` | 拖废纸篓 + `~/Library/Application Support/easy_hijack` | 同左 |
| 体积 | ~15 MB | ~15 MB | ~15 MB |
| 运行时依赖 | WebView2（Win10/11 自带） | 无（WKWebView） | 无 |

- 三端都在 CI 出：`windows-latest` / `macos-13`（Intel）/ `macos-14`（arm64），artifact + Release 三份；本机无 Go 不影响出包（本地迭代需 `brew install go` + `go install github.com/wailsapp/wails/v2/cmd/wails@latest`）。
- 备选（见开放问题）：macOS 出 **universal** 单包（`-platform darwin/universal`）可省一份产物，但你要的是两份，默认按两份做。

---

## 7. 第七步：仓库结构 · 里程碑 · 风险 · 回滚

### 7.1 目录

```text
easy_hijack_avalon_8155/
├─ README.md
├─ docs/PLAN.md                  ← 本文件
├─ lite-apk/                     AndroidManifest.xml · src/(6 java) · res/ · assets/orbs/ · build.py
├─ desktop/                      Go(Wails) + frontend/ + tmpl/install.sh.tmpl
├─ tools/                        check_constants.py（install.sh 常量自检）· fetch-baseline.sh（从基线仓抄可复用文件）
├─ dist/                         产物（git 忽略）
└─ .github/workflows/            build-lite-apk.yml · build-desktop.yml（三平台矩阵）
```

### 7.2 里程碑

| 阶段 | 内容 | 判据 | 预估 |
|---|---|---|---|
| M0 | 方案确认（本文件）+ 开放问题收口 | 你回 8 条问题 | 1 轮 |
| M1 | 精简 APK 骨架：Manifest + 三按钮 + su 通道 | 车上三按钮全绿（含 V2/V4 验证） | 1 天 |
| M2 | 悬浮球迁移：球 + 环 + 应用页（沿用完整版几何） | 球拖拽/吸边/记忆、长按四向、单击全应用 | 1–2 天 |
| M3 | 电脑端：HTTP + 拖拽 + install.sh 生成 | 车机 `curl` 拉脚本 → 静默装 → 版本号变 | 2 天 |
| M4 | 三端产物 + CI + 公证/签名收口 | 三平台各跑一次装机闭环 | 1–2 天 |

### 7.3 风险与回滚

| 风险 | 触发形态 | 预案 | 回滚 |
|---|---|---|---|
| 精简版覆盖完整版后功能倒退 | 装完发现要遥测/商店/自更新 | 装前 `adb pull` 完整版 APK 备份（`dist/Avalon-0.1-beta-code40-native.apk` 已有） | 装回完整版（同签名直接覆盖，`pm install -r`） |
| 无 su → 按钮 1 失效 | 点按钮无反应/红字 | M1 就验 V2；无 su 则启用 cmd2 兜底（复用完整版 daemon 两脚本） | 不影响安装，只影响一个按钮 |
| 旧 daemon 残留 | 防火墙仍被周期清除、文件邮箱可被任意 app 写 | 首启提示 + 一键停 | `su -c 'sh /sdcard/c2/daemon.sh'` 可恢复 |
| `SYSTEM_ALERT_WINDOW` 本车需人工授 | 球不出现 | 引导去设置页（复用完整版 `overlaySettings()`） | 不影响其他功能 |
| 桌面端 8090 冲突 | 启不起来 | 自动顺延端口 + UI 明示 | — |
| macOS 未公证 + 未签名 | 双击打不开 | 文档写死右键打开/`xattr` | — |
| targetSdk 被误改 | 应用列表/沙发/工程模式同时变空 | CI 加断言：`versionCode`/`targetSdk` 变更必须走人工确认 | 回退 commit |

**变更前备份的三条固定动作**（每个阶段都执行）：
1. 仓：`git tag pre-M<n>-$(date +%s)`（本仓内可秒回）；
2. 车：`adb shell pm path com.autoai.appstore` + `adb pull` 现役 APK 到 `../_备份/<日期>/`；
3. 桌面端：服务根目录任何覆盖前先 `<name>.bak-<ts>`。

---

## 8. 需你确认的开放问题

1. **包名归属**：精简版沿用 `com.autoai.appstore` + `probe.jks`（=装上就覆盖完整版，车机上一个助手）？还是另起包名（=可与完整版共存，但会失去原厂清理白名单与语音入口，可能被静默卸载）？
2. **车机是否已 root（su/Magisk）**，且能否给 `com.autoai.appstore` 授 root？这决定「一键关闭防火墙」与静默安装的实现分叉（su 直干 vs cmd2+daemon 兜底）。
3. **旧 uid1000 守护**：精简版首启是否默认杀掉旧循环（安全上应该杀，功能上留着反而省事）？
4. **车机 Android 版本**：10 还是 11？（决定 §4 里几条待验证的收紧程度，也决定我按哪档写验收单）
5. **是否需要保留「一键恢复全功能 / 无障碍自愈」**？若已 root，整条链（AutoService/AutoDrive/护镖）可全删；若保留，代码量与权限都会回升。
6. **macOS 公证**：有 Apple Developer Program（可出 Developer ID 证书）吗？没有就按 ad-hoc + 用户手动放行写文档；有就补 `notarytool` 流程。
7. **Windows 签名**：接受 SmartScreen 黄条（不签），还是要走 Azure Trusted Signing（约 $10/月）？
8. **macOS 双包 vs universal**：按你要的两份产物（arm64 + x64）出？还是合并成一个 universal 包（体积约 2 倍、少一份维护）？

---

## 附：本方案不做的事

- 不写实现代码（等你确认 §8）；
- 不动 `avalon-assistant` 仓库（只从它抄文件，不回写）；
- 不动车机（M1 之前的 V1–V6 验证由你决定何时上真车）；
- 不做自动更新、不做遥测、不做商店、不做命令桥——精简版刻意不联网。
