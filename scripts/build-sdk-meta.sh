#!/usr/bin/env bash
# 生成 APK 版的 SDK 元数据补丁层（platforms/android-37.0/package.xml）。
# 一些 android pack 只有 source.properties，没有 package.xml，AGP 9 会报
# "Failed to find target android-37.0"。
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
PACK_VER="$(cat "$ROOT/android-pack.version" 2>/dev/null || echo 4-0)"
PACK_SDK="$ROOT/.cache/packs/android/$PACK_VER/rootfs/opt/android-sdk"
SDK="${SDK_PATH:-${ANDROID_HOME:-$PACK_SDK}}"
if [ ! -f "$SDK/platforms/android-37.0/package.xml" ] && [ -f "$PACK_SDK/platforms/android-37.0/package.xml" ]; then
  SDK="$PACK_SDK"
fi
if [ ! -f "$SDK/platforms/android-37.0/package.xml" ] && [ -f "${ANDROID_HOME:-}/platforms/android-37.0/package.xml" ]; then
  SDK="$ANDROID_HOME"
fi
SRC="$SDK/platforms/android-37.0/package.xml"
OUT="$ROOT/app/src/apk/assets/android/sdk-meta.tar.zst"
WORK="$ROOT/build/sdk-meta"

[ -f "$SRC" ] || { echo "missing $SRC（先安装 platforms;android-37.0）" >&2; exit 2; }
rm -rf "$WORK"
mkdir -p "$WORK/opt/android-sdk/platforms/android-37.0"
cp "$SRC" "$WORK/opt/android-sdk/platforms/android-37.0/package.xml"
mkdir -p "$(dirname "$OUT")"
tar --zstd -cf "$OUT" -C "$WORK" .
ls -lh "$OUT"
