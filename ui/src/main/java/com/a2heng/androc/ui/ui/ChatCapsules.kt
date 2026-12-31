package com.a2heng.androc.ui.ui

import android.content.Context
import androidx.compose.foundation.Image
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.border
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.foundation.shape.RoundedCornerShape
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.MemoryFunction
import top.yukonga.miuix.kmp.icon.symbol.ChevronForward
import top.yukonga.miuix.kmp.icon.symbol.Image
import top.yukonga.miuix.kmp.symbol.Symbol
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
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.a2heng.androc.ui.SubagentActivity
import com.a2heng.androc.ui.data.AppModel
import com.a2heng.androc.ui.data.Part
import com.a2heng.androc.ui.data.SessionInfo
import com.a2heng.androc.ui.data.rateLabel
import kotlin.math.roundToInt

private val ShellTools = setOf("shell", "bash", "sh")
private val EditTools = setOf("edit", "patch", "multiedit")
private val SubagentTools = setOf("task", "subagent", "agent")

internal fun capsuleGap(level: String): Dp = if (level == "mini") 0.dp else 3.dp

internal fun capsuleColumns(level: String, width: androidx.compose.ui.unit.Dp): Int {
    // 更小：手机约六列方形马赛克（留出较宽缝隙）；小：手机两列；中/大：手机一列，宽屏按宽度自动增加列
    val target = when (level) {
        "mini" -> 54.dp
        "compact" -> 168.dp
        else -> 340.dp
    }
    // 用四舍五入而不是截断：手机内容宽约 328dp 时 (328+3)/168 = 1.97，
    // 截断成 1 列就永远摆不出贪吃蛇（实测就是这个问题）。
    return (((width + capsuleGap(level)) / target).roundToInt()).coerceAtLeast(1)
}

/** 更小 = 方块图标；小 = 两行；中 = 四行；大 = 六行。 */

internal fun capsuleLines(level: String): Int = when (level) {
    "mini" -> 1
    "compact" -> 2
    "full" -> 4
    else -> 6
}

/** 估算一张卡片占几行，用来把后续卡片补到最矮的列（贪吃蛇）。 */

internal fun partLines(part: Part, level: String): Int = when (part) {
    is Part.Reasoning -> capsuleLines(level)
    is Part.Tool -> {
        val name = part.name.lowercase()
        when {
            name in ShellTools -> capsuleLines(level)
            part.name in setOf("edit", "patch", "multiedit") -> capsuleLines(level)
            else -> capsuleLines(level)
        }
    }
    else -> 1
}

/** 按「最矮的列」分配卡片：下一张自动补进上一行留下的空位，而不是另起一行。 */

private fun bucketParts(parts: List<Part>, level: String, columns: Int): List<List<Part>> {
    val buckets = List(columns) { mutableListOf<Part>() }
    val heights = IntArray(columns)
    parts.forEach { part ->
        val index = heights.indices.minByOrNull { heights[it] } ?: 0
        buckets[index] += part
        heights[index] += partLines(part, level)
    }
    return buckets
}

internal fun detailLevelLabel(level: String): String = when (level) {
    "none" -> "无"
    "mini" -> "更小"
    "compact" -> "小"
    "full" -> "中"
    else -> "大"
}

internal fun nextDetailLevel(level: String): String = when (level) {
    "none" -> "mini"
    "mini" -> "compact"
    "compact" -> "full"
    "full" -> "expanded"
    else -> "none"
}

internal fun compactCount(n: Int): String = when {
    n < 100_000 -> n.toString()
    n < 100_000_000 -> "${(n + 500) / 1000}k"
    else -> "${(n + 500_000) / 1_000_000}m"
}

/** 长按胶囊分享的文本：标题 + 状态 + 原始输入/输出/错误（不是卡片里的截断预览）。 */

private fun cardShareText(
    title: String,
    status: String? = null,
    input: String? = null,
    output: String? = null,
    diff: String? = null,
    error: String? = null,
): String = buildString {
    append("# ").append(title).append('\n')
    if (!status.isNullOrBlank()) append("\n状态：").append(status).append('\n')
    if (!input.isNullOrBlank()) append("\n## 输入\n\n```\n").append(input.trim()).append("\n```\n")
    if (!diff.isNullOrBlank()) append("\n## 修改\n\n```diff\n").append(diff.trim()).append("\n```\n")
    if (!output.isNullOrBlank()) append("\n## 输出\n\n```\n").append(output.trim()).append("\n```\n")
    if (!error.isNullOrBlank()) append("\n## 错误\n\n").append(error.trim()).append('\n')
}.trimEnd() + "\n"

/**
 * 胶囊卡片：纯内容 + 悬浮在左上角的图标，不占横/纵空间；命中率是图标右下角的小色点。
 */

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CompactPartChip(
    icon: top.yukonga.miuix.kmp.symbol.VariableSymbol,
    preview: String,
    tint: Color,
    rate: Double? = null,
    highlight: Boolean = false,
    previewLines: Int = 2,
    head: String = "",
    headLines: Int = 0,
    image: String? = null,
    diff: Boolean = false,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    actionColor: Color? = null,
    actionContentColor: Color? = null,
    actionBorder: BorderStroke? = null,
    /** 长按分享的正文（完整输入/输出，不是卡片里的预览）；图片卡直接分享图片。 */
    buildShareText: () -> String,
    shareName: String = "card",
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    // 行距加大：标题和正文都比原来大一号，整张胶囊随之变高
    val lineStep = AndrocTextSize.CardLineStep
    // 图标占两行高，随行高一起放大
    val iconSize = 28.dp
    val textStart = 36.dp
    // 卡片内左右留白：和用户消息气泡一致（13dp）
    val bodyPad = 13.dp
    // 头部行数由档位决定：即使内容还没到，也按约定行数留出位置并画横线，
    // 这样 shell/edit 卡片出现后不会再因为「命令/文件名到了」抖一下。
    val split = headLines > 0
    // 横线不占高度：大中小同档位的卡片高度必须完全一致
    val dividerHeight = if (split) 1.dp else 0.dp
    // 高度按「约定的行数」算，不按实际内容：还没有内容时也保持标准高度，不会比别人矮
    val cardHeight = 6.dp + lineStep * (previewLines + headLines.coerceAtLeast(0))
    val accent = if (highlight) MiuixTheme.colorScheme.primary else tint
    // 深浅色只判断一次，卡片里的每一行都共用
    val dark = MiuixTheme.colorScheme.background.luminanceIsDark()
    val rateTint = rate?.let { rateColor(it, dark) }
    val haptics = LocalHapticFeedback.current
    val context = LocalContext.current
    // 图片异步解码：显示和长按分享共用；分享时若还没解码完再同步兜底
    val imageBitmap = rememberImageBitmapState(image).bitmap
    // 长按分享：图片分享图片，其它分享格式化后的输入/输出（大中小三档都走这一个）
    val doShare: () -> Unit = {
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        val bmp = imageBitmap ?: image?.let { decodeDataUri(it) }
        if (bmp != null) {
            shareImage(context, bmp, shareName)
        } else {
            shareText(context, buildShareText(), shareName)
        }
    }
    // 外层锁死高度并裁剪：内容再多也只能在卡片内部，绝不画到下一张卡上
    Box(modifier.height(cardHeight).clipToBounds()) {
        // 圆角统一用 Miuix Card 的默认值 16dp，和用户消息气泡一致
        val shape = RoundedCornerShape(16.dp)
        // 不再用 Surface：底色、描边、裁剪、点击都由 Box 的 modifier 完成，少一层组合
        Box(
            Modifier
                .fillMaxWidth()
                .height(cardHeight)
                .clip(shape)
                .background(MiuixTheme.colorScheme.secondaryContainer)
                .border(
                    1.dp,
                    if (highlight) MiuixTheme.colorScheme.primary.copy(alpha = 0.65f)
                    else MiuixTheme.colorScheme.outline,
                    shape,
                )
                // 单击打开卡片，长按分享（图片分享图片，其它分享格式化后的输入/输出）
                .combinedClickable(onClick = onClick, onLongClick = { doShare() }),
        ) {
            // 纯内容：每行按源文本裁切，不自动换行；只有第一行给左侧图标留位
            // 头部实际只有一行时，把空出来的行让给预览（中 1+4、大 1+6…）
            val headList = remember(head, headLines, split) {
                if (split) head.split('\n').filter { it.isNotBlank() }.take(headLines) else emptyList()
            }
            val effectivePreview = if (split && head.isBlank()) {
                // 头部还没内容：留白按约定行数算，预览只拿自己的行数
                previewLines
            } else {
                previewLines + ((if (split) headLines else 0) - headList.size).coerceAtLeast(0)
            }
            // 胶囊里去掉所有空行，并按显示行的最小缩进整体左移；详情卡仍是原始内容
            val previewList = remember(preview, diff, effectivePreview) {
                dedentLines(
                    preview.split('\n').filter { it.isNotBlank() }.take(effectivePreview),
                    diff = diff,
                )
            }
            // 前两行在图标右侧，之后的正文回到整宽
            val headOccupied = when {
                !split -> 0
                headList.isEmpty() -> headLines
                else -> headList.size
            }
            // 不再套一层 Row：Column 直接占满卡片（以前是 Row + weight 的 Column）
            Column(
                Modifier
                    .fillMaxSize()
                    // 左右都留 13dp，和用户消息气泡一致；顶/底为卡片高度留白
                    .padding(start = bodyPad, end = bodyPad, top = 3.dp, bottom = 3.dp),
            ) {
                    if (headList.isEmpty() && split) {
                        // 还没拿到命令/文件名：先把头部占位留出来，横线位置不动
                        Spacer(Modifier.height(lineStep * headLines))
                    }
                    ClipPreviewLines(
                        headList.map { CardLine(it, nearIcon = true, alpha = 0.95f, title = true) },
                        lineStep = lineStep,
                        nearPad = textStart - bodyPad,
                        dark = dark,
                    )
                    if (split) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .padding(start = textStart - bodyPad)
                                .height(dividerHeight)
                                .background(AndrocColor.CapsuleDivider)
                        )
                    }
                    if (image != null) {
                        val bitmap = imageBitmap
                        var zoom by remember(image) { mutableStateOf(false) }
                        if (bitmap != null) {
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .weight(1f)
                                    .clip(RoundedCornerShape(6.dp))
                                    // 单击看大图，长按同样分享（图片不再吃掉长按手势）
                                    .combinedClickable(
                                        onClick = { zoom = true },
                                        onLongClick = { doShare() },
                                    ),
                            ) {
                                Image(
                                    bitmap = bitmap.asImageBitmap(),
                                    contentDescription = "图片",
                                    // 按高度或宽度等比缩放，完整显示，不裁切也不拉伸
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                            if (zoom) ZoomableImageDialog(bitmap, "图片") { zoom = false }
                        } else {
                            ClipPreviewLines(
                                previewList.mapIndexed { index, line ->
                                    CardLine(line, headOccupied + index < 2, alpha = 0.7f)
                                },
                                lineStep = lineStep,
                                nearPad = textStart - bodyPad,
                                dark = dark,
                            )
                        }
                    } else {
                        ClipPreviewLines(
                            previewList.mapIndexed { index, line ->
                                CardLine(line, headOccupied + index < 2, alpha = 0.9f, diff = diff)
                            },
                            lineStep = lineStep,
                            nearPad = textStart - bodyPad,
                            dark = dark,
                        )
                    }
            }
        }
        // 图标占左侧两行：在两行里垂直居中（(2×21−28)/2 = 7dp），不要贴着顶。
        // 命中率色点挂在图标右下角，和图标一起构成左侧的平衡。
        Box(
            Modifier
                .align(Alignment.TopStart)
                .padding(top = 7.dp, start = 2.dp)
                .size(iconSize)
                // 命中率色点直接画在图标右下角，不再多一个布局节点
                .then(
                    if (rateTint != null) Modifier.drawBehind {
                        val r = 4.dp.toPx()
                        drawCircle(rateTint, radius = r, center = Offset(size.width - r, size.height - r))
                    } else {
                        Modifier
                    },
                ),
        ) {
            Symbol(icon, contentDescription = null, modifier = Modifier.fillMaxSize(), tint = accent)
        }
        // 前台运行中的 shell：右下角「置于后台」按钮；
        // 已被移到后台：同一块角标显示运行状态（后台运行/后台完成），统一使用主题色。
        // 形状只有对角两个角是圆角：左上 16dp、右下 16dp（跟卡片一致），另外两角是直角。
        if (actionLabel != null) {
            Surface(
                color = actionColor ?: MiuixTheme.colorScheme.primary,
                contentColor = actionContentColor ?: MiuixTheme.colorScheme.onPrimary,
                shape = RoundedCornerShape(topStart = 16.dp, bottomEnd = 16.dp),
                border = actionBorder,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .then(
                        if (onAction != null) Modifier.clickableNoRipple(onAction) else Modifier,
                    ),
            ) {
                Box(
                    Modifier.height(lineStep).padding(horizontal = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        actionLabel,
                        style = MiuixTheme.textStyles.footnote2,
                        fontSize = AndrocTextSize.CardBadge,
                        lineHeight = AndrocTextSize.CardBadgeLineHeight,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}

/**
 * 更小档的马赛克方块：MIUIX 圆角正方形，不显示文字，只留图标/图片和命中率色点。
 * 点一下照常打开详情，长按照常分享。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MosaicPartChip(
    icon: top.yukonga.miuix.kmp.symbol.VariableSymbol,
    tint: Color,
    rate: Double? = null,
    highlight: Boolean = false,
    image: String? = null,
    actionColor: Color? = null,
    /** 马赛克块用奇偶错开明暗，做出连续砖块的光影层次。 */
    shade: Int = 0,
    shareText: String? = null,
    shareName: String = "card",
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val dark = MiuixTheme.colorScheme.background.luminanceIsDark()
    val rateTint = rate?.let { rateColor(it, dark) }
    val accent = if (highlight) MiuixTheme.colorScheme.primary else tint
    val shape = RectangleShape
    val haptics = LocalHapticFeedback.current
    val context = LocalContext.current
    val imageBitmap = rememberImageBitmapState(image).bitmap
    val doShare: () -> Unit = {
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        val bmp = imageBitmap ?: image?.let { decodeDataUri(it) }
        if (bmp != null) {
            shareImage(context, bmp, shareName)
        } else {
            shareText(context, shareText ?: shareName, shareName)
        }
    }
    val odd = (shade and 1) == 0
    val base = MiuixTheme.colorScheme.secondaryContainer
    // 无缝马赛克：不画分隔线/外框，靠明显左上高光、右下阴影和四条棱边做凹凸感
    val sheen = androidx.compose.ui.graphics.Brush.linearGradient(
        listOf(
            Color.White.copy(alpha = if (odd) 0.20f else 0.11f),
            Color.White.copy(alpha = 0.02f),
            Color.Black.copy(alpha = if (odd) 0.16f else 0.25f),
        ),
    )
    Box(
        modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .clip(shape)
            .background(base)
            .background(sheen)
            .drawBehind {
                val edge = 1.dp.toPx()
                val w = size.width
                val h = size.height
                val hi = if (odd) 0.24f else 0.13f
                val lo = if (odd) 0.18f else 0.27f
                // 柔和凸起棱：上/左微亮边，下/右微暗边
                drawRect(Color.White.copy(alpha = hi), Offset(0f, 0f), androidx.compose.ui.geometry.Size(w, edge))
                drawRect(Color.White.copy(alpha = hi * 0.65f), Offset(0f, 0f), androidx.compose.ui.geometry.Size(edge, h))
                drawRect(Color.Black.copy(alpha = lo), Offset(0f, h - edge), androidx.compose.ui.geometry.Size(w, edge))
                drawRect(Color.Black.copy(alpha = lo * 0.8f), Offset(w - edge, 0f), androidx.compose.ui.geometry.Size(edge, h))
            }
            .then(
                if (highlight) {
                    Modifier.border(1.dp, MiuixTheme.colorScheme.primary.copy(alpha = 0.6f), shape)
                } else {
                    Modifier
                },
            )
            .combinedClickable(onClick = onClick, onLongClick = { doShare() }),
    ) {
        val bitmap = imageBitmap
        if (bitmap != null) {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = "图片",
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().padding(3.dp),
            )
        } else {
            Box(
                Modifier
                    .align(Alignment.Center)
                    .size(30.dp)
                    .then(
                        if (rateTint != null) Modifier.drawBehind {
                            val r = 4.dp.toPx()
                            drawCircle(rateTint, radius = r, center = Offset(size.width - r, size.height - r))
                        } else {
                            Modifier
                        },
                    ),
            ) {
                Symbol(icon, contentDescription = null, modifier = Modifier.fillMaxSize(), tint = accent)
            }
        }
        if (actionColor != null) {
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .padding(6.dp)
                    .size(8.dp)
                    .background(actionColor, RoundedCornerShape(2.dp)),
            )
        }
    }
}

/** 单行预览：不换行，能显示多少显示多少；右侧可留出图标位置。 */

/** 卡片里的一行：缩进、透明度、是否 diff、是否标题行。 */
private data class CardLine(
    val text: String,
    val nearIcon: Boolean,
    val alpha: Float = 0.9f,
    val diff: Boolean = false,
    val title: Boolean = false,
)

/**
 * 多行只做一次文本排版：连续、同样缩进和颜色的行合并成一个 Text。
 * 以前一行一个 Text，一张大卡最多 8 次测量/布局；现在通常只有 1~2 次。
 */
@Composable
private fun ClipPreviewLines(lines: List<CardLine>, lineStep: Dp, nearPad: Dp, dark: Boolean) {
    if (lines.isEmpty()) return
    // 卡片很窄，超长行反正会被裁掉；先截断，Text 排版就不用去 shape 整行几千个字符
    val short = lines.map { if (it.text.length > 160) it.copy(text = it.text.take(160)) else it }
    var start = 0
    while (start < short.size) {
        val first = short[start]
        var end = start + 1
        while (end < short.size) {
            val next = short[end]
            val same = next.nearIcon == first.nearIcon && next.alpha == first.alpha &&
                next.diff == first.diff && next.title == first.title
            if (!same) break
            end++
        }
        ClipPreviewGroup(short.subList(start, end), lineStep, if (first.nearIcon) nearPad else 0.dp, dark)
        start = end
    }
}

@Composable
private fun ClipPreviewGroup(lines: List<CardLine>, lineStep: Dp, startPad: Dp, dark: Boolean) {
    val base = MiuixTheme.colorScheme.onSurface
    // 行高换算成 sp：按当前字体缩放，实际高度始终是 18dp，和以前固定高度一致
    val step = with(LocalDensity.current) { lineStep.toSp() }
    // TextStyle 只建一次：每行都 copy 一份会白白产生垃圾
    val footnote = MiuixTheme.textStyles.footnote2
    val style = remember(footnote) {
        footnote.copy(
            fontFamily = FontFamily.Monospace,
            // 关掉字体上下留白，避免每行实际高度超过行距、把文字挤到下一张卡上
            platformStyle = androidx.compose.ui.text.PlatformTextStyle(includeFontPadding = false),
        )
    }
    val colors = lines.map { previewLineColor(it, dark, base) }
    val uniform = colors.all { it == colors.first() }
    val title = lines.first().title
    val modifier = Modifier
        .fillMaxWidth()
        .height(lineStep * lines.size)
        .padding(start = startPad)
        .clipToBounds()
    if (uniform) {
        // 最常见的路径：整组同色，直接用纯文本，不做 AnnotatedString
        Text(
            lines.joinToString("\n") { it.text },
            style = style,
            fontSize = if (title) AndrocTextSize.CardTitle else AndrocTextSize.CardBody,
            fontWeight = if (title) FontWeight.SemiBold else FontWeight.Normal,
            lineHeight = step,
            color = colors.first(),
            maxLines = lines.size,
            softWrap = false,
            overflow = TextOverflow.Clip,
            modifier = modifier,
        )
        return
    }
    val annotated = remember(lines, colors) {
        buildAnnotatedString {
            lines.forEachIndexed { index, line ->
                if (index > 0) append('\n')
                withStyle(
                    SpanStyle(
                        color = colors[index],
                        fontSize = if (line.title) AndrocTextSize.CardTitle else AndrocTextSize.CardBody,
                        fontWeight = if (line.title) FontWeight.SemiBold else FontWeight.Normal,
                    ),
                ) { append(line.text) }
            }
        }
    }
    Text(
        annotated,
        style = style,
        fontSize = AndrocTextSize.CardBody,
        lineHeight = step,
        maxLines = lines.size,
        softWrap = false,
        overflow = TextOverflow.Clip,
        modifier = modifier,
    )
}

private fun previewLineColor(line: CardLine, dark: Boolean, base: Color): Color = when {
    line.diff && line.text.startsWith("+") -> if (dark) Color(0xFF4ADE80) else Color(0xFF17864A)
    line.diff && line.text.startsWith("-") -> if (dark) Color(0xFFF87171) else Color(0xFFC0323D)
    line.diff && line.text.startsWith("@@") -> if (dark) Color(0xFF7DD3FC) else Color(0xFF1D7FA6)
    else -> base.copy(alpha = line.alpha)
}

/**
 * 取这些行里最小的缩进，整体左移这么多；缩进不再占卡片左侧。
 * diff 行（+/-/空格开头）先跳过标记，只按标记后面的内容算缩进，这样 diff 也能去缩进。
 */

internal fun dedentLines(lines: List<String>, diff: Boolean = false): List<String> {
    if (lines.isEmpty()) return lines
    fun marker(s: String) = if (diff && s.isNotEmpty() && (s[0] == '+' || s[0] == '-' || s[0] == ' ')) 1 else 0
    val minIndent = lines.minOfOrNull { line ->
        val p = marker(line)
        line.substring(p).takeWhile { it == ' ' || it == '\t' }.length
    } ?: 0
    if (minIndent <= 0) return lines
    return lines.map { line ->
        val p = marker(line)
        val body = line.substring(p)
        line.substring(0, p) + body.drop(minIndent.coerceAtMost(body.length))
    }
}

/** 路径太长时只保留尾部：优先「…/上一级/文件名」，放不下就「…/文件名」。 */

private fun tailPath(path: String, max: Int = 22): String {
    val p = path.trim()
    if (p.isEmpty()) return p
    if (p.length <= max) return p
    val parts = p.trimEnd('/').split('/').filter { it.isNotEmpty() }
    if (parts.isEmpty()) return p
    val name = parts.last()
    var tail = name
    if (parts.size >= 2) {
        val withParent = parts[parts.size - 2] + "/" + name
        if (withParent.length + 2 <= max) tail = withParent
    }
    return "…/" + tail
}

/** 精简模式的一行预览：取第一段非空文本，压掉换行和多余空格。 */

private fun compactPreview(text: String, limit: Int = 120): String =
    text.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }?.take(limit).orEmpty()

/** 从 diff 的 hunk 头取新文件的行号范围：`@@ -a,b +12,4 @@` → `L12–15`。 */

private fun diffLineRange(patch: String): String {
    val m = Regex("""(?m)^@@ -\d+(?:,\d+)? \+(\d+)(?:,(\d+))? @@""").find(patch) ?: return ""
    val start = m.groupValues[1].toIntOrNull() ?: return ""
    val len = m.groupValues[2].toIntOrNull() ?: 1
    return if (len <= 1) "L$start" else "L$start–${start + len - 1}"
}

/** 卡片条目：part + 它所属那一步的命中率（跨消息合并时每条消息不同）。 */

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ReasoningBlock(
    text: String,
    detail: String,
    live: Boolean = false,
    onOpenReasoning: (String) -> Unit = {},
    rate: Double? = null,
) {
    val context = LocalContext.current
    if (text.isBlank() && !live) return
    if (detail == "mini") {
        MosaicPartChip(
            MiuixIcons.Symbol.MemoryFunction,
            MiuixTheme.colorScheme.onSurfaceVariantSummary,
            rate = rate,
            shade = text.hashCode(),
            shareText = cardShareText("思考", output = text),
            shareName = "reasoning",
        ) { onOpenReasoning(text) }
        return
    }
    if (detail == "compact" || detail == "full" || detail == "expanded") {
        // 流式开始时（live）文字还没到也先占一张空白卡；已经落盘的空 part 不画卡
        CompactPartChip(
            MiuixIcons.Symbol.MemoryFunction,
            text.trim().take(1200),
            MiuixTheme.colorScheme.onSurfaceVariantSummary,
            rate = rate,
            previewLines = capsuleLines(detail),
            buildShareText = { cardShareText("思考", output = text) },
            shareName = "reasoning",
        ) { onOpenReasoning(text) }
    } else {
    Surface(
        color = MiuixTheme.colorScheme.secondaryContainer,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 2.dp)
            .clickableNoRipple { onOpenReasoning(text) },
    ) {
        Column(Modifier.padding(horizontal = 4.dp, vertical = 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Symbol(
                    MiuixIcons.Symbol.MemoryFunction,
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                    tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    "思考",
                    style = MiuixTheme.textStyles.body2,
                    fontWeight = FontWeight.Medium,
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    "${text.length} 字",
                    style = MiuixTheme.textStyles.footnote2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
                Spacer(Modifier.weight(1f))
                if (detail != "expanded") {
                    ActionChip("展开") { onOpenReasoning(text) }
                    Spacer(Modifier.width(4.dp))
                }
                ActionChip("复制") { copyToClipboard(context, text) }
            }
            // 卡片本身就是唯一容器：不再套一层深色背景 + padding
            LeftAccent(
                accent = MiuixTheme.colorScheme.primary.copy(alpha = 0.7f),
                modifier = Modifier.padding(top = 4.dp),
            ) {
                if (detail == "expanded") {
                    MarkdownText(
                        text,
                        Modifier.fillMaxWidth(),
                        compact = true,
                    )
                } else {
                    Text(
                        text,
                        style = MiuixTheme.textStyles.footnote2,
                        fontFamily = FontFamily.Monospace,
                        fontSize = AndrocTextSize.DetailMeta,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
    }
}

@Composable
internal fun ShellBlock(
    text: String,
    command: Boolean,
    maxLines: Int,
    onLines: ((Int) -> Unit)? = null,
) {
    val accent = if (command) Sky else MiuixTheme.colorScheme.outline
    val bg = if (command) Sky.copy(alpha = 0.10f) else MiuixTheme.colorScheme.secondaryContainer
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 4.dp)
            .height(androidx.compose.foundation.layout.IntrinsicSize.Min)
            .background(bg, RoundedCornerShape(6.dp)),
    ) {
        Box(
            Modifier
                .width(3.dp)
                .fillMaxHeight()
                .background(accent),
        )
        Text(
            text,
            style = MiuixTheme.textStyles.footnote2,
            fontFamily = FontFamily.Monospace,
            fontSize = AndrocTextSize.Detail, lineHeight = AndrocTextSize.DetailLineHeight,
            color = MiuixTheme.colorScheme.onSurface,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
            onTextLayout = { onLines?.invoke(it.lineCount) },
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
        )
    }
}

/** 点开子代理卡：能定位到子会话就进只读页，否则退回工具详情。 */

internal fun openSubagent(
    tool: Part.Tool,
    model: AppModel,
    session: com.a2heng.androc.ui.data.SessionInfo,
    context: android.content.Context,
    fallback: () -> Unit,
) {
    val kid = model.subagentSession(tool, session.id)
    if (kid != null) {
        SubagentActivity.start(context, kid.id, kid.shortTitle)
    } else {
        fallback()
    }
}

/**
 * 子代理任务卡：整宽（和压缩/报错同级），点开进入只读的子会话页。
 * 子会话不会出现在会话列表里（由 AppModel 过滤 parentID 非空的会话）。
 */

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun SubagentCard(
    part: Part.Tool,
    rate: Double?,
    onOpen: () -> Unit,
) {
    val running = part.status == "running"
    val failed = part.status == "error" || part.status == "failed"
    val statusColor = when {
        failed -> MiuixTheme.colorScheme.error
        running -> Sky
        else -> Accent
    }
    val statusText = when {
        failed -> "失败"
        running -> "运行中"
        part.status.isBlank() || part.status == "unknown" -> ""
        else -> "完成"
    }
    val haptics = LocalHapticFeedback.current
    val context = LocalContext.current
    val dark = MiuixTheme.colorScheme.background.luminanceIsDark()
    val rateTint = rate?.let { rateColor(it, dark) }
    val title = firstLineText(part.input).ifBlank { "子代理任务" }
    // 结果是子代理的最终回复：只取前几行当预览
    val preview = part.output.trim().lineSequence()
        .filter { it.isNotBlank() }
        .take(3)
        .joinToString("\n")
    Surface(
        color = MiuixTheme.colorScheme.secondaryContainer,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(
            1.dp,
            if (running) MiuixTheme.colorScheme.primary.copy(alpha = 0.65f)
            else MiuixTheme.colorScheme.outline,
        ),
        modifier = Modifier
            .fillMaxWidth()
            // 子代理卡要和「一整行工具卡」一样宽：不吃左右内边距，只在上下留一点缝隙
            .padding(vertical = 2.dp)
            .combinedClickable(
                onClick = onOpen,
                onLongClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    shareText(
                        context,
                        cardShareText(
                            "子代理",
                            part.status,
                            input = part.input,
                            output = part.output,
                        ),
                        "subagent",
                    )
                },
            ),
    ) {
        Row(Modifier.fillMaxSize()) {
            Column(
                Modifier
                    .weight(1f)
                    .padding(start = 8.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Symbol(
                        toolIcon(part.name),
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                        tint = if (failed) MiuixTheme.colorScheme.error
                        else if (running) MiuixTheme.colorScheme.primary
                        else MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        title,
                        style = MiuixTheme.textStyles.body1,
                        fontWeight = FontWeight.SemiBold,
                        color = MiuixTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (statusText.isNotBlank()) {
                        Spacer(Modifier.width(6.dp))
                        Text(
                            statusText,
                            style = MiuixTheme.textStyles.footnote2,
                            color = statusColor,
                        )
                    }
                    Spacer(Modifier.width(2.dp))
                    Symbol(
                        MiuixIcons.Symbol.ChevronForward,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
                if (preview.isNotBlank()) {
                    Spacer(Modifier.height(3.dp))
                    Text(
                        preview,
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            // 命中率：右侧贴边色条（和胶囊一致）
            if (rateTint != null) {
                Box(Modifier.width(3.dp).fillMaxHeight().background(rateTint))
            }
        }
    }
}

@Composable
internal fun ToolBlock(
    part: Part.Tool,
    detail: String,
    onOpen: (Part.Tool) -> Unit,
    rate: Double? = null,
    baseDir: String = "",
    onBackground: () -> Unit = {},
    onOpenFile: ((String) -> Unit)? = null,
    model: AppModel,
) {
    val context = LocalContext.current
    val hasDiff = part.diff.isNotBlank()
    val cleanPatch = if (hasDiff) cleanDiff(part.diff) else ""
    val nameLower = part.name.lowercase()
    val isShellTool = nameLower in ShellTools
    val backgroundShellID = if (isShellTool && part.isBackgroundShell) part.shellID else null
    val backgroundState = backgroundShellID?.let { model.backgroundShellStates[it] }
    if (backgroundShellID != null) {
        LaunchedEffect(backgroundShellID) { model.watchBackgroundShell(backgroundShellID) }
    }
    val backgroundDone = backgroundShellID != null && backgroundState?.done == true
    val backgroundRunning = backgroundShellID != null && !backgroundDone
    // 后台 shell 的输出只取真实命令输出；工具结果里的 "Command moved to the background…" 只是提示，不展示。
    val shownOutput = if (backgroundShellID != null) {
        backgroundState?.output?.trim().orEmpty()
    } else {
        part.output.trim()
    }
    // 图标颜色：普通工具/思考统一用中性灰，运行中的 shell 主题色，错误红
    val iconTint = when {
        part.status == "error" || part.status == "failed" -> MiuixTheme.colorScheme.error
        isShellTool && part.status == "running" ->
            MiuixTheme.colorScheme.primary
        else -> MiuixTheme.colorScheme.onSurfaceVariantSummary
    }
    val runningShell = isShellTool && part.status == "running"
    var backgrounded by remember(part.toolID) { mutableStateOf(false) }
    var confirmBackground by remember(part.toolID) { mutableStateOf(false) }
    if (confirmBackground) {
        AppDialog(
            onDismissRequest = { confirmBackground = false },
            title = {
                Text(
                    "置于后台",
                    style = MiuixTheme.textStyles.title4,
                    fontWeight = FontWeight.SemiBold,
                )
            },
            text = {
                Text(
                    "这条命令还在运行。置于后台后会继续执行，可以在聊天卡片或后台 shell 胶囊里查看输出，不会停止命令。",
                    style = MiuixTheme.textStyles.footnote1,
                )
            },
            confirmButton = {
                top.yukonga.miuix.kmp.basic.Button(
                    onClick = {
                        confirmBackground = false
                        backgrounded = true
                        onBackground()
                    },
                    modifier = Modifier,
                    enabled = true,
                    colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.buttonColors(
                        contentColor = MiuixTheme.colorScheme.primary,
                    ),
                ) {
                    top.yukonga.miuix.kmp.basic.Text(
                        text = "置于后台",
                        style = MiuixTheme.textStyles.button,
                    )
                }
            },
            dismissButton = {
                top.yukonga.miuix.kmp.basic.Button(
                    onClick = { confirmBackground = false },
                    modifier = Modifier,
                    enabled = true,
                    colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.buttonColors(),
                ) {
                    top.yukonga.miuix.kmp.basic.Text(
                        text = "取消",
                        style = MiuixTheme.textStyles.button,
                    )
                }
            },
        )
    }
    val isEditTool = part.name in EditTools
    val isWriteTool = part.name == "write"
    val isReadTool = nameLower == "read"
    val inputPath = if (isReadTool || isEditTool || isWriteTool) firstLineText(part.input) else ""
    val addLines = if (isEditTool) cleanPatch.lineSequence().count { it.startsWith("+") } else 0
    val delLines = if (isEditTool) cleanPatch.lineSequence().count { it.startsWith("-") } else 0
    val readBody = if (isReadTool) part.output.substringAfter('\n', part.output) else ""

    if (detail == "mini") {
        val mosaicActionColor = when {
            runningShell -> MiuixTheme.colorScheme.primary
            backgroundShellID == null -> null
            backgroundDone -> AndrocColor.StatusSuccess
            else -> AndrocColor.StatusWarning
        }
        MosaicPartChip(
            toolIcon(part.name),
            iconTint,
            rate = rate,
            highlight = runningShell,
            image = part.images.firstOrNull(),
            actionColor = mosaicActionColor,
            shade = part.toolID.hashCode(),
            shareText = cardShareText(
                toolDisplayName(part.name),
                part.status,
                input = part.input,
                diff = if (hasDiff) cleanPatch.ifBlank { part.diff } else null,
                output = shownOutput.ifBlank { part.output },
            ),
            shareName = if (part.images.isNotEmpty()) "image" else part.name.ifBlank { "tool" },
        ) { onOpen(part) }
        return
    }
    if (detail == "compact" || detail == "full" || detail == "expanded") {
        // 第一行：名称 + 关键参数；小 1 行预览，中/大 3 行预览（合计四行）
        val preview = (when {
            isShellTool -> shownOutput
            isEditTool -> cleanPatch.lineSequence()
                .filter { it.startsWith("+") || it.startsWith("-") }
                .joinToString("\n")
            isWriteTool -> part.payload.trim()
            isReadTool -> readBody.trim()
            else -> part.output.trim()
        }).take(1200)
        // 读到图片：卡片里直接显示缩略图，点图看大图；中/大在顶部加图片路径
        if (part.images.isNotEmpty()) {
            val total = capsuleLines(detail)
            val withHead = detail != "compact"
            CompactPartChip(
                MiuixIcons.Symbol.Image,
                preview,
                iconTint,
                rate = rate,
                previewLines = (total - if (withHead) 1 else 0).coerceAtLeast(1),
                head = if (withHead) tailPath(inputPath.ifBlank { firstLineText(part.input) }) else "",
                headLines = if (withHead) 1 else 0,
                image = part.images.first(),
                buildShareText = {
                    cardShareText(toolDisplayName(part.name), part.status, input = part.input, output = part.output)
                },
                shareName = "image",
            ) { onOpen(part) }
        } else if (isShellTool) {
        // 跑着的 shell：明显的主题色高亮；已完成/其它工具恢复常态色
            // 小 1+1，中 2+3，大 2+5（命令行 + 输出行）
            val (headLines, outLines) = when (detail) {
                "compact" -> 1 to 1
                "full" -> 2 to 3
                else -> 2 to 5
            }
            // 第一行就是命令行本身；**内容没到就什么都不显示**，不要拿工具名兜底
            // （之前会先闪一下 "shell" 再被真实命令顶掉）
            val shellHead = part.input.trim().take(600)
            val backgroundLabel = when {
                backgroundShellID == null -> null
                backgroundDone -> "后台完成"
                backgroundRunning -> "后台运行"
                else -> null
            }
            val shellActionLabel = when {
                runningShell -> "正在运行"
                else -> backgroundLabel
            }
            val shellAction = if (runningShell) ({ confirmBackground = true }) else null
            val shellActionColor = when {
                backgroundShellID == null -> null
                backgroundDone -> AndrocColor.StatusSuccess
                else -> AndrocColor.StatusWarning
            }
            val shellActionContentColor = when {
                backgroundShellID == null -> null
                else -> AndrocColor.OnStatusBadge
            }
            val shellActionBorder: BorderStroke? = null
            val shellShareStatus = if (backgroundLabel != null) backgroundLabel else part.status
            CompactPartChip(
                toolIcon(part.name),
                preview,
                iconTint,
                rate = rate,
                highlight = runningShell,
                previewLines = outLines,
                head = shellHead,
                headLines = headLines,
                actionLabel = shellActionLabel,
                onAction = shellAction,
                actionColor = shellActionColor,
                actionContentColor = shellActionContentColor,
                actionBorder = shellActionBorder,
                buildShareText = { cardShareText(part.name, shellShareStatus, input = part.input, output = shownOutput) },
                shareName = "shell",
            ) { onOpen(part) }
        } else if (isEditTool) {
            // edit：第一行文件名，第二行加减行数，横线之后全是 diff
            val total = capsuleLines(detail)
            val headLines = if (detail == "compact") 1 else 2
            CompactPartChip(
                toolIcon(part.name),
                preview,
                iconTint,
                rate = rate,
                previewLines = (total - headLines).coerceAtLeast(1),
                head = if (headLines == 2) {
                    tailPath(inputPath) + "\n+$addLines −$delLines"
                } else {
                    tailPath(inputPath)
                },
                headLines = headLines,
                diff = true,
                buildShareText = {
                    cardShareText(part.name, part.status, input = inputPath, diff = cleanPatch.ifBlank { part.diff })
                },
                shareName = "edit",
            ) { onOpen(part) }
        } else if (isWriteTool) {
            // write：上面一行是尾部文件名（…/上一级/文件），下面接内容
            val total = capsuleLines(detail)
            CompactPartChip(
                toolIcon(part.name),
                preview,
                iconTint,
                rate = rate,
                previewLines = (total - 1).coerceAtLeast(1),
                // 第一行是完整路径，而不是只留尾部
                head = inputPath,
                headLines = 1,
                buildShareText = {
                    cardShareText("write", part.status, input = inputPath, output = part.payload.ifBlank { part.output })
                },
                shareName = "write",
            ) { onOpen(part) }
        } else {
            CompactPartChip(
                toolIcon(part.name),
                preview,
                iconTint,
                rate = rate,
                previewLines = capsuleLines(detail),
                buildShareText = { cardShareText(part.name, part.status, input = part.input, output = part.output) },
                shareName = part.name.ifBlank { "tool" },
            ) { onOpen(part) }
        }
        return
    }

    // 只有下面的详情布局才需要这些统计和副标题。
    var shellCmdLines by remember(part.toolID) { mutableStateOf(2) }
    val hasOutput = shownOutput.isNotBlank()
    val hasImages = part.images.isNotEmpty()
    val hasError = part.error.isNotBlank()
    val statusColor = when (part.status) {
        "completed", "success" -> Accent
        "error", "failed" -> MiuixTheme.colorScheme.error
        "running" -> Sky
        else -> MiuixTheme.colorScheme.onSurfaceVariantSummary
    }
    val relPath = shortToolPath(inputPath, baseDir)
    val readRange = if (isReadTool) {
        Regex("""lines? (\d+)[-–](\d+)""").find(part.output)?.let { "L${it.groupValues[1]}–${it.groupValues[2]}" }
    } else null
    val writeLineCount = if (isWriteTool) part.payload.lineSequence().count() else 0
    val isExpanded = detail == "expanded"
    val displayName = toolDisplayName(part.name)
    val subtitle = when {
        isReadTool -> listOfNotNull(relPath.ifBlank { null }, readRange).joinToString(" · ")
        isWriteTool -> listOfNotNull(relPath.ifBlank { null }, "${writeLineCount} 行").joinToString(" · ")
        isEditTool -> listOfNotNull(
            relPath.ifBlank { null },
            if (addLines + delLines > 0) "+$addLines −$delLines" else null,
        ).joinToString(" · ")
        else -> ""
    }
    Surface(
        color = MiuixTheme.colorScheme.secondaryContainer,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 2.dp)
            .clickableNoRipple { onOpen(part) },
    ) {
        Column(Modifier.padding(horizontal = 4.dp, vertical = 4.dp)) {
            val summary = part.input.lineSequence().firstOrNull()?.take(140).orEmpty()
            val extra = when {
                hasImages -> "图片"
                hasDiff -> "diff"
                part.payload.isNotBlank() -> "内容"
                hasOutput -> "输出"
                hasError -> "错误"
                else -> ""
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Symbol(toolIcon(part.name), contentDescription = null, modifier = Modifier.size(15.dp), tint = statusColor)
                Spacer(Modifier.width(6.dp))
                Text(part.name, style = MiuixTheme.textStyles.body2, fontWeight = FontWeight.Medium)
                Spacer(Modifier.width(6.dp))
                Text(
                    summary,
                    style = MiuixTheme.textStyles.footnote2,
                    fontFamily = FontFamily.Monospace,
                    fontSize = AndrocTextSize.DetailMeta,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.8f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (runningShell && !backgrounded) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "正在运行",
                        style = MiuixTheme.textStyles.footnote2,
                        fontWeight = FontWeight.SemiBold,
                        color = MiuixTheme.colorScheme.primary,
                        modifier = Modifier
                            .clickableNoRipple { confirmBackground = true }
                            .padding(horizontal = 4.dp, vertical = 2.dp),
                    )
                } else if (backgroundShellID != null) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        if (backgroundDone) "后台完成" else "后台运行",
                        style = MiuixTheme.textStyles.footnote2,
                        fontWeight = FontWeight.SemiBold,
                        color = if (backgroundDone) AndrocColor.StatusSuccess else AndrocColor.StatusWarning,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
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
                        modifier = Modifier.width(48.dp),
                    )
                } else if (extra.isNotEmpty()) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        extra,
                        style = MiuixTheme.textStyles.footnote2,
                        color = statusColor.copy(alpha = 0.9f),
                        textAlign = TextAlign.End,
                        maxLines = 1,
                        modifier = Modifier.width(48.dp),
                    )
                }
                Spacer(Modifier.width(4.dp))
                ActionChip("复制") { copyToClipboard(context, toolCopyText(part, shownOutput)) }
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
                    else MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .padding(top = 2.dp)
                        .then(
                            if (canOpenFile) Modifier.clickableNoRipple { onOpenFile!!(inputPath) }
                            else Modifier,
                        ),
                )
            }

            if (isShellTool) {
                if (part.input.isNotBlank()) {
                    ShellBlock(
                        part.input.take(4000),
                        command = true,
                        maxLines = if (isExpanded) Int.MAX_VALUE else 2,
                        onLines = { if (!isExpanded) shellCmdLines = it.coerceIn(1, 2) },
                    )
                }
                if (hasOutput) {
                    LeftAccent(
                        accent = Sky,
                        modifier = Modifier.padding(top = 4.dp),
                    ) {
                        if (isExpanded) {
                            Text(
                                shownOutput.takeLast(30000),
                                style = MiuixTheme.textStyles.footnote2,
                                fontFamily = FontFamily.Monospace,
                                fontSize = AndrocTextSize.Detail, lineHeight = AndrocTextSize.DetailLineHeight,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        } else {
                            Text(
                                shownOutput.takeLast(12000),
                                style = MiuixTheme.textStyles.footnote2,
                                fontFamily = FontFamily.Monospace,
                                fontSize = AndrocTextSize.Detail, lineHeight = AndrocTextSize.DetailLineHeight,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                maxLines = if (part.input.isBlank()) 4 else (4 - shellCmdLines).coerceIn(1, 3),
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            } else {
                if (!isReadTool && !isEditTool && !isWriteTool && part.input.isNotBlank()) {
                    Text(
                        part.input.lineSequence().firstOrNull()?.take(220) ?: "",
                        style = MiuixTheme.textStyles.footnote2,
                        fontFamily = FontFamily.Monospace,
                        fontSize = AndrocTextSize.DetailMeta,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 3.dp),
                    )
                }
                if (isReadTool && readBody.isNotBlank()) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp)
                            .background(
                                MiuixTheme.colorScheme.secondaryContainer,
                                RoundedCornerShape(6.dp),
                            )
                            .padding(6.dp),
                    ) {
                        if (isExpanded) {
                            Text(
                                readBody.take(30000),
                                style = MiuixTheme.textStyles.footnote2,
                                fontFamily = FontFamily.Monospace,
                                fontSize = AndrocTextSize.Detail, lineHeight = AndrocTextSize.DetailLineHeight,
                                color = MiuixTheme.colorScheme.onSurface,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        } else {
                            Text(
                                readBody.take(20000),
                                style = MiuixTheme.textStyles.footnote2,
                                fontFamily = FontFamily.Monospace,
                                fontSize = AndrocTextSize.Detail, lineHeight = AndrocTextSize.DetailLineHeight,
                                color = MiuixTheme.colorScheme.onSurface,
                                maxLines = 4,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
                if (hasImages) {
                    DataUriImageStrip(
                        part.images,
                        104.dp,
                        "工具图片",
                        Modifier.fillMaxWidth().padding(top = 4.dp),
                    )
                }
                if (hasDiff) {
                    if (isExpanded) {
                        DiffView(cleanPatch)
                    } else {
                        // 和其它工具一致：适中模式统一预览 4 行；点击整张卡片看完整 diff。
                        DiffView(cleanPatch, maxLines = 4)
                    }
                }
                if (isWriteTool && part.payload.isNotBlank()) {
                    if (isExpanded) {
                        Text(
                            part.payload.take(30000),
                            style = MiuixTheme.textStyles.footnote2,
                            fontFamily = FontFamily.Monospace,
                            fontSize = AndrocTextSize.Detail, lineHeight = AndrocTextSize.DetailLineHeight,
                            color = MiuixTheme.colorScheme.onSurface,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 5.dp)
                                .background(
                                    MiuixTheme.colorScheme.secondaryContainer,
                                    RoundedCornerShape(6.dp),
                                )
                                .padding(6.dp),
                        )
                    } else {
                        Text(
                            part.payload.take(12000),
                            style = MiuixTheme.textStyles.footnote2,
                            fontFamily = FontFamily.Monospace,
                            fontSize = AndrocTextSize.Detail, lineHeight = AndrocTextSize.DetailLineHeight,
                            color = MiuixTheme.colorScheme.onSurface,
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 5.dp)
                                .background(
                                    MiuixTheme.colorScheme.secondaryContainer,
                                    RoundedCornerShape(6.dp),
                                )
                                .padding(8.dp),
                        )
                    }
                }
                if (hasOutput && !isWriteTool && !isReadTool && (!isEditTool || !hasDiff)) {
                    if (isExpanded) {
                        Text(
                            part.output.takeLast(30000),
                            style = MiuixTheme.textStyles.footnote2,
                            fontFamily = FontFamily.Monospace,
                            fontSize = AndrocTextSize.Detail, lineHeight = AndrocTextSize.DetailLineHeight,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            modifier = Modifier.fillMaxWidth().padding(top = 5.dp),
                        )
                    } else {
                        Text(
                            part.output.takeLast(12000),
                            style = MiuixTheme.textStyles.footnote2,
                            fontFamily = FontFamily.Monospace,
                            fontSize = AndrocTextSize.Detail, lineHeight = AndrocTextSize.DetailLineHeight,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth().padding(top = 5.dp),
                        )
                    }
                }
            }
            if (hasError) {
                Text(
                    part.error,
                    style = MiuixTheme.textStyles.footnote2,
                    fontSize = AndrocTextSize.Detail,
                    lineHeight = AndrocTextSize.DetailLineHeight,
                    color = MiuixTheme.colorScheme.error,
                    modifier = Modifier.padding(top = 5.dp),
                )
            }
        }
    }
}

internal fun isSubagentTool(name: String): Boolean = name.lowercase() in SubagentTools

internal fun toolDisplayName(name: String): String = when (name.lowercase()) {
    "read" -> "读取"
    "write" -> "写入"
    "edit", "patch", "multiedit" -> "编辑"
    "shell", "bash", "sh" -> "命令"
    "grep", "search" -> "搜索"
    "glob" -> "查找文件"
    "webfetch", "fetch" -> "抓取网页"
    "websearch" -> "网页搜索"
    "task", "subagent" -> "子任务"
    else -> name
}

/** 去掉 patch 自带的文件头（Index/====/---/+++），路径已经在卡片副标题里显示一次了。 */

internal fun cleanDiff(diff: String): String =
    diff.lineSequence()
        .filterNot { line ->
            line.startsWith("Index: ") ||
                line.startsWith("diff --git ") ||
                line.startsWith("--- ") ||
                line.startsWith("+++ ") ||
                (line.isNotEmpty() && line.all { it == '=' })
        }
        .joinToString("\n")
        .trim()

internal fun firstLineText(text: String): String =
    text.lineSequence().firstOrNull()?.trim().orEmpty()

internal fun shortToolPath(path: String, baseDir: String): String {
    val p = path.trim()
    if (p.isEmpty()) return ""
    val base = baseDir.trimEnd('/')
    if (base.isNotEmpty() && p.startsWith("$base/")) return p.removePrefix("$base/")
    val parts = p.trim('/').split('/').filter { it.isNotEmpty() }
    return when {
        parts.size <= 2 -> p
        else -> "…/" + parts.takeLast(2).joinToString("/")
    }
}
