# 精简版车机助手 + 电脑端分发器 · 方案 v0.3

> v0.3（2026-12-10）· 状态：**参数已定，等一句"开工"即进入 M1**
> v0.1 → v0.2：删 root、删 daemon、加原厂白名单、锁 SWX157、桌面端只走局域网、macOS 出 universal。
> v0.2 → v0.3：装机第 4 步**拆成两条命令**（不赌 `&&`）；补「白名单到底怎么自动的」机制全解；工程模式手动入口确认已实证。
> v0.3 → v0.4：**M1–M4 全部落地**（vc100 出包 / 白名单 / 桌面端 / CI），本文件转为交付记录。
> 基线：`metty777/avalon-assistant` @ `e002493`（code40，74 文件 / 31 类 / 9,450 行）

---

## 0. 结论摘要

1. **产品定位钉死了**：这个 APK 只服务**白纸车首次装机**（原厂未动、无 daemon、无钥匙、无无障碍），你们自己车永远跑完整版。因此精简版的一切设计前提是"**从零到可用，一次装完**"，而不是"长期运维"。

2. **零 root、零 daemon、零 cmd2**。两条腿都跑在 uid1000 上：白名单腿靠**原厂 normal 权限 binder**（装完即工作，不需要任何引导）；防火墙腿靠**无障碍代敲工程模式控制台**（要钥匙，钥匙由 install.sh 在控制台 `pm grant` 预置）。没有心跳、没有 `/sdcard/c2` 脚本交付、没有文件邮箱。

3. **裁到 11 个类 / 约 1,500 行 / 7 项权限**（完整版 31 类 / 9,450 行 / 23 权限），APK 约 250–350 KB。悬浮球**一行几何都不用重算**——完整版的环形坐标里，中央天然就是「所有应用」，只要把"工具"换成"沙发助手"。

4. **白名单是白纸车上唯一装完立刻生效的功能**（normal 权限、安装即授），所以它比防火墙按钮更应该做成全自动：首启全量提交 + 新装即入 + 15 分钟无条件重放，三件套缺一不可（完整版 12-08 实车事故的根因就是"已确认永不重放"）。

5. **电脑端只做局域网**：车机无法用网线连电脑，所以两端必须在同一 Wi-Fi/热点。桌面端 `bind 0.0.0.0`、UI 列出本机所有 IPv4 让你选、生成 `install.sh` 时把选中的 `IP:端口` 写进去。首次启动必须处理**系统防火墙放行**（macOS"允许传入连接"、Windows Defender 专用网络），否则车机连得上电脑却拉不到包——这是最容易卡住装机的一步。

6. **三端产物**：Windows x64 不签名（接受 SmartScreen）+ macOS **universal 单包**（ad-hoc 签名先跑通；钥匙串目前**没有** Developer ID Application 证书，只有 Apple Development，所以公证列为 M4 可选项，补证书即启用）。

---

## 1. 决策记录（两轮问答，已定）

| # | 决策项 | 决定 | 对方案的实质影响 |
|---|---|---|---|
| D1 | 目标车 | **白纸车首装**；自己车跑完整版 | 精简版可以在车上覆盖安装完整版，回滚=装回 code40 |
| D2 | 包名/签名 | 沿用 `com.autoai.appstore` + `probe.jks` | 保住原厂清理白名单与语音入口；版本号从 100 起 |
| D3 | 固件 | 仍为 **SWX157** | `AutoDrive` 的 `et_input`/`btn_run`、白名单事务码全部锁死，不做自适应 |
| D4 | 行驶限制 | **不做** | 不加 `android.car.*` 权限，只放一行"请在驻车时操作"文案 |
| D5 | daemon | **与白纸车无关** | 删 cmd2 邮箱、心跳判活、daemon 脚本交付、守护横幅；`/sdcard/c2d/` 只留 `fw_result` |
| D6 | 防火墙按钮 | 无障碍代敲工程模式控制台 | 权限 +1（`WRITE_SECURE_SETTINGS`）、类 +5 |
| D7 | 白名单 | **加**，并做齐相关功能 | 类 +3、权限 +1（normal）、组件 +1（前台服务） |
| D8 | 组网 | 同一局域网（网线不可行） | 桌面端列本机 IPv4 + 系统防火墙放行引导 |
| D9 | macOS | **universal 单包** | 一份 `.app` 覆盖 arm64+x64；公证可选 |
| D10 | Windows | 接受 SmartScreen 黄条 | 不签名，无安装器，裸 exe |
| D11 | Android 版本 | **11** | 适配表按 API 30 写；`targetSdk 22` 锁死策略不变 |
| D12 | 装机命令 | **拆两条**：`curl` 拉脚本、`sh` 跑脚本，各自独立进程 | 不赌 `&&`；脚本不继承调用方环境，`BASE_URL` 必须烧进文件 |
| D13 | 工程模式入口 | 白纸车可通过车机操作进入（**已实证**） | README 只留占位，实车路径待补一行 |
| D14 | 白名单语义 | 原厂 `com.desaysv.vehiclemonitor` 的 WhiteApps（**待你最后确认**） | 见 §4.4 机制全解 |

---

## 2. 第一步执行记录（仓库）

| 动作 | 结果 |
|---|---|
| `gh repo create easy_hijack_avalon_8155 --private` | `metty777/easy_hijack_avalon_8155`，`isPrivate=true`，匿名 API **404** |
| 初始 commit | `21e1d61` 仓库骨架与精简版定位 |
| 方案 v0.1 → v0.2 | `docs/PLAN.md`（本文件） |
| 本地路径 | `助手工程/easy_hijack_avalon_8155` |

**备份**：本仓只新建，未改任何既有文件（`avalon-assistant` 工作树干净、HEAD `e002493`）。
**回滚**：`gh repo delete metty777/easy_hijack_avalon_8155 --yes` + 删本地目录（源码独立前零损失）。

---

## 3. 基线源码提取（裁剪依据）

### 3.1 悬浮球：三块直接搬 + 一处必改

| 模块 | 位置 | 处理 |
|---|---|---|
| 可用区测量（临时透明窗拿真实 WM 坐标空间；`getWindowVisibleDisplayFrame`；`getRootWindowInsets`；SWX157 特判 `intersect(120,90,1920,720)`） | `OverlayService.java:206-263` | **原样搬**。没有它球会钻到原厂左导航栏底下 |
| `Orb`（58dp、slop、长按 500ms haptic、拖动夹紧、松手吸边、`orb.right`/`orb.height` 持久化） | `OverlayService.java:306-361` | **原样搬** |
| 环形几何（`r=min(90dp, min((w-c)/2,(h-c)/2))`、`dx=r·.866`、`dy=r·.5`、中央 `(dx,r)`／上 `(dx,0)`／左下 `(0,r+dy)`／右下 `(2dx,r+dy)`） | `OverlayService.java:442-472` | **原样搬**，第四项由"工具"改"沙发助手"；中央天然=所有应用 |
| 4×4 应用页 + 分页（每页 16、只留当前±1 页、fling 交给翻页） | `OverlayService.java:500-616` | **原样搬**，`queryIntentActivities(LAUNCHER)` 过滤系统与自身 |
| 前台服务 + 通知（channel `avalon_overlay`、id 1051） | `OverlayService.java:71,94-151` | **原样搬** |
| 昼夜主题（`desaysv_display_theme_color` + `uiMode` 兜底） | `OverlayService.java:174-194` | **原样搬** |
| 与 `MainActivity.visible` 的收球联动 | `OverlayService.java:94-111` | **必改**：球常驻，删 `assistantVisible` 分支 |

### 3.2 白名单：两个类整搬 + 一个页面新写

| 文件 | 位置 | 处理 | 行数 |
|---|---|---|---|
| `WhitelistClient` | 完整版整类 | 原样搬：服务四要素校验 → `bindService` → `transact(1, StringList)` → `readException()+readInt()`（1=成功）；100 包/批、10s 超时、批间 250ms | 232 |
| `GuardianService` | 完整版 188 行 | 裁到 ~110：只留 `reconcile`/`applyReplay`/`finish` + 安装广播 + 15min 全量重放；删 Telemetry、ensureDaemon、remoteBridge | ~110 |
| `WhitelistScreen` | `NativeTools.whitelist()`+`packages(true)` | 合成一页：自动开关 / 多选列表 / 提交 / 状态 | ~120 |

### 3.3 权限盘点（完整版 23 项，逐项去留见 §5）

---

## 4. 精简版界定

### 4.1 类与组件（11 类 / 6 组件 / ~1,500 行）

| 文件 | 职责 | 来源 | 行数 |
|---|---|---|---|
| `MainActivity` | 三按钮 + 白名单入口 + 状态回显 | 新写 | ~240 |
| `OverlayService` | 球 + 环 + 应用页 | 672 → 裁 | ~430 |
| `WhitelistClient` | 原厂白名单 binder 客户端 | 整搬 | ~232 |
| `GuardianService` | 15min 全量重放 + 安装广播 | 188 → 裁 | ~110 |
| `WhitelistScreen` | 白名单 UI | 合写 | ~120 |
| `AutoService` | 无障碍（平时不工作） | 整搬 | ~140 |
| `AutoDrive` | 代敲工程模式（滚菜单→填 `et_input`→点 `btn_run`→回程三级） | 整搬 | ~171 |
| `SelfEnable` | 写无障碍列表 + toggle 重挂 | 裁（去输入法/沙发保险丝） | ~120 |
| `RebindReceiver` | +800ms 闹钟兜底写回 | 整搬 | 22 |
| `UiKit` | `dp/text/col/row/shape/press/card` | `NativeUi` 裁 | ~90 |
| `StartupReceiver` | 开机起球 + 起白名单服务 | 改 | ~30 |

组件：1 activity + 2 service（Overlay / Guardian）+ 1 a11y service + 1 receiver（Startup）+ 1 receiver（Rebind）= **6**（完整版 9）。

### 4.2 三个按钮

| 按钮 | 链路 | 成功判据 |
|---|---|---|
| **一键关闭防火墙** | 有钥匙：`SelfEnable` 自写无障碍 → `AutoDrive` 进 `dsvengmode` → 滚到「以太网检测」→ 填命令 → `btn_run` → BACK×2/HOME 回助手 → 读 `/sdcard/c2d/fw_result` | 文件内容 `204` → 绿「外网已通」；`000`/超时 → 红「未放行」；无钥匙 → 只打开工程模式并在屏幕上给出单行命令让用户手输 |
| **打开沙发助手** | `getLaunchIntentForPackage("com.shafa.markethd")` | 未装 → 提示走 install.sh |
| **打开工程模式** | `getLaunchIntentForPackage("com.desaysv.dsvengmode")`，缺省 `setClassName(…activity.MainActivity)` | 同完整版实证 |

控制台里敲的**只有一条**：`sh /sdcard/c2/fw.sh`

> 刻意不敲长命令：完整版在这个控制台里实证能跑的是 `sh /sdcard/c2/daemon.sh` 这种「单条 + 无分号 + 无引号」形态；控制台对 `;`、`$(...)`、管道的支持未验证（也可能被 shell 拆分方式弄坏）。所以把逻辑放进脚本、由 app 启动时写入 `/sdcard/c2/fw.sh`，控制台只负责执行一个文件——把不确定性收敛到 0。

`fw.sh`（app 写入，约 10 行）：

```sh
#!/system/bin/sh
setprop vendor.sviptables.clear 0
setprop vendor.sviptables.clear 1
C=$(curl -m 4 -s -o /dev/null -w '%{http_code}' http://connect.rom.miui.com/generate_204)
[ "$C" != "204" ] && C=$(curl -m 4 -s -o /dev/null -w '%{http_code}' http://www.baidu.com/)
echo "$C" > /sdcard/c2d/fw_result
```

> 判定不依赖读屏（`tv_result` 是否吐 stdout 未实证），靠文件回读；`curl` 不在则退 `www.baidu.com` HEAD（待验证 V4）。

### 4.3 悬浮球

```text
            ┌──────────┐
            │   主页    │   ← 正上
            └──────────┘
   ┌────────┐ ┌────────┐ ┌────────┐
   │  返回   │ │所有应用 │ │沙发助手 │   ← 左下 / 中央 / 右下
   └────────┘ └────────┘ └────────┘
```

单击球 → 直接弹 4×4 全部应用；长按 → 环；点空白收起；可拖可吸边、位置跨重启记忆；随车机昼夜换色；**常驻**（助手在前台也在）。

### 4.4 白名单模块（六条功能 + 需要什么）

**功能面**

1. 首启全量提交（自己 + 全部第三方包，白纸车通常只有自己）；
2. 新装即入（`PACKAGE_ADDED` → 60s 内自动补交）；
3. 15 分钟无条件全量重放（`add` 幂等；不看"已确认"差集）；
4. 手动多选批量提交（返回逐项 `confirmed`）；
5. 状态三态明示：`原厂服务可用 · 已确认 N 项` / `此设备未提供原厂白名单服务` / `无法连接原厂白名单服务`；
6. 与防火墙的语义区分写进副标题（白名单=交给原厂管家；防火墙=关 sviptables 总闸），两个功能不合并。

**需要什么**

| 类别 | 内容 |
|---|---|
| 代码 | `WhitelistClient`（整搬）+ `GuardianService`（裁）+ `WhitelistScreen`（新）= ~460 行 |
| 权限 | `com.desaysv.vehiclemonitor.WHITE_APPS_SERVICE`（**normal，安装即授，无需 grant**） |
| 组件 | 1 个前台服务（channel `avalon_guardian`、id 1052）+ 安装广播接收器 |
| 依赖 | 原厂 `com.desaysv.vehiclemonitor` 必须存在、exported、FLAG_SYSTEM、`service.permission` 等于该权限名（四要素全部校验，任一不满足就不 bind） |
| 不需要 | root、su、daemon、`QUERY_ALL_PACKAGES`、`PACKAGE_USAGE_STATS` |

**机制全解（白名单到底怎么"自动"的）**

先澄清一个词：完整版里"守护"指两个**毫无关系**的东西，这是最容易记混的地方。

| 叫法 | 实体 | 身份 | 干什么 | 和白名单的关系 |
|---|---|---|---|---|
| `GuardianService` | **APK 内的 Java 前台服务** | 普通 app uid，零特权 | 白名单重放 + 拉起远程桥 | **就是它做的自动白名单** |
| `daemon.sh` / `daemon_body.sh` | **uid1000 shell 循环** | 工程模式控制台/开机拉起 | cmd2 执行、防火墙重放、appops、心跳 | **完全无关** |

所以：**自动白名单不需要 daemon、不需要 root、不需要钥匙、不需要联网**，只要 app 自己被系统跑起来即可。白纸车装完那一刻它就该是绿的。

具体机制，四层：

1. **权限门**：`com.desaysv.vehiclemonitor.WHITE_APPS_SERVICE` 是 `normal` 级 → 安装即授、无弹窗。这决定了普通第三方 app 能直接 `bindService` 到原厂管家，不需要任何特权。
2. **服务四要素校验**（防止绑到冒名服务上）：`resolveService(new Intent("vehiclemonitor.aidl.WHITE_APPS_SERVICE").setPackage("com.desaysv.vehiclemonitor"))`，然后逐项要求 `packageName` 匹配、`exported=true`、`enabled=true`、`applicationInfo.flags & FLAG_SYSTEM != 0`、`serviceInfo.permission` 恰等于该权限名。任一不符 → 不 bind，UI 明示"此设备未提供原厂白名单服务"。
3. **一次 binder 调用 = 提交一批包名**：
   ```text
   data.writeInterfaceToken("com.desaysv.vehiclemonitor.aidl.WhiteAppsRemote")
   data.writeStringList(包名列表)          // 每批 ≤100 个
   binder.transact(IBinder.FIRST_CALL_TRANSACTION, data, reply, 0)
   reply.readException(); status = reply.readInt()   // 1 = 原厂管家已确认添加
   ```
   批间 250ms，单批 10s 超时；只有 `status == 1` 才算成功并把包名记进 `confirmed`。
4. **三路触发，缺一不可**：

| 触发 | 时机 | 作用 |
|---|---|---|
| 服务创建/开机 | `GuardianService.onCreate` → `reconcile()` | 装完立刻、重启立刻补一次 |
| 安装广播 | `PACKAGE_ADDED/REMOVED/REPLACED` → `reconcile()` | 用户装沙发管家后 60s 内自动入列 |
| 15 分钟周期 | 上轮 `finish()` 里 `postDelayed(replay, 15min)` | **无条件全量重放**，不看差集 |

**为什么第三条必须"无条件全量"而不是"只补缺的"**：12-08 实车事故的根因就是旧语义"已确认永不重放"——原厂服务端那份名单被清零（重启/管家自更新/用户清数据），而 app 侧 `whitelist.confirmedInstalls` 记账仍然写着"我加过了"，于是再也不补，B 站类应用从此没网（表现是"心跳活着、功能全死"）。`add` 本身是幂等的，重复提交已在名单里的包零副作用，所以宁可按 15 分钟全量重放：**清零后最坏 15 分钟内自愈**。

**目标集合**：`getInstalledPackages` 里"自己 + 所有非系统包"（`FLAG_SYSTEM`/`FLAG_UPDATED_SYSTEM_APP` 排除，自己的包名显式保留）。白纸车首装时通常只有自己一个，所以 UI 显示 `已确认 1 项` 就是正常态。

**白纸车上的实际时间线**

| 时刻 | 发生什么 |
|---|---|
| T+0 装完首启 | 前台服务起来 → 立即全量提交 → 状态行 `已确认 1 项` |
| T+60s 装沙发管家 | 收到安装广播 → 自动补交 → `已确认 2 项` |
| 每 15min | 静默全量重放一次，失败重试用同一节奏 |
| 断电重启 | `BOOT_COMPLETED` → 服务自起 → 再补一次 |

**验收（白纸车）**：W1 bind 成功且 `status=1`；W2 装沙发管家后 60s 内 `已确认` 从 1 变 2；W3 隔 20 分钟重放仍在跑；W4 停用原厂服务后不崩、只显示不可用；W5 断电重启自动恢复。

**风险**：事务码 `FIRST_CALL_TRANSACTION` 与 `DESCRIPTOR=com.desaysv.vehiclemonitor.aidl.WhiteAppsRemote` 是 jadx 硬编码，SWX157 已实证但白纸车若批次不同要现场复验（V5）；`status≠1` 的完整语义未知，不猜。

### 4.5 体积与版本

- APK 约 **250–350 KB**（完整版 10.7 MB 里 10.2 MB 是沙发管家安装包与车辆配图，全部不带）；
- `versionCode` 从 **100** 起，`versionName` `1.0-lite`（车上现有 35/36/40，必须更高才能覆盖）。

---

## 5. 权限与系统适配

### 5.1 权限终表（23 → 7）

| # | 权限 | 声明位置 | 用途 | 精简版 | 缺失/误配后果 | 获取方式 / 备选 |
|---|---|---|---|---|---|---|
| 1 | `WRITE_SECURE_SETTINGS` | Manifest | 自写无障碍列表（钥匙） | ✅ | 缺：无法自开无障碍 → 防火墙按钮降级为"帮你打开工程模式、你手输" | install.sh 在控制台 `pm grant`（uid1000）；备选：手动一条 `pm grant` |
| 2 | `SYSTEM_ALERT_WINDOW` | Manifest | 悬浮球 | ✅ | 缺：`wm.addView` 抛 `SecurityException`，球不可见 | `targetSdk 22` 安装即授（V2 复核） |
| 3 | `FOREGROUND_SERVICE` | Manifest | 球 + 白名单两个常驻服务 | ✅ | 缺：8.0+ `startForegroundService` 5s 没 `startForeground` → 崩溃 | 无（必需） |
| 4 | `RECEIVE_BOOT_COMPLETED` | Manifest | 开机起球、起白名单重放 | ✅ | 缺：重启后要手点一次 | Magisk 脚本（本方案不用 root） |
| 5 | `com.desaysv.vehiclemonitor.WHITE_APPS_SERVICE` | Manifest | 调原厂白名单 | ✅ | 缺：`checkPermission` 不过 → 直接不 bind，白名单整块失效 | normal，安装即授 |
| 6 | `WRITE_EXTERNAL_STORAGE` | Manifest | 写 `/sdcard/c2d/fw_result` | ✅ | 缺：控制台写不进结果文件 → 只能盲判 | `targetSdk 22` 安装即授 |
| 7 | `READ_EXTERNAL_STORAGE` | Manifest | 读回结果文件 | ✅ | 同上 | 同上 |
| — | `QUERY_ALL_PACKAGES` | — | — | ❌ 删 | 无（`targetSdk 22` 不受包可见性过滤） | 若上调 targetSdk 必须补 |
| — | `REQUEST_INSTALL_PACKAGES` | — | — | ❌ 删 | 无（静默装走控制台 `pm install`，不用安装器） | — |
| — | `INTERNET` / `ACCESS_NETWORK_STATE` / `ACCESS_WIFI_STATE` | — | 遥测/商店/命令桥 | ❌ 删 | 无（精简版不联网；`curl` 探测在控制台里跑） | 要加自更新时再加回 |
| — | 7 项 `android.car.*` + `desaysv.permission.PLATFORM_CARINFO_SERVICE` | — | 车辆数据 | ❌ 删 | 无 | — |
| — | `PACKAGE_USAGE_STATS` / `KILL_BACKGROUND_PROCESSES` / `REQUEST_DELETE_PACKAGES` | — | 后台清理/卸载 | ❌ 删 | 无 | — |

### 5.2 uid1000 侧能力（不在 APK 声明里，由控制台身份提供）

| 能力 | 谁执行 | 用途 |
|---|---|---|
| `pm install-create/write/commit` | install.sh（控制台 uid1000，一条命令一个进程） | 流式静默装，不弹安装器 |
| `pm grant … WRITE_SECURE_SETTINGS` | 同上 | 预置钥匙 |
| `setprop vendor.sviptables.clear 0/1` | AutoDrive 代敲的控制台命令 | 关防火墙 |
| `curl -m 900 -o /sdcard/c2/install.sh http://PC:8090/install.sh` | 用户手输（一次） | 首次引导 |
| `am start -n com.autoai.appstore/cn.metty.avalon.MainActivity` | install.sh 尾部 | 装完直接打开 |

> **为什么不全自动**：钥匙只能由 uid1000 授，而 uid1000 只在工程模式控制台里；控制台无法被 app 拉起（是用户手动进入的系统界面）。所以**首装必然有一次人工**，之后全自动。这是本方案唯一的"人工步骤"。

### 5.3 targetSdk 锁 22（逐档上调的代价）

| 上调到 | 立刻发生 | 对本项目 |
|---|---|---|
| 23 | 运行时权限；SAW 变 appop | 球要人工去设置页开 |
| 26 | `REQUEST_INSTALL_PACKAGES` 变 appop；FGS 5s | 装包路径改 |
| 29/30 | 分区存储；包可见性过滤（≥30 才生效） | `/sdcard` 失效；应用列表/沙发/工程模式**静默变空** |
| 31+ | 通知权限；精确闹钟；PendingIntent 可变性 | 前台通知被吞 |
| 33/34 | 通知运行时授权；FGS 类型强制 | 必须申报类型，否则启动即崩 |

### 5.4 待验证（上白纸车前逐条）

| # | 项 | 命令 |
|---|---|---|
| V1 | 白纸车 Android 11 / API 30 复核 | `getprop ro.build.version.release` / `.sdk` |
| V2 | SAW 是否装完即授 | `appops get com.autoai.appstore SYSTEM_ALERT_WINDOW` |
| V3 | 固件内工程模式视图 id 不变 | `uiautomator dump` 后 grep `et_input`/`btn_run` |
| V4 | 控制台里 curl 是否存在、探测 URL 是否可达 | 控制台手输 `command -v curl; curl -m4 -o /dev/null -w '%{http_code}' http://connect.rom.miui.com/generate_204` |
| V5 | 白名单服务四要素 | `dumpsys package com.desaysv.vehiclemonitor \| grep -i -A2 white` |
| V6 | 控制台 `pm install` 返回码语义 | `pm install-create` 手工跑一次看输出 |
| V7 | 车机能否访问电脑 8090 | 车机侧 `curl -m3 http://<PC-IP>:8090/healthz` |

---

## 6. 白纸车装机流程（端到端）

```text
① 电脑开 easy_hijack（同一局域网，防火墙放行 8090）
② 车机连同一 Wi-Fi/热点
③ 车机进「工程模式 → 以太网检测」（控制台 = uid1000；白纸车进入方式已实证，路径待补进 README）
④ 两条命令，各自独立进程，绝不拼接：
     命令一：curl -m 900 -o /sdcard/c2/install.sh http://<PC-IP>:8090/install.sh
     命令二：sh /sdcard/c2/install.sh
⑤ 脚本：size/sha 校验 → pm install-create/write/commit → pm grant 钥匙 → am start 打开助手
⑥ 助手首启：自写无障碍列表（有钥匙）→ 球出现 → 白名单自动提交（无需钥匙）
⑦ 用户点「一键关闭防火墙」→ AutoDrive 跑一趟 → 回助手 → 绿
```

**为什么必须是两条**：本车控制台"一条命令一个进程"，`&&` 是否被支持未验证（也不赌）；而且第二条进程与第一条**不共享环境变量、不共享工作目录**，所以 `BASE_URL` 不能靠 `export` 传，必须由桌面端在生成脚本时**烧进文件**。同理，脚本要覆盖地址只能靠参数：`sh /sdcard/c2/install.sh http://<PC-IP>:<port>`。

**降级路径**（第 ⑤ 步没跑或钥匙没给）：按钮 1 只打开工程模式，并把那行命令显示在屏幕上供手输；白名单与悬浮球不受影响。

---

## 7. 电脑端（局域网形态）

### 7.1 组网（两种都支持，UI 自动识别）

| 形态 | 电脑 IP 通常为 | 说明 |
|---|---|---|
| 电脑连手机热点，车机也连该热点 | 192.168.x.x | 最常见 |
| 电脑开热点（macOS 互联网共享 / Win 移动热点），车机连电脑 | 192.168.2.1 / 192.168.137.1 | 电脑即网关，需放行入站 |

UI 顶部列出**本机所有非回环 IPv4**（接口名 + 地址），点选即设为 `BASE_URL`；旁边给一条可直接复制的车机命令。

### 7.2 服务

| 项 | 规格 |
|---|---|
| 端口 | 默认 **8090**，占用自动顺延 8091–8099，UI 显示实际端口；可改并持久化 |
| 监听 | `0.0.0.0` |
| 路由 | `GET /` 列表 · `GET /f/<name>` 下载 · `GET /install.sh` 现算生成 · `GET /healthz` · `GET /api/state` |
| 服务根 | macOS `~/Library/Application Support/easy_hijack/www/`；Windows `%APPDATA%\easy_hijack\www\` |
| 首次启动 | macOS 弹"是否允许接受传入网络连接"→ 允许；Windows Defender 弹窗勾"专用网络"（或 `netsh advfirewall firewall add rule name="easy_hijack" dir=in action=allow protocol=TCP localport=8090`） |

### 7.3 拖拽

拖入 `.apk` → 落服务根 → Go 直接解 APK 内二进制 `AndroidManifest.xml` 取 `pkg/versionCode/versionName`，自算 `sha256` → 列表即时可下载；同名先备份 `.bak-<ts>`。拖拽路径用 Wails `runtime.OnFileDrop`（v2.5+），不满足则退"HTML5 drop + 选择文件按钮"。

### 7.4 install.sh 模板（现算注入）

```sh
#!/system/bin/sh
# 由 easy_hijack 桌面端生成；__X__ 为生成时注入
BASE=__BASE__; APK=__APK__; SZ=__SZ__; SHA=__SHA__; VC=__VC__; PKG=com.autoai.appstore
L=/sdcard/c2/install.log; exec 2>&1; : > "$L"            # 全量落日志（控制台输出会被截断/中文乱码）
log(){ echo "$@" >> "$L"; }
[ -n "$1" ] && BASE="${1%/}"                              # 参数可覆盖地址
# 1) 下载  2) size 校验  3) sha256 校验（无 sha256sum 则明告跳过）
# 4) pm install-create → install-write(流式) → install-commit
# 5) pm grant WRITE_SECURE_SETTINGS → 6) am start → 7) dumpsys 回读 versionCode
# 任一步失败 log XXX_BAD 并 exit 1；全绿 log LITE_OK vc=$VC；末尾 cat "$L"
```

- **不依赖 `&&`、不依赖调用方环境**：地址、文件名、期望值全部烧进文件；日志全 ASCII，末尾 `cat` 一次把结论吐到控制台（完整版 `s36.sh` 同款做法，已实证）。
- 不需要 `su`：控制台本身就是 uid1000。

---

## 8. 三端产物

| | Windows x64 | macOS universal |
|---|---|---|
| 构建 | `wails build -platform windows/amd64` | `wails build -platform darwin/universal` |
| 产物 | `easy_hijack.exe`（裸二进制，无安装器） | `easy_hijack.app`（zip 分发） |
| 签名 | **不签**（接受 SmartScreen：更多信息→仍要运行） | 先 **ad-hoc** `codesign --force --deep -s -`；证书就绪后切 Developer ID |
| 公证 | 不做 | **可选**：`codesign --options runtime --sign "Developer ID Application: …"` → `xcrun notarytool submit --keychain-profile …` → `xcrun stapler staple` |
| 首次运行 | 解压即用；Defender 询问放行网络 | 右键→打开（或 `xattr -dr com.apple.quarantine`）；防火墙弹窗点允许 |
| 卸载 | 删 exe + `%APPDATA%\easy_hijack` | 拖废纸篓 + `~/Library/Application Support/easy_hijack` |
| 体积 | ~15 MB | ~30 MB（双架构） |
| 运行时 | WebView2（Win10/11 自带） | 无（WKWebView） |

**关于你的 Developer ID**：本机钥匙串目前只有 `Apple Development: jessca0723@163.com`，**没有 Developer ID Application** 证书。要用公证需：Xcode → Settings → Accounts → Manage Certificates → `+` → Developer ID Application（需付费开发者账号）；生成后 `security find-identity -v -p codesigning` 能看到才算可用。这不挡 M4——先用 ad-hoc 出包，证书好了我补公证流水线。

---

## 9. 仓库结构 · 里程碑 · 风险 · 回滚

### 9.1 目录

```text
easy_hijack_avalon_8155/
├─ README.md · docs/PLAN.md
├─ lite-apk/        manifest · src/(11 java) · res/ · assets/orbs/ · build.py
├─ desktop/         Go(Wails) + frontend/ + tmpl/install.sh.tmpl
├─ tools/           check_constants.py · fetch-baseline.sh
├─ dist/            （git 忽略）
└─ .github/workflows/   build-lite-apk.yml · build-desktop.yml
```

### 9.2 里程碑

| 阶段 | 内容 | 判据 | 状态 |
|---|---|---|---|
| M0 | 方案确认（本文件） | D1–D14 落定 | ✅ |
| M1 | 骨架：Manifest + 三按钮 + 无障碍代敲链 + install.sh | vc100 出包；本机静态核对 13 项全绿 | ✅ |
| M2 | 悬浮球：环 + 4×4 应用页 | 代码就位（真车手感待验收单第 3–6 条） | ✅ |
| M3 | 白名单：`WhitelistClient` + `GuardianService` + 页面 | 单元/编译通过；W1–W6 待真车 | ✅ |
| M4 | 桌面端 + 三端产物 + CI | 本机 universal `.app` 起服务 + 拉 install.sh 验证通过；CI 出 Windows/macOS zip | ✅ |

> 交付记录：APK `dist/AvalonLite-1.0-code100.apk`（10232757 B / `a3f96aa7…` / 7 权限 / 6 组件 / 12 类 2,437 行 / 内置沙发管家）；
> 桌面端 `desktop/`（Go 1,285 行 + 前端 468 行，6 个单测）；验收单见 [`验收_M1.md`](验收_M1.md)。

### 9.3 风险与回滚

| 风险 | 预案 | 回滚 |
|---|---|---|
| 首装钥匙没给到 → 按钮 1 只能手输 | install.sh 把 `pm grant` 放最后一行并回读 | 手输一条 `pm grant` |
| 工程模式视图 id 变（固件批次） | M1 前跑 V3 dump 一次 | `byText("运行")` 兜底已在内 |
| 原厂白名单事务码变 | M3 前跑 V5 | 白名单整块降级为"仅 UI 提示不可用"，不影响其余 |
| 电脑防火墙拦截 | UI 内置一键提示 + `netsh` 命令 | 关掉防火墙临时验证 |
| 8090 被占（本机跑过 queuebridge） | 自动顺延 + 明示 | — |
| 精简版覆盖完整版后想回去 | 备份 code40 APK | 同签名覆盖安装 |

**每阶段固定备份**：`git tag pre-M<n>`；车上 `adb pull` 现役 APK 到 `../_备份/<日期>/`；桌面端覆盖前 `.bak-<ts>`。

---

## 10. 还需你确认（一条）+ 我的默认值

1. **白名单确认一句**：就是指原厂 `com.desaysv.vehiclemonitor` 的 WhiteApps（§4.4 机制全解就是完整版那套，`GuardianService` 做的，与 shell daemon 无关）。你确认后这一项关掉。

~~工程模式入口~~ 已确认白纸车可进入（D13），README 里先留占位 `实车路径：<待补>`，你哪会儿想起来贴一行我就补上——**不阻塞 M1**。

其余按默认：`bind 0.0.0.0`、端口 8090 顺延、Windows 不签、macOS 先 ad-hoc 后补公证、`versionCode` 100 起、装机两条命令、控制台只敲 `sh /sdcard/c2/fw.sh`。

---

## 附：本方案不做的事

- 不写实现代码（等 M0 确认）；
- 不动 `avalon-assistant`（只抄文件）；
- 不做遥测、商店、命令桥、后台清理、车辆数据、输入法切换；
- 不做 daemon / cmd2 / 心跳（白纸车无此概念）。
