#!/usr/bin/env bash
# 本地 x86_64 模拟器测试流程。
#
# 用法：
#   scripts/vm-test.sh                  # ui 版：构建、安装、启动
#   scripts/vm-test.sh ui --shot /tmp/opencode/shot.png
#   scripts/vm-test.sh oc               # oc 版（本机运行时在 x86_64 上不可用，见下）
#   scripts/vm-test.sh ui --no-build    # 只安装已构建的 APK
#
# 说明：
# - AVD 默认 pv34（x86_64 / Android 14），用 AVD=xxx 覆盖；SERIAL 默认 emulator-5554。
# - `oc` 版的内置运行时（proot + opencode）是 arm64 二进制，x86_64 模拟器执行不了，
#   点「启动并连接」只会显示 Failed to connect to /127.0.0.1:4098。
#   要在虚拟机上查看完整的客户端界面，请用 `ui` 版并连接宿主机上的 opencode：
#       opencode serve --hostname 0.0.0.0 --port 4096
#   然后在 App 里填 10.0.2.2:4096（模拟器访问宿主机的固定地址）。
# - 构建时自动带 -PandrocAbis=arm64-v8a,x86_64，让 arm64-only 的 APK 也能装进
#   x86_64 模拟器。
set -euo pipefail
cd "$(dirname "$0")/.."

VARIANT="${1:-ui}"
if [[ $# -gt 0 ]]; then shift; fi
NO_BUILD=0
SHOT=""
while [[ $# -gt 0 ]]; do
  case "$1" in
    --no-build) NO_BUILD=1 ;;
    --shot) SHOT="${2:-/tmp/opencode/vm-shot.png}"; shift ;;
    *) echo "未知参数：$1" >&2; exit 2 ;;
  esac
  shift
done

export ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"
export ANDROID_SDK_ROOT="${ANDROID_SDK_ROOT:-$ANDROID_HOME}"
AVD="${AVD:-pv34}"
SERIAL="${SERIAL:-emulator-5554}"

if ! adb devices | grep -qE "^${SERIAL}[[:space:]]+device"; then
  echo "启动模拟器 $AVD …"
  mkdir -p /tmp/opencode
  nohup "$ANDROID_HOME/emulator/emulator" -avd "$AVD" -no-window -no-audio \
    -no-boot-anim -gpu swiftshader_indirect -no-snapshot \
    > /tmp/opencode/emulator.log 2>&1 &
  adb -s "$SERIAL" wait-for-device
  echo "等待系统启动完成…"
  until [[ "$(adb -s "$SERIAL" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" == "1" ]]; do
    sleep 2
  done
fi

case "$VARIANT" in
  ui)
    TASK=":app:assembleDebug"
    APK="app/build/outputs/apk/debug/app-debug.apk"
    PKG="com.a2heng.androc.debug"
    ;;
  oc)
    TASK=":app:assembleDebug"
    APK="app/build/outputs/apk/debug/app-debug.apk"
    PKG="com.a2heng.androc.debug"
    ;;
  *)
    echo "variant 只能是 ui 或 oc" >&2
    exit 2
    ;;
esac

if [[ $NO_BUILD -eq 0 ]]; then
  ./gradlew "$TASK" -PandrocAbis=arm64-v8a,x86_64 --console=plain
fi

adb -s "$SERIAL" install -r "$APK"
adb -s "$SERIAL" shell am start -n "$PKG/com.a2heng.androc.MobileFrontendActivity"
sleep 3

if [[ -n "$SHOT" ]]; then
  adb -s "$SERIAL" exec-out screencap -p > "$SHOT"
  echo "截图：$SHOT"
fi
echo "完成。日志：adb -s $SERIAL logcat"
