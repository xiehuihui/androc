package com.a2heng.androc.ui.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.a2heng.androc.ui.data.AppModel
import com.a2heng.androc.ui.data.ComponentStatus
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.ProgressIndicatorDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal val COMPONENT_BUSY_PHASES = setOf("preparing", "downloading", "verifying", "extracting")

internal fun componentBusy(c: ComponentStatus?): Boolean = c != null && c.phase in COMPONENT_BUSY_PHASES

internal fun fmtBytes(bytes: Long): String {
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

internal fun fmtSpeed(bytesPerSec: Long): String {
    if (bytesPerSec <= 0L) return "0 B/s"
    return fmtBytes(bytesPerSec) + "/s"
}

internal fun fmtEta(remainingBytes: Long, speed: Long): String {
    if (speed <= 0L || remainingBytes <= 0L) return ""
    val sec = remainingBytes / speed
    return when {
        sec >= 3600 -> "剩余约 ${sec / 3600} 小时 ${(sec % 3600) / 60} 分"
        sec >= 60 -> "剩余约 ${sec / 60} 分 ${sec % 60} 秒"
        else -> "剩余约 ${sec} 秒"
    }
}

internal fun componentSummaryText(c: ComponentStatus?): String {
    if (c == null) return "未接入"
    return when {
        c.installed -> "已安装" + if (c.version.isNotBlank()) " · v${c.version}" else ""
        c.phase == "downloading" -> {
            val pct = if (c.totalBytes > 0) ((c.doneBytes * 100) / c.totalBytes).coerceIn(0, 100) else 0
            val speed = if (c.speedBytes > 0) " · ${fmtSpeed(c.speedBytes)}" else ""
            "下载中 $pct% · ${fmtBytes(c.doneBytes)} / ${fmtBytes(c.totalBytes)}$speed"
        }
        componentBusy(c) -> c.message.ifBlank { "正在处理…" }
        c.phase == "failed" -> "安装失败：${c.error ?: "未知错误"}"
        else -> "未安装 · 需下载约 ${fmtBytes(c.downloadBytes)}"
    }
}

/** 下载/校验/解压进度块：显示进度条、速度、已下载/总大小与剩余时间。 */
@Composable
internal fun ComponentProgressBlock(comp: ComponentStatus, modifier: Modifier = Modifier) {
    val colors = MiuixTheme.colorScheme
    val type = MiuixTheme.textStyles
    val downloading = comp.phase == "downloading"
    val staged = (comp.phase == "verifying" || comp.phase == "extracting") && comp.phaseProgress >= 0
    val frac = when {
        downloading && comp.totalBytes > 0 ->
            (comp.doneBytes.toFloat() / comp.totalBytes.toFloat()).coerceIn(0f, 1f)
        staged -> comp.phaseProgress / 100f
        else -> -1f
    }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (frac >= 0f) {
            LinearProgressIndicator(
                progress = frac,
                modifier = Modifier.fillMaxWidth(),
                height = 6.dp,
                colors = ProgressIndicatorDefaults.progressIndicatorColors(
                    foregroundColor = colors.primary,
                    backgroundColor = colors.surfaceContainerHigh,
                ),
            )
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    comp.message.ifBlank { if (downloading) "正在下载…" else "正在处理…" },
                    style = type.footnote2,
                    color = colors.onSurfaceSecondary,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    if (downloading) fmtSpeed(comp.speedBytes) else "${(frac * 100).toInt()}%",
                    style = type.footnote2,
                    color = colors.primary,
                )
            }
            if (downloading) {
                val eta = fmtEta((comp.totalBytes - comp.doneBytes).coerceAtLeast(0L), comp.speedBytes)
                Text(
                    "${fmtBytes(comp.doneBytes)} / ${fmtBytes(comp.totalBytes)} · ${(frac * 100).toInt()}%" +
                        if (eta.isNotBlank()) " · $eta" else "",
                    style = type.footnote2,
                    color = colors.onSurfaceSecondary,
                )
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(progress = null, size = 14.dp)
                Spacer(Modifier.width(8.dp))
                Text(
                    comp.message.ifBlank { "正在处理…" },
                    style = type.footnote2,
                    color = colors.onSurfaceSecondary,
                )
            }
        }
    }
}

/** 下载前的确认弹窗：说明下载/占用大小；移动网络下提示建议切换 Wi-Fi。 */
@Composable
internal fun ComponentInstallConfirmDialog(
    model: AppModel,
    comp: ComponentStatus,
    onDismiss: () -> Unit,
) {
    val metered = remember(comp.id) { model.componentMetered() }
    val colors = MiuixTheme.colorScheme
    val type = MiuixTheme.textStyles
    AppDialog(
        onDismissRequest = onDismiss,
        title = { Text("安装${comp.title}", style = type.title3) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "需要下载约 ${fmtBytes(comp.downloadBytes)}，解压安装后约占用 ${fmtBytes(comp.unpackBytes)} 存储。",
                    style = type.body2,
                )
                if (metered) {
                    Text(
                        "当前是移动网络，建议连接 Wi-Fi 后再下载。",
                        style = type.footnote1,
                        color = colors.error,
                    )
                }
                Text(
                    "下载过程中可随时取消，已下载的进度会保留，下次可续传。",
                    style = type.footnote1,
                    color = colors.onSurfaceSecondary,
                )
            }
        },
        dismissButton = {
            Button(
                onClick = onDismiss,
                colors = ButtonDefaults.buttonColors(),
            ) {
                Text("取消", style = type.button)
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onDismiss()
                    model.installComponent(comp.id)
                },
                colors = ButtonDefaults.buttonColorsPrimary(),
            ) {
                Text(if (metered) "仍要继续" else "开始下载", style = type.button)
            }
        },
    )
}

/** 设置里的「本机组件」管理弹窗：安装/取消/卸载两个扩展模块。 */
@Composable
fun ComponentsDialog(model: AppModel, onDismiss: () -> Unit) {
    LaunchedEffect(Unit) { model.refreshComponents() }
    var confirmInstall by remember { mutableStateOf<String?>(null) }
    var confirmUninstall by remember { mutableStateOf<String?>(null) }
    val colors = MiuixTheme.colorScheme
    val type = MiuixTheme.textStyles
    AppDialog(
        onDismissRequest = onDismiss,
        title = { Text("本机组件", style = type.title3) },
        text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "本机模式与 Android 编译环境按需下载，卸载会删除对应文件。",
                    style = type.footnote2,
                    color = colors.onSurfaceSecondary,
                )
                if (model.components.isEmpty()) {
                    Text(
                        "正在读取组件状态…",
                        style = type.footnote1,
                        color = colors.onSurfaceSecondary,
                    )
                }
                val ocInstalled = model.componentById("oc")?.installed == true
                model.components.forEach { c ->
                    ComponentRow(
                        model = model,
                        comp = c,
                        ocInstalled = ocInstalled,
                        onInstall = { confirmInstall = c.id },
                        onUninstall = { confirmUninstall = c.id },
                    )
                }
            }
        },
        dismissButton = {
            Button(onClick = onDismiss, colors = ButtonDefaults.buttonColors()) {
                Text("关闭", style = type.button)
            }
        },
    )
    val pendingInstall = confirmInstall?.let { model.componentById(it) }
    if (pendingInstall != null && !pendingInstall.installed && !componentBusy(pendingInstall)) {
        ComponentInstallConfirmDialog(model, pendingInstall, onDismiss = { confirmInstall = null })
    }
    val pendingUninstall = confirmUninstall?.let { model.componentById(it) }
    if (pendingUninstall != null && pendingUninstall.installed) {
        run {
            val c = pendingUninstall
            AppDialog(
                onDismissRequest = { confirmUninstall = null },
                title = { Text("卸载${c.title}", style = type.title3) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "卸载会停止本机服务并删除已安装的文件；再次使用需要重新下载约 ${fmtBytes(c.downloadBytes)}。",
                            style = type.body2,
                        )
                        if (c.id == "oc" && model.componentById("android")?.installed == true) {
                            Text(
                                "Android 编译环境依赖 OpenCode 运行时，请先卸载它。",
                                style = type.footnote1,
                                color = colors.error,
                            )
                        }
                        if (c.id == "oc" && model.componentById("oc-extra")?.installed == true) {
                            Text(
                                "OC 扩展工具也会一并移除，之后可单独重新安装。",
                                style = type.footnote1,
                                color = colors.error,
                            )
                        }
                    }
                },
                dismissButton = {
                    Button(onClick = { confirmUninstall = null }, colors = ButtonDefaults.buttonColors()) {
                        Text("取消", style = type.button)
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            confirmUninstall = null
                            model.uninstallComponent(c.id)
                        },
                        colors = ButtonDefaults.buttonColors(contentColor = colors.error),
                    ) {
                        Text("卸载", style = type.button)
                    }
                },
            )
        }
    }
}

@Composable
private fun ComponentRow(
    model: AppModel,
    comp: ComponentStatus,
    ocInstalled: Boolean,
    onInstall: () -> Unit,
    onUninstall: () -> Unit,
) {
    val colors = MiuixTheme.colorScheme
    val type = MiuixTheme.textStyles
    val busy = componentBusy(comp)
    val needsOc = (comp.id == "android" || comp.id == "oc-extra") && !ocInstalled && !comp.installed
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(colors.surface.copy(alpha = 0.65f))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(comp.title, style = type.title4)
                Text(
                    comp.description,
                    style = type.footnote2,
                    color = colors.onSurfaceSecondary,
                )
                Spacer(Modifier.padding(top = 2.dp))
                Text(
                    when {
                        comp.installed -> "已安装" + if (comp.version.isNotBlank()) " · v${comp.version}" else ""
                        busy -> comp.message.ifBlank { "正在处理…" }
                        needsOc -> "需要先安装 OpenCode 运行时"
                        comp.phase == "failed" -> "安装失败"
                        else -> "未安装 · 下载约 ${fmtBytes(comp.downloadBytes)} · 解压后约 ${fmtBytes(comp.unpackBytes)}"
                    },
                    style = type.footnote1,
                    color = if (comp.phase == "failed" && !comp.installed) colors.error else colors.onSurfaceSecondary,
                )
            }
            Spacer(Modifier.width(8.dp))
            when {
                comp.installed -> PackAction("卸载", danger = true, onClick = onUninstall)
                busy -> PackAction("取消", onClick = { model.cancelComponent(comp.id) })
                needsOc -> Unit
                else -> PackAction(if (comp.phase == "failed") "重试" else "安装", onClick = onInstall)
            }
        }
        if (busy) {
            ComponentProgressBlock(comp)
        }
        if (!comp.installed && !busy && comp.error != null && !needsOc) {
            Text(
                comp.error,
                style = type.footnote2,
                color = colors.error,
            )
        }
    }
}

@Composable
private fun PackAction(label: String, danger: Boolean = false, onClick: () -> Unit) {
    Text(
        label,
        fontSize = 12.sp,
        color = if (danger) MiuixTheme.colorScheme.error else MiuixTheme.colorScheme.primary,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .clickableNoRipple(onClick)
            .padding(horizontal = 8.dp, vertical = 5.dp),
    )
}