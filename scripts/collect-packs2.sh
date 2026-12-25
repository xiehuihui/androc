#!/usr/bin/env bash
# 把各构建脚本的产物收集成 packs-2 Release 资产目录并生成 packs.json + PackCatalog.kt。
#
# 用法：scripts/collect-packs2.sh [OUT_DIR] [TAG]
# 依赖已完成的构建产物：
#   .cache/packs/runtime/<runtime-pack.version>/rootfs.tar.zst
#   .cache/packs/android/<android-pack.version>/pack.tar.zst（覆盖层）
#   app/src/oc/assets/runtime/oc-tools.tar.zst、oc-extra.tar.zst
#   app/src/apk/assets/android/gradle-deps.tar.zst、sdk-meta.tar.zst
#   app/src/oc/jniLibs/arm64-v8a/libopencode2_bin.so
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"
OUT="${1:-build/packs-out}"
TAG="${2:-packs-2}"
RVER="$(tr -d '[:space:]' < runtime-pack.version)"
AVER="$(tr -d '[:space:]' < android-pack.version)"
OVEN="$(tr -d '[:space:]' < opencode.version)"

rm -rf "$OUT"
mkdir -p "$OUT"
zstd -19 -T0 -q -o "$OUT/opencode-$OVEN-arm64-musl.zst" \
  app/src/oc/jniLibs/arm64-v8a/libopencode2_bin.so
cp ".cache/packs/runtime/$RVER/rootfs.tar.zst" "$OUT/runtime-rootfs-$RVER.tar.zst"
cp app/src/oc/assets/runtime/oc-tools.tar.zst "$OUT/oc-tools-2.tar.zst"
cp app/src/oc/assets/runtime/oc-extra.tar.zst "$OUT/oc-extra-1.tar.zst"
cp ".cache/packs/android/$AVER/pack.tar.zst" "$OUT/android-pack-$AVER.tar.zst"
cp app/src/apk/assets/android/gradle-deps.tar.zst "$OUT/gradle-deps-1.tar.zst"
cp app/src/apk/assets/android/sdk-meta.tar.zst "$OUT/sdk-meta-1.tar.zst"
python3 scripts/gen-pack-catalog.py "$OUT" --tag "$TAG" --write-catalog
( cd "$OUT" && sha256sum $(ls | grep -v '^SHA256SUMS.txt$') > SHA256SUMS.txt )
ls -lh "$OUT"