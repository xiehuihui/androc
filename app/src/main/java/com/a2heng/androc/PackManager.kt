package com.a2heng.androc

import android.content.Context
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.StatFs
import android.util.Log
import com.a2heng.androc.ui.data.ComponentHost
import com.a2heng.androc.ui.data.ComponentStatus
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 单 APK 的扩展组件管理：OpenCode 运行时（oc）与 Android 编译环境（android）
 * 按需下载、断点续传、SHA-256 校验、解压安装、取消与卸载。
 *
 * 下载/解压在前台服务 [PackDownloadService] 的工作线程里执行，本对象只保存状态并通知界面。
 */
internal object PackManager {
    private const val TAG = "AndrocPacks"
    private const val PREF = "app"
    private const val CONNECT_TIMEOUT_MS = 30_000
    private const val READ_TIMEOUT_MS = 60_000

    internal data class JobState(
        val phase: String,
        val doneBytes: Long = 0L,
        val totalBytes: Long = 0L,
        val message: String = "",
        val error: String? = null,
        /** 当前下载速度（字节/秒），非下载阶段为 0。 */
        val speedBytes: Long = 0L,
        /** 当前阶段（校验/解压）进度 0..100，未知为 -1。 */
        val phaseProgress: Int = -1,
    )

    /** 平滑下载速度：500ms 采样窗口 + 指数滑动平均，避免数字乱跳。 */
    private class SpeedMeter {
        private var windowAt = 0L
        private var windowBytes = 0L
        private var speed = 0L

        fun reset() {
            windowAt = 0L
            windowBytes = 0L
            speed = 0L
        }

        fun sample(done: Long): Long {
            val now = System.currentTimeMillis()
            if (windowAt == 0L) {
                windowAt = now
                windowBytes = done
                return 0L
            }
            val dt = now - windowAt
            if (dt >= 500L) {
                val inst = ((done - windowBytes).coerceAtLeast(0L) * 1000.0 / dt).toLong()
                speed = if (speed <= 0L) inst else (speed * 0.6 + inst * 0.4).toLong()
                windowAt = now
                windowBytes = done
            }
            return speed
        }

        fun current(): Long = speed
    }

    private class CancelledException : IOException("已取消")

    private val LOCK = Any()
    private val states = HashMap<String, JobState>()
    private var activeModule: String? = null
    @Volatile
    private var cancelRequested = false
    @Volatile
    private var activeConn: HttpURLConnection? = null
    private var lastNotifyAt = 0L
    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    // ---- 查询 ---------------------------------------------------------------

    @JvmStatic
    fun moduleDownloadBytes(ctx: Context, id: String): Long =
        PackCatalog.module(id)?.totalBytes ?: 0L

    @JvmStatic
    fun ocReady(ctx: Context): Boolean = RuntimeAssets.installed(ctx.applicationContext)

    @JvmStatic
    fun androidReady(ctx: Context): Boolean {
        val app = ctx.applicationContext
        return AndroidAssets.installed(app) && GradleSeed.ready(app)
    }

    @JvmStatic
    fun isInstalled(ctx: Context, id: String): Boolean {
        val app = ctx.applicationContext
        return when (id) {
            "oc" -> ocReady(app)
            "oc-extra" -> RuntimeAssets.extraReady(app)
            "android" -> androidReady(app)
            else -> false
        }
    }

    @JvmStatic
    fun snapshot(ctx: Context): List<ComponentStatus> {
        val app = ctx.applicationContext
        return PackCatalog.modules.map { m ->
            val installed = isInstalled(app, m.id)
            val st = synchronized(LOCK) { states[m.id] }
            val phase = when {
                installed -> "installed"
                st != null -> st.phase
                else -> "idle"
            }
            val version = when (m.id) {
                "oc" -> BuildConfig.OPENCODE_VERSION
                else -> ""
            }
            ComponentStatus(
                id = m.id,
                title = m.title,
                description = m.description,
                installed = installed,
                version = version,
                downloadBytes = m.totalBytes,
                unpackBytes = m.unpackBytes,
                phase = phase,
                doneBytes = if (installed) m.totalBytes else (st?.doneBytes ?: 0L),
                totalBytes = if (installed) m.totalBytes else (st?.totalBytes ?: m.totalBytes),
                message = if (installed) "已安装" else (st?.message ?: ""),
                error = if (installed) null else st?.error,
                speedBytes = if (installed) 0L else (st?.speedBytes ?: 0L),
                phaseProgress = if (installed) 100 else (st?.phaseProgress ?: -1),
            )
        }
    }

    @JvmStatic
    fun isMetered(ctx: Context): Boolean {
        return try {
            val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return false
            val net = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(net) ?: return false
            !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        } catch (_: Exception) {
            false
        }
    }

    // ---- 监听 ---------------------------------------------------------------

    @JvmStatic
    fun addListener(listener: () -> Unit) {
        listeners.addIfAbsent(listener)
    }

    @JvmStatic
    fun removeListener(listener: () -> Unit) {
        listeners.remove(listener)
    }

    private fun notifyChanged(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force) {
            synchronized(LOCK) {
                if (now - lastNotifyAt < 150L) return
                lastNotifyAt = now
            }
        } else {
            synchronized(LOCK) { lastNotifyAt = now }
        }
        for (l in listeners) {
            try {
                l()
            } catch (e: Exception) {
                Log.w(TAG, "listener failed: ${e.message}")
            }
        }
    }

    // ---- 安装 / 取消 / 卸载 ---------------------------------------------------

    /** 开始安装模块。下载服务由调用方（前台可见时）启动；失败信息写入状态。 */
    @JvmStatic
    fun install(ctx: Context, moduleId: String) {
        val app = ctx.applicationContext
        val mod = PackCatalog.module(moduleId) ?: return
        synchronized(LOCK) {
            if (activeModule != null) {
                if (activeModule == moduleId) return
                // 同时只跑一个下载任务
                setStateLocked(
                    moduleId,
                    JobState("failed", 0, mod.totalBytes, "", "请等待当前下载/安装任务完成"),
                )
                notifyChanged(true)
                return
            }
            if (isInstalled(app, moduleId)) return
            if ((moduleId == "android" || moduleId == "oc-extra") && !ocReady(app)) {
                setStateLocked(
                    moduleId,
                    JobState("failed", 0, mod.totalBytes, "", "请先安装 OpenCode 运行时"),
                )
                notifyChanged(true)
                return
            }
            states[moduleId] = JobState("preparing", 0, mod.totalBytes, "正在准备…")
            activeModule = moduleId
            cancelRequested = false
        }
        notifyChanged(true)
        try {
            PackDownloadService.start(app, moduleId)
        } catch (t: Throwable) {
            Log.w(TAG, "cannot start download service: $t")
            synchronized(LOCK) {
                if (activeModule == moduleId) activeModule = null
                setStateLocked(
                    moduleId,
                    JobState("failed", 0, mod.totalBytes, "", "无法启动下载服务：${t.message ?: t.javaClass.simpleName}"),
                )
            }
            notifyChanged(true)
        }
    }

    @JvmStatic
    fun cancel(ctx: Context, moduleId: String) {
        val app = ctx.applicationContext
        val running = synchronized(LOCK) { activeModule == moduleId }
        if (!running) return
        cancelRequested = true
        val st = synchronized(LOCK) { states[moduleId] }
        if (st != null) {
            // 解压阶段不能立刻中断，等当前阶段结束再退出；下载阶段断开连接立即生效
            val wait = st.phase == "extracting" || st.phase == "verifying"
            synchronized(LOCK) {
                states[moduleId] = st.copy(
                    message = if (wait) "正在取消（等待当前阶段结束）…" else "正在取消…",
                )
            }
            notifyChanged(true)
        }
        try {
            activeConn?.disconnect()
        } catch (_: Exception) {
        }
    }

    /** 卸载模块；返回 null 表示成功，否则是错误说明。 */
    @JvmStatic
    fun uninstall(ctx: Context, moduleId: String): String? {
        val app = ctx.applicationContext
        synchronized(LOCK) {
            if (activeModule != null) {
                return "正在下载/安装，请先取消"
            }
            if (moduleId == "oc" && AndroidAssets.installed(app)) {
                return "请先卸载 Android 编译环境"
            }
        }
        try {
            LocalRuntime.stop()
        } catch (_: Exception) {
        }
        when (moduleId) {
            "oc" -> {
                RuntimeAssets.uninstall(app)
                try {
                    val sp: SharedPreferences = app.getSharedPreferences(PREF, Context.MODE_PRIVATE)
                    sp.edit()
                        .remove("opencode_runtime_path")
                        .remove("opencode_runtime_version")
                        .apply()
                } catch (_: Exception) {
                }
            }
            "android" -> {
                AndroidAssets.uninstall(app)
                GradleSeed.uninstall(app)
            }
            "oc-extra" -> {
                RuntimeAssets.uninstallExtra(app)
            }
            else -> return "未知组件"
        }
        cacheDir(app, moduleId).let { RuntimeAssets.deleteTree(it) }
        synchronized(LOCK) {
            states.remove(moduleId)
            // 卸载 OC 时连带删除扩展工具状态（整个 runtime-core 已清空）
            if (moduleId == "oc") states.remove("oc-extra")
        }
        notifyChanged(true)
        return null
    }

    // ---- 供 PackDownloadService 调用 ------------------------------------------

    private fun stateSnapshot(moduleId: String): JobState? = synchronized(LOCK) { states[moduleId] }

    private fun setState(moduleId: String, state: JobState) {
        synchronized(LOCK) { states[moduleId] = state }
        notifyChanged()
    }

    private fun setStateLocked(moduleId: String, state: JobState) {
        states[moduleId] = state
    }

    private fun cacheDir(app: Context, moduleId: String): File =
        File(app.filesDir, "packs/cache/$moduleId")

    @JvmStatic
    fun onServiceStartFailed(moduleId: String, message: String) {
        synchronized(LOCK) {
            if (activeModule == moduleId) activeModule = null
            val m = PackCatalog.module(moduleId)
            states[moduleId] = JobState(
                "failed",
                states[moduleId]?.doneBytes ?: 0L,
                m?.totalBytes ?: 0L,
                "",
                message,
            )
        }
        notifyChanged(true)
    }

    /** 服务工作线程入口：下载 → 校验 → 解压安装。阻塞直到完成或失败。 */
    @JvmStatic
    fun runInstall(ctx: Context, moduleId: String) {
        val app = ctx.applicationContext
        val mod = PackCatalog.module(moduleId) ?: return
        try {
            // 二次校验前置条件（界面可能在准备期间卸载了另一个组件）
            if ((moduleId == "android" || moduleId == "oc-extra") && !ocReady(app)) {
                throw IOException("请先安装 OpenCode 运行时")
            }
            val cache = cacheDir(app, moduleId)
            if (!cache.isDirectory && !cache.mkdirs() && !cache.isDirectory) {
                throw IOException("无法创建缓存目录 $cache")
            }

            // 空间检查：剩余下载量 + 解压后占用
            var remaining = 0L
            for (f in mod.files) {
                val dest = File(cache, f.asset)
                if (dest.isFile && dest.length() == f.size) continue
                val part = File(cache, f.asset + ".part")
                val have = if (part.isFile) minOf(part.length(), f.size) else 0L
                remaining += (f.size - have).coerceAtLeast(0L)
            }
            val avail = try {
                StatFs(app.filesDir.absolutePath).availableBytes
            } catch (_: Exception) {
                Long.MAX_VALUE
            }
            val need = remaining + mod.unpackBytes
            if (avail < need) {
                throw IOException(
                    "存储空间不足：还需要约 ${formatBytes(need)}（下载 ${formatBytes(remaining)} + 解压 ${formatBytes(mod.unpackBytes)}），" +
                        "当前可用 ${formatBytes(avail)}",
                )
            }

            var baseDone = 0L
            val meter = SpeedMeter()
            for (f in mod.files) {
                checkCancelled()
                val dest = File(cache, f.asset)
                if (dest.isFile && dest.length() == f.size && sha256(dest) == f.sha256) {
                    baseDone += f.size
                    setState(
                        moduleId,
                        JobState("downloading", baseDone, mod.totalBytes, "已存在并校验通过：${f.asset}"),
                    )
                    continue
                }
                val part = File(cache, f.asset + ".part")
                if (dest.isFile) dest.delete()
                if (part.isFile && part.length() > f.size) part.delete()
                meter.reset()
                setState(
                    moduleId,
                    JobState(
                        "downloading",
                        baseDone + minOf(part.length(), f.size),
                        mod.totalBytes,
                        "正在下载 ${f.asset}",
                    ),
                )
                downloadWithResume(app, moduleId, f, part, baseDone, mod.totalBytes, meter)

                val verifyMsg = "正在校验 ${f.asset}"
                setState(
                    moduleId,
                    JobState("verifying", baseDone + f.size, mod.totalBytes, verifyMsg, phaseProgress = 0),
                )
                val digest = sha256(part) { done, total ->
                    val pct = pctOf(done, total)
                    updatePhaseProgress(moduleId, "verifying", pct, verifyMsg)
                }
                if (digest != f.sha256) {
                    part.delete()
                    throw IOException("文件校验失败：${f.asset}（SHA-256 不匹配，请重试）")
                }
                if (dest.exists()) dest.delete()
                if (!part.renameTo(dest)) {
                    part.copyTo(dest, overwrite = true)
                    part.delete()
                }
                baseDone += f.size
                setState(moduleId, JobState("downloading", baseDone, mod.totalBytes, "已下载 ${f.asset}"))
            }

            checkCancelled()
            setState(moduleId, JobState("extracting", baseDone, mod.totalBytes, "正在解压安装…"))
            when (moduleId) {
                "oc" -> installOc(app, mod, cache, baseDone)
                "oc-extra" -> installExtra(app, mod, cache, baseDone)
                "android" -> installAndroid(app, mod, cache, baseDone)
                else -> throw IOException("未知组件")
            }
            checkCancelled()
            // 安装成功：清掉下载缓存，回收空间
            RuntimeAssets.deleteTree(cache)
            setState(moduleId, JobState("done", mod.totalBytes, mod.totalBytes, "安装完成"))
        } catch (e: CancelledException) {
            // 保留下载残片，下次可续传；解压中取消时已解出的目录在下次安装时会重来
            setState(moduleId, JobState("idle", 0, mod.totalBytes, "已取消，可继续下载"))
        } catch (e: Exception) {
            // 下载中断：尽量用已有字节数更新进度，保留 .part 供续传
            val st = stateSnapshot(moduleId)
            if (st?.phase == "downloading" || st?.phase == "verifying") {
                val cache = cacheDir(app, moduleId)
                var done = 0L
                for (f in mod.files) {
                    val dest = File(cache, f.asset)
                    val part = File(cache, f.asset + ".part")
                    done += when {
                        dest.isFile && dest.length() == f.size -> f.size
                        part.isFile -> minOf(part.length(), f.size)
                        else -> 0L
                    }
                }
                setStateLocked(
                    moduleId,
                    JobState("failed", done, mod.totalBytes, "", e.message ?: "安装失败"),
                )
            } else {
                setStateLocked(
                    moduleId,
                    JobState("failed", st?.doneBytes ?: 0L, mod.totalBytes, "", e.message ?: "安装失败"),
                )
            }
            notifyChanged(true)
            Log.w(TAG, "install $moduleId failed: $e")
        } finally {
            synchronized(LOCK) {
                if (activeModule == moduleId) activeModule = null
            }
            notifyChanged(true)
        }
    }

    private fun checkCancelled() {
        if (cancelRequested) throw CancelledException()
    }

    private fun setState(moduleId: String, phase: String, done: Long, total: Long, message: String) {
        setState(moduleId, JobState(phase, done, total, message))
    }

    private fun pctOf(done: Long, total: Long): Int {
        if (total <= 0L) return -1
        return ((done.coerceIn(0L, total) * 100L) / total).toInt().coerceIn(0, 100)
    }

    /** 只更新校验/解压阶段的进度百分比，沿用当前 doneBytes/totalBytes。 */
    private fun updatePhaseProgress(moduleId: String, phase: String, pct: Int, message: String) {
        synchronized(LOCK) {
            val cur = states[moduleId] ?: return
            if (cur.phase != phase) return
            if (cur.phaseProgress == pct && cur.message == message) return
            states[moduleId] = cur.copy(phaseProgress = pct, message = message)
        }
        notifyChanged()
    }

    private fun downloadWithResume(
        app: Context,
        moduleId: String,
        f: PackCatalog.PackFile,
        part: File,
        baseDone: Long,
        totalBytes: Long,
        meter: SpeedMeter,
    ) {
        val url = PackCatalog.url(f)
        var attempt = 0
        while (true) {
            checkCancelled()
            val offset = if (part.isFile) part.length() else 0L
            if (offset == f.size) {
                // 残片刚好完整，直接进入校验
                return
            }
            if (offset > f.size) {
                part.delete()
                continue
            }
            var conn: HttpURLConnection? = null
            try {
                conn = openWithRedirects(url, offset)
                val code = conn.responseCode
                if (code == 416) {
                    // Range 不被接受或本地残片与远端不一致，丢弃重下
                    part.delete()
                    throw IOException("HTTP 416")
                }
                if (code != 200 && code != 206) {
                    throw IOException("HTTP $code")
                }
                val resumable = offset > 0 && code == 206
                if (!resumable) {
                    if (part.exists()) part.delete()
                    part.createNewFile()
                }
                var written = if (resumable) part.length() else 0L
                meter.reset()
                setState(moduleId, "downloading", baseDone + written, totalBytes, "正在下载 ${f.asset}")
                FileOutputStream(part, resumable).use { out ->
                    conn.inputStream.use { input ->
                        val buf = ByteArray(1 shl 16)
                        var n = input.read(buf)
                        while (n >= 0) {
                            checkCancelled()
                            if (n > 0) {
                                out.write(buf, 0, n)
                                written += n
                                if (written > f.size) {
                                    throw IOException("响应超出预期大小")
                                }
                                val done = baseDone + written
                                setStateLockedProgress(moduleId, done, totalBytes, meter.sample(done))
                            }
                            n = input.read(buf)
                        }
                    }
                }
                if (part.length() == f.size) return
                throw IOException("下载不完整：${part.length()}/${f.size}")
            } catch (e: CancelledException) {
                throw e
            } catch (e: Exception) {
                if (cancelRequested) throw CancelledException()
                attempt++
                val remainingText = if (attempt >= 3) "重试中（第 $attempt 次）…"
                else "网络异常，准备重试（第 $attempt 次）…"
                val st = stateSnapshot(moduleId)
                meter.reset()
                setState(
                    moduleId,
                    JobState(
                        "downloading",
                        st?.doneBytes ?: baseDone,
                        totalBytes,
                        "${e.message ?: "网络错误"} · $remainingText",
                    ),
                )
                if (attempt >= 3) {
                    throw IOException("下载失败：${e.message ?: "网络错误"}（已保留进度，重试可续传）", e)
                }
                sleepCancellable(1500L * attempt)
            } finally {
                if (activeConn === conn) activeConn = null
                try {
                    conn?.disconnect()
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun setStateLockedProgress(moduleId: String, done: Long, total: Long, speedBytes: Long) {
        synchronized(LOCK) {
            val cur = states[moduleId] ?: return
            states[moduleId] = cur.copy(
                phase = "downloading",
                doneBytes = done,
                totalBytes = total,
                speedBytes = speedBytes,
                phaseProgress = -1,
            )
        }
        // 节流由 notifyChanged 内部的 150ms 控制；通知栏由服务轮询 snapshot 更新
        notifyChanged()
    }

    private fun sleepCancellable(ms: Long) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            checkCancelled()
            Thread.sleep(100)
        }
    }

    private fun openWithRedirects(rawUrl: String, offset: Long): HttpURLConnection {
        var url = URL(rawUrl)
        for (hop in 0 until 6) {
            val c = url.openConnection() as HttpURLConnection
            c.instanceFollowRedirects = false
            c.connectTimeout = CONNECT_TIMEOUT_MS
            c.readTimeout = READ_TIMEOUT_MS
            c.useCaches = false
            c.setRequestProperty("User-Agent", "androc-pack/1.0")
            c.setRequestProperty("Accept", "*/*")
            if (offset > 0) c.setRequestProperty("Range", "bytes=$offset-")
            activeConn = c
            val code = c.responseCode
            if (code in 301..308) {
                val loc = c.getHeaderField("Location")
                c.disconnect()
                if (loc.isNullOrBlank()) throw IOException("HTTP $code 无跳转地址")
                url = URL(url, loc)
                continue
            }
            return c
        }
        throw IOException("跳转次数过多")
    }

    private fun installOc(app: Context, mod: PackCatalog.Module, cache: File, progressBase: Long) {
        val binFile = mod.files.first { it.kind == PackCatalog.Kind.OPENCODE_ZST }
        val rootfsFile = mod.files.first { it.kind == PackCatalog.Kind.ROOTFS_TAR_ZST }
        val toolsFile = mod.files.first { it.asset.contains("oc-tools") }
        val toolsArchive = File(cache, toolsFile.asset)

        setState("oc", JobState("extracting", progressBase, mod.totalBytes, "正在解压 opencode 内核…", phaseProgress = 0))
        RuntimeAssets.installBinary(app, File(cache, binFile.asset)) { done, total ->
            updatePhaseProgress("oc", "extracting", pctOf(done, total), "正在解压 opencode 内核")
        }
        checkCancelled()

        setState("oc", JobState("extracting", progressBase, mod.totalBytes, "正在解压 Alpine rootfs…", phaseProgress = 0))
        RuntimeAssets.installRootfs(app, File(cache, rootfsFile.asset)) { done, total ->
            updatePhaseProgress("oc", "extracting", pctOf(done, total), "正在解压 Alpine rootfs")
        }
        checkCancelled()

        setState("oc", JobState("extracting", progressBase, mod.totalBytes, "正在解压命令行工具层…", phaseProgress = 0))
        RuntimeAssets.storeToolsArchive(app, toolsArchive)
        RuntimeAssets.ensureTools(app, RuntimeAssets.rootfs(app)) { done, total ->
            updatePhaseProgress("oc", "extracting", pctOf(done, total), "正在解压命令行工具层")
        }
        RuntimeAssets.dropToolsArchive(app)
    }

    private fun installExtra(app: Context, mod: PackCatalog.Module, cache: File, progressBase: Long) {
        val archiveFile = mod.files.first()
        val rootfs = RuntimeAssets.rootfs(app) ?: throw IOException("OC rootfs 未安装")
        setState("oc-extra", JobState("extracting", progressBase, mod.totalBytes, "正在解压扩展工具…", phaseProgress = 0))
        RuntimeAssets.storeExtraArchive(app, File(cache, archiveFile.asset))
        RuntimeAssets.ensureExtra(app, rootfs) { done, total ->
            updatePhaseProgress("oc-extra", "extracting", pctOf(done, total), "正在解压扩展工具")
        }
    }

    private fun installAndroid(app: Context, mod: PackCatalog.Module, cache: File, progressBase: Long) {
        val packFile = mod.files.first { it.asset.startsWith("android-pack") }
        val gradleFile = mod.files.first { it.asset.startsWith("gradle-deps") }
        val sdkMetaFile = mod.files.first { it.asset.startsWith("sdk-meta") }
        val dir = AndroidAssets.installDir(app)
        RuntimeAssets.deleteTree(dir)
        if (!dir.mkdirs() && !dir.isDirectory) throw IOException("无法创建 $dir")

        setState("android", JobState("extracting", progressBase, mod.totalBytes, "正在解压 Android 工具链…", phaseProgress = 0))
        RuntimeAssets.extractArchive(File(cache, packFile.asset), dir) { done, total ->
            updatePhaseProgress("android", "extracting", pctOf(done, total), "正在解压 Android 工具链")
        }
        val overlay = File(dir, "rootfs")
        if (!overlay.isDirectory) throw IOException("Android 工具链包缺少 rootfs")
        if (!File(overlay, AndroidAssets.OVERLAY_MARKER).isFile) {
            throw IOException("Android 工具链包格式过旧，请更新应用后重试")
        }
        checkCancelled()

        setState("android", JobState("extracting", progressBase, mod.totalBytes, "正在写入 SDK 元数据…", phaseProgress = 0))
        RuntimeAssets.extractArchive(File(cache, sdkMetaFile.asset), overlay) { done, total ->
            updatePhaseProgress("android", "extracting", pctOf(done, total), "正在写入 SDK 元数据")
        }
        AndroidAssets.markInstalled(dir)
        checkCancelled()

        setState("android", JobState("extracting", progressBase, mod.totalBytes, "正在解压 Gradle 离线缓存…", phaseProgress = 0))
        GradleSeed.installFromArchive(app, File(cache, gradleFile.asset)) { done, total ->
            updatePhaseProgress("android", "extracting", pctOf(done, total), "正在解压 Gradle 离线缓存")
        }
        checkCancelled()

        setState("android", JobState("extracting", progressBase, mod.totalBytes, "正在配置工具层与技能…", phaseProgress = 0))
        val baseRootfs = RuntimeAssets.rootfs(app) ?: throw IOException("OC rootfs 未安装")
        RuntimeAssets.ensureTools(app, baseRootfs) { done, total ->
            updatePhaseProgress("android", "extracting", pctOf(done, total), "正在配置工具层")
        }
        AndroidAssets.afterInstall(app, dir)
    }

    private fun sha256(file: File, onProgress: ((Long, Long) -> Unit)? = null): String {
        val md = MessageDigest.getInstance("SHA-256")
        val total = file.length()
        file.inputStream().use { input ->
            val buf = ByteArray(1 shl 16)
            var done = 0L
            var lastAt = 0L
            var n = input.read(buf)
            while (n > 0) {
                md.update(buf, 0, n)
                done += n
                if (onProgress != null) {
                    val now = System.currentTimeMillis()
                    if (now - lastAt >= 150L || done >= total) {
                        lastAt = now
                        onProgress(done, total)
                    }
                }
                n = input.read(buf)
            }
        }
        val bytes = md.digest()
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) sb.append(String.format("%02x", b))
        return sb.toString()
    }

    @JvmStatic
    fun formatSpeed(bytesPerSec: Long): String {
        if (bytesPerSec <= 0L) return "0 B/s"
        return formatBytes(bytesPerSec) + "/s"
    }

    @JvmStatic
    fun formatBytes(bytes: Long): String {
        if (bytes <= 0) return "0 B"
        val kb = 1024.0
        val mb = kb * kb
        val gb = mb * kb
        return when {
            bytes >= gb -> String.format("%.2f GB", bytes / gb)
            bytes >= mb -> String.format("%.1f MB", bytes / mb)
            bytes >= kb -> String.format("%.0f KB", bytes / kb)
            else -> "$bytes B"
        }
    }

    /** 给界面用的 ComponentHost 实现。 */
    internal class Host(private val app: Context) : ComponentHost {
        private val ctx: Context = app.applicationContext
        override fun components(): List<ComponentStatus> = snapshot(ctx)
        override fun install(id: String) = PackManager.install(ctx, id)
        override fun cancel(id: String) = PackManager.cancel(ctx, id)
        override fun uninstall(id: String) {
            val err = PackManager.uninstall(ctx, id)
            if (err != null) {
                synchronized(LOCK) {
                    val m = PackCatalog.module(id)
                    setStateLocked(id, JobState("failed", 0, m?.totalBytes ?: 0L, "", err))
                }
                notifyChanged(true)
            }
        }

        override fun isMetered(): Boolean = PackManager.isMetered(ctx)
        override fun addListener(listener: () -> Unit) = PackManager.addListener(listener)
        override fun removeListener(listener: () -> Unit) = PackManager.removeListener(listener)
    }
}