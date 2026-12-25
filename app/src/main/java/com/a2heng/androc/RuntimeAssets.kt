package com.a2heng.androc

import android.content.Context
import android.util.Log
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.zstandard.ZstdCompressorInputStream
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.DirectoryStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption

/**
 * OpenCode 运行时模块（按需下载，不再内置在 APK 里）的安装、定位与清理。
 *
 * 模块包含三部分：
 * - 内核二进制 files/runtime-core/bin/opencode
 * - Alpine rootfs files/runtime-core/rootfs（marker .installed-v2）
 * - OC 工具层归档 files/runtime-core/oc-tools.tar.zst（解压进 rootfs，marker .androc-oc-tools-v1）
 */
internal object RuntimeAssets {
    private const val TAG = "OpenCodeRuntimeAssets"
    private const val MARKER = ".installed-v2"

    /** OC 额外工具层（jq/rg/fd/build-base/cmake/zip/rsync 等），解压进 rootfs。 */
    const val TOOLS_ARCHIVE = "oc-tools.tar.zst"
    const val TOOLS_MARKER = ".androc-oc-tools-v1"

    /** 可选扩展工具层（shellcheck/yq/git-lfs/htop/tmux/lsof/perl），按需安装。 */
    const val EXTRA_ARCHIVE = "oc-extra.tar.zst"
    const val EXTRA_MARKER = ".androc-oc-extra-v1"
    private const val EXTRA_LIST = ".androc-oc-extra-files.txt"

    /** OC 运行时基础环境（不含 Android SDK/JDK/Gradle）。 */
    const val BASE_ENV_SH = """# Androc OC 运行时统一环境（Alpine musl / proot）
# 基础工具全部在标准路径下；不要在这里加入 Android SDK/JDK。
export PATH=/opt/androc/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin
export PAGER=less
umask 022
"""

    /** 同一进程里可能同时有多个启动/安装请求；解压必须串行，否则会互相删掉半成品。 */
    private val LOCK = Any()

    private fun coreDir(ctx: Context): File = File(ctx.filesDir, "runtime-core")

    private fun markerFile(ctx: Context): File = File(coreDir(ctx), MARKER)

    private fun toolsArchiveFile(ctx: Context): File = File(coreDir(ctx), TOOLS_ARCHIVE)

    private fun extraArchiveFile(ctx: Context): File = File(coreDir(ctx), EXTRA_ARCHIVE)

    /** 可选扩展工具层是否已解压到当前 rootfs。 */
    @JvmStatic
    fun extraReady(ctx: Context): Boolean {
        val fs = rootfs(ctx) ?: return false
        return File(fs, EXTRA_MARKER).isFile
    }

    /** 已解压的 rootfs，或 null。 */
    @JvmStatic
    fun rootfs(ctx: Context): File? {
        val root = coreDir(ctx)
        val fs = File(root, "rootfs")
        return if (markerFile(ctx).isFile && fs.isDirectory) fs else null
    }

    /** 已安装的 opencode 内核二进制，或 null。 */
    @JvmStatic
    fun binary(ctx: Context): File? {
        val f = File(coreDir(ctx), "bin/opencode")
        return if (f.isFile && f.length() > 0) f else null
    }

    @JvmStatic
    fun available(ctx: Context): Boolean = rootfs(ctx) != null

    /** 工具层是否已解压到当前 rootfs。 */
    @JvmStatic
    fun toolsReady(ctx: Context): Boolean {
        val fs = rootfs(ctx) ?: return false
        return File(fs, TOOLS_MARKER).isFile
    }

    /** 整个 OpenCode 运行时是否就绪。 */
    @JvmStatic
    fun installed(ctx: Context): Boolean =
        rootfs(ctx) != null && binary(ctx) != null && toolsReady(ctx)

    /**
     * 把压缩的 opencode 二进制（zst 单文件流）解到 files/runtime-core/bin/opencode，
     * 设可执行位并原子改名。
     */
    @JvmStatic
    @JvmOverloads
    @Throws(IOException::class)
    fun installBinary(ctx: Context, archive: File, onProgress: ((Long, Long) -> Unit)? = null): File {
        synchronized(LOCK) {
            val binDir = File(coreDir(ctx), "bin")
            if (!binDir.isDirectory && !binDir.mkdirs() && !binDir.isDirectory) {
                throw IOException("cannot create $binDir")
            }
            val out = File(binDir, "opencode")
            val tmp = File(binDir, "opencode.tmp")
            try {
                progressStream(archive, onProgress).use { raw ->
                    ZstdCompressorInputStream(raw).use { dec ->
                        BufferedOutputStream(FileOutputStream(tmp), 1 shl 18).use { os ->
                            val buf = ByteArray(1 shl 18)
                            var n = dec.read(buf)
                            while (n > 0) {
                                os.write(buf, 0, n)
                                n = dec.read(buf)
                            }
                        }
                    }
                }
                tmp.setExecutable(true, false)
                tmp.setReadable(true, false)
                if (out.exists()) out.delete()
                if (!tmp.renameTo(out)) {
                    tmp.copyTo(out, overwrite = true)
                    tmp.delete()
                }
                return out
            } catch (e: Exception) {
                tmp.delete()
                if (e is IOException) throw e
                throw IOException("opencode 内核解压失败：${e.message}", e)
            }
        }
    }

    /** 解压 runtime rootfs（tar.zst），写 marker。 */
    @JvmStatic
    @JvmOverloads
    @Throws(IOException::class)
    fun installRootfs(
        ctx: Context,
        archive: File,
        onProgress: ((Long, Long) -> Unit)? = null,
    ): File {
        synchronized(LOCK) {
            val root = coreDir(ctx)
            val fs = File(root, "rootfs")
            val marker = markerFile(ctx)
            deleteTree(fs)
            marker.delete()
            if (!root.isDirectory && !root.mkdirs() && !root.isDirectory) {
                throw IOException("cannot create $root")
            }
            try {
                extractArchive(archive, root, onProgress = onProgress)
                if (!fs.isDirectory) throw IOException("rootfs 解压后缺失")
                marker.createNewFile()
                return fs
            } catch (e: Exception) {
                deleteTree(fs)
                marker.delete()
                if (e is IOException) throw e
                throw IOException("rootfs 解压失败：${e.message}", e)
            }
        }
    }

    /** 保存 OC 工具层归档到 runtime-core，供 Android rootfs 复用。 */
    @JvmStatic
    fun storeToolsArchive(ctx: Context, archive: File) {
        val dest = toolsArchiveFile(ctx)
        if (dest.isFile && dest.length() > 0) return
        dest.parentFile?.mkdirs()
        archive.copyTo(dest, overwrite = true)
    }

    /** 把 OC 工具层叠到指定 rootfs；Android rootfs 也用它。 */
    @JvmStatic
    @JvmOverloads
    @Throws(IOException::class)
    fun ensureTools(
        ctx: Context,
        fs: File? = rootfs(ctx),
        onProgress: ((Long, Long) -> Unit)? = null,
    ) {
        if (fs == null || !fs.isDirectory) return
        val marker = File(fs, TOOLS_MARKER)
        if (marker.isFile) return
        val archive = toolsArchiveFile(ctx)
        if (!archive.isFile) {
            Log.i(TAG, "no oc tools archive, skip")
            return
        }
        synchronized(LOCK) {
            if (marker.isFile) return
            try {
                Log.i(TAG, "extracting oc tools: ${archive.name}")
                extractArchive(archive, fs, onProgress = onProgress)
            } catch (e: IOException) {
                Log.w(TAG, "oc tools layer failed: ${e.message}")
                throw e
            }
            marker.createNewFile()
        }
    }

    /** 保存可选扩展工具归档。 */
    @JvmStatic
    fun storeExtraArchive(ctx: Context, archive: File) {
        val dest = extraArchiveFile(ctx)
        dest.parentFile?.mkdirs()
        archive.copyTo(dest, overwrite = true)
    }

    /** 把可选扩展工具层解压到当前 rootfs，并记录文件清单供卸载使用。 */
    @JvmStatic
    @JvmOverloads
    @Throws(IOException::class)
    fun ensureExtra(
        ctx: Context,
        fs: File? = rootfs(ctx),
        onProgress: ((Long, Long) -> Unit)? = null,
    ) {
        if (fs == null || !fs.isDirectory) return
        val marker = File(fs, EXTRA_MARKER)
        if (marker.isFile) return
        val archive = extraArchiveFile(ctx)
        if (!archive.isFile) throw IOException("缺少扩展工具归档")
        synchronized(LOCK) {
            if (marker.isFile) return
            val entries = ArrayList<String>()
            extractArchive(archive, fs, entries, onProgress)
            try {
                File(fs, EXTRA_LIST).writeText(entries.joinToString("\n"), Charsets.UTF_8)
            } catch (_: IOException) {
            }
            marker.createNewFile()
            // 解压成功后不再需要归档本体，只保留文件清单用于卸载。
            extraArchiveFile(ctx).delete()
        }
    }

    /** 工具层已解压进 rootfs 后可删除归档本体，回收几十 MB 空间。 */
    @JvmStatic
    fun dropToolsArchive(ctx: Context) {
        try {
            toolsArchiveFile(ctx).delete()
        } catch (_: Exception) {
        }
    }

    /** 卸载可选扩展工具：只删除安装时记录的文件，不动 OC 基础 rootfs。 */
    @JvmStatic
    fun uninstallExtra(ctx: Context) {
        synchronized(LOCK) {
            val fs = rootfs(ctx)
            if (fs != null && fs.isDirectory) {
                val list = File(fs, EXTRA_LIST)
                if (list.isFile) {
                    try {
                        for (rel in list.readLines(Charsets.UTF_8)) {
                            if (rel.isBlank() || rel.contains("..")) continue
                            val target = File(fs, rel)
                            Files.deleteIfExists(target.toPath())
                        }
                    } catch (_: IOException) {
                    }
                }
                File(fs, EXTRA_MARKER).delete()
                list.delete()
            }
            extraArchiveFile(ctx).delete()
        }
    }

    /** 把当前 rootfs 的 /opt/androc/env.sh 恢复为 OC 基础环境（卸载 Android 环境后调用）。 */
    @JvmStatic
    fun restoreBaseEnv(ctx: Context) {
        val fs = rootfs(ctx) ?: return
        try {
            val env = File(fs, "opt/androc/env.sh")
            env.parentFile?.mkdirs()
            env.writeText(BASE_ENV_SH, Charsets.UTF_8)
            env.setExecutable(true, false)
            env.setReadable(true, false)
        } catch (_: IOException) {
        }
    }

    /** 解压 tar.zst 归档到 dest；onProgress 回调 (已读压缩字节, 压缩包总字节)。 */
    @JvmStatic
    @JvmOverloads
    @Throws(IOException::class)
    fun extractArchive(
        archive: File,
        dest: File,
        entryList: MutableList<String>? = null,
        onProgress: ((Long, Long) -> Unit)? = null,
    ) {
        progressStream(archive, onProgress).use { raw ->
            ZstdCompressorInputStream(raw).use { dec ->
                TarArchiveInputStream(dec).use { tar -> extract(tar, dest, entryList) }
            }
        }
    }

    private fun progressStream(archive: File, cb: ((Long, Long) -> Unit)?): InputStream {
        val raw = BufferedInputStream(FileInputStream(archive), 1 shl 18)
        if (cb == null) return raw
        return ProgressInputStream(raw, archive.length(), cb)
    }

    /** 统计已读字节（压缩包消费进度），用于解压/校验进度条。 */
    private class ProgressInputStream(
        private val inner: InputStream,
        private val total: Long,
        private val cb: (Long, Long) -> Unit,
    ) : InputStream() {
        private var count = 0L
        private var lastAt = 0L

        override fun read(): Int {
            val b = inner.read()
            if (b >= 0) bump(1L)
            return b
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val n = inner.read(b, off, len)
            if (n > 0) bump(n.toLong())
            return n
        }

        private fun bump(d: Long) {
            count += d
            val now = System.currentTimeMillis()
            if (now - lastAt >= 150L || count >= total) {
                lastAt = now
                cb(count, total)
            }
        }

        override fun close() = inner.close()
    }

    @JvmStatic
    @Throws(IOException::class)
    fun extract(tar: TarArchiveInputStream, dest: File, entryList: MutableList<String>? = null) {
        // 一次解压要处理上万个条目：整包共用一块读缓冲，路径校验走纯字符串，
        // 不再对每个条目做 File.canonicalPath（逐级 realpath）。旧机上这两项都是
        // 可观的系统调用/GC 开销。
        val buf = ByteArray(1 shl 18)
        var entry: TarArchiveEntry? = tar.nextEntry
        while (entry != null) {
            val e = entry
            val rel = normalizedEntryName(e.name)
            if (rel == null) {
                // 归档根目录条目（"." / "./" / 空路径），跳过
                entry = tar.nextEntry
                continue
            }
            val out = File(dest, rel)
            if (entryList != null && !e.isDirectory) entryList.add(rel)
            when {
                e.isDirectory -> {
                    if (!out.isDirectory && !out.mkdirs() && !out.isDirectory) {
                        throw IOException("cannot create $out")
                    }
                }
                e.isLink -> {
                    // 硬链接：解压时直接链到目标；目标不可用时退化为复制。
                    val linkRel = normalizedEntryName(e.linkName)
                        ?: throw IOException("unsafe tar link ${e.linkName}")
                    val target = File(dest, linkRel)
                    out.parentFile?.mkdirs()
                    Files.deleteIfExists(out.toPath())
                    try {
                        Files.createLink(out.toPath(), target.toPath())
                    } catch (_: Exception) {
                        Files.copy(target.toPath(), out.toPath(), StandardCopyOption.REPLACE_EXISTING)
                    }
                }
                e.isSymbolicLink -> {
                    out.parentFile?.mkdirs()
                    // File.exists() 会跟随断链返回 false，断链本身还在；必须按路径删。
                    Files.deleteIfExists(out.toPath())
                    Files.createSymbolicLink(out.toPath(), Paths.get(e.linkName))
                }
                else -> {
                    out.parentFile?.mkdirs()
                    Files.deleteIfExists(out.toPath())
                    BufferedOutputStream(FileOutputStream(out), 1 shl 16).use { os ->
                        var n = tar.read(buf)
                        while (n > 0) {
                            os.write(buf, 0, n)
                            n = tar.read(buf)
                        }
                    }
                    val mode = e.mode
                    if ((mode and 0x49) != 0) { // 0111: 可执行
                        out.setExecutable(true, false)
                        out.setReadable(true, false)
                    } else if ((mode and 0x124) != 0) { // 0444: 可读
                        out.setReadable(true, false)
                    }
                }
            }
            entry = tar.nextEntry
        }
    }

    /** 纯词法校验 tar 条目路径：必须是相对路径且不含 `..` 段；根目录条目返回 null。 */
    private fun normalizedEntryName(name: String): String? {
        var n = name.replace('\\', '/')
        while (n.startsWith("./")) n = n.substring(2)
        n = n.trimStart('/')
        if (n.isEmpty() || n == ".") return null
        if (n.split('/').any { it == ".." }) {
            throw IOException("unsafe tar entry $name")
        }
        return n
    }

    /** 卸载运行时模块：清掉 files/runtime-core。 */
    @JvmStatic
    fun uninstall(ctx: Context) {
        synchronized(LOCK) {
            deleteTree(coreDir(ctx))
        }
    }

    @JvmStatic
    fun deleteTree(file: File?): Boolean {
        if (file == null) return true
        val path: Path = file.toPath()
        return try {
            // 断掉的 symlink 用 File.exists() 看不见，必须用 NOFOLLOW_LINKS。
            if (Files.isSymbolicLink(path) || !Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
                Files.deleteIfExists(path)
                return !Files.exists(path, LinkOption.NOFOLLOW_LINKS)
            }
            Files.newDirectoryStream(path).use { kids: DirectoryStream<Path> ->
                for (kid in kids) deleteTree(kid.toFile())
            }
            Files.deleteIfExists(path)
            !Files.exists(path, LinkOption.NOFOLLOW_LINKS)
        } catch (e: IOException) {
            Log.w(TAG, "cannot delete $path: ${e.message}")
            false
        }
    }
}