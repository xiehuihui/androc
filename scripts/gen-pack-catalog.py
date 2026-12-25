#!/usr/bin/env python3
"""从构建出的扩展包目录生成 packs.json，并可选更新 PackCatalog.kt。

用法：
    python3 scripts/gen-pack-catalog.py OUT_DIR [--tag packs-2] [--repo xiehuihui/androc]
                                             [--write-catalog]

OUT_DIR 中应包含：
    opencode-<ver>-arm64-musl.zst
    runtime-rootfs-<ver>.tar.zst
    oc-tools-2.tar.zst
    oc-extra-1.tar.zst
    android-pack-<ver>.tar.zst
    gradle-deps-1.tar.zst
    sdk-meta-1.tar.zst
"""
import argparse
import glob
import hashlib
import json
import os

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
DEFAULT_CATALOG = os.path.join(
    ROOT, "app", "src", "main", "java", "com", "a2heng", "androc", "PackCatalog.kt")

PATTERNS = {
    "opencode": "opencode-*-arm64-musl.zst",
    "rootfs": "runtime-rootfs-*.tar.zst",
    "oc_tools": "oc-tools-*.tar.zst",
    "oc_extra": "oc-extra-*.tar.zst",
    "android_pack": "android-pack-*.tar.zst",
    "gradle": "gradle-deps-*.tar.zst",
    "sdk_meta": "sdk-meta-*.tar.zst",
}


def sha256(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def find_one(out_dir, key):
    matches = sorted(glob.glob(os.path.join(out_dir, PATTERNS[key])))
    if len(matches) != 1:
        names = [os.path.basename(m) for m in matches]
        raise SystemExit(f"expected exactly one {PATTERNS[key]} in {out_dir}, got {names}")
    return matches[0]


def pack_file(out_dir, key, kind):
    path = find_one(out_dir, key)
    return {
        "asset": os.path.basename(path),
        "sha256": sha256(path),
        "size": os.path.getsize(path),
        "kind": kind,
    }


def build_modules(out_dir):
    return [
        {
            "id": "oc",
            "title": "OpenCode 运行时",
            "description": "本机 opencode 服务、Alpine rootfs 与核心命令行工具层",
            "unpackedBytes": 660_000_000,
            "files": [
                pack_file(out_dir, "opencode", "OPENCODE_ZST"),
                pack_file(out_dir, "rootfs", "ROOTFS_TAR_ZST"),
                pack_file(out_dir, "oc_tools", "TAR_ZST"),
            ],
        },
        {
            "id": "oc-extra",
            "title": "OC 扩展工具",
            "description": "可选命令行工具：shellcheck、yq、git-lfs、htop、tmux、lsof、perl",
            "unpackedBytes": 95_000_000,
            "files": [pack_file(out_dir, "oc_extra", "TAR_ZST")],
        },
        {
            "id": "android",
            "title": "Android 编译环境",
            "description": "JDK 21、Android SDK、Gradle 与离线缓存，复用 OC rootfs，可在手机内编译 APK",
            "unpackedBytes": 580_000_000,
            "files": [
                pack_file(out_dir, "android_pack", "TAR_ZST"),
                pack_file(out_dir, "gradle", "TAR_ZST"),
                pack_file(out_dir, "sdk_meta", "TAR_ZST"),
            ],
        },
    ]


def write_manifest(out_dir, modules, tag, repo):
    manifest = {"tag": tag, "repo": repo, "modules": []}
    for m in modules:
        manifest["modules"].append({
            "id": m["id"],
            "title": m["title"],
            "description": m["description"],
            "unpackedBytes": m["unpackedBytes"],
            "files": [
                {k: x[k] for k in ("asset", "sha256", "size", "kind")}
                for x in m["files"]
            ],
        })
    path = os.path.join(out_dir, "packs.json")
    with open(path, "w", encoding="utf-8", newline="\n") as f:
        json.dump(manifest, f, ensure_ascii=False, indent=2)
        f.write("\n")
    return path


def render_catalog(modules, tag, repo):
    def kf(x):
        return (f'PackFile("{x["asset"]}", "{x["sha256"]}", '
                f'{x["size"]}L, Kind.{x["kind"]})')

    def module_kt(m, const):
        files = ",\n".join("            " + kf(x) for x in m["files"])
        return f'''    val {const} = Module(
        id = "{m["id"]}",
        title = "{m["title"]}",
        description = "{m["description"]}",
        unpackBytes = {m["unpackedBytes"]}L,
        files = listOf(
{files},
        ),
    )'''

    blocks = [
        module_kt(m, const)
        for m, const in zip(modules, ["OC", "OC_EXTRA", "ANDROID"])
    ]
    return f'''package com.a2heng.androc

/**
 * 按需下载的扩展组件清单（由 scripts/gen-pack-catalog.py 生成，勿手改）。
 *
 * 资产托管在 fork 的 GitHub Release [RELEASE_TAG]，按 SHA-256 校验完整性。
 * 更新扩展包时：上传新资产并递增 RELEASE_TAG，再重新生成本文件。
 */
internal object PackCatalog {{
    const val RELEASE_TAG = "{tag}"
    private const val BASE = "https://github.com/{repo}/releases/download/$RELEASE_TAG"

    enum class Kind {{ OPENCODE_ZST, ROOTFS_TAR_ZST, TAR_ZST }}

    data class PackFile(
        val asset: String,
        val sha256: String,
        val size: Long,
        val kind: Kind,
    )

    data class Module(
        val id: String,
        val title: String,
        val description: String,
        /** 解压后大约占用空间（字节，含余量），用于安装前存储检查。 */
        val unpackBytes: Long,
        val files: List<PackFile>,
    ) {{
        val totalBytes: Long get() = files.sumOf {{ it.size }}
    }}

{blocks[0]}

{blocks[1]}

{blocks[2]}

    val modules = listOf(OC, OC_EXTRA, ANDROID)

    fun module(id: String): Module? = modules.firstOrNull {{ it.id == id }}

    fun url(file: PackFile): String = "$BASE/${{file.asset}}"
}}
'''


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("out_dir", nargs="?", default=os.path.join(ROOT, "build", "packs-out"))
    ap.add_argument("--tag", default="packs-2")
    ap.add_argument("--repo", default="xiehuihui/androc")
    ap.add_argument("--write-catalog", action="store_true",
                    help="同时写入 app/src/main/java/com/a2heng/androc/PackCatalog.kt")
    ap.add_argument("--catalog", default=DEFAULT_CATALOG)
    args = ap.parse_args()

    out_dir = os.path.abspath(args.out_dir)
    modules = build_modules(out_dir)
    manifest = write_manifest(out_dir, modules, args.tag, args.repo)
    print("wrote", manifest)
    if args.write_catalog:
        with open(args.catalog, "w", encoding="utf-8", newline="\n") as f:
            f.write(render_catalog(modules, args.tag, args.repo))
        print("wrote", args.catalog)
    total = 0
    for m in modules:
        size = sum(x["size"] for x in m["files"])
        total += size
        print(f'{m["id"]}: {size / 1e6:.1f} MB ({len(m["files"])} files)')
        for x in m["files"]:
            print(f'  {x["asset"]}: {x["size"]} bytes sha256={x["sha256"][:12]}')
    print(f"total download: {total / 1e6:.1f} MB")


if __name__ == "__main__":
    main()