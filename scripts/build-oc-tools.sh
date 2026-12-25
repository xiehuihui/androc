#!/usr/bin/env bash
# 重新生成 packs-2 的 OC 工具层：
#   app/src/oc/assets/runtime/oc-tools.tar.zst（核心工具，zstd -19）
#   app/src/oc/assets/runtime/oc-extra.tar.zst（可选扩展工具，zstd -19）
#
# 做法（全部在 PC 上）：
#   1. 解出 OC 的 alpine rootfs 作为基线；
#   2. 用 alpine 的 apk.static 把扩展包装进一份副本；
#   3. 按文件内容比较基线/副本，只打包新增和变化；
#   4. 按 apk 数据库把 shellcheck/yq/git-lfs/htop/tmux/lsof/perl 拆到 oc-extra，
#      核心层去掉 LTO 编译器、ctest/cpack 和文档，再压成 zstd -19。
#
# 产物在 App 安装时叠到 rootfs 上：oc-tools 必装，oc-extra 按需安装。
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
ALPINE="${ALPINE:-v3.24}"
MIRROR="${ALPINE_MIRROR:-https://dl-cdn.alpinelinux.org/alpine}"
case "$(uname -m)" in
  x86_64|amd64) APK_HOST_ARCH=x86_64 ;;
  aarch64|arm64) APK_HOST_ARCH=aarch64 ;;
  *) echo "unsupported host arch: $(uname -m)" >&2; exit 2 ;;
esac
ARCH="${ARCH:-aarch64}"
PACKAGES="${OC_TOOLS_PACKAGES:-build-base cmake ninja pkgconf jq yq ripgrep fd zip rsync file htop tmux lsof openssl fzf bat shellcheck git-lfs}"
WORK="$ROOT/build/oc-tools"
BASE_TAR="$ROOT/app/src/oc/assets/runtime/rootfs.tar.zst"
OUT_CORE="$ROOT/app/src/oc/assets/runtime/oc-tools.tar.zst"
OUT_EXTRA="$ROOT/app/src/oc/assets/runtime/oc-extra.tar.zst"

[ -f "$BASE_TAR" ] || { echo "missing $BASE_TAR" >&2; exit 2; }
mkdir -p "$(dirname "$OUT_CORE")"
rm -rf "$WORK"
mkdir -p "$WORK"

echo "[1/5] apk.static ($ALPINE/$APK_HOST_ARCH, target $ARCH)"
APK_VER="$(curl -s --max-time 30 "$MIRROR/$ALPINE/main/$APK_HOST_ARCH/" |
  grep -o 'apk-tools-static-[^"]*\.apk' | sort -u | tail -1)"
[ -n "$APK_VER" ] || { echo "cannot find apk-tools-static" >&2; exit 2; }
curl -sL --max-time 120 -o "$WORK/apk-tools.apk" "$MIRROR/$ALPINE/main/$APK_HOST_ARCH/$APK_VER"
mkdir -p "$WORK/apk-tools"
tar -xzf "$WORK/apk-tools.apk" -C "$WORK/apk-tools" 2>/dev/null || true
APK="$WORK/apk-tools/sbin/apk.static"
[ -x "$APK" ] || { echo "apk.static not extracted" >&2; exit 2; }

echo "[2/5] extract baseline rootfs"
mkdir -p "$WORK/base" "$WORK/new"
tar --zstd -xf "$BASE_TAR" -C "$WORK/base"
cp -a "$WORK/base/rootfs" "$WORK/new/rootfs"

echo "[3/5] install: $PACKAGES"
"$APK" --root "$WORK/new/rootfs" --arch "$ARCH" \
  --repository "$MIRROR/$ALPINE/main" \
  --repository "$MIRROR/$ALPINE/community" \
  --allow-untrusted --no-scripts --no-cache add $PACKAGES >"$WORK/apk.log" 2>&1 ||
  { tail -20 "$WORK/apk.log" >&2; exit 2; }

echo "[4/5] diff"
mkdir -p "$WORK/new/rootfs/opt/androc"
cat > "$WORK/new/rootfs/opt/androc/env.sh" <<'EOS'
# Androc OC 运行时统一环境（Alpine musl / proot）
# 基础工具全部在标准路径下；不要在这里加入 Android SDK/JDK。
export PATH=/opt/androc/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin
export PAGER=less
umask 022
EOS
chmod 644 "$WORK/new/rootfs/opt/androc/env.sh"

python3 - "$WORK/base/rootfs" "$WORK/new/rootfs" "$WORK" <<'PY'
import os, stat, sys
base, inst, work = sys.argv[1:4]
changed = []
for root, dirs, files in os.walk(inst):
    for name in files + dirs:
        p = os.path.join(root, name)
        rel = os.path.relpath(p, inst)
        q = os.path.join(base, rel)
        try:
            a = os.lstat(p)
        except OSError:
            continue
        try:
            b = os.lstat(q)
        except OSError:
            changed.append(rel)
            continue
        if stat.S_ISLNK(a.st_mode) or stat.S_ISLNK(b.st_mode):
            if not (stat.S_ISLNK(a.st_mode) and stat.S_ISLNK(b.st_mode)
                    and os.readlink(p) == os.readlink(q)):
                changed.append(rel)
        elif stat.S_ISDIR(a.st_mode):
            if not stat.S_ISDIR(b.st_mode) or (a.st_mode & 0o7777) != (b.st_mode & 0o7777):
                changed.append(rel)
        else:
            if a.st_size != b.st_size:
                changed.append(rel)
                continue
            with open(p, 'rb') as f1, open(q, 'rb') as f2:
                while True:
                    c1 = f1.read(1 << 20)
                    c2 = f2.read(1 << 20)
                    if c1 != c2:
                        changed.append(rel)
                        break
                    if not c1:
                        break

EXTRA_PKGS = {"shellcheck", "yq-go", "git-lfs", "htop", "tmux", "lsof",
              "perl", "perl-error", "perl-git", "git-perl"}
db_path = os.path.join(inst, "lib/apk/db/installed")
pkg_files = {}
cur = None
curdir = ""
with open(db_path, encoding="utf-8", errors="replace") as f:
    for line in f.read().splitlines():
        if line.startswith("P:"):
            cur = line[2:].strip()
            pkg_files[cur] = []
        elif line.startswith("F:") and cur:
            curdir = line[2:].strip()
        elif line.startswith("R:") and cur:
            pkg_files[cur].append((curdir + "/" + line[2:].strip()).lstrip("./"))
        elif not line.strip() and cur:
            cur = None
extra_paths = set()
for p in EXTRA_PKGS:
    extra_paths.update(pkg_files.get(p, []))

base_drop_prefix = (
    "usr/share/cmake/Help/",
    "usr/share/doc/",
    "usr/share/man/",
    "usr/share/info/",
    "lib/apk/db/",
)
base_drop_exact = {
    "usr/libexec/gcc/aarch64-alpine-linux-musl/15.2.0/lto1",
    "usr/libexec/gcc/aarch64-alpine-linux-musl/15.2.0/lto-wrapper",
    "usr/bin/lto-dump",
    "usr/bin/ctest",
    "usr/bin/cpack",
}
core, extra = [], []
for rel in changed:
    p = os.path.join(inst, rel)
    is_dir = os.path.isdir(p) and not os.path.islink(p)
    if rel in extra_paths:
        if not is_dir:
            extra.append(rel)
        continue
    if rel in base_drop_exact or any(
            rel == x.rstrip("/") or rel.startswith(x) for x in base_drop_prefix):
        continue
    core.append(rel)
for name, items in (("files-core.txt", core), ("files-extra.txt", extra)):
    with open(os.path.join(work, name), "w") as f:
        f.write("\n".join(items) + "\n")
print(f"changed files: {len(changed)}; core: {len(core)}; extra: {len(extra)}; "
      f"extra package files: {len(extra_paths)}")
if not core or not extra:
    raise SystemExit("empty core or extra list")
PY

echo "[5/5] pack (zstd -19)"
# --no-recursion：列表里已包含目录，避免 tar 递归重复打包（会把 gcc cc1 变成 0 字节硬链接）。
tar --no-recursion -cf - -C "$WORK/new/rootfs" -T "$WORK/files-core.txt" |
  zstd -19 -T0 -q -o "$OUT_CORE"
tar --no-recursion -cf - -C "$WORK/new/rootfs" -T "$WORK/files-extra.txt" |
  zstd -19 -T0 -q -o "$OUT_EXTRA"
ls -lh "$OUT_CORE" "$OUT_EXTRA"
CC1="$WORK/new/rootfs/usr/libexec/gcc/aarch64-alpine-linux-musl/15.2.0/cc1"
if [ -f "$CC1" ]; then
  SZ=$(tar --zstd -tvf "$OUT_CORE" | awk '$NF=="usr/libexec/gcc/aarch64-alpine-linux-musl/15.2.0/cc1"{print $3}' | head -1)
  [ "${SZ:-0}" -gt 1000 ] || { echo "cc1 entry looks truncated" >&2; exit 2; }
fi
tar --zstd -tf "$OUT_EXTRA" | grep -x 'usr/bin/shellcheck' >/dev/null ||
  { echo "oc-extra missing shellcheck" >&2; exit 2; }
echo "done: $OUT_CORE"
echo "done: $OUT_EXTRA"
