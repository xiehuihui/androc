#!/usr/bin/env bash
# 本地只构建调试发行包（localRelease）：release 压缩、体积小，debug 签名与
# `.debug` 后缀，和真正 release 共存；不打包任何大体积运行时资产。
set -euo pipefail

cd "$(dirname "$0")/.."

export ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"
export ANDROID_SDK_ROOT="${ANDROID_SDK_ROOT:-$ANDROID_HOME}"

./gradlew :app:assembleLocalRelease --console=plain "$@"

APK=app/build/outputs/apk/localRelease/app-localRelease.apk
if [[ -f "$APK" ]]; then
  echo "localRelease APK: $APK"
fi
