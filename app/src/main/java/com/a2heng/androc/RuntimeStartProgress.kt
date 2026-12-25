package com.a2heng.androc

import android.util.Log
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 本机运行时启动阶段的进度与实时日志（进程内单例）。
 *
 * LocalServerService / LocalRuntime 在启动链路上写阶段和日志，
 * MobileFrontendActivity 里的 launcher 把它转发给登录页的进度弹窗。
 * 只有一次启动过程被捕获（begin → finish），运行稳定后不再往缓冲区写日志。
 */
object RuntimeStartProgress {
    private const val MAX_LOGS = 80
    private val LOCK = Any()
    private val listeners = CopyOnWriteArrayList<() -> Unit>()
    private val logs = ArrayDeque<String>()

    @Volatile
    private var capturing = false

    private var stage: String = ""
    private var progress: Int = -1

    data class Snapshot(val stage: String, val progress: Int, val logs: List<String>)

    @JvmStatic
    fun addListener(listener: () -> Unit) {
        listeners.addIfAbsent(listener)
    }

    @JvmStatic
    fun removeListener(listener: () -> Unit) {
        listeners.remove(listener)
    }

    @JvmStatic
    fun isCapturing(): Boolean = capturing

    /** 开始一次启动捕获：清空上次日志。 */
    @JvmStatic
    fun begin() {
        synchronized(LOCK) {
            capturing = true
            logs.clear()
            stage = "准备启动本机运行时…"
            progress = 0
            appendLocked("开始启动本机 OpenCode")
        }
        emit()
    }

    /** 进入新阶段：progress 0..100，并在日志里留一条分隔行。 */
    @JvmStatic
    fun stage(title: String, progress: Int) {
        val p = progress.coerceIn(0, 100)
        synchronized(LOCK) {
            stage = title
            this.progress = p
            appendLocked("== $title ==")
        }
        AppLog.line("startup", "== $title == ($p%)")
        emit()
    }

    /** 只更新当前阶段文案/进度，不写分隔行（用于等待计时）。 */
    @JvmStatic
    fun status(title: String, progress: Int) {
        val changed = synchronized(LOCK) {
            val p = progress.coerceIn(0, 100)
            if (stage == title && this.progress == p) return
            stage = title
            this.progress = p
            true
        }
        if (changed) emit()
    }

    /** 追加一行运行日志（opencode 输出、检查结果等）。 */
    @JvmStatic
    fun log(line: String?) {
        if (line.isNullOrEmpty()) return
        synchronized(LOCK) {
            if (!capturing) return
            appendLocked(line)
        }
        emit()
    }

    /** 启动流程结束（成功或失败都调用），停止捕获后续运行日志。 */
    @JvmStatic
    fun finish(title: String = "启动完成") {
        synchronized(LOCK) {
            stage = title
            progress = 100
            appendLocked("== $title ==")
            capturing = false
        }
        AppLog.line("startup", "== $title ==")
        emit()
    }

    /** 启动失败：保留日志，把阶段置为失败文案。 */
    @JvmStatic
    fun fail(title: String, detail: String? = null) {
        synchronized(LOCK) {
            stage = title
            progress = 100
            if (!detail.isNullOrBlank()) appendLocked(detail)
            capturing = false
        }
        AppLog.line("startup", "!! $title" + if (detail.isNullOrBlank()) "" else "：$detail")
        emit()
    }

    @JvmStatic
    fun snapshot(): Snapshot = synchronized(LOCK) {
        Snapshot(stage, progress, logs.toList())
    }

    private fun appendLocked(raw: String) {
        val stamp = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        logs.addLast("$stamp  $raw")
        while (logs.size > MAX_LOGS) logs.removeFirst()
        Log.i(TAG, raw)
    }

    private fun emit() {
        for (l in listeners) {
            try {
                l()
            } catch (_: Exception) {
            }
        }
    }

    private const val TAG = "AndrocStart"
}