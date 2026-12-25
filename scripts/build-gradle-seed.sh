#!/usr/bin/env bash
# 生成 APK 版的 Gradle 离线依赖缓存：
#   app/src/apk/assets/android/gradle-deps.tar.zst
#
# 内容只包含 caches/modules-2（AGP 9.5.1 + 最小 Java 项目的依赖），
# 解压到手机 $HOME/.gradle 后即可 `--offline` 首次构建。
#
# 需要 PC 上已装 Android SDK（platform 37.0 / build-tools 36.0.0）。
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
FIXTURE="$ROOT/scripts/fixtures/offline-apk"
OUT="$ROOT/app/src/apk/assets/android/gradle-deps.tar.zst"
WORK="$ROOT/build/gradle-seed"
SDK="${GRADLE_SEED_SDK:-${ANDROID_HOME:-$HOME/Android/Sdk}}"
GRADLE_DIST="$(ls -d "$HOME"/.gradle/wrapper/dists/gradle-9.9.1-bin/* 2>/dev/null | head -1 || true)"
AAPT2="${AAPT2_OVERRIDE:-$SDK/build-tools/36.0.0/aapt2}"

[ -d "$FIXTURE" ] || { echo "missing fixture $FIXTURE" >&2; exit 2; }
if [ -z "$GRADLE_DIST" ]; then
  ( cd "$ROOT" && ./gradlew --version >/dev/null 2>&1 ) || true
  GRADLE_DIST="$(ls -d "$HOME"/.gradle/wrapper/dists/gradle-9.9.1-bin/* 2>/dev/null | head -1 || true)"
fi
[ -n "$GRADLE_DIST" ] || { echo "Gradle 9.9.1 wrapper dist not found" >&2; exit 2; }
[ -x "$AAPT2" ] || { echo "aapt2 not found: $AAPT2" >&2; exit 2; }

rm -rf "$WORK"
mkdir -p "$WORK/wrapper/dists/gradle-9.9.1-bin"
cp -a "$GRADLE_DIST" "$WORK/wrapper/dists/gradle-9.9.1-bin/"

echo "[1/3] warm cache (online)"
rm -rf "$FIXTURE/.gradle" "$FIXTURE/app/build"
( cd "$FIXTURE" &&
  GRADLE_USER_HOME="$WORK" ANDROID_HOME="$SDK" ANDROID_SDK_ROOT="$SDK" \
    "$ROOT/gradlew" --no-daemon --console=plain \
      -Pandroid.aapt2FromMavenOverride="$AAPT2" assembleDebug >"$WORK/build.log" 2>&1 ) ||
  { tail -30 "$WORK/build.log" >&2; exit 2; }

echo "[2/3] pack modules-2"
mkdir -p "$WORK/pack/.gradle/caches"
cp -a "$WORK/caches/modules-2" "$WORK/pack/.gradle/caches/"
mkdir -p "$(dirname "$OUT")"
tar -cf - -C "$WORK/pack" .gradle | zstd -19 -T0 -q -o "$OUT"
ls -lh "$OUT"

echo "[3/3] self-check: extract + offline build"
CHECK="$WORK/check"
mkdir -p "$CHECK"
tar --zstd -xf "$OUT" -C "$CHECK"
mkdir -p "$CHECK/.gradle/wrapper/dists/gradle-9.9.1-bin"
cp -a "$GRADLE_DIST" "$CHECK/.gradle/wrapper/dists/gradle-9.9.1-bin/"
rm -rf "$FIXTURE/.gradle" "$FIXTURE/app/build"
( cd "$FIXTURE" &&
  GRADLE_USER_HOME="$CHECK/.gradle" ANDROID_HOME="$SDK" ANDROID_SDK_ROOT="$SDK" \
    "$ROOT/gradlew" --offline --no-daemon --console=plain \
      -Pandroid.aapt2FromMavenOverride="$AAPT2" assembleDebug >"$WORK/offline.log" 2>&1 ) ||
  { tail -30 "$WORK/offline.log" >&2; exit 2; }
echo "offline build ok: $FIXTURE/app/build/outputs/apk/debug/app-debug.apk"
