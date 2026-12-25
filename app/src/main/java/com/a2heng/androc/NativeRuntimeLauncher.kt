package com.a2heng.androc

import android.content.Context
import com.a2heng.androc.ui.data.LocalRuntimeLauncher
import com.a2heng.androc.ui.data.LocalStartStatus

/** 把共用的 UI 对话框接到本机 runtime 进程上。 */
class NativeRuntimeLauncher(context: Context) : LocalRuntimeLauncher {
    private val context: Context = context.applicationContext

    override val installed: Boolean
        get() = NativeRuntime.installed(context)

    override val version: String
        get() = NativeRuntime.installedVersion(context) ?: ""

    override fun start(
        onReady: (url: String, password: String) -> Unit,
        onError: (String) -> Unit,
        onProgress: (LocalStartStatus) -> Unit,
    ) {
        NativeRuntimeService.start(context)
        Thread({
            try {
                // 20s 内没等到健康检查也先交给 connect 试一次：
                // 避免首次点“本机”在这里干等 120s，取消再连才秒进。
                val ready = NativeRuntime.awaitReady(context, 20_000L)
                if (ready || NativeRuntime.running()) {
                    onReady(
                        "http://127.0.0.1:" + NativeRuntime.port(context),
                        LocalRuntime.serverPassword(context),
                    )
                } else {
                    val tail = NativeRuntime.logTail(context)
                    onError(if (tail.isEmpty()) "服务没有启动起来" else tail)
                }
            } catch (e: Exception) {
                onError(e.message ?: e.javaClass.simpleName)
            }
        }, "native-launcher").start()
    }

    override fun stop() {
        NativeRuntimeService.stop(context)
    }
}
