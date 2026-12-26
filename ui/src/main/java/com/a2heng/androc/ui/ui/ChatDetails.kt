package com.a2heng.androc.ui.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.symbol.Symbol
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.AccountsSync
import top.yukonga.miuix.kmp.icon.symbol.Ai
import top.yukonga.miuix.kmp.icon.symbol.ArrowDown
import top.yukonga.miuix.kmp.icon.symbol.Compress
import top.yukonga.miuix.kmp.icon.symbol.Error1
import top.yukonga.miuix.kmp.icon.symbol.Info
import top.yukonga.miuix.kmp.basic.Surface
import top.yukonga.miuix.kmp.basic.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.a2heng.androc.ui.SubagentActivity
import com.a2heng.androc.ui.data.AppModel
import com.a2heng.androc.ui.data.Msg
import com.a2heng.androc.ui.data.Part
import com.a2heng.androc.ui.data.rateLabel
import kotlinx.coroutines.delay

internal data class ReasoningView(val text: String, val assistantId: String? = null, val rate: Double? = null)

/** 点开的状态类卡片：markdown 表示详情要按 Markdown 渲染（如上下文压缩摘要）。 */

internal data class CardView(val title: String, val body: String, val markdown: Boolean = false)

/**
 * 精简模式卡片里的数字：最多 5 位直接显示；6–8 位压成 k；9 位及以上压成 m。
 */

private const val TOOL_PREVIEW_LINES = 20

@Composable
internal fun LeftAccent(
    accent: Color,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Row(
        modifier
            .fillMaxWidth()
            .height(androidx.compose.foundation.layout.IntrinsicSize.Min),
    ) {
        Box(
            Modifier
                .width(3.dp)
                .fillMaxHeight()
                .background(accent, RoundedCornerShape(2.dp)),
        )
        Box(Modifier.weight(1f).padding(start = 6.dp)) { content() }
    }
}

/**
 * 多行文本的「省略 + 展开」：到固定行数后加省略号，末尾给一个可点的高亮「展开」，
 * 完整内容交给工具详情/思考详情弹窗去看，不在正文里塞滚动条。
 */

@Composable
private fun ClampedText(
    text: String,
    maxLines: Int,
    onExpand: () -> Unit,
    maskColor: Color,
    modifier: Modifier = Modifier,
    color: Color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
    fontSize: androidx.compose.ui.unit.TextUnit = AndrocTextSize.Detail,
) {
    // 注意：不要用 text 作为 remember 的 key。流式文本每来一段都会把状态重置成 false，
    // 按钮就会「出现→消失→出现」地闪；只从 false 变 true，绝不回退。
    var overflowed by remember { mutableStateOf(false) }
    Box(modifier) {
        Text(
            text,
            style = MiuixTheme.textStyles.footnote2,
            fontFamily = FontFamily.Monospace,
            fontSize = fontSize,
            color = color,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
            onTextLayout = {
                if (it.hasVisualOverflow) overflowed = true
            },
        )
        if (overflowed) {
            // 嵌在右下角的小按钮：按钮自己的右下圆角就是卡片圆角，左上做成切角
            Surface(
                color = maskColor,
                shape = RoundedCornerShape(topStart = 12.dp, bottomEnd = 6.dp),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .clickableNoRipple(onExpand),
            ) {
                Text(
                    "展开",
                    style = MiuixTheme.textStyles.body2,
                    fontWeight = FontWeight.SemiBold,
                    color = MiuixTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                )
            }
        }
    }
}

@Composable
internal fun ReasoningDetailCard(
    text: String,
    live: Boolean,
    onClose: () -> Unit,
    title: String = "思考",
    icon: top.yukonga.miuix.kmp.symbol.VariableSymbol = MiuixIcons.Symbol.Ai,
    detail: String = "expanded",
    rate: Double? = null,
    /** 正文可能是 Markdown（上下文压缩摘要等）：无论当前显示档位都按 Markdown 渲染。 */
    markdown: Boolean = false,
) {
    val context = LocalContext.current
    val (contentMin, contentMax) = rememberDialogContentHeight()
    val scroll = rememberScrollState()
    // 流式思考：内容还在长，跟着滚到底部（用户往上翻过就不要再抢）
    LaunchedEffect(text.length, live) {
        if (live && scroll.maxValue - scroll.value < 120) scroll.scrollTo(scroll.maxValue)
    }
    Surface(
        color = MiuixTheme.colorScheme.secondaryContainer,
        contentColor = MiuixTheme.colorScheme.onSurface,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .padding(start = 8.dp, end = 8.dp, top = 16.dp, bottom = 8.dp)
            .fillMaxWidth()
            .widthIn(max = 520.dp),
    ) {
        Column(Modifier.padding(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                DialogBackButton(onClick = onClose)
                Spacer(Modifier.width(6.dp))
                Symbol(
                    icon,
                    contentDescription = null,
                    modifier = Modifier.size(28.dp),
                    tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    title,
                    style = MiuixTheme.textStyles.title3,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    "${text.length} 字",
                    style = MiuixTheme.textStyles.footnote2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    maxLines = 1,
                    modifier = Modifier.weight(1f),
                )
                if (rate != null) {
                    val dark = MiuixTheme.colorScheme.background.luminanceIsDark()
                    Box(Modifier.size(7.dp).background(rateColor(rate, dark), CircleShape))
                    Spacer(Modifier.width(4.dp))
                    Text(
                        String.format(java.util.Locale.US, "%.1f%%", rate),
                        style = MiuixTheme.textStyles.footnote2,
                        fontWeight = FontWeight.SemiBold,
                        color = rateColor(rate, dark),
                        maxLines = 1,
                    )
                    Spacer(Modifier.width(8.dp))
                }
                ActionChip("复制") { copyToClipboard(context, text) }
            }
            Column(
                Modifier
                    .padding(top = 10.dp)
                    .heightIn(min = contentMin, max = contentMax)
                    .verticalScroll(scroll)
                    .padding(vertical = 5.dp),
            ) {
                if (detail == "expanded" || markdown) {
                    // 卡片的正文（压缩摘要等）按 Markdown 正常字号渲染
                    MarkdownText(text, Modifier.fillMaxWidth(), compact = !markdown)
                } else {
                    Text(
                        text,
                        style = MiuixTheme.textStyles.footnote2,
                        fontFamily = FontFamily.Monospace,
                        fontSize = AndrocTextSize.Detail, lineHeight = AndrocTextSize.DetailLineHeight,
                        color = MiuixTheme.colorScheme.onSurface,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

@Composable
internal fun ToolDetailCard(
    part: Part.Tool,
    baseDir: String = "",
    onClose: () -> Unit,
    onOpenFile: ((String) -> Unit)? = null,
    rate: Double? = null,
    model: AppModel,
) {
    val context = LocalContext.current
    val (contentMin, contentMax) = rememberDialogContentHeight()
    val isShellTool = part.name.lowercase() in setOf("shell", "bash", "sh")
    val backgroundShellID = if (isShellTool && part.isBackgroundShell) part.shellID else null
    val backgroundState = backgroundShellID?.let { model.backgroundShellStates[it] }
    LaunchedEffect(backgroundShellID) {
        if (backgroundShellID != null) model.watchBackgroundShell(backgroundShellID)
    }
    val backgroundDone = backgroundShellID != null && backgroundState?.done == true
    val backgroundLabel = when {
        backgroundShellID == null -> null
        backgroundDone -> "后台完成"
        else -> "后台运行"
    }
    // 后台 shell 的真实输出由 /api/shell/:id/output 提供；工具结果里的 moved to background 提示不展示。
    val shownOutput = if (backgroundShellID != null) {
        backgroundState?.output?.trim().orEmpty()
    } else {
        part.output
    }
    val copyOutput = if (backgroundShellID != null) shownOutput else part.output
    val isWriteTool = part.name == "write"
    val isEditTool = part.name in setOf("edit", "patch", "multiedit")
    val isReadTool = part.name.lowercase() == "read"
    val displayName = toolDisplayName(part.name)
    val inputPath = if (isReadTool || isEditTool || isWriteTool) firstLineText(part.input) else ""
    val relPath = shortToolPath(inputPath, baseDir)
    val readRange = if (isReadTool) {
        Regex("""lines? (\d+)[-–](\d+)""").find(part.output)?.let { "L${it.groupValues[1]}–${it.groupValues[2]}" }
    } else {
        null
    }
    val subtitle = when {
        isReadTool -> listOfNotNull(relPath.ifBlank { null }, readRange).joinToString(" · ")
        isWriteTool -> relPath
        isEditTool -> relPath
        else -> ""
    }
    val readBody = if (isReadTool) part.output.substringAfter('\n', part.output) else ""
    val statusColor = when {
        backgroundShellID != null -> if (backgroundDone) AndrocColor.StatusSuccess else AndrocColor.StatusWarning
        part.status == "completed" || part.status == "success" -> Accent
        part.status == "error" || part.status == "failed" -> MiuixTheme.colorScheme.error
        part.status == "running" -> Sky
        else -> MiuixTheme.colorScheme.onSurfaceVariantSummary
    }
    Surface(
                color = MiuixTheme.colorScheme.secondaryContainer,
                contentColor = MiuixTheme.colorScheme.onSurface,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .padding(start = 8.dp, end = 8.dp, top = 14.dp, bottom = 8.dp)
                    .fillMaxWidth()
                    .widthIn(max = 720.dp),
            ) {
                Column(Modifier.padding(horizontal = 8.dp, vertical = 10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        DialogBackButton(onClick = onClose)
                        Spacer(Modifier.width(6.dp))
                        Symbol(
                            toolIcon(part.name),
                            contentDescription = null,
                            modifier = Modifier.size(28.dp),
                            tint = statusColor,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            part.name,
                            style = MiuixTheme.textStyles.title3,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                        )
                        if (!isEditTool) {
                            Spacer(Modifier.width(6.dp))
                            Text(
                                part.input.lineSequence().firstOrNull()?.take(140).orEmpty(),
                                style = MiuixTheme.textStyles.footnote2,
                                fontFamily = FontFamily.Monospace,
                                fontSize = AndrocTextSize.DetailMeta,
                                color = MiuixTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                        } else {
                            // edit 没有路径那一段时，也要把百分比和复制推到右边
                            Spacer(Modifier.weight(1f))
                        }
                        if (backgroundLabel != null) {
                            Spacer(Modifier.width(6.dp))
                            Text(
                                backgroundLabel,
                                style = MiuixTheme.textStyles.footnote2,
                                fontWeight = FontWeight.SemiBold,
                                color = if (backgroundDone) AndrocColor.StatusSuccess else AndrocColor.StatusWarning,
                                maxLines = 1,
                            )
                        }
                        if (rate != null) {
                            Spacer(Modifier.width(6.dp))
                            val dark = MiuixTheme.colorScheme.background.luminanceIsDark()
                            Text(
                                rateLabel(rate),
                                style = MiuixTheme.textStyles.footnote2,
                                fontWeight = FontWeight.SemiBold,
                                color = rateColor(rate, dark),
                                textAlign = TextAlign.End,
                                maxLines = 1,
                                modifier = Modifier.width(44.dp),
                            )
                        }
                        Spacer(Modifier.width(6.dp))
                        ActionChip("复制") { copyToClipboard(context, toolCopyText(part, copyOutput)) }
                    }
                    if (subtitle.isNotBlank()) {
                        val canOpenFile = (isReadTool || isEditTool || isWriteTool) &&
                            inputPath.isNotBlank() && onOpenFile != null
                        Text(
                            subtitle,
                            style = MiuixTheme.textStyles.footnote2,
                            fontFamily = FontFamily.Monospace,
                            fontSize = AndrocTextSize.DetailMeta,
                            color = if (canOpenFile) MiuixTheme.colorScheme.primary
                            else MiuixTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .padding(top = 2.dp)
                                .then(
                                    if (canOpenFile) Modifier.clickableNoRipple {
                                        onClose()
                                        onOpenFile!!(inputPath)
                                    } else Modifier,
                                ),
                        )
                    }
                    HorizontalDivider(Modifier.padding(vertical = 8.dp))
                    Column(
                        Modifier
                            .heightIn(min = contentMin, max = contentMax)
                            .verticalScroll(rememberScrollState())
                            .padding(vertical = 5.dp),
                    ) {
                        if (isReadTool) {
                            if (readBody.isNotBlank()) {
                                Text(
                                    readBody.take(30000),
                                    style = MiuixTheme.textStyles.footnote2,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = AndrocTextSize.Detail, lineHeight = AndrocTextSize.DetailLineHeight,
                                    color = MiuixTheme.colorScheme.onSurface,
                                )
                            }
                        } else if (isWriteTool) {
                            if (part.payload.isNotBlank()) {
                                Text(
                                    part.payload.take(20000),
                                    style = MiuixTheme.textStyles.footnote2,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = AndrocTextSize.Detail, lineHeight = AndrocTextSize.DetailLineHeight,
                                    color = MiuixTheme.colorScheme.onSurface,
                                )
                            } else {
                                Text(
                                    "（没有写入内容）",
                                    style = MiuixTheme.textStyles.footnote1,
                                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                )
                            }
                        } else {
                            // edit 的路径已经在标题下方显示，正文不再重复一遍
                            if (part.input.isNotBlank() && !isEditTool) {
                                if (isShellTool) {
                                    ShellBlock(part.input, command = true, maxLines = Int.MAX_VALUE)
                                } else {
                                    Text(
                                        part.input,
                                        style = MiuixTheme.textStyles.footnote2,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = AndrocTextSize.Detail, lineHeight = AndrocTextSize.DetailLineHeight,
                                        color = MiuixTheme.colorScheme.onSurface,
                                    )
                                }
                            }
                            if (part.diff.isNotBlank()) {
                                DiffView(cleanDiff(part.diff))
                            }
                            if (shownOutput.isNotBlank() && (isShellTool || !isEditTool)) {
                                Spacer(Modifier.height(6.dp))
                                if (isShellTool) {
                                    ShellBlock(
                                        shownOutput.takeLast(30000),
                                        command = false,
                                        maxLines = Int.MAX_VALUE,
                                    )
                                } else {
                                    Text(
                                        shownOutput,
                                        style = MiuixTheme.textStyles.footnote2,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = AndrocTextSize.Detail, lineHeight = AndrocTextSize.DetailLineHeight,
                                        color = MiuixTheme.colorScheme.onSurface,
                                    )
                                }
                            }
                        }
                        if (part.images.isNotEmpty()) {
                            DataUriImageStrip(
                                part.images,
                                128.dp,
                                "工具图片",
                                Modifier.fillMaxWidth().padding(top = 6.dp),
                            )
                        }
                        if (part.error.isNotBlank()) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                part.error,
                                style = MiuixTheme.textStyles.footnote2,
                                fontSize = AndrocTextSize.Detail,
                                lineHeight = AndrocTextSize.DetailLineHeight,
                                color = MiuixTheme.colorScheme.error,
                            )
                        }
                    }
                }
            }
}

@Composable
internal fun FilePreviewCard(model: AppModel, onClose: () -> Unit) {
    val (contentMin, contentMax) = rememberDialogContentHeight()
    val title = model.openFileTitle.ifBlank { model.openPreviewTarget?.title.orEmpty() }
    val subtitle = model.openFileSubtitle
    Surface(
        color = MiuixTheme.colorScheme.surface,
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier
            .padding(start = 8.dp, end = 8.dp, top = 16.dp, bottom = 8.dp)
            .fillMaxWidth()
            .widthIn(max = 720.dp),
    ) {
        Column(Modifier.padding(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                DialogBackButton(onClick = onClose)
                Spacer(Modifier.width(4.dp))
                Text(
                    title,
                    style = MiuixTheme.textStyles.subtitle,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(6.dp))
                PreviewHeaderActions(model)
            }
            if (subtitle.isNotBlank()) {
                Text(
                    subtitle,
                    style = MiuixTheme.textStyles.footnote2,
                    fontFamily = FontFamily.Monospace,
                    fontSize = AndrocTextSize.DetailMeta,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            Box(
                Modifier
                    .heightIn(min = contentMin, max = contentMax)
                    .padding(vertical = 4.dp),
            ) {
                FilePreviewContent(model, Modifier.fillMaxSize())
            }
        }
    }
}

private fun toolStatusLabel(part: Part.Tool): String = when {
    part.exitCode != null && part.exitCode != 0L -> "exit ${part.exitCode}"
    part.status == "completed" || part.status == "success" -> "完成"
    part.status == "running" -> "运行中"
    part.status == "error" || part.status == "failed" -> "失败"
    else -> part.status.ifBlank { "—" }
}

internal fun toolCopyText(part: Part.Tool, output: String = part.output): String = buildString {
    if (part.input.isNotBlank()) append(part.input)
    if (output.isNotBlank()) {
        if (isNotEmpty()) append("\n\n")
        append(output)
    }
    if (part.error.isNotBlank()) {
        if (isNotEmpty()) append("\n\n")
        append(part.error)
    }
    if (part.diff.isNotBlank()) {
        if (isNotEmpty()) append("\n\n")
        append(part.diff)
    }
}.trim()

@Composable
private fun InnerTab(text: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        color = if (selected) MiuixTheme.colorScheme.secondaryContainerVariant else MiuixTheme.colorScheme.secondaryContainer,
        contentColor = if (selected) MiuixTheme.colorScheme.onSurface
        else MiuixTheme.colorScheme.onSurfaceVariantSummary,
        shape = RoundedCornerShape(50),
        modifier = Modifier.clickableNoRipple(onClick),
    ) {
        Text(
            text,
            style = MiuixTheme.textStyles.footnote2,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
        )
    }
}

@Composable
internal fun cardIcon(title: String): top.yukonga.miuix.kmp.symbol.VariableSymbol = when {
    title.startsWith("上下文压缩") -> MiuixIcons.Symbol.Compress
    title == "错误" -> MiuixIcons.Symbol.Error1
    title == "状态" -> MiuixIcons.Symbol.AccountsSync
    else -> MiuixIcons.Symbol.Info
}

@Composable
internal fun ActionChip(text: String, onClick: () -> Unit) {
    Surface(
        color = MiuixTheme.colorScheme.secondaryContainerVariant,
        contentColor = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        shape = RoundedCornerShape(6.dp),
        modifier = Modifier.clickableNoRipple(onClick),
    ) {
        Text(
            text,
            fontSize = AndrocTextSize.Badge,
            lineHeight = AndrocTextSize.BadgeLineHeight,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
        )
    }
}

@Composable
private fun CopyColumn(onClick: () -> Unit) {
    Box(Modifier.width(42.dp), contentAlignment = Alignment.CenterEnd) {
        CopyLabel(onClick = onClick)
    }
}

@Composable
private fun CopyLabel(text: String = "复制", onClick: () -> Unit) {
    Text(
        text,
        style = MiuixTheme.textStyles.footnote2,
        fontWeight = FontWeight.SemiBold,
        color = MiuixTheme.colorScheme.primary,
        modifier = Modifier
            .clickableNoRipple(onClick)
            .padding(start = 8.dp),
    )
}

/** 复制用户消息到系统剪贴板。 */

internal fun copyToClipboard(context: Context, text: String) {
    if (text.isBlank()) return
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText("OpenCode message", text))
    Toast.makeText(context, "已复制", Toast.LENGTH_SHORT).show()
}

/** 子代理任务卡：task（旧）/ subagent / agent 三种名字都算。 */

@Composable
fun SubagentScreen(
    model: AppModel,
    sessionID: String,
    title: String,
    onBack: () -> Unit,
) {
    var messages by remember(sessionID) { mutableStateOf<List<Msg>>(emptyList()) }
    var loading by remember(sessionID) { mutableStateOf(true) }
    var detailTool by remember { mutableStateOf<Part.Tool?>(null) }
    var reasoningView by remember { mutableStateOf<ReasoningView?>(null) }
    var cardView by remember { mutableStateOf<CardView?>(null) }
    LaunchedEffect(sessionID) {
        while (true) {
            messages = model.sessionMessages(sessionID)
            loading = false
            delay(2000)
        }
    }
    val info = model.sessionById(sessionID)
    val context = LocalContext.current
    Column(
        Modifier
            .fillMaxSize()
            .background(MiuixTheme.colorScheme.background),
    ) {
        // 顶部：返回 + 标题 + 子代理信息（没有输入框、模型、模式）
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .clickableNoRipple(onBack),
                contentAlignment = Alignment.Center,
            ) {
                Symbol(
                    MiuixIcons.Symbol.ArrowDown,
                    contentDescription = "返回",
                    modifier = Modifier.size(20.dp).rotate(90f),
                    tint = MiuixTheme.colorScheme.onSurface,
                )
            }
            Spacer(Modifier.width(6.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    title.ifBlank { info?.shortTitle ?: "子代理" },
                    style = MiuixTheme.textStyles.subtitle,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    listOfNotNull(
                        "子代理",
                        info?.agent?.takeIf { it.isNotBlank() },
                        // 子代理默认继承父会话的模型；这里显示它实际在用的那个
                        info?.model?.let { m ->
                            modelDisplay(m, model.modelGroupById).ifBlank { m.label }
                        },
                        "${messages.size} 条",
                        if (info?.busy == true) "运行中" else null,
                    ).joinToString(" · "),
                    style = MiuixTheme.textStyles.footnote2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
        }
        top.yukonga.miuix.kmp.basic.HorizontalDivider(
            color = MiuixTheme.colorScheme.outline.copy(alpha = 0.5f),
        )
        if (loading && messages.isEmpty()) {
            Row(
                Modifier.fillMaxWidth().padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 1.5.dp)
                Spacer(Modifier.width(8.dp))
                Text(
                    "正在读取子代理会话…",
                    style = MiuixTheme.textStyles.footnote2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
        } else {
            LazyColumn(
                Modifier
                    .fillMaxSize()
                    .padding(horizontal = 4.dp, vertical = 4.dp),
            ) {
                items(messages, key = { it.id }) { msg ->
                    MessageItem(
                        msg = model.displayMessage(msg),
                        detail = "compact",
                        model = model,
                        baseDir = info?.directory.orEmpty(),
                        onOpenReasoning = { reasoningView = ReasoningView(it) },
                        onOpenTool = { detailTool = it },
                        onOpenCard = { t, b, md -> cardView = CardView(t, b, md) },
                        onOpenSubagent = { tool ->
                            model.subagentSession(tool, sessionID)?.let { kid ->
                                SubagentActivity.start(context, kid.id, kid.shortTitle)
                            }
                        },
                    )
                }
            }
        }
    }
    detailTool?.let { tool ->
        DetailOverlay(onDismiss = { detailTool = null }) { close ->
            ToolDetailCard(tool, info?.directory.orEmpty(), close, null, model = model)
        }
    }
    reasoningView?.let { view ->
        DetailOverlay(onDismiss = { reasoningView = null }) { close ->
            ReasoningDetailCard(view.text, false, close, detail = "compact")
        }
    }
    cardView?.let { card ->
        DetailOverlay(onDismiss = { cardView = null }) { close ->
            ReasoningDetailCard(
                card.body, false, close, card.title, cardIcon(card.title), "compact",
                markdown = card.markdown,
            )
        }
    }
}
