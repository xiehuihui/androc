package com.a2heng.androc.ui.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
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

/**
 * 可左右滑动切换的详情卡片引用：详情层只保存 key，内容每次从最新消息/状态重新解析，
 * 这样流式输出、工具状态变化在详情里也会实时更新。
 */
internal sealed interface DetailCardRef {
    val key: String

    data class Tool(val toolID: String) : DetailCardRef {
        override val key: String get() = "tool:$toolID"
    }

    data class Reasoning(val messageID: String, val partIndex: Int) : DetailCardRef {
        override val key: String get() = "reasoning:$messageID:$partIndex"
    }

    data class Note(
        override val key: String,
        val title: String,
        val body: String,
        val markdown: Boolean = false,
    ) : DetailCardRef
}

/** 按时间顺序收集当前会话里所有可打开的卡片：工具、思考、错误、压缩、状态提示。 */

internal fun buildDetailCards(
    messages: List<Msg>,
    statusNotice: String? = null,
    display: (Msg) -> Msg = { it },
): List<DetailCardRef> {
    val cards = mutableListOf<DetailCardRef>()
    messages.forEach { raw ->
        val msg = display(raw)
        when {
            msg.isError -> {
                cards += DetailCardRef.Note(
                    "note:${msg.id}:error",
                    "错误",
                    msg.error ?: msg.text.ifBlank { "请求失败" },
                    markdown = true,
                )
                return@forEach
            }
            msg.isCompaction -> {
                if (msg.error != null) {
                    cards += DetailCardRef.Note("note:${msg.id}:compaction", "上下文压缩失败", msg.error, markdown = true)
                } else {
                    cards += DetailCardRef.Note("note:${msg.id}:compaction", "上下文压缩", msg.text, markdown = true)
                }
                return@forEach
            }
        }
        if (msg.isUser) return@forEach
        msg.error?.let {
            cards += DetailCardRef.Note("note:${msg.id}:error", "错误", it, markdown = true)
        }
        msg.parts.forEachIndexed { index, part ->
            when (part) {
                is Part.Reasoning -> if (part.text.isNotBlank()) {
                    cards += DetailCardRef.Reasoning(msg.id, index)
                }
                is Part.Tool -> cards += DetailCardRef.Tool(part.toolID)
                is Part.Text -> Unit
            }
        }
    }
    statusNotice?.let {
        cards += DetailCardRef.Note("note:status", "状态", it, markdown = false)
    }
    return cards
}

internal fun resolveTool(
    messages: List<Msg>,
    toolID: String,
    display: (Msg) -> Msg = { it },
): Pair<Msg, Part.Tool>? {
    for (raw in messages) {
        val msg = display(raw)
        val tool = msg.parts.filterIsInstance<Part.Tool>().firstOrNull { it.toolID == toolID } ?: continue
        return msg to tool
    }
    return null
}

internal fun resolveReasoning(
    messages: List<Msg>,
    ref: DetailCardRef.Reasoning,
    display: (Msg) -> Msg = { it },
): Pair<Msg, Part.Reasoning>? {
    val msg = messages.firstOrNull { it.id == ref.messageID }?.let(display) ?: return null
    val part = msg.parts.getOrNull(ref.partIndex) as? Part.Reasoning ?: return null
    return msg to part
}

/** 详情卡与底部马赛克条共用的贝塞尔曲线：起步快、收尾轻。 */
private val DeckBezier = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
private val LocalDetailFooter = compositionLocalOf<(@Composable () -> Unit)?> { null }

/**
 * 底部一排全部卡片的马赛克缩略图：只有一行，当前卡片对应的马赛克始终居中。
 * 切换卡片时用 DeckBezier 曲线平滑滑动，点任意马赛克也能直接跳转。
 */
@Composable
private fun DetailMosaicStrip(
    cards: List<DetailCardRef>,
    selectedIndex: Int,
    onSelect: (DetailCardRef) -> Unit,
    tile: @Composable (DetailCardRef, Boolean, () -> Unit) -> Unit,
) {
    val tileSize = 30.dp
    val gap = 6.dp
    val density = LocalDensity.current
    val itemPx = with(density) { (tileSize + gap).toPx() }
    BoxWithConstraints(Modifier.fillMaxWidth().height(tileSize)) {
        val sidePx = with(density) { ((maxWidth - tileSize) / 2).coerceAtLeast(0.dp).toPx() }
        val target = sidePx - selectedIndex * itemPx
        val offset by animateFloatAsState(
            targetValue = target,
            animationSpec = tween(durationMillis = 240, easing = DeckBezier),
            label = "mosaicStripOffset",
        )
        Box(Modifier.fillMaxWidth().height(tileSize).clipToBounds()) {
            Row(
                Modifier.graphicsLayer { translationX = offset },
                horizontalArrangement = Arrangement.spacedBy(gap),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                cards.forEachIndexed { i, card ->
                    tile(card, i == selectedIndex) { onSelect(card) }
                }
            }
        }
    }
}

/** 底部条里的单个马赛克块：选中时放大并高亮，未选中缩小变暗。 */
@Composable
internal fun DeckMosaicTile(
    icon: top.yukonga.miuix.kmp.symbol.VariableSymbol,
    tint: Color,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val scale by animateFloatAsState(
        targetValue = if (selected) 1.08f else 0.82f,
        animationSpec = tween(durationMillis = 200, easing = DeckBezier),
        label = "mosaicTileScale",
    )
    val alpha by animateFloatAsState(
        targetValue = if (selected) 1f else 0.45f,
        animationSpec = tween(durationMillis = 180, easing = DeckBezier),
        label = "mosaicTileAlpha",
    )
    val base = MiuixTheme.colorScheme.secondaryContainer
    Box(
        Modifier
            .size(30.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                this.alpha = alpha
            }
            .clip(RectangleShape)
            .background(base)
            .background(
                androidx.compose.ui.graphics.Brush.linearGradient(
                    listOf(
                        Color.White.copy(alpha = 0.32f),
                        Color.White.copy(alpha = 0.04f),
                        Color.Black.copy(alpha = 0.34f),
                    ),
                ),
            )
            .drawBehind {
                val edge = 1.2.dp.toPx()
                val w = size.width
                val h = size.height
                drawRect(Color.White.copy(alpha = 0.40f), Offset(0f, 0f), androidx.compose.ui.geometry.Size(w, edge))
                drawRect(Color.White.copy(alpha = 0.26f), Offset(0f, 0f), androidx.compose.ui.geometry.Size(edge, h))
                drawRect(Color.Black.copy(alpha = 0.38f), Offset(0f, h - edge), androidx.compose.ui.geometry.Size(w, edge))
                drawRect(Color.Black.copy(alpha = 0.30f), Offset(w - edge, 0f), androidx.compose.ui.geometry.Size(edge, h))
            }
            .then(
                if (selected) Modifier.border(1.dp, MiuixTheme.colorScheme.primary, RectangleShape)
                else Modifier,
            )
            .clickableNoRipple(onClick),
        contentAlignment = Alignment.Center,
    ) {
        Symbol(
            icon,
            contentDescription = null,
            modifier = Modifier.size(17.dp),
            tint = if (selected) MiuixTheme.colorScheme.primary else tint,
        )
    }
}

/**
 * 详情卡片浮层：手机上居中，宽屏右侧面板；左右滑动在卡片列表里切换上一张/下一张。
 * 底部固定一排全部卡片的马赛克，当前卡片对应的马赛克始终居中。
 */
@Composable
internal fun DetailCardDeck(
    cards: List<DetailCardRef>,
    selected: DetailCardRef?,
    onSelect: (DetailCardRef?) -> Unit,
    wide: Boolean,
    tile: @Composable (DetailCardRef, Boolean, () -> Unit) -> Unit,
    render: @Composable (DetailCardRef, close: () -> Unit) -> Unit,
) {
    if (selected == null) return
    val deck = if (cards.any { it.key == selected.key }) cards else cards + selected
    val index = deck.indexOfFirst { it.key == selected.key }.coerceAtLeast(0)
    val current = deck[index]
    val goPrev by rememberUpdatedState { if (index > 0) onSelect(deck[index - 1]) }
    val goNext by rememberUpdatedState { if (index < deck.lastIndex) onSelect(deck[index + 1]) }
    val swipe = Modifier.pointerInput(deck, index) {
        var total = 0f
        val threshold = 34.dp.toPx()
        detectHorizontalDragGestures(
            onDragStart = { total = 0f },
            onHorizontalDrag = { change, dragAmount ->
                total += dragAmount
                if (kotlin.math.abs(total) > threshold) change.consume()
            },
            onDragEnd = {
                when {
                    total <= -threshold -> goNext()
                    total >= threshold -> goPrev()
                }
                total = 0f
            },
            onDragCancel = { total = 0f },
        )
    }
    val footer: @Composable () -> Unit = {
        DetailMosaicStrip(
            cards = deck,
            selectedIndex = index,
            onSelect = { onSelect(it) },
            tile = tile,
        )
    }
    val content: @Composable (close: () -> Unit) -> Unit = { close ->
        CompositionLocalProvider(LocalDetailFooter provides footer) {
            Box(swipe) {
                AnimatedContent(
                    targetState = current,
                    transitionSpec = {
                        val from = deck.indexOfFirst { it.key == initialState.key }
                        val to = deck.indexOfFirst { it.key == targetState.key }
                        val dir = if (to >= from) 1 else -1
                        val spec = tween<androidx.compose.ui.unit.IntOffset>(110, easing = DeckBezier)
                        val fadeSpec = tween<Float>(80, easing = DeckBezier)
                        // 贝塞尔曲线驱动的轻量位移 + 淡入淡出
                        (slideInHorizontally(spec) { it * dir / 16 } + fadeIn(fadeSpec)) togetherWith
                            (slideOutHorizontally(spec) { -it * dir / 16 } + fadeOut(fadeSpec))
                    },
                    label = "detailCardDeck",
                ) { card ->
                    render(card, close)
                }
            }
        }
    }
    if (wide) {
        SideDetailPane(onDismiss = { onSelect(null) }) { close -> content(close) }
    } else {
        DetailOverlay(onDismiss = { onSelect(null) }) { close -> content(close) }
    }
}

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

/**
 * 所有可左右滑动切换的详情卡片共用这一副骨架：外框、圆角、标题栏、命中率、复制按钮、
 * 分割线和内容区高度都一致，左右切换时只替换标题/图标和正文内容。
 */
@Composable
private fun DetailCardScaffold(
    title: String,
    icon: top.yukonga.miuix.kmp.symbol.VariableSymbol,
    iconTint: Color,
    meta: String,
    onClose: () -> Unit,
    copyText: String,
    metaClickable: (() -> Unit)? = null,
    statusText: String? = null,
    statusColor: Color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
    rate: Double? = null,
    scrollState: ScrollState = rememberScrollState(),
    content: @Composable ColumnScope.() -> Unit,
) {
    val context = LocalContext.current
    val footer = LocalDetailFooter.current
    val (contentMin, _) = rememberDialogContentHeight()
    // 正文区固定高度按屏幕高度百分比（所有卡片一致），避免小屏设备上卡片过小
    val screenHeight = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp.dp
    val bodyHeight = (screenHeight * 0.58f).coerceIn(280.dp, 560.dp)
    Surface(
        color = MiuixTheme.colorScheme.secondaryContainer,
        contentColor = MiuixTheme.colorScheme.onSurface,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .padding(start = 8.dp, end = 8.dp, top = 16.dp, bottom = 8.dp)
            .fillMaxWidth()
            .widthIn(max = 720.dp),
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                DialogBackButton(onClick = onClose)
                Spacer(Modifier.width(8.dp))
                Symbol(
                    icon,
                    contentDescription = null,
                    modifier = Modifier.size(28.dp),
                    tint = iconTint,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    title,
                    style = MiuixTheme.textStyles.title3,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    meta,
                    style = MiuixTheme.textStyles.footnote2,
                    fontFamily = FontFamily.Monospace,
                    fontSize = AndrocTextSize.DetailMeta,
                    color = if (metaClickable != null) MiuixTheme.colorScheme.primary
                    else MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .then(
                            if (metaClickable != null) Modifier.clickableNoRipple(metaClickable)
                            else Modifier,
                        ),
                )
                if (!statusText.isNullOrBlank()) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        statusText,
                        style = MiuixTheme.textStyles.footnote2,
                        fontWeight = FontWeight.SemiBold,
                        color = statusColor,
                        maxLines = 1,
                    )
                }
                if (rate != null) {
                    Spacer(Modifier.width(8.dp))
                    val dark = MiuixTheme.colorScheme.background.luminanceIsDark()
                    val tint = rateColor(rate, dark)
                    Box(Modifier.size(7.dp).background(tint, CircleShape))
                    Spacer(Modifier.width(4.dp))
                    Text(
                        String.format(java.util.Locale.US, "%.1f%%", rate),
                        style = MiuixTheme.textStyles.footnote2,
                        fontWeight = FontWeight.SemiBold,
                        color = tint,
                        maxLines = 1,
                    )
                }
                Spacer(Modifier.width(8.dp))
                ActionChip("复制") { copyToClipboard(context, copyText) }
            }
            HorizontalDivider(Modifier.padding(top = 8.dp, bottom = 4.dp))
            Column(
                Modifier
                    .fillMaxWidth()
                    .height(bodyHeight)
                    .verticalScroll(scrollState)
                    .padding(vertical = 2.dp),
                content = content,
            )
            footer?.let { footerContent ->
                Spacer(Modifier.height(4.dp))
                footerContent()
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
    val scroll = rememberScrollState()
    // 流式思考：内容还在长，跟着滚到底部（用户往上翻过就不要再抢）
    LaunchedEffect(text.length, live) {
        if (live && scroll.maxValue - scroll.value < 120) scroll.scrollTo(scroll.maxValue)
    }
    DetailCardScaffold(
        title = title,
        icon = icon,
        iconTint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        meta = "${text.length} 字",
        onClose = onClose,
        copyText = text,
        rate = rate,
        scrollState = scroll,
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

@Composable
internal fun ToolDetailCard(
    part: Part.Tool,
    baseDir: String = "",
    onClose: () -> Unit,
    onOpenFile: ((String) -> Unit)? = null,
    rate: Double? = null,
    model: AppModel,
) {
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
    val pathTool = isReadTool || isEditTool || isWriteTool
    val metaText = when {
        isReadTool -> listOfNotNull(relPath.ifBlank { null }, readRange).joinToString(" · ")
        isWriteTool || isEditTool -> relPath
        else -> part.input.lineSequence().firstOrNull()?.take(140).orEmpty()
    }
    val canOpenFile = pathTool && inputPath.isNotBlank() && onOpenFile != null
    val openMeta: (() -> Unit)? = if (canOpenFile) {
        { onClose(); onOpenFile?.invoke(inputPath) }
    } else {
        null
    }
    val readBody = if (isReadTool) part.output.substringAfter('\n', part.output) else ""
    val statusColor = when {
        backgroundShellID != null -> if (backgroundDone) AndrocColor.StatusSuccess else AndrocColor.StatusWarning
        part.status == "completed" || part.status == "success" -> Accent
        part.status == "error" || part.status == "failed" -> MiuixTheme.colorScheme.error
        part.status == "running" -> Sky
        else -> MiuixTheme.colorScheme.onSurfaceVariantSummary
    }
    DetailCardScaffold(
        title = part.name,
        icon = toolIcon(part.name),
        iconTint = statusColor,
        meta = metaText,
        metaClickable = openMeta,
        onClose = onClose,
        copyText = toolCopyText(part, copyOutput),
        statusText = backgroundLabel,
        statusColor = statusColor,
        rate = rate,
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
    title == "思考" -> MiuixIcons.Symbol.Ai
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
    var selectedDetail by remember { mutableStateOf<DetailCardRef?>(null) }
    val detailCards = remember(messages) {
        buildDetailCards(messages) { model.displayMessage(it) }
    }
    val openNote: (String, String, Boolean) -> Unit = { title, body, markdown ->
        selectedDetail = detailCards.lastOrNull {
            it is DetailCardRef.Note && it.title == title && it.body == body
        } ?: DetailCardRef.Note("note:adhoc:${title}:${body.hashCode()}", title, body, markdown)
    }
    val openReasoning: (String) -> Unit = { text ->
        selectedDetail = detailCards.lastOrNull { ref ->
            ref is DetailCardRef.Reasoning &&
                resolveReasoning(messages, ref) { model.displayMessage(it) }?.second?.text == text
        } ?: DetailCardRef.Note("note:reasoning:${text.hashCode()}", "思考", text, markdown = true)
    }
    val openTool: (Part.Tool) -> Unit = { selectedDetail = DetailCardRef.Tool(it.toolID) }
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
                AppSpinner()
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
                        onOpenReasoning = openReasoning,
                        onOpenTool = openTool,
                        onOpenCard = openNote,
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
    DetailCardDeck(
        cards = detailCards,
        selected = selectedDetail,
        onSelect = { selectedDetail = it },
        wide = false,
        tile = { ref, selected, onClick ->
            when (ref) {
                is DetailCardRef.Tool -> {
                    val tool = resolveTool(messages, ref.toolID) { model.displayMessage(it) }?.second
                    DeckMosaicTile(
                        icon = tool?.let { toolIcon(it.name) } ?: MiuixIcons.Symbol.Info,
                        tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        selected = selected,
                        onClick = onClick,
                    )
                }
                is DetailCardRef.Reasoning -> DeckMosaicTile(
                    icon = cardIcon("思考"),
                    tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    selected = selected,
                    onClick = onClick,
                )
                is DetailCardRef.Note -> DeckMosaicTile(
                    icon = cardIcon(ref.title),
                    tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    selected = selected,
                    onClick = onClick,
                )
            }
        },
    ) { ref, close ->
        when (ref) {
            is DetailCardRef.Tool -> {
                val resolved = resolveTool(messages, ref.toolID) { model.displayMessage(it) }
                if (resolved != null) {
                    ToolDetailCard(
                        resolved.second,
                        info?.directory.orEmpty(),
                        close,
                        null,
                        rate = resolved.first.tokens?.hitRate,
                        model = model,
                    )
                }
            }
            is DetailCardRef.Reasoning -> {
                val part = resolveReasoning(messages, ref) { model.displayMessage(it) }?.second
                if (part != null) {
                    ReasoningDetailCard(part.text, false, close, detail = "compact")
                }
            }
            is DetailCardRef.Note -> ReasoningDetailCard(
                ref.body, false, close, ref.title, cardIcon(ref.title), "compact",
                markdown = ref.markdown,
            )
        }
    }
}
