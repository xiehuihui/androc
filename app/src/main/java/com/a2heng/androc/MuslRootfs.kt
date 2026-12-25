package com.a2heng.androc

import android.content.Context
import android.util.Log
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit

/**
 * Runs commands inside the musl/Alpine rootfs.
 *
 * Rootfs priority: built-in android pack (apk flavor) → runtime/<ver>/rootfs →
 * built-in runtime-core (oc/apk) → legacy packs.
 */
internal object MuslRootfs {
    private const val TAG = "OpenCodeMusl"

    @JvmStatic
    fun dir(ctx: Context): File? {
        // 1) 兼容旧格式的整包 Android rootfs（packs-1）
        AndroidAssets.legacyRootfs(ctx)?.let { return it }
        // 2) OC 运行时：files/runtime/<ver>/rootfs
        val runtime = File(ctx.filesDir, "runtime")
        val versions = runtime.listFiles { f: File -> f.isDirectory }
        if (versions != null) {
            val best = versions
                .filter { File(it, "rootfs").isDirectory }
                .maxByOrNull { it.name }
            if (best != null) return File(best, "rootfs")
        }
        // 4) 内置 runtime
        RuntimeAssets.rootfs(ctx)?.let { return it }
        // 5) 兼容：旧版 runtime-core 包
        return packRootfs(ctx, "runtime-core")
    }

    private fun packRootfs(ctx: Context, id: String): File? {
        val parent = File(ctx.filesDir, "packs/$id")
        val dirs = parent.listFiles { f: File -> f.isDirectory } ?: return null
        if (dirs.isEmpty()) return null
        val best = dirs.maxBy { it.name }
        val rootfs = File(best, "rootfs")
        return if (rootfs.isDirectory) rootfs else null
    }

    @JvmStatic
    fun available(ctx: Context): Boolean = dir(ctx) != null

    /** proot command that runs `args` inside the rootfs. */
    @JvmStatic
    fun command(ctx: Context, args: List<String>, cwd: String?): List<String>? {
        val rootfs = dir(ctx) ?: return null
        val home = LocalRuntime.homeDir(ctx)
        val nd = File(ctx.applicationInfo.nativeLibraryDir)
        val proot = File(nd, "libproot.so")
        val loader = File(nd, "libproot_loader.so")
        val tmp = File(ctx.cacheDir, "tmp/musl")
        if (!tmp.isDirectory && !tmp.mkdirs()) return null

        // proot bind targets must exist inside the rootfs; create the app home
        // path so `-b home:home` keeps absolute paths identical.
        val homePath = home.absolutePath
        val homeInRoot = File(rootfs.absolutePath + homePath)
        if (!homeInRoot.isDirectory && !homeInRoot.mkdirs()) {
            Log.w(TAG, "cannot create $homeInRoot")
        }

        val cmd = mutableListOf<String>()
        cmd.add("/system/bin/sh")
        cmd.add("-c")
        cmd.add(
            "LD_LIBRARY_PATH=" + q(nd.absolutePath) +
                " PROOT_LOADER=" + q(loader.absolutePath) +
                " PROOT_TMP_DIR=" + q(tmp.absolutePath) +
                " exec \"\$@\"",
        )
        cmd.add("musl")
        cmd.add(proot.absolutePath)
        cmd.add("--kill-on-exit")
        cmd.add("-r")
        cmd.add(rootfs.absolutePath)
        bind(cmd, homePath, homePath)
        bind(cmd, "/dev", "/dev")
        bind(cmd, "/proc", "/proc")
        bind(cmd, "/sys", "/sys")
        bind(cmd, "/system", "/system")
        val etc = File(home, ".oc-etc")
        val hosts = File(etc, "hosts")
        if (hosts.isFile) bind(cmd, hosts.absolutePath, "/etc/hosts")
        val resolv = File(etc, "resolv.conf")
        if (resolv.isFile) bind(cmd, resolv.absolutePath, "/etc/resolv.conf")
        AndroidAssets.appendOverlayBinds(ctx, rootfs, cmd)
        cmd.add("-w")
        cmd.add(cwd ?: homePath)
        cmd.addAll(args)
        return cmd
    }

    private fun bind(cmd: MutableList<String>, host: String, guest: String) {
        cmd.add("-b")
        cmd.add("$host:$guest")
    }

    private fun q(value: String): String = "'" + value.replace("'", "'\\''") + "'"

    /** Debug helper: run a shell command and return stdout+stderr. */
    @JvmStatic
    fun run(ctx: Context, command: String): String {
        if (dir(ctx) == null) return "musl rootfs not installed"
        val cmd = command(
            ctx,
            listOf("/bin/sh", "-lc", command),
            LocalRuntime.homeDir(ctx).absolutePath,
        ) ?: return "cannot build proot command"
        val out = StringBuilder()
        try {
            val pb = ProcessBuilder(cmd)
            pb.redirectErrorStream(true)
            val p = pb.start()
            BufferedReader(InputStreamReader(p.inputStream)).use { r ->
                var line = r.readLine()
                while (line != null) {
                    out.append(line).append('\n')
                    if (out.length > 1 shl 20) break
                    line = r.readLine()
                }
            }
            if (!p.waitFor(120, TimeUnit.SECONDS)) {
                p.destroyForcibly()
                out.append("\n[timeout]")
            }
        } catch (e: Exception) {
            out.append("error: ").append(e.message)
        }
        return out.toString()
    }
}
