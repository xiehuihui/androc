package com.a2heng.androc

import android.content.Context
import android.util.Log
import java.io.File
import java.io.IOException

/**
 * Android 编译环境模块的 Gradle 离线依赖缓存（~/.gradle/caches/modules-2）。
 *
 * 由 PackManager 在安装 Android 模块时从下载的 gradle-deps.tar.zst 解压，
 * 端侧第一次构建 Android 项目可直接 `--offline`。
 */
internal object GradleSeed {
    private const val TAG = "AndrocGradleSeed"
    private const val MARKER = ".androc-seed-v1"
    private val LOCK = Any()

    private fun gradleHome(ctx: Context): File = File(LocalRuntime.homeDir(ctx), ".gradle")

    @JvmStatic
    fun ready(ctx: Context): Boolean = File(gradleHome(ctx), MARKER).isFile

    @JvmStatic
    @JvmOverloads
    @Throws(IOException::class)
    fun installFromArchive(ctx: Context, archive: File, onProgress: ((Long, Long) -> Unit)? = null) {
        val userHome = LocalRuntime.homeDir(ctx)
        val gradleHome = gradleHome(ctx)
        val marker = File(gradleHome, MARKER)
        if (marker.isFile) return
        synchronized(LOCK) {
            if (marker.isFile) return
            if (!gradleHome.isDirectory && !gradleHome.mkdirs() && !gradleHome.isDirectory) {
                throw IOException("cannot create $gradleHome")
            }
            // 旧版误把归档解到 ~/.gradle 里面，先清掉嵌套目录。
            RuntimeAssets.deleteTree(File(gradleHome, ".gradle"))
            Log.i(TAG, "extracting gradle-deps.tar.zst -> $userHome")
            RuntimeAssets.extractArchive(archive, userHome, onProgress = onProgress)
            marker.createNewFile()
            Log.i(TAG, "gradle seed ready")
        }
    }

    /** 卸载 Android 模块时清掉 ~/.gradle。 */
    @JvmStatic
    fun uninstall(ctx: Context) {
        synchronized(LOCK) {
            RuntimeAssets.deleteTree(gradleHome(ctx))
        }
    }
}