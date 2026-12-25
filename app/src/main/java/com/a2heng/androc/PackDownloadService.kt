package com.a2heng.androc

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

/**
 * 组件下载安装前台服务（dataSync）。
 *
 * 用户点「下载并安装」时由 [PackManager.install] 启动：在后台线程下载、校验并解压，
 * 通知栏显示进度与取消按钮，完成后自动停止。
 */
class PackDownloadService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        if (action == ACTION_CANCEL) {
            intent.getStringExtra(EXTRA_MODULE)?.let { PackManager.cancel(applicationContext, it) }
            return START_NOT_STICKY
        }
        val moduleId = intent?.getStringExtra(EXTRA_MODULE)
        if (moduleId.isNullOrBlank()) {
            stopSelf()
            return START_NOT_STICKY
        }
        createChannel()
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(
                    NID,
                    buildNotification(moduleId, "正在准备下载…", -1),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
                )
            } else {
                startForeground(NID, buildNotification(moduleId, "正在准备下载…", -1))
            }
        } catch (t: Throwable) {
            Log.w(TAG, "startForeground failed: $t")
            PackManager.onServiceStartFailed(moduleId, "无法启动前台下载服务：${t.message ?: t.javaClass.simpleName}")
            stopSelf()
            return START_NOT_STICKY
        }
        if (worker?.isAlive == true) {
            // 同一时间只允许一个任务；多余的启动请求直接停掉
            stopSelf()
            return START_NOT_STICKY
        }
        worker = Thread({
            try {
                PackManager.runInstall(applicationContext, moduleId)
            } finally {
                Handler(Looper.getMainLooper()).post {
                    try {
                        stopForeground(STOP_FOREGROUND_REMOVE)
                    } catch (_: Exception) {
                    }
                    stopSelf()
                }
            }
        }, "pack-install-$moduleId").also { it.start() }
        notifier = Thread({
            val w = worker
            while (w?.isAlive == true) {
                updateNotification(moduleId)
                try {
                    Thread.sleep(400)
                } catch (_: InterruptedException) {
                    break
                }
            }
        }, "pack-notify-$moduleId").also { it.start() }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        try {
            notifier?.interrupt()
        } catch (_: Exception) {
        }
        super.onDestroy()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL,
                    ServerWatch.t(this, "Descargas de componentes", "Component downloads"),
                    NotificationManager.IMPORTANCE_LOW,
                ),
            )
        }
    }

    private fun updateNotification(moduleId: String) {
        val st = PackManager.snapshot(applicationContext).firstOrNull { it.id == moduleId } ?: return
        val pct: Int = if (st.totalBytes > 0) {
            ((st.doneBytes * 100) / st.totalBytes).toInt().coerceIn(0, 100)
        } else 0
        val msg: String = when (st.phase) {
            "downloading" -> {
                val speed = if (st.speedBytes > 0) " · " + PackManager.formatSpeed(st.speedBytes) else ""
                "${st.message.ifBlank { "正在下载" }} · $pct%$speed · " +
                    "${PackManager.formatBytes(st.doneBytes)}/${PackManager.formatBytes(st.totalBytes)}"
            }
            "verifying", "extracting" -> {
                val p = if (st.phaseProgress >= 0) "，${st.phaseProgress}%" else ""
                st.message.ifBlank { "正在处理…" } + p
            }
            else -> st.error ?: st.message
        }
        val progress: Int = when {
            st.phase == "downloading" && st.totalBytes > 0 -> pct * 10
            (st.phase == "verifying" || st.phase == "extracting") && st.phaseProgress >= 0 ->
                st.phaseProgress * 10
            else -> -1
        }
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        try {
            nm.notify(NID, buildNotification(moduleId, msg.ifBlank { "准备中…" }, progress))
        } catch (_: Exception) {
        }
    }

    private fun buildNotification(moduleId: String, text: String, progress: Int): Notification {
        val title = PackCatalog.module(moduleId)?.title ?: "组件"
        val open = Intent(this, MobileFrontendActivity::class.java)
        open.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        var fl = PendingIntent.FLAG_UPDATE_CURRENT
        if (Build.VERSION.SDK_INT >= 31) fl = fl or PendingIntent.FLAG_IMMUTABLE
        val pi = PendingIntent.getActivity(this, 0, open, fl)
        val cancel = Intent(this, PackDownloadService::class.java).apply {
            action = ACTION_CANCEL
            putExtra(EXTRA_MODULE, moduleId)
        }
        val cancelPi = PendingIntent.getService(this, 1, cancel, fl)
        val b = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_androc)
            .setContentTitle(ServerWatch.t(this, "正在安装 ", "Installing ") + title)
            .setContentText(text)
            .setContentIntent(pi)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(0, ServerWatch.t(this, "取消", "Cancel"), cancelPi)
        if (progress >= 0) {
            b.setProgress(1000, progress, false)
        } else {
            b.setProgress(0, 0, true)
        }
        return b.build()
    }

    companion object {
        private const val TAG = "AndrocPackService"
        private const val CHANNEL = "androc_packs"
        private const val NID = 4310
        private const val EXTRA_MODULE = "module"
        private const val ACTION_START = "com.a2heng.androc.action.PACK_INSTALL"
        private const val ACTION_CANCEL = "com.a2heng.androc.action.PACK_CANCEL"

        @Volatile
        private var worker: Thread? = null

        @Volatile
        private var notifier: Thread? = null

        @JvmStatic
        fun start(ctx: Context, moduleId: String) {
            val i = Intent(ctx, PackDownloadService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_MODULE, moduleId)
            }
            ContextCompat.startForegroundService(ctx, i)
        }
    }
}