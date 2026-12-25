package com.a2heng.androc.ui.ui

import top.yukonga.miuix.kmp.icon.symbol.ChevronForward
import top.yukonga.miuix.kmp.icon.symbol.Lock
import top.yukonga.miuix.kmp.icon.symbol.Ok

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Refresh
import top.yukonga.miuix.kmp.symbol.Symbol
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.basic.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.a2heng.androc.ui.data.AppModel
import com.a2heng.androc.ui.data.connectionKindOf

@Composable
fun SettingsScreen(model: AppModel) {
    // 在设置页里断开服务器后直接进入登录页；否则会停在设置页，按返回才看到登录页。
    if (!model.connected) {
        ConnectScreen(model)
        return
    }
    var showModelPicker by remember { mutableStateOf(false) }
    var showAgentPicker by remember { mutableStateOf(false) }
    var showProviderConnect by remember { mutableStateOf(false) }
    var showMcp by remember { mutableStateOf(false) }
    var showPlugins by remember { mutableStateOf(false) }
    var showComponents by remember { mutableStateOf(false) }
    var showSkills by remember { mutableStateOf(false) }
    var showSavedPermissions by remember { mutableStateOf(false) }
    var showJobs by remember { mutableStateOf(false) }
    var showAutomations by remember { mutableStateOf(false) }
    // 强调色先选中草稿，在卡片里预览后再应用。
    var pendingTheme by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        model.loadMeta()
        model.refreshComponents()
    }
    // Go 额度只对 opencode-go 模型显示；选到其它模型时不占位置。
    val goModel = resolvedModel(model)?.providerID == "opencode-go"
    LaunchedEffect(goModel, model.serverUrl) {
        if (goModel) model.loadGoUsage()
    }
    // 选择页必须放在滚动 Column 外面：verticalScroll 给子项无限高度，
    // fillMaxSize 的选择页会被压成 0 高度，表现就是「点默认模型没反应」。
    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(vertical = 2.dp),
        ) {
            // 紧凑页头：只用一行 18sp 标题，不再额外占一条顶栏的高度。
            Text(
                "设置",
                style = MiuixTheme.textStyles.title4,
                color = MiuixTheme.colorScheme.onSurface,
                modifier = Modifier.padding(start = 18.dp, top = 4.dp, bottom = 4.dp),
            )
            // -------------------------------------------------- 模型与 API
            SettingGroup {
                top.yukonga.miuix.kmp.basic.BasicComponent(
                    title = "模型",
                    summary = resolvedModelLabel(model) + " · " + resolvedModelSource(model),
                    onClick = {
                        model.loadMeta()
                        showModelPicker = true
                    },
                    endActions = { Chevron() },
                )
                SettingsDivider()
                top.yukonga.miuix.kmp.basic.BasicComponent(
                    title = "连接 Provider / API",
                    summary = "API Key、OAuth 或环境变量",
                    onClick = { showProviderConnect = true },
                    endActions = { Chevron() },
                )
            }
            if (goModel) {
                GoUsageCard(model, Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
            }

            // -------------------------------------------------- 服务端扩展
            SettingGroup {
                top.yukonga.miuix.kmp.basic.BasicComponent(
                    title = "MCP 服务器",
                    summary = "查看连接状态、连接/断开、添加或删除",
                    onClick = { showMcp = true },
                    endActions = { Chevron() },
                )
                SettingsDivider()
                top.yukonga.miuix.kmp.basic.BasicComponent(
                    title = "插件",
                    summary = "服务端插件列表、检查更新与更新",
                    onClick = { showPlugins = true },
                    endActions = { Chevron() },
                )
                SettingsDivider()
                top.yukonga.miuix.kmp.basic.BasicComponent(
                    title = "技能",
                    summary = "查看已注册技能与 SKILL.md",
                    onClick = { showSkills = true },
                    endActions = { Chevron() },
                )
                SettingsDivider()
                top.yukonga.miuix.kmp.basic.BasicComponent(
                    title = "已保存的权限",
                    summary = "管理「总是允许」记录的权限规则",
                    onClick = { showSavedPermissions = true },
                    endActions = { Chevron() },
                )
                SettingsDivider()
                top.yukonga.miuix.kmp.basic.BasicComponent(
                    title = "后台任务",
                    summary = "查看 Job 进度并取消运行中的任务",
                    onClick = { showJobs = true },
                    endActions = { Chevron() },
                )
                SettingsDivider()
                top.yukonga.miuix.kmp.basic.BasicComponent(
                    title = "自动化",
                    summary = "定时 / 间隔 / cron 触发提示词、命令或 Code",
                    onClick = { showAutomations = true },
                    endActions = { Chevron() },
                )
            }

            // ------------------------------------------------------------ 外观
            SettingGroup {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AppearanceTile("跟随系统", "system", model.appearance == "system", Modifier.weight(1f)) { model.updateAppearance("system") }
                    AppearanceTile("浅色", "light", model.appearance == "light", Modifier.weight(1f)) { model.updateAppearance("light") }
                    AppearanceTile("深色", "dark", model.appearance == "dark", Modifier.weight(1f)) { model.updateAppearance("dark") }
                }
                SettingsDivider()
                // 当前真正生效的强调色（dynamic 时就是系统取到的色）。
                val accent = MiuixTheme.colorScheme.primary
                top.yukonga.miuix.kmp.basic.BasicComponent(
                    title = "强调色",
                    summary = when (model.themeMode) {
                        "dynamic" -> "跟随系统取色"
                        "mono" -> "黑白灰 · ${accent.hex()}"
                        "custom" -> accent.hex()
                        else -> "${themePresetLabel(model.themeMode)} · ${accent.hex()}"
                    },
                    onClick = { pendingTheme = true },
                    endActions = {
                        Box(
                            Modifier
                                .size(22.dp)
                                .clip(RoundedCornerShape(7.dp))
                                .background(accent)
                                .border(1.dp, MiuixTheme.colorScheme.dividerLine, RoundedCornerShape(7.dp)),
                        )
                        Spacer(Modifier.width(8.dp))
                        Chevron()
                    },
                )
            }

            // ------------------------------------------------------------ 聊天
            SettingGroup {
                // 模式是聊天行为的一部分，并在这一组的第一行
                AgentMenu(
                    model = model,
                    expanded = showAgentPicker,
                    onDismiss = { showAgentPicker = false },
                ) {
                    top.yukonga.miuix.kmp.basic.BasicComponent(
                        title = "模式",
                        summary = agentTitle(resolvedAgentId(model)),
                        onClick = {
                            model.loadMeta()
                            showAgentPicker = true
                        },
                        endActions = { Chevron() },
                    )
                }
                SettingsDivider()
                SettingLabel("运行中发送消息时")
                top.yukonga.miuix.kmp.basic.TabRowWithContour(
                    minWidth = 0.dp,
                    // 不设上限：按可用宽度均分，避免最后一项被裁掉还要横向滚动
                    maxWidth = 0.dp,
                    tabs = listOf("引导", "排队", "中断"),
                    selectedTabIndex = when (model.sendMode) {
                        "queue" -> 1
                        "interrupt" -> 2
                        else -> 0
                    },
                    onTabSelected = {
                        model.updateSendMode(
                            when (it) {
                                1 -> "queue"
                                2 -> "interrupt"
                                else -> "steer"
                            },
                        )
                    },
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp).tabRowWidth(3),
                    colors = appTabRowColors(),
                )
                SettingsDivider()
                SettingLabel("聊天显示")
                top.yukonga.miuix.kmp.basic.TabRowWithContour(
                    minWidth = 0.dp,
                    // 不设上限：按可用宽度均分，避免最后一项被裁掉还要横向滚动
                    maxWidth = 0.dp,
                    tabs = listOf("无", "小", "中", "大"),
                    selectedTabIndex = when (model.detailLevel) {
                        "none" -> 0
                        "compact" -> 1
                        "full" -> 2
                        else -> 3
                    },
                    onTabSelected = {
                        model.updateDetailLevel(
                            when (it) {
                                0 -> "none"
                                1 -> "compact"
                                2 -> "full"
                                else -> "expanded"
                            },
                        )
                    },
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp).tabRowWidth(4),
                    colors = appTabRowColors(),
                )
                SettingsDivider()
                SettingLabel("气泡位置")
                top.yukonga.miuix.kmp.basic.TabRowWithContour(
                    minWidth = 0.dp,
                    // 不设上限：按可用宽度均分，避免最后一项被裁掉还要横向滚动
                    maxWidth = 0.dp,
                    tabs = listOf("底部", "顶部"),
                    selectedTabIndex = if (model.bubblePosition == "top") 1 else 0,
                    onTabSelected = { model.updateBubblePosition(if (it == 1) "top" else "bottom") },
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp).tabRowWidth(3),
                    colors = appTabRowColors(),
                )
            }

            // ------------------------------------------------------------ 界面
            SettingGroup {
                top.yukonga.miuix.kmp.basic.BasicComponent(
                    title = "平板模式（分栏）",
                    summary = "横屏时启用分栏：左侧列表 + 右侧聊天",
                    onClick = { model.updateTabletMode(!model.tabletMode) },
                    endActions = {
                        top.yukonga.miuix.kmp.basic.Switch(
                            checked = model.tabletMode,
                            onCheckedChange = { model.updateTabletMode(it) },
                        )
                    },
                )
                SettingsDivider()
                val overlayContext = LocalContext.current
                var overlayAllowed by remember { mutableStateOf(Settings.canDrawOverlays(overlayContext)) }
                LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
                    overlayAllowed = Settings.canDrawOverlays(overlayContext)
                }
                top.yukonga.miuix.kmp.basic.BasicComponent(
                    title = "会话悬浮窗",
                    summary = when {
                        !overlayAllowed -> "需要悬浮窗权限，点此授权"
                        model.overlayBubble -> "已开启，桌面显示"
                        else -> "关闭"
                    },
                    onClick = { model.updateOverlayBubble(!(model.overlayBubble && overlayAllowed)) },
                    endActions = {
                        top.yukonga.miuix.kmp.basic.Switch(
                            checked = model.overlayBubble && overlayAllowed,
                            onCheckedChange = { checked ->
                                if (checked && !overlayAllowed) {
                                    model.updateOverlayBubble(true)
                                    overlayContext.startActivity(
                                        Intent(
                                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                            Uri.parse("package:${overlayContext.packageName}"),
                                        ),
                                    )
                                } else {
                                    model.updateOverlayBubble(checked)
                                }
                            },
                        )
                    },
                )
                if (model.overlayBubble && overlayAllowed) {
                    SettingsDivider()
                    val opacityKeys = listOf("very", "semi", "solid")
                    SettingLabel("透明度")
                    top.yukonga.miuix.kmp.basic.TabRowWithContour(
                        minWidth = 0.dp,
                        // 不设上限：按可用宽度均分，避免最后一项被裁掉还要横向滚动
                        maxWidth = 0.dp,
                        tabs = listOf("极透明", "半透明", "不透明"),
                        selectedTabIndex = opacityKeys.indexOf(model.overlayOpacity).let { if (it < 0) 1 else it },
                        onTabSelected = { model.updateOverlayOpacity(opacityKeys[it]) },
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp).tabRowWidth(3),
                        colors = appTabRowColors(),
                    )
                    val styleKeys = listOf("black", "white", "follow")
                    SettingLabel("颜色")
                    top.yukonga.miuix.kmp.basic.TabRowWithContour(
                        minWidth = 0.dp,
                        // 不设上限：按可用宽度均分，避免最后一项被裁掉还要横向滚动
                        maxWidth = 0.dp,
                        tabs = listOf("黑色", "白色", "跟随主题"),
                        selectedTabIndex = styleKeys.indexOf(model.overlayStyle).let { if (it < 0) 2 else it },
                        onTabSelected = { model.updateOverlayStyle(styleKeys[it]) },
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp).tabRowWidth(3),
                        colors = appTabRowColors(),
                    )
                }
            }

            // ------------------------------------------------------------ 本机组件
            SettingGroup {
                top.yukonga.miuix.kmp.basic.BasicComponent(
                    title = "OpenCode 运行时",
                    summary = componentSummaryText(model.componentById("oc")),
                    onClick = { showComponents = true },
                    endActions = { Chevron() },
                )
                SettingsDivider()
                top.yukonga.miuix.kmp.basic.BasicComponent(
                    title = "Android 编译环境",
                    summary = componentSummaryText(model.componentById("android")),
                    onClick = { showComponents = true },
                    endActions = { Chevron() },
                )
                SettingsDivider()
                top.yukonga.miuix.kmp.basic.BasicComponent(
                    title = "OC 扩展工具",
                    summary = componentSummaryText(model.componentById("oc-extra")),
                    onClick = { showComponents = true },
                    endActions = { Chevron() },
                )
            }

            // ------------------------------------------------------------ 更新
            SettingGroup {
                top.yukonga.miuix.kmp.basic.BasicComponent(
                    title = "检查更新",
                    summary = model.updateMessage ?: "当前 v${model.appVersion}",
                    onClick = { model.checkUpdate() },
                    endActions = {
                        if (model.checkingUpdate) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        } else {
                            Symbol(
                                MiuixIcons.Symbol.Refresh,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                                tint = MiuixTheme.colorScheme.onSurfaceSecondary,
                            )
                        }
                    },
                )
                val info = model.updateInfo
                if (info != null && com.a2heng.androc.ui.data.UpdateClient.isNewer(model.appVersion, info.tag)) {
                    SettingsDivider()
                    top.yukonga.miuix.kmp.basic.BasicComponent(
                        title = "下载并安装 ${info.tag}",
                        summary = if (model.downloadingUpdate) "下载中 ${model.updateProgress}%"
                        else "APK 来自 GitHub Release（${info.tag}）",
                        onClick = { model.downloadUpdate() },
                        endActions = {
                            if (model.downloadingUpdate) {
                                CircularProgressIndicator(
                                    progress = model.updateProgress / 100f,
                                    modifier = Modifier.size(20.dp),
                                    strokeWidth = 2.dp,
                                )
                            } else {
                                Chevron()
                            }
                        },
                    )
                }
            }

            // ------------------------------------------------------------ 关于
            SettingGroup {
                Text(
                    "Androc v${model.appVersion}（内置 Androc UI，MIT）\n" +
                        "数据全部来自局域网 opencode 服务，App 只在内存里做聚合。",
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceSecondary,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                )
            }

            Spacer(Modifier.height(24.dp))
        }

        if (showModelPicker) {
            ModelPickerSheet(
                model = model,
                title = if (model.current != null) "当前会话模型" else "最近使用 / 新会话模型",
                selected = resolvedModel(model, model.current),
                allowNone = false,
                onPick = { ref -> if (ref != null) model.chooseModel(ref) },
                onDismiss = { showModelPicker = false },
            )
        }
        if (showProviderConnect) {
            ProviderConnectDialog(model) { showProviderConnect = false }
        }
        if (showMcp) {
            McpDialog(model) { showMcp = false }
        }
        if (showPlugins) {
            PluginsDialog(model) { showPlugins = false }
        }
        if (showComponents) {
            ComponentsDialog(model) { showComponents = false }
        }
        if (showSkills) {
            SkillsDialog(model) { showSkills = false }
        }
        if (showSavedPermissions) {
            SavedPermissionsDialog(model) { showSavedPermissions = false }
        }
        if (showJobs) {
            JobsDialog(model) { showJobs = false }
        }
        if (showAutomations) {
            AutomationsDialog(model) { showAutomations = false }
        }
        if (pendingTheme) {
            ThemePresetDialog(
                current = model.themeMode,
                onPick = { key ->
                    model.updateThemeMode(key)
                    pendingTheme = false
                },
                onDismiss = { pendingTheme = false },
            )
        }
    }
}

/** 一组设置：Miuix Card + 可选的小标题。 */
@Composable
private fun SettingGroup(
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
        // 默认卡片色和页面背景几乎一样，显式抬高一档才看得出卡片边界
        top.yukonga.miuix.kmp.basic.Card(
            colors = top.yukonga.miuix.kmp.basic.CardDefaults.defaultColors(
                color = MiuixTheme.colorScheme.surfaceContainerHighest,
            ),
            content = content,
        )
    }
}

/** 组内的小标签，缩进和行内容一致。 */
@Composable
private fun SettingLabel(text: String) {
    Text(
        text,
        style = MiuixTheme.textStyles.footnote2,
        color = MiuixTheme.colorScheme.onSurfaceSecondary,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 6.dp),
    )
}

/** 组内的行分隔线。 */
@Composable
private fun SettingsDivider() {
    top.yukonga.miuix.kmp.basic.HorizontalDivider()
}

@Composable
private fun Chevron() {
    top.yukonga.miuix.kmp.symbol.Symbol(
        MiuixIcons.Symbol.ChevronForward,
        contentDescription = null,
        modifier = Modifier.size(16.dp),
        tint = MiuixTheme.colorScheme.onSurfaceSecondary,
    )
}

/** 外观磁贴：整块铺满对应外观的颜色（用户嫌小圆点太小气），文字压在底部遮罩上。 */
@Composable
private fun AppearanceTile(
    label: String,
    mode: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(12.dp)
    val brush = when (mode) {
        "light" -> Brush.linearGradient(listOf(Color(0xFFFAFAFA), Color(0xFFD9DCE1)))
        "dark" -> Brush.linearGradient(listOf(Color(0xFF2B3038), Color(0xFF0C0F14)))
        else -> Brush.linearGradient(
            0f to Color(0xFFFAFAFA),
            0.5f to Color(0xFFFAFAFA),
            0.5f to Color(0xFF0C0F14),
            1f to Color(0xFF0C0F14),
        )
    }
    Box(
        modifier
            .height(58.dp)
            .clip(shape)
            .background(brush)
            .border(
                if (selected) 2.dp else 1.dp,
                if (selected) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.dividerLine,
                shape,
            )
            .clickableNoRipple(onClick),
    ) {
        // 底部压一层黑→透明的遮罩，浅色/深色/对半三种底上白字都能读。
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(Color.Transparent, Color.Black.copy(alpha = 0.55f)),
                    ),
                ),
        )
        Text(
            label,
            style = MiuixTheme.textStyles.footnote2,
            color = Color.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(horizontal = 8.dp, vertical = 7.dp),
        )
        if (selected) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .size(16.dp)
                    .clip(CircleShape)
                    .background(MiuixTheme.colorScheme.primary),
                contentAlignment = Alignment.Center,
            ) {
                top.yukonga.miuix.kmp.symbol.Symbol(
                    MiuixIcons.Symbol.Ok,
                    contentDescription = null,
                    modifier = Modifier.size(10.dp),
                    tint = MiuixTheme.colorScheme.onPrimary,
                )
            }
        }
    }
}

/**
 * 强调色只给预设。
 * 同一颜色在浅色/深色下是不同档位（浅色用更深、深色用更亮），
 * 由当前黑白模式自动选择，用户不需要、也不能分别选。
 */
@Composable
private fun ThemePresetDialog(
    current: String,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val dark = MiuixTheme.colorScheme.background.luminanceIsDark()
    val presets = listOf("mono", "dynamic") +
        listOf("blue", "purple", "orange", "cyan", "green", "pink", "red", "teal")
    AppDialog(
        onDismissRequest = onDismiss,
        title = {
            Text("强调色", style = MiuixTheme.textStyles.title3, color = MiuixTheme.colorScheme.onSurface)
        },
        text = {
            Column {
                presets.forEach { key ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { onPick(key) }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier
                                .size(22.dp)
                                .clip(RoundedCornerShape(7.dp))
                                .background(themeAccentColor(key, dark))
                                .border(1.dp, MiuixTheme.colorScheme.dividerLine, RoundedCornerShape(7.dp)),
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            themePresetLabel(key),
                            style = MiuixTheme.textStyles.body1,
                            modifier = Modifier.weight(1f),
                        )
                        if (key == current) {
                            Symbol(
                                MiuixIcons.Symbol.Ok,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                                tint = MiuixTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            }
        },
        dismissButton = {
            top.yukonga.miuix.kmp.basic.Button(
                onClick = onDismiss,
                modifier = Modifier,
                enabled = true,
                colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.buttonColors(),
            ) {
                top.yukonga.miuix.kmp.basic.Text(
                    text = "关闭",
                    style = top.yukonga.miuix.kmp.theme.MiuixTheme.textStyles.button,
                )
            }
        },
    )
}

