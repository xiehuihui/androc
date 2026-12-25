#!/usr/bin/env bash
# 把本地构建好的 packs-2 资产发布到 GitHub Release（默认 build/packs-out，tag packs-2）。
# 资产由 packs.yml 同一套流程生成：
#   opencode-<ver>-arm64-musl.zst / runtime-rootfs-<ver>.tar.zst /
#   oc-tools-2.tar.zst / oc-extra-1.tar.zst / android-pack-<ver>.tar.zst /
#   gradle-deps-1.tar.zst / sdk-meta-1.tar.zst / packs.json
set -euo pipefail
cd "$(dirname "$0")/.."

OUT="${1:-build/packs-out}"
TAG="${PACKS_TAG:-packs-2}"
[ -f "$OUT/packs.json" ] || {
  echo "missing $OUT/packs.json：先运行 scripts/gen-pack-catalog.py $OUT" >&2
  exit 2
}

if gh release view "$TAG" >/dev/null 2>&1; then
  gh release upload "$TAG" "$OUT"/* --clobber
  gh release edit "$TAG" --prerelease
else
  gh release create "$TAG" "$OUT"/* \
    --title "扩展包镜像 $TAG（packs-2 精简）" \
    --notes "packs-2 精简端侧资产：oc-tools-2 核心工具 + oc-extra-1 可选扩展工具 + Android 覆盖层（复用 OC rootfs）。" \
    --prerelease
fi
echo "published $TAG from $OUT"