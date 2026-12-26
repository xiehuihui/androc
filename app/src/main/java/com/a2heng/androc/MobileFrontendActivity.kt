package com.a2heng.androc

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.a2heng.androc.ui.LocalShellSpawner
import com.a2heng.androc.ui.OpenCodeMobileHost
import com.a2heng.androc.ui.OverlayBubble
import com.a2heng.androc.ui.data.AppBuild
import com.a2heng.androc.ui.data.LocalGitHost
import com.a2heng.androc.ui.data.LocalRuntimeHost
import com.a2heng.androc.ui.data.LocalRuntimeLauncher
import com.a2heng.androc.ui.data.LocalStartStatus
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets

/**
 * 内置 Compose 前端（Androc 的 :ui 模块）的轻量宿主。
 *
 * 不加载 WebView 也不加载旧布局：只准备本地 runtime、等服务端响应，然后挂载 Compose UI。
 * 这就是 Androc 的「一个 APK = 后端 + 前端」模式。
 */
class MobileFrontendActivity : AppCompatActivity() {
    private val ui = Handler(Looper.getMainLooper())
    private var mounted = false
    private var starting = false

    @Volatile
    private var preparingCancelled = false
    private var status: TextView? = null
    private var notifPermLauncher: ActivityResultLauncher<String>? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 临时调试接口：只允许 debug 构建，release 绝不能有监听。
        if (BuildConfig.DEBUG) DebugApi.start(this)
        if (BuildConfig.DEBUG) AutomationServer.start(this)
        if ("mobile" != BuildConfig.UI_MODE) {
            // 兜底：旧的 WebView 前端。
            startActivity(Intent(this, MainActivity::class.java))
            finish()
            return
        }
        // 和独立的 OpenCode Mobile APK 一样：edge-to-edge + adjustNothing；
        // IME 由 Compose 的 imePadding() 处理。
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, window.decorView)?.let { c ->
            c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            val dark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
            c.isAppearanceLightStatusBars = !dark
            c.isAppearanceLightNavigationBars = !dark
        }
        setContentView(buildLoading())
        // 0.9.7 起三合一：单一 APK，运行时与 Android 工具链按需下载。
        AppBuild.flavor = "full"
        // 悬浮球挂在进程生命周期上：任意 Activity 退到后台都能显示。
        OverlayBubble.install(applicationContext)
        // 连接保活是前台服务：Android 13+ 没有通知权限时通知栏不显示，
        // 部分 ROM 会更快回收进程。登录页的独立客户端会主动申请，这里补齐。
        notifPermLauncher = registerForActivityResult(
            ActivityResultContracts.RequestPermission(),
        ) { }
        requestNotifPermission()
        // 统一 APK 不再内置/预解压运行时，直接进 UI；运行时与 Android 工具链
        // 在界面里按需下载，本机 server 仍等用户点「启动并连接」才启动。
        showFrontend()
    }

    private fun requestNotifPermission() {
        if (Build.VERSION.SDK_INT < 33) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val sp = getSharedPreferences("app", MODE_PRIVATE)
        if (sp.getBoolean("notif_perm_asked", false)) return
        sp.edit().putBoolean("notif_perm_asked", true).apply()
        try {
            notifPermLauncher?.launch(Manifest.permission.POST_NOTIFICATIONS)
        } catch (_: Exception) {
        }
    }

    private fun buildLoading(): FrameLayout {
        val dark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val background = if (dark) 0xFF0A0A0B.toInt() else 0xFFF5F5F7.toInt()
        val cardColor = if (dark) 0xFF1E1E1E.toInt() else 0xFFFFFFFF.toInt()
        val textColor = if (dark) 0xFFEDEDEF.toInt() else 0xFF141416.toInt()
        val subColor = if (dark) 0xFFA0A0A8.toInt() else 0xFF6B6B73.toInt()

        val root = FrameLayout(this)
        root.setBackgroundColor(background)

        val card = LinearLayout(this)
        card.orientation = LinearLayout.VERTICAL
        card.gravity = Gravity.CENTER_HORIZONTAL
        card.minimumWidth = dp(280)
        card.setPadding(dp(28), dp(26), dp(28), dp(22))
        val bg = GradientDrawable()
        bg.setColor(cardColor)
        bg.cornerRadius = dp(24).toFloat()
        bg.setStroke(dp(1), if (dark) 0x33FFFFFF else 0x1F000000)
        card.background = bg

        val title = TextView(this)
        title.text = "本机 OpenCode"
        title.setTextColor(textColor)
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
        title.gravity = Gravity.CENTER
        card.addView(title)

        val bar = ProgressBar(this)
        bar.indeterminateDrawable.setTint(if (dark) 0xFFEDEDEF.toInt() else 0xFF16181C.toInt())
        val blp = LinearLayout.LayoutParams(dp(38), dp(38))
        blp.topMargin = dp(18)
        card.addView(bar, blp)

        status = TextView(this).apply {
            text = "正在启动 opencode…"
            setTextColor(subColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            gravity = Gravity.CENTER
        }
        val lp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        )
        lp.topMargin = dp(12)
        card.addView(status, lp)

        val cancel = Button(this)
        cancel.text = "取消"
        cancel.isAllCaps = false
        cancel.setTextColor(textColor)
        cancel.backgroundTintList = android.content.res.ColorStateList.valueOf(
            if (dark) 0xFF2C2C31.toInt() else 0xFFEFEFF2.toInt(),
        )
        cancel.setOnClickListener {
            preparingCancelled = true
            finish()
        }
        val clp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        )
        clp.topMargin = dp(14)
        card.addView(cancel, clp)

        val cardLp = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        )
        cardLp.gravity = Gravity.CENTER
        cardLp.leftMargin = dp(28)
        cardLp.rightMargin = dp(28)
        root.addView(card, cardLp)
        return root
    }

    private fun dp(v: Int): Int = Math.round(
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics),
    )

    private fun startServerAndShow() {
        if (starting || mounted) return
        starting = true
        LocalServerService.start(this)
        Thread({
            val deadline = System.currentTimeMillis() + HEALTH_TIMEOUT_MS
            var ok = false
            while (System.currentTimeMillis() < deadline) {
                if (probe()) {
                    ok = true
                    break
                }
                try {
                    Thread.sleep(600)
                } catch (_: InterruptedException) {
                    return@Thread
                }
            }
            val healthy = ok
            ui.post {
                starting = false
                if (healthy) showFrontend()
                else status?.text = "服务没有启动起来，退出重进一次（或查看日志 OpenCodeLocal）"
            }
        }, "mobile-health").start()
    }

    private fun probe(): Boolean {
        var c: HttpURLConnection? = null
        return try {
            c = URL("$URL/api/info").openConnection() as HttpURLConnection
            c.connectTimeout = 1200
            c.readTimeout = 2000
            c.useCaches = false
            val auth = Base64.encodeToString(
                "opencode:${LocalRuntime.serverPassword(this)}".toByteArray(StandardCharsets.UTF_8),
                Base64.NO_WRAP,
            )
            c.setRequestProperty("Authorization", "Basic $auth")
            c.responseCode == 200
        } catch (_: Exception) {
            false
        } finally {
            c?.disconnect()
        }
    }

    private fun showFrontend() {
        if (mounted) return
        mounted = true
        val pwd = LocalRuntime.serverPassword(this)
        try {
            // 把本机组件暴露给共用的登录/设置对话框：运行时按需下载，装好才算 installed。
            LocalRuntimeHost.components = PackManager.Host(applicationContext)
            LocalRuntimeHost.launcher = object : LocalRuntimeLauncher {
                override val installed: Boolean
                    get() = PackManager.ocReady(this@MobileFrontendActivity)

                override val version: String
                    get() = BuildConfig.OPENCODE_VERSION

                override fun start(
                    onReady: (url: String, password: String) -> Unit,
                    onError: (String) -> Unit,
                    onProgress: (LocalStartStatus) -> Unit,
                ) {
                    Thread({
                        val ctx = applicationContext
                        val listener: () -> Unit = {
                            val snap = RuntimeStartProgress.snapshot()
                            onProgress(LocalStartStatus(snap.stage, snap.progress, snap.logs))
                        }
                        listener()
                        RuntimeStartProgress.addListener(listener)
                        try {
                            // 启动时若还在后台被系统拒绝，回到前台后这里会补发
                            if (!LocalServerService.start(this@MobileFrontendActivity)) {
                                RuntimeStartProgress.log("前台服务启动被系统延后，回到前台后会重试…")
                            }
                            val beginAt = System.currentTimeMillis()
                            val deadline = beginAt + HEALTH_TIMEOUT_MS
                            var ready = false
                            while (System.currentTimeMillis() < deadline) {
                                LocalServerService.resumePending(this@MobileFrontendActivity)
                                if (probe()) {
                                    ready = true
                                    break
                                }
                                val elapsed = ((System.currentTimeMillis() - beginAt) / 1000).toInt()
                                RuntimeStartProgress.status(
                                    "等待 OpenCode 响应…（已等待 ${elapsed}s）",
                                    (60 + elapsed * 30 / 25).coerceAtMost(88),
                                )
                                try {
                                    Thread.sleep(600)
                                } catch (_: InterruptedException) {
                                    return@Thread
                                }
                            }
                            val elapsed = ((System.currentTimeMillis() - beginAt) / 1000).toInt()
                            if (ready) {
                                RuntimeStartProgress.stage("OpenCode 已就绪（耗时 ${elapsed}s）", 90)
                                RuntimeStartProgress.log("健康检查通过：$URL/api/info")
                                val verified = try {
                                    ToolchainCheck.verify(ctx)
                                } catch (t: Throwable) {
                                    RuntimeStartProgress.log(
                                        "Android 编译环境自检异常：${t.message ?: t.javaClass.simpleName}",
                                    )
                                    false
                                }
                                RuntimeStartProgress.finish(
                                    if (verified) "全部就绪" else "OpenCode 已就绪，Android 编译环境自检未通过",
                                )
                            } else {
                                RuntimeStartProgress.log(
                                    "${HEALTH_TIMEOUT_MS / 1000}s 内健康检查未通过，继续尝试连接…",
                                )
                                RuntimeStartProgress.finish("服务响应较慢，继续连接…")
                            }
                        } catch (t: Throwable) {
                            RuntimeStartProgress.fail("启动失败：${t.message ?: t.javaClass.simpleName}")
                            onError(t.message ?: t.javaClass.simpleName)
                            return@Thread
                        } finally {
                            RuntimeStartProgress.removeListener(listener)
                        }
                        // 健康检查可能比 OkHttp 严格；到时间也让 connect 试一次，
                        // 避免第一次点“本机”一直空等。
                        onReady(URL, LocalRuntime.serverPassword(this@MobileFrontendActivity))
                    }, "local-launcher").start()
                }

                override fun stop() {
                    LocalServerService.stop(this@MobileFrontendActivity)
                }
            }
            // 文件浏览器和终端用真实文件系统：
            // "/" 是 Android 根，"~" 是 App 的 HOME。以前传的是软链 rootfs，
            // 但 v2 服务端不列 symlink，根目录显示为空。
            // 本机 Git：直接在 proot 里跑 git，不走 OpenCode 的 location 缓存。
            LocalGitHost.runner = { command, timeout ->
                LocalRuntime.runInSandbox(this, command, timeout, 4_000_000)
            }
            LocalRuntime.workspaceDir(this)
            val shell = LocalShellSpawner {
                try {
                    LocalRuntime.localShell(this)
                } catch (t: Throwable) {
                    Log.w(TAG, "no se pudo abrir el shell local: $t")
                    null
                }
            }
            // 默认模型来自服务端；这个 writer 是服务端没有 fs.write 时的本机兜底。
            OpenCodeMobileHost.setServerModelWriter(AppServerModelWriter(this))
            OpenCodeMobileHost.show(
                this, URL, pwd, shell,
                LocalRuntime.homeDir(this).absolutePath,
                true, true,
            )
        } catch (t: Throwable) {
            Log.w(TAG, "frontend Compose fallo; se abre el WebView", t)
            mounted = false
            startActivity(Intent(this, MainActivity::class.java))
            finish()
        }
    }

    override fun onResume() {
        super.onResume()
        // 进程被重建或服务还没就绪时会自动重试。
        // ui 构建永远不启动本机 server。
        // 不在 onResume 自动拉起本机 server；由用户显式启动。
        // 唯一例外：之前因为后台/锁屏被系统拒绝启动、已经记下的那次补上。
        LocalServerService.resumePending(this)
    }

    companion object {
        private const val TAG = "OpenCodeLocal"
        private val PORT: Int = BuildConfig.SERVER_PORT
        private val URL: String = "http://127.0.0.1:" + PORT
        private const val HEALTH_TIMEOUT_MS = 25_000L
    }
}
