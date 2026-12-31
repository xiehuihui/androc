#!/usr/bin/env bash
# 构建 UI 本地调试发行包（localRelease：release 压缩 + debug 身份/图标内部红色代码文字）
# 并安装到手机（默认安装到唯一在线的设备）。它只打 UI 包，与正式 release 共存。
#
# 用法：
#   scripts/deploy-debug.sh                  # 构建 + 安装到第一台在线设备
#   scripts/deploy-debug.sh 192.168.0.101:36439
#   scripts/deploy-debug.sh --no-build        # 只安装已有 APK
#   scripts/deploy-debug.sh 192.168.0.101:36439 --launch
#
# 无线调试端口每次开关都会变：连不上时用
#   nmap -Pn -p 30000-65000 --open -T4 192.168.0.101
# 找到开着的 adb 端口，再 `adb connect ip:port`。
set -euo pipefail

cd "$(dirname "$0")/.."

SERIAL=""
BUILD=1
LAUNCH=0
for arg in "$@"; do
  case "$arg" in
    --no-build) BUILD=0 ;;
    --launch) LAUNCH=1 ;;
    -*) echo "未知参数：$arg" >&2; exit 2 ;;
    *) SERIAL="$arg" ;;
  esac
done

export ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"
export ANDROID_SDK_ROOT="${ANDROID_SDK_ROOT:-$ANDROID_HOME}"

if [[ -z "$SERIAL" ]]; then
  SERIAL="$(adb devices | awk 'NR>1 && $2=="device" {print $1; exit}')"
fi
if [[ -z "$SERIAL" ]]; then
  echo "没有在线的设备：先 adb connect <ip:port>（无线端口每次会变）" >&2
  exit 1
fi
if [[ "$SERIAL" == *:* ]]; then
  adb connect "$SERIAL" >/dev/null 2>&1 || true
fi

if (( BUILD )); then
  ./gradlew :app:assembleLocalRelease --console=plain
fi

APK=app/build/outputs/apk/localRelease/app-localRelease.apk
if [[ ! -f "$APK" ]]; then
  echo "找不到 $APK，先不带 --no-build 跑一次" >&2
  exit 1
fi

adb -s "$SERIAL" install -r "$APK"
echo "已安装到 $SERIAL"

if (( LAUNCH )); then
  adb -s "$SERIAL" shell am start -n \
    com.a2heng.androc.debug/com.a2heng.androc.MobileFrontendActivity
fi
