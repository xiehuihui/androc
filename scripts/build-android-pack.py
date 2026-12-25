#!/usr/bin/env python3
"""Build the Androc Android toolchain locally, in an ARM64 userland.

The real aarch64 `apk`, JDK, SDK tools and Gradle are executed inside a chroot
(qemu-user + binfmt on x86_64 hosts). No pre-built pack is downloaded.

Inputs are pinned in packs/android/manifest.json. Outputs live in
.cache/packs/android/<version>/ and can be installed into the apk flavor with
--install.
"""

import argparse
import hashlib
import json
import os
import shutil
import subprocess
import sys
import urllib.request
import zipfile

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
MANIFEST = os.path.join(ROOT, "packs", "android", "manifest.json")
OVERLAY_MARKER = ".androc-android-overlay-v1"


def log(*args):
    print(*args, flush=True)


def run(cmd, **kwargs):
    log("+", " ".join(cmd))
    subprocess.run(cmd, check=True, **kwargs)


def file_hash(path, algo="sha256"):
    h = hashlib.new(algo)
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def download_verified(url, dest, manifest):
    os.makedirs(os.path.dirname(dest), exist_ok=True)
    if os.path.isfile(dest) and os.path.getsize(dest) > 0:
        for algo in ("sha256", "sha1"):
            want = manifest.get(algo)
            if want and file_hash(dest, algo).lower() == want.lower():
                log("cached", dest)
                return
    part = dest + ".part"
    log("GET", url)
    req = urllib.request.Request(url, headers={"User-Agent": "androc-pack-builder"})
    with urllib.request.urlopen(req, timeout=900) as src, open(part, "wb") as out:
        shutil.copyfileobj(src, out, 1 << 20)
    os.replace(part, dest)
    for algo in ("sha256", "sha1"):
        want = manifest.get(algo)
        if want:
            got = file_hash(dest, algo).lower()
            if got != want.lower():
                raise SystemExit(f"{algo} mismatch: {dest}: {got} != {want}")


def extract_zip(path, dest):
    if os.path.isdir(dest):
        shutil.rmtree(dest)
    os.makedirs(dest, exist_ok=True)
    with zipfile.ZipFile(path) as z:
        z.extractall(dest)


def mount_chroot(rootfs):
    for target in ("/proc", "/dev", "/sys"):
        dst = rootfs + target
        os.makedirs(dst, exist_ok=True)
        if subprocess.run(["mountpoint", "-q", dst]).returncode == 0:
            continue
        if target == "/proc":
            run(["mount", "-t", "proc", "proc", dst])
        else:
            run(["mount", "--bind", target, dst])


def umount_chroot(rootfs):
    for target in ("/sys", "/dev", "/proc"):
        dst = rootfs + target
        if subprocess.run(["mountpoint", "-q", dst]).returncode == 0:
            try:
                run(["umount", "-R", dst])
            except subprocess.CalledProcessError:
                run(["umount", "-l", dst])


def chroot(rootfs, script, env=None):
    e = dict(os.environ)
    e.setdefault("PATH", "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin")
    if env:
        e.update(env)
    run(["chroot", rootfs, "/bin/sh", "-c", script], env=e)


def stage_base(rootfs, manifest):
    if os.path.isdir(rootfs):
        shutil.rmtree(rootfs)
    os.makedirs(rootfs, exist_ok=True)

    alpine = manifest["inputs"]["alpine"]
    name = os.path.basename(alpine["url"])
    archive = os.path.join(ROOT, ".cache", "packs", "alpine", alpine["version"], name)
    download_verified(alpine["url"], archive, alpine)
    log("extract", archive, "->", rootfs)
    run(["tar", "-xzf", archive, "-C", rootfs])

    repos = [
        f"https://mirrors.nju.edu.cn/alpine/{alpine['branch']}/main",
        f"https://mirrors.nju.edu.cn/alpine/{alpine['branch']}/community",
    ]
    with open(os.path.join(rootfs, "etc/apk/repositories"), "w", encoding="utf-8") as f:
        f.write("\n".join(repos) + "\n")
    shutil.copyfile("/etc/resolv.conf", os.path.join(rootfs, "etc/resolv.conf"))

    mount_chroot(rootfs)
    try:
        chroot(rootfs, "apk update")
        chroot(rootfs, "apk add --no-progress " + " ".join(manifest["packages"]))
        chroot(rootfs, "apk cache clean || true")
    finally:
        umount_chroot(rootfs)
    log("base ready:", rootfs)


def stage_sdk(rootfs, manifest):
    version = manifest["version"]
    downloads = os.path.join(ROOT, ".cache", "packs", "android", version, "downloads")
    staging = os.path.join(ROOT, ".cache", "packs", "android", version, "sdk-staging")
    os.makedirs(staging, exist_ok=True)
    inputs = manifest["inputs"]

    platform_zip = os.path.join(downloads, os.path.basename(inputs["platform"]["url"]))
    build_zip = os.path.join(downloads, os.path.basename(inputs["build_tools"]["url"]))
    static_zip = os.path.join(downloads, os.path.basename(inputs["static_tools"]["url"]))
    download_verified(inputs["platform"]["url"], platform_zip, inputs["platform"])
    download_verified(inputs["build_tools"]["url"], build_zip, inputs["build_tools"])
    download_verified(inputs["static_tools"]["url"], static_zip, inputs["static_tools"])

    platform_stage = os.path.join(staging, "platform")
    build_stage = os.path.join(staging, "build")
    static_stage = os.path.join(staging, "static")
    extract_zip(platform_zip, platform_stage)
    extract_zip(build_zip, build_stage)
    extract_zip(static_zip, static_stage)

    platform_src = os.path.join(platform_stage, inputs["platform"]["version"])
    build_src = None
    for name in os.listdir(build_stage):
        candidate = os.path.join(build_stage, name)
        if os.path.isfile(os.path.join(candidate, "source.properties")):
            build_src = candidate
            break
    if build_src is None:
        raise SystemExit("build-tools source.properties not found")

    sdk = os.path.join(rootfs, "opt", "android-sdk")
    platform_dst = os.path.join(sdk, "platforms", inputs["platform"]["version"])
    build_dst = os.path.join(sdk, "build-tools", inputs["build_tools"]["version"])
    for path in (platform_dst, build_dst):
        if os.path.exists(path):
            shutil.rmtree(path)
    os.makedirs(os.path.dirname(platform_dst), exist_ok=True)
    os.makedirs(os.path.dirname(build_dst), exist_ok=True)
    shutil.copytree(platform_src, platform_dst, symlinks=True)
    # AGP 9 需要 package.xml；某些 platform zip 把它放在版本目录之外。
    if not os.path.isfile(os.path.join(platform_dst, "package.xml")):
        candidates = [
            os.path.join(platform_src, "package.xml"),
            os.path.join(platform_stage, "package.xml"),
            os.path.join(ROOT, "packs", "android", "platform-package.xml"),
        ]
        for candidate in candidates:
            if os.path.isfile(candidate):
                shutil.copy2(candidate, os.path.join(platform_dst, "package.xml"))
                log("platform package.xml <-", candidate)
                break
    if not os.path.isfile(os.path.join(platform_dst, "package.xml")):
        raise SystemExit("platform package.xml missing")
    log("platform package.xml ready:", os.path.join(platform_dst, "package.xml"))
    shutil.copytree(build_src, build_dst, symlinks=True)

    # Keep AGP's Java helpers (d8/apksigner jars, scripts). lib64/ contains
    # x86_64 .so files that are unusable on this arm64 device, so skip it.
    for name in os.listdir(build_src):
        if name == "lib64":
            continue
        src = os.path.join(build_src, name)
        dst = os.path.join(build_dst, name)
        if os.path.isdir(src):
            shutil.copytree(src, dst, dirs_exist_ok=True, symlinks=True)
        else:
            shutil.copy2(src, dst)

    static_build = os.path.join(static_stage, "build-tools")
    shutil.copytree(static_build, build_dst, dirs_exist_ok=True, symlinks=True)
    # lzhiyong's static aarch64 aapt2 is already 16 KB aligned and needs no
    # Android linker (unlike third_party/aapt2-aarch64-16kb, which needs
    # /apex/com.android.runtime/bin/linker64 to be visible inside proot).
    shutil.copy2(os.path.join(ROOT, "third_party", "android-build-tools", "core-lambda-stubs.jar"),
                 os.path.join(build_dst, "core-lambda-stubs.jar"))
    with open(os.path.join(build_dst, "source.properties"), "w", encoding="utf-8") as f:
        f.write(f"Pkg.Revision={inputs['build_tools']['version']}\n")
        f.write("Pkg.Desc=Android SDK Build-Tools (static aarch64)\n")

    platform_tools_dst = os.path.join(rootfs, "opt", "platform-tools")
    if os.path.exists(platform_tools_dst):
        shutil.rmtree(platform_tools_dst)
    shutil.copytree(os.path.join(static_stage, "platform-tools"), platform_tools_dst,
                    symlinks=True)
    sdk_platform_tools = os.path.join(sdk, "platform-tools")
    if os.path.exists(sdk_platform_tools):
        shutil.rmtree(sdk_platform_tools)
    shutil.copytree(platform_tools_dst, sdk_platform_tools, symlinks=True)

    for name in ("aapt", "aapt2", "aidl", "dexdump", "split-select", "zipalign",
                 "apksigner", "d8", "dx"):
        path = os.path.join(build_dst, name)
        if os.path.isfile(path):
            os.chmod(path, 0o755)

    # lzhiyong static dexdump crashes on actual dex (libartpalette dlopen stub).
    # Replace with a small wrapper around baksmali dump.
    baksmali_src = os.path.join(ROOT, manifest["inputs"]["baksmali_jar"]["path"])
    baksmali_dst = os.path.join(build_dst, "lib", "baksmali.jar")
    shutil.copy2(baksmali_src, baksmali_dst)
    os.chmod(baksmali_dst, 0o644)
    dexdump = os.path.join(build_dst, "dexdump")
    with open(dexdump, "w", encoding="utf-8") as f:
        f.write("""#!/bin/sh
# Wrapper: lzhiyong static dexdump crashes on libartpalette dlopen stub in proot.
# baksmali dump provides readable dex output.
set -e
SCRIPT_DIR=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
JAR="$SCRIPT_DIR/lib/baksmali.jar"
if [ ! -f "$JAR" ]; then
  echo "dexdump wrapper: missing $JAR" >&2
  exit 1
fi
if [ "${1:-}" = "--help" ] || [ "${1:-}" = "-h" ]; then
  cat <<'H'
dexdump (baksmali wrapper)
Usage: dexdump [baksmali dump options] <dex-file>
  Common: dexdump classes.dex
  Disassemble: baksmali d classes.dex -o out/
H
  exit 0
fi
exec java -jar "$JAR" dump "$@"
""")
    os.chmod(dexdump, 0o755)

    licenses_dst = os.path.join(rootfs, "opt", "android-sdk", "licenses")
    os.makedirs(licenses_dst, exist_ok=True)
    shutil.copytree(os.path.join(ROOT, "packs", "android", "licenses"),
                    licenses_dst, dirs_exist_ok=True)

    wgetrc = os.path.join(rootfs, "etc", "wgetrc")
    os.makedirs(os.path.dirname(wgetrc), exist_ok=True)
    with open(wgetrc, "w", encoding="utf-8") as f:
        f.write("inet4_only = on\n")

    prof = os.path.join(rootfs, "etc", "profile.d", "androc.sh")
    os.makedirs(os.path.dirname(prof), exist_ok=True)
    with open(prof, "w", encoding="utf-8") as f:
        f.write('[ -d /system ] && [ -f /usr/local/lib/fixexec.so ] && export LD_PRELOAD=/usr/local/lib/fixexec.so\n')

    for name in os.listdir(platform_tools_dst):
        path = os.path.join(platform_tools_dst, name)
        if os.path.isfile(path):
            os.chmod(path, 0o755)
    log("sdk ready:", platform_dst, build_dst)


def stage_full(rootfs, manifest):
    version = manifest["version"]
    downloads = os.path.join(ROOT, ".cache", "packs", "android", version, "downloads")
    staging = os.path.join(ROOT, ".cache", "packs", "android", version, "gradle-staging")
    gradle = manifest["inputs"]["gradle"]
    archive = os.path.join(downloads, os.path.basename(gradle["url"]))
    download_verified(gradle["url"], archive, gradle)
    extract_zip(archive, staging)

    gradle_src = os.path.join(staging, f"gradle-{gradle['version']}")
    gradle_dst = os.path.join(rootfs, "opt", "gradle", f"gradle-{gradle['version']}")
    if os.path.exists(gradle_dst):
        shutil.rmtree(gradle_dst)
    os.makedirs(os.path.dirname(gradle_dst), exist_ok=True)
    shutil.copytree(gradle_src, gradle_dst, symlinks=True)
    os.chmod(os.path.join(gradle_dst, "bin", "gradle"), 0o755)

    fixexec = os.path.join(ROOT, manifest["inputs"]["fixexec"]["path"])
    fixexec_dst = os.path.join(rootfs, "usr", "local", "lib", "fixexec.so")
    os.makedirs(os.path.dirname(fixexec_dst), exist_ok=True)
    shutil.copy2(fixexec, fixexec_dst)
    os.chmod(fixexec_dst, 0o755)

    env_dst = os.path.join(rootfs, "opt", "androc", "env.sh")
    os.makedirs(os.path.dirname(env_dst), exist_ok=True)
    shutil.copy2(os.path.join(ROOT, "packs", "android", "env.sh"), env_dst)
    os.chmod(env_dst, 0o755)
    os.makedirs(os.path.join(rootfs, "opt", "androc", "lib"), exist_ok=True)
    os.makedirs(os.path.join(rootfs, "opt", "androc", "bin"), exist_ok=True)
    log("full ready:", rootfs)


def validate_android(rootfs):
    env_sh = os.path.join(rootfs, "opt", "androc", "env.sh")
    full = os.path.isfile(env_sh)
    if full:
        prefix = ". /opt/androc/env.sh; "
    else:
        prefix = (
            "export JAVA_HOME=/usr/lib/jvm/java-21-openjdk; "
            "export ANDROID_HOME=/opt/android-sdk; "
            "export ANDROID_SDK_ROOT=/opt/android-sdk; "
        )
    script = (
        "set -e; " + prefix +
        "cat /etc/alpine-release; uname -m; "
        "java -version 2>&1 | head -1; node -v; python3 -V; git --version; "
        "test -f /opt/android-sdk/platforms/android-37.0/android.jar; "
        "test -x /opt/android-sdk/build-tools/36.0.0/aapt2; "
        "test -x /opt/platform-tools/adb"
    )
    if full:
        script += "; gradle -v --no-daemon | head -12"
    mount_chroot(rootfs)
    try:
        chroot(rootfs, script)
    finally:
        umount_chroot(rootfs)

    # The static aapt2/adb binaries are Android/bionic ELF files. Their
    # interpreter is /system/bin/linker64, so execution is verified on-device;
    # on this host we verify architecture and 16 KB alignment only.
    tools = [
        os.path.join(rootfs, "opt/android-sdk/build-tools/36.0.0", n)
        for n in ("aapt", "aapt2", "aidl", "dexdump", "split-select", "zipalign")
    ]
    tools.append(os.path.join(rootfs, "opt/platform-tools/adb"))
    for path in tools:
        with open(path, "rb") as f:
            magic = f.read(4)
        if magic == b"\x7fELF":
            out = subprocess.check_output(["readelf", "-h", path], text=True)
            if "AArch64" not in out:
                raise SystemExit(f"not aarch64: {path}")
            log("aarch64 tool:", os.path.relpath(path, rootfs))
        else:
            if not os.access(path, os.X_OK):
                raise SystemExit(f"not executable: {path}")
            log("script tool:", os.path.relpath(path, rootfs))


def check_16kb(rootfs):
    env = dict(os.environ, ADIA_16KB_STRICT="1")
    paths = [
        os.path.join(rootfs, "opt/android-sdk/build-tools/36.0.0", n)
        for n in ("aapt", "aapt2", "adb")
    ]
    # adb lives in platform-tools, not build-tools.
    paths[-1] = os.path.join(rootfs, "opt/platform-tools/adb")
    for path in paths:
        run([sys.executable, os.path.join(ROOT, "scripts", "check-16kb.py"), path], env=env)


def runtime_rootfs_tar():
    """packs-2 的 Android 覆盖层不重复携带 OC rootfs 已有的基础系统文件。"""
    candidates = []
    ver_file = os.path.join(ROOT, "runtime-pack.version")
    if os.path.isfile(ver_file):
        with open(ver_file, encoding="utf-8") as f:
            candidates.append(os.path.join(
                ROOT, ".cache", "packs", "runtime", f.read().strip(), "rootfs.tar.zst"))
    candidates.append(os.path.join(
        ROOT, "app", "src", "oc", "assets", "runtime", "rootfs.tar.zst"))
    for path in candidates:
        if os.path.isfile(path):
            return path
    raise SystemExit("runtime rootfs archive not found (build runtime pack first)")


def runtime_rootfs_entries(path):
    """列出 runtime rootfs 相对 rootfs/ 的所有条目，用于剔除覆盖层里的重复文件。"""
    output = subprocess.check_output(["tar", "--zstd", "-tf", path], text=True)
    names = set()
    for line in output.splitlines():
        name = line.strip()
        while name.startswith("./"):
            name = name[2:]
        if name.startswith("rootfs/"):
            name = name[len("rootfs/"):]
        if name:
            names.add(name)
    return names


def overlay_members(rootfs, runtime_files):
    """按 packs-2 规则筛选 Android 覆盖层条目（只含 JDK/SDK/Gradle 及少量依赖）。"""
    drop_prefixes = (
        "opt/android-sdk/build-tools/36.0.0/lib64/",
        "opt/android-sdk/build-tools/36.0.0/lld-bin/",
        "opt/android-sdk/build-tools/36.0.0/renderscript/",
        "opt/android-sdk/platforms/android-37.0/data/res/",
        "opt/android-sdk/platforms/android-37.0/skins/",
        "opt/android-sdk/platforms/android-37.0/templates/",
        "opt/android-sdk/platforms/android-37.0/optional/",
        "opt/platform-tools/",
        "usr/lib/jvm/java-21-openjdk/jmods/",
        "usr/lib/jvm/java-21-openjdk/demo/",
    )
    drop_exact = {
        "opt/android-sdk/platforms/android-37.0/android-stubs-src.jar",
        "usr/lib/jvm/java-21-openjdk/lib/server/classes.jsa",
        "usr/lib/jvm/java-21-openjdk/lib/server/classes_nocoops.jsa",
    }
    keep_extra_prefix = (
        "usr/lib/", "usr/libexec/", "etc/ssl/", "etc/pkcs11/",
        "usr/local/lib/", "usr/share/p11-kit/", "etc/ca-certificates/",
    )

    def excluded(rel):
        if rel in drop_exact:
            return True
        return any(rel == p.rstrip("/") or rel.startswith(p) for p in drop_prefixes)

    members = []
    for dirpath, dirnames, filenames in os.walk(rootfs):
        rel_dir = os.path.relpath(dirpath, rootfs)
        rel_dir = "" if rel_dir == "." else rel_dir.replace(os.sep, "/")
        dirnames[:] = sorted(
            d for d in dirnames
            if not excluded(f"{rel_dir}/{d}" if rel_dir else d)
        )
        for name in dirnames + sorted(filenames):
            rel = f"{rel_dir}/{name}" if rel_dir else name
            if excluded(rel):
                continue
            include = False
            if rel.startswith(("opt/android-sdk/", "opt/gradle/", "usr/lib/jvm/")):
                include = True
            elif any(rel.startswith(p) for p in keep_extra_prefix):
                include = rel not in runtime_files
            if include:
                members.append(rel)
    members.append(OVERLAY_MARKER)
    return members


def stage_pack(rootfs, manifest, install=False):
    version = manifest["version"]
    base = os.path.join(ROOT, ".cache", "packs", "android", version)
    out = os.path.join(base, "pack.tar.zst")
    tmp = out + ".tmp"
    if os.path.exists(tmp):
        os.remove(tmp)
    resolv = os.path.join(rootfs, "etc", "resolv.conf")
    if os.path.isfile(resolv):
        os.remove(resolv)
    umount_chroot(rootfs)
    with open(os.path.join(rootfs, OVERLAY_MARKER), "w", encoding="utf-8") as f:
        f.write("1\n")
    runtime_files = runtime_rootfs_entries(runtime_rootfs_tar())
    rel_members = overlay_members(rootfs, runtime_files)
    list_path = os.path.join(base, "overlay-files.txt")
    with open(list_path, "w", encoding="utf-8") as f:
        for rel in rel_members:
            f.write("rootfs/" + rel + "\n")
    log("pack overlay", rootfs, "->", out, f"({len(rel_members)} entries)")
    p1 = subprocess.Popen([
        "tar", "--sort=name", "--no-recursion", "--mtime=@0", "--owner=0", "--group=0",
        "--numeric-owner", "-C", base, "-cf", "-", "-T", list_path,
    ], stdout=subprocess.PIPE)
    p2 = subprocess.Popen(["zstd", "-19", "-T0", "-o", tmp], stdin=p1.stdout)
    if p1.stdout:
        p1.stdout.close()
    p2.wait()
    p1.wait()
    if p1.returncode != 0 or p2.returncode != 0:
        raise SystemExit("pack failed")
    os.replace(tmp, out)
    digest = file_hash(out)
    with open(out + ".sha256", "w", encoding="utf-8") as f:
        f.write(digest + "  " + os.path.basename(out) + "\n")
    result = dict(manifest)
    result["layout"] = "overlay"
    result["output"] = {
        "file": os.path.basename(out),
        "sha256": digest,
        "bytes": os.path.getsize(out),
    }
    with open(os.path.join(base, "manifest.out.json"), "w", encoding="utf-8") as f:
        json.dump(result, f, ensure_ascii=False, indent=2)
        f.write("\n")
    if install:
        dst = os.path.join(ROOT, "app", "src", "apk", "assets", "android", "pack.tar.zst")
        os.makedirs(os.path.dirname(dst), exist_ok=True)
        shutil.copy2(out, dst)
        with open(os.path.join(ROOT, "android-pack.version"), "w", encoding="utf-8") as f:
            f.write(version + "\n")
        with open(os.path.join(ROOT, "android-pack.sha256"), "w", encoding="utf-8") as f:
            f.write(digest + "\n")
        log("installed", dst)
    return out


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--stage", choices=["base", "sdk", "full", "pack", "all"], default="all")
    ap.add_argument("--install", action="store_true")
    ap.add_argument("--validate", action="store_true")
    ap.add_argument("--validate-only", action="store_true")
    args = ap.parse_args()
    if os.geteuid() != 0:
        raise SystemExit("run as root: sudo python3 scripts/build-android-pack.py ...")
    manifest = json.load(open(MANIFEST, encoding="utf-8"))
    version = manifest["version"]
    rootfs = os.path.join(ROOT, ".cache", "packs", "android", version, "rootfs")

    if args.validate_only:
        validate_android(rootfs)
        return 0
    if args.stage in ("base", "all"):
        stage_base(rootfs, manifest)
    if args.stage in ("sdk", "all"):
        stage_sdk(rootfs, manifest)
    if args.stage in ("full", "all"):
        stage_full(rootfs, manifest)
    if args.validate:
        validate_android(rootfs)
        check_16kb(rootfs)
    if args.stage in ("pack", "all"):
        out = stage_pack(rootfs, manifest, install=args.install)
        log("output", out)
    return 0


if __name__ == "__main__":
    sys.exit(main())
