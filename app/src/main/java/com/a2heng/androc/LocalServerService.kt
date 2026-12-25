package com.a2heng.androc

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

/** 本机 OpenCode 服务端的前台服务：启动/停止按需安装的运行时。 */
class LocalServerService : Service() {
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent != null && ACTION_STOP == intent.action) {
            LocalRuntime.stop()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        startForeground(NID, notification())
        // 同一个服务被重复 start（比如前台补发）时不要重开线程重置启动进度。
        if (worker?.isAlive == true) return START_STICKY
        // 已经在运行：无需重来一遍（避免把登录页的启动日志清空）。
        if (LocalRuntime.running()) return START_STICKY
        // 原生启动会做 HTTP 健康检查：绝不能在主线程（NetworkOnMainThreadException）。
        // 服务已经是前台，可以在后台等待。
        worker = Thread({
            try {
                AppLog.init(applicationContext)
                RuntimeStartProgress.begin()
                // 有 root 时，HOME 需要先把 "sdcard" bind mount 好再启动服务端：
                // 选择器才能显示干净的 ~/sdcard/... 而不是带 ".." 的路径。
                RuntimeStartProgress.log("挂载 sdcard 目录…")
                LocalRuntime.ensureSdcardMount(applicationContext)
                LocalRuntime.start(applicationContext, BuildConfig.SERVER_PORT)
            } catch (e: Exception) {
                Log.w("OpenCodeLocal", "no se pudo arrancar el runtime: $e", e)
                RuntimeStartProgress.fail("启动失败：${e.message ?: e.javaClass.simpleName}")
                Handler(Looper.getMainLooper()).post {
                    (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager?)
                        ?.notify(
                            NID,
                            NotificationCompat.Builder(this, CHANNEL)
                                .setSmallIcon(android.R.drawable.stat_notify_error)
                                .setContentTitle(ServerWatch.t(this, "OpenCode no arrancó", "OpenCode did not start"))
                                .setContentText(e.message.toString())
                                .setAutoCancel(true)
                                .build(),
                        )
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
        }, "local-runtime-start").also { it.start() }
        return START_STICKY
    }

    override fun onDestroy() {
        LocalRuntime.stop()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun notification(): Notification {
        if (Build.VERSION.SDK_INT >= 26) {
            (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager?)?.let { nm ->
                nm.createNotificationChannel(
                    NotificationChannel(
                        CHANNEL,
                        ServerWatch.t(this, "Servidor local", "Local server"),
                        NotificationManager.IMPORTANCE_LOW,
                    ),
                )
            }
        }
        val open = Intent(this, MobileFrontendActivity::class.java)
        open.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        var fl = PendingIntent.FLAG_UPDATE_CURRENT
        if (Build.VERSION.SDK_INT >= 31) fl = fl or PendingIntent.FLAG_IMMUTABLE
        val pi = PendingIntent.getActivity(this, 0, open, fl)

        val stop = Intent(this, LocalServerService::class.java).setAction(ACTION_STOP)
        val stopPi = PendingIntent.getService(this, 1, stop, fl)

        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_androc)
            .setContentTitle(ServerWatch.t(this, "OpenCode local", "OpenCode local"))
            .setContentText(
                ServerWatch.t(this, "Servidor en 127.0.0.1:", "Server on 127.0.0.1:") + BuildConfig.SERVER_PORT,
            )
            .setContentIntent(pi)
            .setOngoing(true)
            .addAction(0, ServerWatch.t(this, "Detener", "Stop"), stopPi)
            .build()
    }

    companion object {
        const val ACTION_START = "com.a2heng.androc.LOCAL_START"
        const val ACTION_STOP = "com.a2heng.androc.LOCAL_STOP"
        private const val CHANNEL = "local_runtime"
        private const val NID = 2201
        private const val TAG = "OpenCodeLocal"

        @Volatile
        private var worker: Thread? = null

        /** 后台被系统拒绝启动时记下来，等 Activity 回到前台再补一次。 */
        @Volatile
        private var pendingStart = false

        /**
         * 启动本地服务。Android 12+ 在后台（锁屏、刚切出去）调用
         * `startForegroundService` 会抛 `ForegroundServiceStartNotAllowedException`，
         * 直接让整个进程崩掉（锁屏时被拉起、或连接中切后台就会遇到）。
         * 这里吞掉异常并记下待启动，由 [resumePending] 在前台补发。
         *
         * @return true 表示系统已接受启动请求。
         */
        @JvmStatic
        fun start(ctx: Context): Boolean {
            val i = Intent(ctx, LocalServerService::class.java).setAction(ACTION_START)
            return try {
                ContextCompat.startForegroundService(ctx, i)
                pendingStart = false
                true
            } catch (t: Throwable) {
                pendingStart = true
                Log.w(TAG, "no se pudo iniciar el servicio en segundo plano: $t")
                false
            }
        }

        /** Activity 回到前台时调用：之前因后台限制没起来的本地服务补一次。 */
        @JvmStatic
        fun resumePending(ctx: Context) {
            if (!pendingStart) return
            if (!LocalRuntime.running()) start(ctx) else pendingStart = false
        }

        @JvmStatic
        fun stop(ctx: Context) {
            val i = Intent(ctx, LocalServerService::class.java).setAction(ACTION_STOP)
            try {
                ctx.startService(i)
            } catch (_: Exception) {
            }
        }
    }
}
