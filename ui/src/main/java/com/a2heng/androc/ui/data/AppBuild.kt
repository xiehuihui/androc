package com.a2heng.androc.ui.data

/**
 * 当前 APK 的发行版，由 app 模块在启动时写入。
 *
 * 0.9.7 起三个发行版合并为单一 APK（flavor = "full"）：本机模式默认可见，
 * 运行时与 Android 工具链改为应用内按需下载。
 */
object AppBuild {
    @Volatile
    var flavor: String = "full"

    val isUi: Boolean get() = flavor == "ui"
}