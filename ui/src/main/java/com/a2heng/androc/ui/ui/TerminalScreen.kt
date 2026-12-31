package com.a2heng.androc.ui.ui

import top.yukonga.miuix.kmp.theme.MiuixTheme

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Delete
import top.yukonga.miuix.kmp.icon.symbol.Install
import top.yukonga.miuix.kmp.symbol.Symbol
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Surface
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.squircle.squircleSurface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import android.content.Context
import android.graphics.Typeface
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.io.File
import androidx.compose.ui.unit.sp
import com.a2heng.androc.ui.data.AppModel
import com.a2heng.androc.ui.data.PtyInfo
import com.a2heng.androc.ui.data.PtyOverviewEntry
import org.connectbot.terminal.Terminal
import org.connectbot.terminal.TerminalEmulator

@Composable
fun TerminalScreen(
    model: AppModel,
    aggregate: Boolean = false,
    standalone: Boolean = false,
) {
    val ownerSid = model.ptyOwnerSessionID
    DisposableEffect(aggregate) {
        if (aggregate) model.setPtyOverviewActive(true)
        onDispose {
            if (aggregate) model.setPtyOverviewActive(false)
        }
    }
    LaunchedEffect(aggregate, ownerSid, model.hasPersistentPty) {
        if (aggregate) model.loadAllPtys(restoreSelection = true)
        else model.loadPtys(restoreSelection = true)
    }

    val active = model.ptyActive
    LaunchedEffect(active?.id) {
        val pty = active ?: return@LaunchedEffect
        if (pty.persistent && !model.ptyConnected && !model.ptyConnecting && pty.status == "running") {
            model.reattachPty()
        }
    }

    Column(Modifier.fillMaxSize()) {
        val err = model.ptyError
        if (err != null && active != null && !model.ptyConnected) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(MiuixTheme.colorScheme.error.copy(alpha = 0.10f))
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    err,
                    style = MiuixTheme.textStyles.footnote2,
                    color = MiuixTheme.colorScheme.error,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (active.persistent && active.status == "running") {
                    top.yukonga.miuix.kmp.basic.TextButton(
                        text = "重连",
                        onClick = { model.reattachPty() },
                        textStyle = MiuixTheme.textStyles.footnote2,
                        minWidth = 0.dp,
                        insideMargin = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            TerminalPane(
                emulator = model.ptyEmulator,
                fontSize = model.ptyFontSize,
                onFontSize = model::updatePtyFontSize,
                onInput = model::sendPty,
                placeholder = when {
                    active == null -> "选择列表中的终端或新建一个"
                    model.ptyConnecting -> "正在连接终端…"
                    else -> "终端未连接"
                },
                list = { PtyList(model, aggregate) },
            )
        }
    }
}

@Composable
private fun PtyList(model: AppModel, aggregate: Boolean) {
    val cfg = LocalConfiguration.current
    val landscape = cfg.screenWidthDp > cfg.screenHeightDp
    // 只给最下面一行留屏幕 R 角避让，大约半个物理圆角半径就够，避免挤占内容宽度。
    val bottomPad = maxOf(12.dp, minOf(24.dp, rememberDeviceCornerRadius() * 0.5f))
    val bottomStartPad = if (landscape) 8.dp else bottomPad
    val entries = if (aggregate) {
        model.ptyOverview
    } else {
        model.ptys.map { PtyOverviewEntry(it, it.sessionID, "") }
    }
    Column(Modifier.fillMaxSize()) {
        model.ptyError?.let {
            Text(
                it,
                style = MiuixTheme.textStyles.footnote2,
                color = MiuixTheme.colorScheme.error,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 2.dp),
            )
        }

        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (entries.isEmpty() && model.ptyLoading) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AppSpinner()
                    Text(
                        "正在读取终端…",
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceSecondary,
                    )
                }
            } else if (entries.isEmpty() && model.ptyError == null) {
                Box(
                    Modifier.fillMaxSize().padding(horizontal = 14.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        when {
                            aggregate -> "所有会话都还没有终端，点下方「新建」启动一个"
                            model.ptyUsingRecentSession ->
                                "还没有终端，点下方「新建」会在最近会话里启动一个"
                            else -> "还没有终端，点下方「新建」会在当前会话里启动一个"
                        },
                        style = MiuixTheme.textStyles.footnote2,
                        color = MiuixTheme.colorScheme.onSurfaceSecondary,
                        textAlign = TextAlign.Center,
                    )
                }
            } else if (entries.isNotEmpty()) {
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 2.dp, bottom = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.Bottom),
                ) {
                    items(entries, key = { it.sessionID + ":" + it.pty.id }) { entry ->
                        val pty = entry.pty
                        val selected = model.ptyActive?.id == pty.id
                        val home = model.homeDir.ifBlank { model.filesHome }
                        val cwdText = terminalDisplayPath(pty.cwd, home)
                        val sessionDir = entry.sessionDirectory.trimEnd('/')
                        val relPath = when {
                            pty.cwd.isBlank() -> ""
                            sessionDir.isBlank() -> cwdText
                            pty.cwd == sessionDir -> ""
                            pty.cwd.startsWith("$sessionDir/") -> pty.cwd.removePrefix("$sessionDir/")
                            else -> cwdText
                        }
                        val summary = if (aggregate) {
                            listOfNotNull(entry.sessionTitle.takeIf { it.isNotBlank() }, relPath.takeIf { it.isNotBlank() })
                                .joinToString(" · ")
                                .ifBlank { cwdText }
                        } else {
                            cwdText.ifBlank {
                                pty.foregroundProcess?.takeIf { it.isNotBlank() } ?: pty.command
                            }
                        }
                        val label = pty.userTitle?.takeIf { it.isNotBlank() }
                            ?: pty.foregroundProcess?.takeIf { it.isNotBlank() }
                            ?: "终端"
                        Card(
                            onClick = {
                                if (model.ptyActive?.id == pty.id) {
                                    if (pty.persistent && pty.status == "running" &&
                                        !model.ptyConnected && !model.ptyConnecting
                                    ) {
                                        model.reattachPty()
                                    }
                                } else {
                                    model.attachPty(pty)
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                            cornerRadius = 16.dp,
                            insideMargin = PaddingValues(horizontal = 10.dp, vertical = 5.dp),
                            colors = CardDefaults.defaultColors(
                                color = if (selected) MiuixTheme.colorScheme.primary.copy(alpha = 0.22f)
                                else AndrocColor.RowCard,
                                contentColor = MiuixTheme.colorScheme.onSurface,
                            ),
                        ) {
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (aggregate && entry.projectName.isNotBlank()) {
                                    ProjectCapsule(entry.projectName)
                                    Spacer(Modifier.width(6.dp))
                                } else if (!aggregate) {
                                    Symbol(
                                        MiuixIcons.Symbol.Install,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                        tint = if (pty.status == "running") MiuixTheme.colorScheme.primary
                                        else MiuixTheme.colorScheme.onSurfaceSecondary,
                                    )
                                    Spacer(Modifier.width(8.dp))
                                }
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        label,
                                        style = MiuixTheme.textStyles.body2,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        summary,
                                        style = MiuixTheme.textStyles.footnote2,
                                        color = MiuixTheme.colorScheme.onSurfaceSecondary,
                                        maxLines = 1,
                                        overflow = if (aggregate) TextOverflow.Ellipsis else TextOverflow.StartEllipsis,
                                        softWrap = false,
                                    )
                                }
                                Spacer(Modifier.width(6.dp))
                                if (pty.status != "running") {
                                    Text(
                                        if (pty.status == "exited") "已退出" else pty.status,
                                        style = MiuixTheme.textStyles.footnote2,
                                        color = MiuixTheme.colorScheme.onSurfaceSecondary,
                                        maxLines = 1,
                                    )
                                    Spacer(Modifier.width(4.dp))
                                }
                                IconButton(
                                    onClick = { model.removePty(pty.id) },
                                    backgroundColor = MiuixTheme.colorScheme.primary.copy(alpha = 0.10f),
                                    cornerRadius = 10.dp,
                                    minHeight = 32.dp,
                                    minWidth = 32.dp,
                                ) {
                                    Symbol(
                                        MiuixIcons.Symbol.Delete,
                                        contentDescription = null,
                                        modifier = Modifier.size(17.dp),
                                        tint = MiuixTheme.colorScheme.primary,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = bottomStartPad, end = bottomPad, top = 4.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                if (aggregate) {
                    Text(
                        "全部终端",
                        style = MiuixTheme.textStyles.body2,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val project = model.ptyOwnerProjectName
                        if (project.isNotBlank()) {
                            ProjectCapsule(project, maxWidth = 120.dp)
                            Spacer(Modifier.width(6.dp))
                        }
                        Text(
                            "终端",
                            style = MiuixTheme.textStyles.body2,
                            maxLines = 1,
                        )
                    }
                }
            }
            Spacer(Modifier.width(8.dp))
            Button(
                onClick = { model.createPty() },
                enabled = !model.ptyCreating && model.hasPersistentPty,
                colors = ButtonDefaults.buttonColors(),
                insideMargin = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Text(
                    if (model.ptyCreating) "创建中…" else "新建",
                    style = MiuixTheme.textStyles.button,
                    maxLines = 1,
                )
            }
        }
    }
}

private val controlKeys = listOf(
    "Ctrl+C" to "\u0003",
    "Tab" to "\t",
    "Esc" to "\u001b",
    "↑" to "\u001b[A",
    "↓" to "\u001b[B",
    "←" to "\u001b[D",
    "→" to "\u001b[C",
)

/**
 * 终端外壳：服务端 PTY 和本机终端共用。
 *
 * 占位区固定（竖屏底部 46% 高 / 横屏右侧 37% 宽），软键盘不改变它；
 * 按键区和终端列表都在占位区内（键盘弹出时覆盖列表）。
 * 旋转屏幕时 emulator/进程由 ViewModel 持有，这里只负责重新绑定视图。
 */
@Composable
internal fun TerminalPane(
    emulator: TerminalEmulator?,
    fontSize: Float,
    onFontSize: (Float) -> Unit,
    onInput: (String) -> Unit,
    placeholder: String,
    list: @Composable () -> Unit,
) {
    val focus = remember { FocusRequester() }
    val appContext = LocalContext.current.applicationContext
    val typeface = remember { terminalTypeface(appContext) }
    var ctrl by remember { mutableStateOf(false) }
    var shift by remember { mutableStateOf(false) }
    var alt by remember { mutableStateOf(false) }

    val cfg = LocalConfiguration.current
    val wide = cfg.screenWidthDp > cfg.screenHeightDp
    // 固定键盘占位（不随键盘高度变化）：竖屏底部 46% 高，横屏右侧 37% 宽
    val reserved = if (wide) (cfg.screenWidthDp * 0.37f).dp else (cfg.screenHeightDp * 0.46f).dp
    val controls: @Composable (Boolean) -> Unit = { compact ->
        TerminalControls(
            fontSize = fontSize,
            onFontSize = onFontSize,
            onInput = onInput,
            ctrl = ctrl,
            shift = shift,
            alt = alt,
            compact = compact,
        ) { c, s, a -> ctrl = c; shift = s; alt = a }
    }

    Box(Modifier.fillMaxSize()) {
        TerminalBox(
            emulator = emulator,
            fontSize = fontSize,
            typeface = typeface,
            focus = focus,
            placeholder = placeholder,
            modifier = Modifier
                .fillMaxSize()
                .then(if (wide) Modifier.padding(end = reserved) else Modifier.padding(bottom = reserved)),
        )
        if (wide) {
            // 横屏：按键在右侧占位区顶部，下面紧接终端列表
            Surface(
                color = MiuixTheme.colorScheme.background,
                shape = RoundedCornerShape(bottomStart = 10.dp),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .width(reserved)
                    .fillMaxHeight(),
            ) {
                Column(Modifier.fillMaxWidth()) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(1.dp)
                            .background(MiuixTheme.colorScheme.dividerLine),
                    )
                    Box(
                        Modifier.padding(horizontal = 4.dp, vertical = 4.dp).fillMaxWidth(),
                        contentAlignment = Alignment.Center,
                    ) { controls(true) }
                    Box(Modifier.fillMaxWidth().weight(1f)) { list() }
                }
            }
        } else {
            // 竖屏：按键在底部占位区上沿（分隔线下面），下面紧接终端列表
            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(reserved),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(MiuixTheme.colorScheme.dividerLine),
                )
                Box(
                    Modifier.padding(top = 4.dp),
                    contentAlignment = Alignment.Center,
                ) { controls(false) }
                Box(Modifier.fillMaxWidth().weight(1f)) { list() }
            }
        }
    }
}

@Composable
private fun TerminalBox(
    emulator: TerminalEmulator?,
    fontSize: Float,
    typeface: Typeface,
    focus: FocusRequester,
    placeholder: String,
    modifier: Modifier,
) {
    Surface(color = MiuixTheme.colorScheme.surface, modifier = modifier) {
        if (emulator == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    placeholder,
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceSecondary,
                )
            }
        } else {
            key(fontSize) {
                Terminal(
                    terminalEmulator = emulator,
                    modifier = Modifier.fillMaxSize(),
                    initialFontSize = fontSize.sp,
                    minFontSize = 5.sp,
                    maxFontSize = 28.sp,
                    typeface = typeface,
                    backgroundColor = MiuixTheme.colorScheme.surface,
                    foregroundColor = MiuixTheme.colorScheme.onSurface,
                    keyboardEnabled = true,
                    showSoftKeyboard = true,
                    focusRequester = focus,
                )
            }
        }
    }
}

private fun terminalDisplayPath(path: String, home: String): String {
    val p = path.trim()
    if (p.isBlank()) return ""
    val h = home.trimEnd('/')
    if (h.isNotBlank() && p == h) return "~"
    if (h.isNotBlank() && p.startsWith("$h/")) return "~" + p.removePrefix(h)
    return p
}

@Composable
private fun ProjectCapsule(name: String, maxWidth: androidx.compose.ui.unit.Dp = 76.dp) {
    Box(
        modifier = Modifier
            .widthIn(max = maxWidth)
            .squircleSurface(
                color = MiuixTheme.colorScheme.primary,
                cornerRadius = 16.dp,
            )
            .padding(horizontal = 6.dp, vertical = 1.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            name,
            style = MiuixTheme.textStyles.footnote2,
            color = MiuixTheme.colorScheme.onPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun arrowSeq(dir: Char, ctrl: Boolean, shift: Boolean, alt: Boolean): String {
    val mod = 1 + (if (shift) 1 else 0) + (if (alt) 2 else 0) + (if (ctrl) 4 else 0)
    return if (mod == 1) "\u001b[$dir" else "\u001b[1;${mod}$dir"
}

/**
 * 按键区（固定两行）：功能键 5 列 + 方向键 3 列，共 8 列。
 * 整体按可用宽度自适应缩放，横屏窄条里也不会溢出。
 */
@Composable
private fun TerminalControls(
    fontSize: Float,
    onFontSize: (Float) -> Unit,
    onInput: (String) -> Unit,
    ctrl: Boolean,
    shift: Boolean,
    alt: Boolean,
    compact: Boolean,
    onMods: (Boolean, Boolean, Boolean) -> Unit,
) {
    androidx.compose.foundation.layout.BoxWithConstraints {
        val gap = 2.dp
        // 8 列 + 7 个列间距 + 两组之间的 8dp
        val chipW = ((maxWidth - gap * 7 - 8.dp) / 8).coerceIn(24.dp, 36.dp)
        val chipH = (chipW * 0.72f).coerceIn(20.dp, 26.dp)
        val chipFont = (chipW.value * 0.28f).coerceIn(7f, 9f).sp

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(gap)) {
                Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                    KeyChip("A−", chipW, chipH, chipFont) { onFontSize(fontSize - 1f) }
                    KeyChip("Esc", chipW, chipH, chipFont) { onInput("\u001b") }
                    KeyChip("^C", chipW, chipH, chipFont) { onInput("\u0003") }
                    ToggleChip("Ctrl", ctrl, chipW, chipH, chipFont) { onMods(!ctrl, shift, alt) }
                    ToggleChip("Alt", alt, chipW, chipH, chipFont) { onMods(ctrl, shift, !alt) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                    KeyChip("A+", chipW, chipH, chipFont) { onFontSize(fontSize + 1f) }
                    KeyChip("Tab", chipW, chipH, chipFont) { onInput(if (shift) "\u001b[Z" else "\t") }
                    EnterChip(chipW, chipH, chipFont) { cr -> onInput(if (cr) "\r" else "\n") }
                    ToggleChip("Shift", shift, chipW, chipH, chipFont) { onMods(ctrl, !shift, alt) }
                    KeyChip("Del", chipW, chipH, chipFont) { onInput("\u007f") }
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(gap)) {
                Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                    KeyChip("Home", chipW, chipH, chipFont) { onInput("\u001b[H") }
                    KeyChip("↑", chipW, chipH, chipFont) { onInput(arrowSeq('A', ctrl, shift, alt)) }
                    KeyChip("End", chipW, chipH, chipFont) { onInput("\u001b[F") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                    KeyChip("←", chipW, chipH, chipFont) { onInput(arrowSeq('D', ctrl, shift, alt)) }
                    KeyChip("↓", chipW, chipH, chipFont) { onInput(arrowSeq('B', ctrl, shift, alt)) }
                    KeyChip("→", chipW, chipH, chipFont) { onInput(arrowSeq('C', ctrl, shift, alt)) }
                }
            }
        }
    }
}

@Composable
private fun KeyChip(
    label: String,
    w: androidx.compose.ui.unit.Dp,
    h: androidx.compose.ui.unit.Dp,
    fontSize: androidx.compose.ui.unit.TextUnit,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(w, h)
            .squircleSurface(
                color = MiuixTheme.colorScheme.surfaceContainerHigh,
                cornerRadius = 16.dp,
            )
            .clickableNoRipple(onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            fontSize = fontSize,
            color = MiuixTheme.colorScheme.onSurface,
            maxLines = 1,
            softWrap = false,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun ToggleChip(
    label: String,
    on: Boolean,
    w: androidx.compose.ui.unit.Dp,
    h: androidx.compose.ui.unit.Dp,
    fontSize: androidx.compose.ui.unit.TextUnit,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(w, h)
            .squircleSurface(
                color = if (on) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.surfaceContainerHigh,
                cornerRadius = 16.dp,
            )
            .clickableNoRipple(onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            fontSize = fontSize,
            color = if (on) MiuixTheme.colorScheme.onPrimary else MiuixTheme.colorScheme.onSurface,
            maxLines = 1,
            softWrap = false,
            textAlign = TextAlign.Center,
        )
    }
}

/** 回车：点=CR，长按=LF。 */
@Composable
private fun EnterChip(
    w: androidx.compose.ui.unit.Dp,
    h: androidx.compose.ui.unit.Dp,
    fontSize: androidx.compose.ui.unit.TextUnit,
    onSend: (Boolean) -> Unit,
) {
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    Box(
        modifier = Modifier
            .size(w, h)
            .squircleSurface(
                color = MiuixTheme.colorScheme.primary,
                cornerRadius = 16.dp,
            )
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { onSend(true) },
                    onLongPress = {
                        haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                        onSend(false)
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            "回车",
            fontSize = fontSize,
            color = MiuixTheme.colorScheme.onPrimary,
            maxLines = 1,
            softWrap = false,
            textAlign = TextAlign.Center,
        )
    }
}

/**
 * 终端字体：优先用打包的 Sarasa Fixed SC（中英文等宽、拉丁 0.5em），
 * 取不到再回退系统窄等宽字体。
 */
private fun terminalTypeface(context: Context): Typeface {
    runCatching {
        return Typeface.createFromAsset(context.assets, "fonts/SarasaFixedSC-Regular.ttf")
    }
    val candidates = listOf(
        "/system/fonts/DroidSansMono.ttf",
        "/system/fonts/RobotoMono-Regular.ttf",
        "/system/fonts/CutiveMono.ttf",
    )
    for (path in candidates) {
        if (java.io.File(path).exists()) runCatching { return Typeface.createFromFile(path) }
    }
    return Typeface.MONOSPACE
}
