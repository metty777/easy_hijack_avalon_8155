# desktop —— easy_hijack 分发器（Go + Wails v2）

单窗口桌面应用：启动即在 **8090**（自动顺延）起一个只面向局域网的 HTTP 服务。
**把 APK 拖进窗口 → 立刻按模板生成 `install.sh` 写进服务根目录**，车机控制台 `curl` 拉取后执行即可。

生成时机（三处，保持磁盘那份永远与当前服务面一致）：
1. `Add()` 收下 APK（拖拽/选择文件）；
2. `Start()` 拿到实际端口（端口顺延后 BASE 要跟着变）；
3. `SetBaseIP()` 换了局域网 IP。

服务根里没有 APK 时，`install.sh` 会被删掉 —— 绝不让车机装到上一个包。

## 为什么是 Go + Wails，不是 Electron

- 核心就是「HTTP 服务 + 拖拽 + 模板渲染」，Go 的 `net/http` + `embed` 是基线仓库已有的惯用法；
- 产物 ~15 MB/端（Electron ~150 MB）；
- 三端都能在 GitHub Actions 原生 runner 上出（`windows-latest` / `macos-14`），
  本机零 Go/Rust 也不影响出包。

## 结构

```
desktop/
├─ main.go                 Wails 启动 + 窗口参数（1180×780，深色）
├─ app.go                  前端可调方法（window.go.main.App.*），全部返回 JSON 字符串
├─ internal/hub/
│  ├─ hub.go               HTTP 服务 / 文件台账 / install.sh 渲染（纯 Go，可单测）
│  ├─ axml.go              极简 AXML 解析：从 APK 里读 package/versionCode/versionName
│  ├─ install.sh.tmpl      ⚠️ 与 tools/install.sh.tmpl 逐字一致（有单测把关）
│  └─ hub_test.go          6 个测试：真 APK 解析 / 模板一致 / 渲染 / 备份 / 路由 / 端口顺延
├─ frontend/               无构建步骤的静态页（index.html + app.css + app.js）
├─ wails.json
└─ build/                  appicon.png（源图）+ bin/（产物，git 忽略）
```

## 端点（车机/浏览器都能直接打）

| 方法 | 路径 | 说明 |
|---|---|---|
| GET | `/` `/api/state` | 状态 JSON（端口、IP 列表、文件台账、install 地址） |
| GET | `/healthz` | 存活探针，返回 `ok` |
| GET | `/install.sh` | 直接读服务根里的 `install.sh`（上传即生成；文件被删则现算兜底） |
| GET | `/f/<name>` | 下载（`http.ServeFile`，支持 Range） |

无鉴权——定位是局域网一次性装机工具；只监听、不主动连车。

## 状态与配置

- 配置：`~/Library/Application Support/easy_hijack/prefs.json`（macOS） / `%APPDATA%\easy_hijack\prefs.json`（Windows）
- 服务根：同目录下 `www/`（可在界面里换）
- 同名文件覆盖前自动备份 `xxx.apk.bak-<时间戳>`

## 构建

### 本地：macOS 推荐用脚本（不依赖 wails CLI）

```bash
export CGO_LDFLAGS="-framework UniformTypeIdentifiers"   # Xcode 27+ 必需
bash tools/build_macos_app.sh universal                  # 产物：desktop/build/bin/easy_hijack.app
```

脚本做四件事：两个架构 `go build` → `lipo` → 组装 `Contents/{MacOS,Resources,Info.plist}` + `iconutil` 生成 icns →
`codesign`（有 Developer ID 就用，否则 ad-hoc）。

> **为什么不用 `wails build` 出 .app**：wails v2.11 的 CLI 在 Go 1.27 上会报
> `internal error: package "encoding/binary" without types was imported from …internal/hub`；
> 而 `go build -tags desktop,production` 本身完全正常。CI 用 Go 1.23 走 wails CLI / 本脚本都不受影响。

### Windows x64：必须走 wails CLI（要 WebView2 loader 与 exe 资源）

```powershell
go install github.com/wailsapp/wails/v2/cmd/wails@v2.11.0
cd desktop
wails build -platform windows/amd64 -clean      # 产物：desktop\build\bin\easy_hijack.exe
```

### 单元测试（不需要 GUI）

```bash
cd desktop
go vet ./...
go test ./... -count=1
```

## 三端产物与签名

| | Windows x64 | macOS universal（arm64+x64 一个包） |
|---|---|---|
| 产物 | `easy_hijack.exe`（单文件，无安装器、无压缩包） | `easy_hijack.app` + `easy_hijack-macos-universal.dmg`（Release 只发 dmg） |
| 签名 | **不签**（接受 SmartScreen「更多信息→仍要运行」） | 默认 **ad-hoc**；有证书时脚本自动用 Developer ID |
| 公证 | 不做 | 可选，见下 |
| 首次运行 | 解压即用；Windows Defender 弹窗勾「专用网络」 | 右键→打开，或 `xattr -dr com.apple.quarantine easy_hijack.app`；系统防火墙弹「允许接受传入连接」→ 允许 |
| 卸载 | 删 exe + `%APPDATA%\easy_hijack` | 拖废纸篓 + `~/Library/Application Support/easy_hijack` |

### 若要公证（需 Apple Developer Program 的 Developer ID Application 证书）

```bash
# 1) 确认证书在钥匙串里
security find-identity -v -p codesigning | grep "Developer ID Application"
# 2) 用证书签（脚本已支持：设 AVALON_CODESIGN_IDENTITY 或自动挑第一张 Developer ID）
AVALON_CODESIGN_IDENTITY="Developer ID Application: <名字> (<TEAMID>)" bash tools/build_macos_app.sh universal
# 3) 提交公证并装订
ditto -c -k --keepParent desktop/build/bin/easy_hijack.app /tmp/eh.zip
xcrun notarytool submit /tmp/eh.zip --keychain-profile <profile> --wait
xcrun stapler staple desktop/build/bin/easy_hijack.app
```

`<profile>` 由 `xcrun notarytool store-credentials <profile>` 一次性写入（用 App Store Connect API Key 或 Apple ID + 专用密码）。

## 已知环境坑

| 现象 | 原因 | 处理 |
|---|---|---|
| `ld: symbol(s) not found: _OBJC_CLASS_$_UTType` | Xcode 27+ 把 UTType 拆进 `UniformTypeIdentifiers` 框架，wails 的 ObjC 未显式链接 | 设 `CGO_LDFLAGS="-framework UniformTypeIdentifiers"`（脚本已内置） |
| `internal error: package … without types` | wails CLI v2.11 + Go 1.27 组合 | 用脚本出 macOS；Windows 用 wails CLI + Go 1.23（CI 配置） |
| `base` 里出现 `198.18.x.x` | 本机有 VPN/隧道虚拟网卡 | 界面里点选真实局域网 IP 即可 |
| 车机连不上 8090 | 系统防火墙拦入站 | macOS 允许传入连接；Windows `netsh advfirewall firewall add rule name="easy_hijack" dir=in action=allow protocol=TCP localport=8090` |
