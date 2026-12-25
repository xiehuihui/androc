package com.a2heng.androc

import android.content.Context
import android.util.Log
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException

/**
 * Android 编译环境模块（按需下载的 pack + sdk-meta 归档）的定位与收尾。
 *
 * 包结构与内置包规范一致：顶层含 skills/ 和 rootfs/，解压到
 * files/packs/android/builtin，完成后写 marker `.installed-v1`。
 */
internal object AndroidAssets {
    private const val TAG = "OpenCodeAndroidAssets"
    const val PACK_VERSION = "builtin"
    const val MARKER = ".installed-v1"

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

    @JvmStatic
    fun rootfs(ctx: Context): File? {
        val dir = packDir(ctx) ?: return null
        val fs = File(dir, "rootfs")
        return if (fs.isDirectory) fs else null
    }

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

    /** 解压完成后修可执行位、把 skills 复制到 opencode 配置目录。 */
    @JvmStatic
    fun afterInstall(ctx: Context, dir: File) {
        repairPermissions(File(dir, "rootfs"))
        ensureSkillsInstalled(ctx, dir)
    }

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

    /** 卸载 Android 模块：清掉 files/packs/android。 */
    @JvmStatic
    fun uninstall(ctx: Context) {
        RuntimeAssets.deleteTree(File(ctx.filesDir, "packs/android"))
    }
}