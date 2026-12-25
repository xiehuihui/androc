package com.a2heng.androc.ui.data

/**
 * Host hook for the on-device OpenCode component (pack / runtime plugin).
 *
 * The UI only asks: is it installed, and can you start it for me? The host
 * owns proot, the server process and the password; it hands back the same
 * RuntimeConnection the remote path uses. 统一 APK 默认不带运行时，组件按需下载安装；
 * 宿主未接 ComponentHost 时界面只显示提示。
 */
/** 本机运行时启动阶段的进度快照：阶段标题、0..100 进度、最近日志行。 */
data class LocalStartStatus(
    val stage: String = "",
    val progress: Int = -1,
    val logs: List<String> = emptyList(),
    val done: Boolean = false,
)

interface LocalRuntimeLauncher {
    val installed: Boolean
    val version: String?

    fun start(
        onReady: (url: String, password: String) -> Unit,
        onError: (String) -> Unit,
        onProgress: (LocalStartStatus) -> Unit = {},
    )

    fun stop() {}
}

/** 一个可按需下载的本机组件（OpenCode 运行时 / Android 编译环境）。 */
data class ComponentStatus(
    val id: String,
    val title: String,
    val description: String,
    val installed: Boolean,
    val version: String,
    /** 下载包总大小（字节）。 */
    val downloadBytes: Long,
    /** 解压后大约占用的空间（字节）。 */
    val unpackBytes: Long,
    /** idle / preparing / downloading / verifying / extracting / installed / failed */
    val phase: String,
    val doneBytes: Long,
    val totalBytes: Long,
    val message: String,
    val error: String?,
    /** 当前下载速度（字节/秒）；非下载阶段或刚起步时为 0。 */
    val speedBytes: Long = 0L,
    /** 当前阶段（校验/解压）进度 0..100，未知为 -1。 */
    val phaseProgress: Int = -1,
)

/** 组件安装/卸载/下载进度。实现方负责线程安全，回调可能来自任意线程。 */
interface ComponentHost {
    fun components(): List<ComponentStatus>
    fun install(id: String)
    fun cancel(id: String)
    fun uninstall(id: String)
    fun isMetered(): Boolean
    fun addListener(listener: () -> Unit)
    fun removeListener(listener: () -> Unit)
}

object LocalRuntimeHost {
    @Volatile
    var launcher: LocalRuntimeLauncher? = null

    @Volatile
    var components: ComponentHost? = null
}