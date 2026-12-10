#!/usr/bin/env bash
# build_macos_app.sh —— 不依赖 wails CLI 的 macOS .app 组装脚本（兜底/CI 之外的本地出包）
#
# 为什么需要它：wails v2.11 的 `wails build` 在「路径含空格/中文 + 新版 Xcode」环境下会报
#   internal error: package "encoding/binary" without types was imported from …internal/hub
# 而 `go build -tags desktop,production` 本身是好的。这里直接自己做 .app 组装：
#   go build(两个架构) → lipo → Contents/{MacOS,Resources,Info.plist} → iconutil → codesign(ad-hoc)
#
# 用法：tools/build_macos_app.sh [universal|arm64|amd64]
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
ARCH="${1:-universal}"
DESKTOP="$ROOT/desktop"
OUT="$DESKTOP/build/bin/easy_hijack.app"
BIN="$OUT/Contents/MacOS/easy_hijack"

export GOFLAGS="${GOFLAGS:-}"
# Xcode 27+ 的 SDK 把 UTType 拆到独立框架，wails 的 ObjC 代码没显式链接它 → 手动补
export CGO_LDFLAGS="${CGO_LDFLAGS:--framework UniformTypeIdentifiers}"
export MACOSX_DEPLOYMENT_TARGET="${MACOSX_DEPLOYMENT_TARGET:-11.0}"

cd "$DESKTOP"
rm -rf "$OUT"
mkdir -p "$OUT/Contents/MacOS" "$OUT/Contents/Resources"

echo "==> go build ($ARCH)"
case "$ARCH" in
  universal)
    GOARCH=arm64 go build -tags desktop,production -trimpath -o /tmp/eh_arm64 .
    # 交叉编译 amd64 必须显式给 CC 与 -arch，否则 Go 会关掉 cgo（wails 的 darwin 前端全是 cgo）
    if CGO_ENABLED=1 GOARCH=amd64 CC=clang CXX=clang++ \
         CGO_CFLAGS="-arch x86_64" \
         CGO_LDFLAGS="-arch x86_64 -framework UniformTypeIdentifiers" \
         go build -tags desktop,production -trimpath -o /tmp/eh_amd64 . ; then
      lipo -create -output "$BIN" /tmp/eh_arm64 /tmp/eh_amd64
    else
      echo "!! amd64 切片构建失败，退回 arm64 单架构" >&2
      cp /tmp/eh_arm64 "$BIN"
    fi
    ;;
  arm64) GOARCH=arm64 go build -tags desktop,production -trimpath -o "$BIN" . ;;
  amd64) GOARCH=amd64 go build -tags desktop,production -trimpath -o "$BIN" . ;;
  *) echo "未知架构：$ARCH" >&2; exit 2 ;;
esac
chmod +x "$BIN"

echo "==> 图标"
ICONSET="$(mktemp -d)/icon.iconset"
mkdir -p "$ICONSET"
for size in 16 32 64 128 256 512; do
  sips -z "$size" "$size" build/appicon.png --out "$ICONSET/icon_${size}x${size}.png" >/dev/null
  sips -z $((size * 2)) $((size * 2)) build/appicon.png --out "$ICONSET/icon_${size}x${size}@2x.png" >/dev/null
done
iconutil -c icns "$ICONSET" -o "$OUT/Contents/Resources/iconfile.icns"
rm -rf "$(dirname "$ICONSET")"

echo "==> Info.plist"
cat > "$OUT/Contents/Info.plist" <<'PLIST'
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
  <key>CFBundleDevelopmentRegion</key><string>zh_CN</string>
  <key>CFBundleExecutable</key><string>easy_hijack</string>
  <key>CFBundleIconFile</key><string>iconfile</string>
  <key>CFBundleIdentifier</key><string>cn.metty.easyhijack</string>
  <key>CFBundleInfoDictionaryVersion</key><string>6.0</string>
  <key>CFBundleName</key><string>easy_hijack</string>
  <key>CFBundleDisplayName</key><string>Avalon 精简版分发器</string>
  <key>CFBundlePackageType</key><string>APPL</string>
  <key>CFBundleShortVersionString</key><string>1.0.0</string>
  <key>CFBundleVersion</key><string>1</string>
  <key>LSMinimumSystemVersion</key><string>11.0</string>
  <key>NSHighResolutionCapable</key><true/>
  <key>NSHumanReadableCopyright</key><string>made by metty</string>
</dict>
</plist>
PLIST

echo "==> 签名（默认 ad-hoc；有 Developer ID 就自动用）"
IDENTITY="${AVALON_CODESIGN_IDENTITY:-}"
if [ -z "$IDENTITY" ]; then
  IDENTITY="$(security find-identity -v -p codesigning 2>/dev/null | grep -m1 "Developer ID Application" | sed -E 's/.*"(.+)"/\1/')" || true
fi
if [ -n "${IDENTITY:-}" ]; then
  codesign --force --deep --options runtime --timestamp --sign "$IDENTITY" "$OUT"
  echo "    已用：$IDENTITY（公证仍需 xcrun notarytool，见 desktop/README.md）"
else
  codesign --force --deep --sign - "$OUT"
  echo "    ad-hoc 签名（无 Developer ID 证书）"
fi
codesign --verify --deep --strict "$OUT" && echo "    codesign verify OK"

# ---- DMG（Release 只发 .dmg 与裸 .exe，不发压缩包）----
echo "==> 打 DMG"
DMG="$DESKTOP/build/bin/easy_hijack-macos-universal.dmg"
STAGE="$(mktemp -d)"
cp -R "$OUT" "$STAGE/easy_hijack.app"
ln -s /Applications "$STAGE/Applications"          # 拖进「应用程序」即安装
rm -f "$DMG"
hdiutil create -quiet -volname "Avalon 精简版分发器" -srcfolder "$STAGE" \
  -ov -format UDZO -fs HFS+ "$DMG"
rm -rf "$STAGE"
if [ -n "${IDENTITY:-}" ]; then
  codesign --force --timestamp --sign "$IDENTITY" "$DMG" >/dev/null 2>&1 || true
fi
echo "    $DMG"

echo
echo "产物："
echo "  $OUT"
echo "  $DMG"
lipo -info "$BIN" 2>/dev/null || true
( cd "$DESKTOP/build/bin" && shasum -a 256 "$(basename "$DMG")" | tee SHA256SUMS-macos.txt )
