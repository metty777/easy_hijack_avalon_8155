#!/usr/bin/env bash
# publish_release.sh —— 把本机构建出的 macOS dmg 传到指定 Release（默认 latest）
#
# 背景：私有仓 + GitHub 免费额度不给 macOS runner（作业 1 秒内 cancelled 且无 runner），
# 所以 dmg 在本机出：tools/build_macos_app.sh → 本脚本上传。
# Windows exe 与 APK 由 .github/workflows/release.yml 自动出，同名资产用 --clobber 覆盖，
# 互不影响。
#
# 用法：
#   bash tools/publish_release.sh [tag]        # 默认 tag=latest
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
TAG="${1:-latest}"
REPO="${AVALON_REPO:-metty777/easy_hijack_avalon_8155}"
DMG="$ROOT/desktop/build/bin/easy_hijack-macos-universal.dmg"

if [ ! -f "$DMG" ]; then
  echo "没有 $DMG —— 先跑：bash tools/build_macos_app.sh universal" >&2
  exit 2
fi

echo "==> 目标 Release：$REPO@$TAG"
if ! gh release view "$TAG" -R "$REPO" >/dev/null 2>&1; then
  echo "==> Release 还不存在，先建一个（正文由 CI 下次刷新）"
  gh release create "$TAG" -R "$REPO" --title "Avalon 精简版（最新构建）" \
    --notes "macOS dmg 由本机构建上传；Windows exe 与 APK 由 CI 产出。" --latest=false
fi

echo "==> 上传 dmg"
gh release upload "$TAG" "$DMG" -R "$REPO" --clobber

echo "==> 重算 SHA256SUMS.txt（把当前 Release 的全部资产列进去）"
TMP="$(mktemp -d)"
gh release download "$TAG" -R "$REPO" -D "$TMP" -p '*' >/dev/null 2>&1 || true
rm -f "$TMP/SHA256SUMS.txt"
if [ -n "$(ls -A "$TMP")" ]; then
  ( cd "$TMP" && shasum -a 256 * > SHA256SUMS.txt && cat SHA256SUMS.txt )
  gh release upload "$TAG" "$TMP/SHA256SUMS.txt" -R "$REPO" --clobber
fi
rm -rf "$TMP"

echo
echo "==> 当前资产："
gh release view "$TAG" -R "$REPO" --json assets --jq '.assets[] | "  \(.name)  \(.size) B"'
echo
echo "下载页：$(gh release view "$TAG" -R "$REPO" --json url --jq .url)"
