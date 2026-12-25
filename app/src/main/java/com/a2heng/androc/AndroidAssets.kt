package com.a2heng.androc

import android.content.Context
import android.util.Log
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption

/**
 * Android 编译环境模块（按需下载的 pack + sdk-meta 归档）的定位与收尾。
 *
 * 新格式（packs-2 起）只包含 JDK/SDK/Gradle 覆盖层（rootfs/opt/android-sdk、
 * rootfs/opt/gradle、rootfs/usr/lib/jvm 等），不再重复携带 Alpine base/node/python；
 * 运行时把覆盖层目录 bind 进 OC 的 runtime rootfs 挂载到 /opt/android-sdk、/opt/gradle、
 * /opt/platform-tools、/usr/lib/jvm，卸载时直接删覆盖层即可。
 *
 * 旧格式（packs-1）的整包 rootfs 仍通过 [legacyRootfs] 兼容。
 */
internal object AndroidAssets {
    private const val TAG = "OpenCodeAndroidAssets"
    const val PACK_VERSION = "builtin"
    const val MARKER = ".installed-v1"
    const val OVERLAY_MARKER = ".androc-android-overlay-v1"
    private const val LIBS_MARKER = ".androc-android-libs-v1"

    @JvmStatic
    fun packDir(ctx: Context): File? {
        val dir = File(ctx.filesDir, "packs/android/$PACK_VERSION")
        // 兼容旧目录名 bundled：直接改名，避免升级后重新解压 400MB。
        val legacy = File(ctx.filesDir, "packs/android/bundled")
        if (!File(dir, MARKER).isFile && File(legacy, MARKER).isFile) {
            legacy.renameTo(dir)
        }
        val marker = File(dir, MARKER)
        return if (marker.isFile && File(dir, "rootfs").isDirectory) dir else null
    }

    /** 覆盖层安装目录（JDK/SDK/Gradle 子集，不含 Alpine base）。 */
    @JvmStatic
    fun overlayRootfs(ctx: Context): File? {
        val dir = packDir(ctx) ?: return null
        val fs = File(dir, "rootfs")
        return if (File(fs, OVERLAY_MARKER).isFile) fs else null
    }

    /** 旧格式的整包 Android rootfs（自带 Alpine base），仅用于兼容旧安装。 */
    @JvmStatic
    fun legacyRootfs(ctx: Context): File? {
        val dir = packDir(ctx) ?: return null
        val fs = File(dir, "rootfs")
        return if (File(fs, "etc/alpine-release").isFile) fs else null
    }

    @JvmStatic
    fun rootfs(ctx: Context): File? = overlayRootfs(ctx)

    @JvmStatic
    fun installed(ctx: Context): Boolean = packDir(ctx) != null

    @JvmStatic
    fun available(ctx: Context): Boolean = installed(ctx)

    /** 安装目录（尚未写 marker 也可用）。 */
    @JvmStatic
    fun installDir(ctx: Context): File = File(ctx.filesDir, "packs/android/$PACK_VERSION")

    @JvmStatic
    fun markInstalled(dir: File) {
        File(dir, MARKER).createNewFile()
    }

    /** 解压完成后修可执行位、同步覆盖层依赖到 OC rootfs、写 Android 环境脚本和 skills。 */
    @JvmStatic
    fun afterInstall(ctx: Context, dir: File) {
        val overlay = File(dir, "rootfs")
        repairPermissions(overlay)
        val base = RuntimeAssets.rootfs(ctx)
        if (base != null) {
            syncOverlayExtras(overlay, base)
            ensureEnv(base)
            prepareMountPoints(base)
        } else {
            // 旧格式整包 rootfs：仍按原来的方式写 env。
            ensureEnv(overlay)
        }
        ensureSkillsInstalled(ctx, dir)
    }

    /** 启动前保证覆盖层已经挂载：同步额外库/证书到基础 rootfs，并写入 Android 环境。 */
    @JvmStatic
    fun prepareOverlay(ctx: Context, baseRootfs: File) {
        if (overlayRootfs(ctx) == null) return
        syncOverlayExtras(File(packDir(ctx)!!, "rootfs"), baseRootfs)
        ensureEnv(baseRootfs)
        prepareMountPoints(baseRootfs)
    }

    /** 把覆盖层里的普通文件/符号链接（非 bind 目录）复制进 OC rootfs。 */
    @JvmStatic
    fun syncOverlayExtras(overlay: File, base: File) {
        val marker = File(base, LIBS_MARKER)
        if (marker.isFile) return
        try {
            val top = overlay.listFiles() ?: return
            for (child in top) {
                when (child.name) {
                    "opt", OVERLAY_MARKER -> continue
                    "usr" -> {
                        val usrChildren = child.listFiles() ?: continue
                        for (u in usrChildren) {
                            if (u.name == "lib") {
                                val libChildren = u.listFiles() ?: continue
                                for (l in libChildren) {
                                    if (l.name == "jvm") continue
                                    copyEntry(l, File(File(base, "usr/lib"), l.name))
                                }
                            } else {
                                copyEntry(u, File(File(base, "usr"), u.name))
                            }
                        }
                    }
                    else -> copyEntry(child, File(base, child.name))
                }
            }
            marker.writeText("1\n", Charsets.UTF_8)
        } catch (e: Exception) {
            Log.w(TAG, "sync overlay extras failed: ${e.message}")
        }
    }

    private fun copyEntry(src: File, dest: File) {
        val sp = src.toPath()
        val dp = dest.toPath()
        if (Files.isSymbolicLink(sp)) {
            dest.parentFile?.mkdirs()
            Files.deleteIfExists(dp)
            Files.createSymbolicLink(dp, Files.readSymbolicLink(sp))
            return
        }
        if (src.isDirectory) {
            if (!dest.isDirectory && !dest.mkdirs() && !dest.isDirectory) return
            val kids = src.listFiles() ?: return
            for (k in kids) copyEntry(k, File(dest, k.name))
        } else if (src.isFile) {
            dest.parentFile?.mkdirs()
            if (dest.isFile && dest.length() == src.length()) return
            Files.deleteIfExists(dp)
            try {
                Files.copy(sp, dp, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: IOException) {
                FileInputStream(src).use { input ->
                    FileOutputStream(dest).use { out ->
                        val buf = ByteArray(1 shl 16)
                        var n = input.read(buf)
                        while (n > 0) {
                            out.write(buf, 0, n)
                            n = input.read(buf)
                        }
                    }
                }
            }
            if (src.canExecute()) dest.setExecutable(true, false)
        }
    }

    private fun prepareMountPoints(base: File) {
        for (p in listOf("opt/android-sdk", "opt/gradle", "opt/platform-tools", "usr/lib/jvm")) {
            val d = File(base, p)
            if (!d.isDirectory) d.mkdirs()
        }
    }

    /**
     * 给 proot 命令追加覆盖层 bind 挂载。只在当前 rootfs 就是 OC 基础 rootfs 时生效，
     * 旧格式整包 rootfs 不需要挂载。
     */
    @JvmStatic
    fun appendOverlayBinds(ctx: Context, rootfs: File, cmd: MutableList<String>) {
        val overlay = overlayRootfs(ctx) ?: return
        val base = RuntimeAssets.rootfs(ctx) ?: return
        if (rootfs.absolutePath != base.absolutePath) return
        val sdk = File(overlay, "opt/android-sdk")
        val gradle = File(overlay, "opt/gradle")
        val jvm = File(overlay, "usr/lib/jvm")
        if (!sdk.isDirectory || !gradle.isDirectory || !jvm.isDirectory) return
        prepareMountPoints(rootfs)
        bind(cmd, sdk.absolutePath, "/opt/android-sdk")
        val pt = File(sdk, "platform-tools")
        if (pt.isDirectory) bind(cmd, pt.absolutePath, "/opt/platform-tools")
        bind(cmd, gradle.absolutePath, "/opt/gradle")
        bind(cmd, jvm.absolutePath, "/usr/lib/jvm")
    }

    private fun bind(cmd: MutableList<String>, host: String, guest: String) {
        cmd.add("-b")
        cmd.add("$host:$guest")
    }

    /**
     * Android 编译环境专用的 /opt/androc/env.sh。
     *
     * OC 工具层（oc-tools）里也带一份只含基础 PATH 的 env.sh，叠到 Android rootfs 上会把
     * ANDROID_HOME/GRADLE_HOME/PATH/LD_PRELOAD(fixexec) 冲掉；每次叠完工具层都要写回来。
     */
    @JvmStatic
    fun ensureEnv(rootfs: File?) {
        if (rootfs == null || !rootfs.isDirectory) return
        try {
            val env = File(rootfs, "opt/androc/env.sh")
            if (!env.parentFile.isDirectory && !env.parentFile.mkdirs()) return
            env.writeText(ENV_SH, Charsets.UTF_8)
            env.setExecutable(true, false)
            env.setReadable(true, false)
        } catch (e: IOException) {
            Log.w(TAG, "ensure android env.sh failed: ${e.message}")
        }
    }

    private val ENV_SH = listOf(
        "export ANDROID_HOME=/opt/android-sdk",
        "export ANDROID_SDK_ROOT=/opt/android-sdk",
        "export JAVA_HOME=/usr/lib/jvm/java-21-openjdk",
        "export GRADLE_HOME=/opt/gradle/gradle-9.9.1",
        "export PATH=/opt/androc/bin:/opt/android-sdk/build-tools/36.0.0:/opt/android-sdk/platform-tools:" +
            "/opt/platform-tools:\$GRADLE_HOME/bin:\$JAVA_HOME/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin:\$PATH",
        "export PAGER=less",
        "umask 022",
        "",
        "# On Android the JVM needs the mprotect shim. In a plain Linux chroot",
        "# (local build validation) /system is not mounted, so do not preload it there.",
        "if [ -d /system ]; then",
        "  export LD_PRELOAD=/usr/local/lib/fixexec.so",
        "fi",
        "",
    ).joinToString("\n")

    private fun repairPermissions(rootfs: File) {
        chmod755(
            File(rootfs, "opt/android-sdk/build-tools/36.0.0"),
            "aapt", "aapt2", "aidl", "dexdump", "split-select", "zipalign",
            "apksigner", "d8", "dx", "sdkmanager", "avdmanager",
        )
        chmod755(File(rootfs, "opt/android-sdk/platform-tools"), "adb", "fastboot", "sqlite3", "mke2fs")
        chmod755(File(rootfs, "opt/platform-tools"), "adb", "fastboot", "sqlite3", "mke2fs")
        chmod755(File(rootfs, "opt/gradle/gradle-9.9.1/bin"), "gradle")
        val fixexec = File(rootfs, "usr/local/lib/fixexec.so")
        if (fixexec.isFile) fixexec.setReadable(true, false)
    }

    private fun chmod755(dir: File?, vararg names: String) {
        if (dir == null || !dir.isDirectory) return
        for (name in names) {
            val f = File(dir, name)
            if (f.isFile) {
                f.setExecutable(true, false)
                f.setReadable(true, false)
            }
        }
    }

    /** 把 APK assets/skills 和包内 skills 复制到两个 opencode 配置目录。 */
    @JvmStatic
    fun ensureSkillsInstalled(ctx: Context, dir: File?) {
        val home = LocalRuntime.homeDir(ctx)
        val configDirs = arrayOf(
            File(home, ".config/opencode"),
            File(home, ".config/opencode-android"),
        )
        // 1. APK assets 里的 skills（oc 基础技能 + 精简 android 技能）。
        try {
            val names = ctx.assets.list("skills")
            if (names != null && names.isNotEmpty()) {
                for (config in configDirs) {
                    val dest = File(config, "skills")
                    for (name in names) {
                        try {
                            copyAssetTree(ctx, "skills/$name", File(dest, name))
                        } catch (e: IOException) {
                            Log.w(TAG, "copy asset skill failed: $name", e)
                        }
                    }
                }
            }
        } catch (_: IOException) {
        }
        // 2. 下载的 android pack 里可能带额外 skills。
        if (dir == null) return
        val src = File(dir, "skills")
        val children = src.listFiles { f: File -> f.isDirectory } ?: return
        if (children.isEmpty()) return
        for (config in configDirs) {
            val dest = File(config, "skills")
            for (child in children) {
                try {
                    copyTree(child, File(dest, child.name))
                } catch (e: IOException) {
                    Log.w(TAG, "copy skill failed: ${child.name}", e)
                }
            }
        }
    }

    @Throws(IOException::class)
    private fun copyAssetTree(ctx: Context, assetPath: String, dest: File) {
        val children = ctx.assets.list(assetPath)
        if (children != null && children.isNotEmpty()) {
            if (!dest.isDirectory && !dest.mkdirs() && !dest.isDirectory) {
                throw IOException("cannot create $dest")
            }
            for (child in children) {
                copyAssetTree(ctx, "$assetPath/$child", File(dest, child))
            }
            return
        }
        dest.parentFile?.mkdirs()
        ctx.assets.open(assetPath).use { input ->
            FileOutputStream(dest).use { out ->
                val buf = ByteArray(1 shl 16)
                var n = input.read(buf)
                while (n > 0) {
                    out.write(buf, 0, n)
                    n = input.read(buf)
                }
            }
        }
    }

    @Throws(IOException::class)
    private fun copyTree(src: File, dest: File) {
        if (src.isDirectory) {
            if (!dest.isDirectory && !dest.mkdirs() && !dest.isDirectory) {
                throw IOException("cannot create $dest")
            }
            val children = src.listFiles() ?: return
            for (child in children) copyTree(child, File(dest, child.name))
        } else {
            dest.parentFile?.mkdirs()
            FileInputStream(src).use { input ->
                FileOutputStream(dest).use { out ->
                    val buf = ByteArray(1 shl 16)
                    var n = input.read(buf)
                    while (n > 0) {
                        out.write(buf, 0, n)
                        n = input.read(buf)
                    }
                }
            }
        }
    }

    /** 卸载 Android 模块：清掉 files/packs/android，恢复 OC 基础环境脚本。 */
    @JvmStatic
    fun uninstall(ctx: Context) {
        RuntimeAssets.deleteTree(File(ctx.filesDir, "packs/android"))
        RuntimeAssets.restoreBaseEnv(ctx)
        val base = RuntimeAssets.rootfs(ctx)
        if (base != null) {
            File(base, LIBS_MARKER).delete()
        }
    }
}