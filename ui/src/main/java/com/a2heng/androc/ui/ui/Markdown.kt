package com.a2heng.androc.ui.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.basic.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkInteractionListener
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.a2heng.androc.ui.data.AppModel
import com.a2heng.androc.ui.data.collapseFsPath
import com.a2heng.androc.ui.data.isAbsolutePath
import com.a2heng.androc.ui.data.joinPath
import com.a2heng.androc.ui.data.normPath
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.ChevronForward
import top.yukonga.miuix.kmp.icon.symbol.File
import top.yukonga.miuix.kmp.icon.symbol.Image as MiuixImageIcon
import top.yukonga.miuix.kmp.icon.symbol.Music1
import top.yukonga.miuix.kmp.icon.symbol.Video
import top.yukonga.miuix.kmp.symbol.Symbol

// ---------------------------------------------------------------------------
// 一个够用的 Markdown 渲染器（不引第三方库）：
//   · 围栏代码块 ```lang ... ``` 单独成块，等宽 + 可横向滚动
//   · 行内 `code` / **粗体** / *斜体* / [链接](url) / # 标题
//   · 其余按纯文本渲染，保留换行
// ---------------------------------------------------------------------------

private sealed interface Block {
    data class Text(val text: String) : Block
    data class Code(val lang: String, val code: String) : Block
}

private sealed interface Line {
    data class Heading(val level: Int, val text: String) : Line
    data class Quote(val text: String) : Line
    data class ListItem(val indent: Int, val marker: String, val text: String) : Line
    data class Para(val text: String) : Line
    data class Table(
        val headers: List<String>,
        val rows: List<List<String>>,
        val aligns: List<Int>,
    ) : Line

    /** 独占一行的图片：![alt](src) —— 渲染成可点开缩放的卡片。 */
    data class Image(val alt: String, val src: String) : Line

    /** 独占一行的媒体/文件路径：渲染成可直接点击打开的统一媒体卡片。 */
    data class MediaLink(val path: String) : Line
    data object Rule : Line
    data object Gap : Line
}

private val headingRe = Regex("^(#{1,6})\\s+(.*)$")
private val quoteRe = Regex("^\\s*>\\s?(.*)$")
private val listRe = Regex("^(\\s*)([-*+]|\\d+[.)])\\s+(.*)$")
private val ruleRe = Regex("^\\s*(---+|\\*\\*\\*+|___+)\\s*$")

/** 整行只有一张图（允许 alt 为空、允许 title）。 */
private val imageLineRe = Regex("""^\s*!\[([^\]]*)\]\(\s*([^)\s]+)(?:\s+"[^"]*")?\s*\)\s*$""")

private fun splitRow(line: String): List<String> =
    line.trim().trim('|').split('|').map { it.trim() }

private fun isTableSeparator(line: String): Boolean {
    val t = line.trim()
    if (!t.contains('-')) return false
    val cells = t.trim('|').split('|')
    return cells.isNotEmpty() && cells.all { Regex("^:?-{2,}:?$").matches(it.trim()) }
}

private fun tableAligns(line: String): List<Int> =
    splitRow(line).map { cell ->
        when {
            cell.startsWith(":") && cell.endsWith(":") -> 0
            cell.endsWith(":") -> 1
            else -> -1
        }
    }

/** 仅跳过确定是单段普通文字的解析。链接、媒体扩展名、行内标记和块标记都交回完整解析器。 */
internal fun plainMarkdownParagraph(text: String): String? {
    if ('\n' in text || '\r' in text || '`' in text || '*' in text || '[' in text || '~' in text || '.' in text) return null
    val first = text.firstOrNull { !it.isWhitespace() } ?: return null
    // 数字开头可能是 1) 列表。保留原有的行首缩进和 trimEnd 规则。
    if (first.isDigit() || first in "#>+-_") return null
    return text.trimEnd()
}

private fun parseLines(text: String): List<Line> {
    val lines = text.split('\n')
    val out = mutableListOf<Line>()
    val para = mutableListOf<String>()
    fun flush() {
        if (para.isNotEmpty()) {
            out += Line.Para(para.joinToString("\n"))
            para.clear()
        }
    }
    var i = 0
    while (i < lines.size) {
        val line = lines[i].trimEnd()
        // 竖线表格：| a | b | + | --- | --- |
        if (line.trimStart().startsWith("|") && i + 1 < lines.size && isTableSeparator(lines[i + 1])) {
            flush()
            val headers = splitRow(line)
            val aligns = tableAligns(lines[i + 1])
            i += 2
            val rows = mutableListOf<List<String>>()
            while (i < lines.size && lines[i].trimStart().startsWith("|")) {
                rows += splitRow(lines[i])
                i++
            }
            out += Line.Table(headers, rows, aligns)
            continue
        }
        val h = headingRe.find(line)
        if (h != null) {
            flush()
            out += Line.Heading(h.groupValues[1].length, h.groupValues[2].trim())
            i++
            continue
        }
        if (line.isBlank()) {
            flush()
            out += Line.Gap
            i++
            continue
        }
        if (ruleRe.matches(line)) {
            flush()
            out += Line.Rule
            i++
            continue
        }
        val q = quoteRe.find(line)
        if (q != null) {
            flush()
            // 连续的 > 行合成一段，左边那根竖线才是一整条
            val quoted = StringBuilder(q.groupValues[1])
            i++
            while (i < lines.size) {
                val next = quoteRe.find(lines[i].trimEnd()) ?: break
                quoted.append('\n').append(next.groupValues[1])
                i++
            }
            out += Line.Quote(quoted.toString())
            continue
        }
        val l = listRe.find(line)
        if (l != null) {
            flush()
            val indent = l.groupValues[1].length / 2
            val body = l.groupValues[3]
            // 任务列表：- [ ] / - [x] → ☐ / ☑
            val task = when {
                body.startsWith("[ ]") -> "☐" to body.removePrefix("[ ]").trimStart()
                body.startsWith("[x]") || body.startsWith("[X]") ->
                    "☑" to body.substring(3).trimStart()
                else -> null
            }
            out += if (task != null) {
                Line.ListItem(indent, task.first, task.second)
            } else {
                Line.ListItem(indent, l.groupValues[2], body)
            }
            i++
            continue
        }
        val img = imageLineRe.find(line)
        if (img != null) {
            flush()
            out += Line.Image(img.groupValues[1].trim(), img.groupValues[2].trim())
            i++
            continue
        }
        val media = parseMediaLinkLine(line)
        if (media != null) {
            flush()
            out += Line.MediaLink(media)
            i++
            continue
        }
        para += line
        i++
    }
    flush()
    return out
}

private fun splitBlocks(source: String): List<Block> {
    val blocks = mutableListOf<Block>()
    val buffer = StringBuilder()
    var code: StringBuilder? = null
    var lang = ""

    fun flushText() {
        val t = buffer.toString().trim('\n')
        if (t.isNotBlank()) blocks += Block.Text(t)
        buffer.clear()
    }

    for (line in source.split('\n')) {
        val fence = line.trimStart()
        if (fence.startsWith("```")) {
            if (code == null) {
                flushText()
                code = StringBuilder()
                lang = fence.removePrefix("```").trim()
            } else {
                blocks += Block.Code(lang, code.toString().trimEnd('\n'))
                code = null
                lang = ""
            }
            continue
        }
        if (code != null) {
            code.append(line).append('\n')
        } else {
            buffer.append(line).append('\n')
        }
    }
    if (code != null) {
        // 没闭合的代码块也按代码显示，总比吞掉好
        blocks += Block.Code(lang, code.toString().trimEnd('\n'))
    } else {
        flushText()
    }
    return blocks
}

private val inlinePattern = Regex(
    "(`[^`\\n]+`)|(\\*\\*[^*\\n]+\\*\\*)|(~~[^~\\n]+~~)|(\\*[^*\\n]+\\*)|(!?\\[[^\\]\\n]*\\]\\([^)\\n]+\\))",
)

private val HTTP_LINK_RE = Regex("""^https?://""", RegexOption.IGNORE_CASE)

/** 官方对齐：行内代码路径只有检查函数确认文件存在后才显示为可点链接。 */
val LocalMarkdownPathChecker = compositionLocalOf<(suspend (List<String>) -> Set<String>)?> { null }

private fun isHttpLink(href: String): Boolean = HTTP_LINK_RE.containsMatchIn(href)

/** 显式 Markdown 链接的 href 分类（对齐官方 links::classify）：非协议/非 # 的 href 都按文件链接尝试。 */
private fun isLikelyFileHref(href: String): Boolean {
    val s = href.trim()
    if (s.isEmpty()) return false
    if (s.startsWith("#")) return false
    if (isHttpLink(s)) return false
    if (s.startsWith("mailto:", ignoreCase = true) || s.startsWith("tel:", ignoreCase = true)) return false
    // 网络共享路径（UNC）官方直接拒绝
    if (s.startsWith("\\\\") || s.startsWith("//")) return false
    val scheme = Regex("""^[A-Za-z][A-Za-z0-9+.-]*://""")
    if (scheme.containsMatchIn(s) && !s.startsWith("file://", ignoreCase = true)) return false
    return true
}

private fun inline(
    text: String,
    code: Color,
    link: Color,
    onOpenPath: ((String) -> Unit)? = null,
    verifiedInline: Set<String> = emptySet(),
): AnnotatedString = buildAnnotatedString {
    var cursor = 0
    val linkStyle = SpanStyle(color = link, textDecoration = TextDecoration.Underline)
    for (match in inlinePattern.findAll(text)) {
        if (match.range.first > cursor) {
            appendPlainWithMediaPaths(text.substring(cursor, match.range.first), linkStyle, onOpenPath, verifiedInline)
        }
        val token = match.value
        when {
            token.startsWith("`") -> {
                val content = token.substring(1, token.length - 1)
                val codeStyle = SpanStyle(
                    fontFamily = FontFamily.Monospace,
                    color = code,
                    background = code.copy(alpha = 0.12f),
                )
                val trimmed = content.trim()
                val path = if (onOpenPath != null && trimmed in verifiedInline && readsAsPath(trimmed)) {
                    stripPathLineSuffix(trimmed)
                } else {
                    null
                }
                if (path != null && onOpenPath != null) {
                    val linkCodeStyle = SpanStyle(color = code, textDecoration = TextDecoration.Underline)
                    withLink(clickableFileLink(path, linkCodeStyle, onOpenPath)) {
                        withStyle(codeStyle) { append(content) }
                    }
                } else {
                    withStyle(codeStyle) { append(content) }
                }
            }
            token.startsWith("**") -> {
                withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                    appendPlainWithMediaPaths(token.substring(2, token.length - 2), linkStyle, onOpenPath, verifiedInline)
                }
            }
            token.startsWith("~~") -> {
                withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) {
                    appendPlainWithMediaPaths(token.substring(2, token.length - 2), linkStyle, onOpenPath, verifiedInline)
                }
            }
            token.startsWith("*") -> {
                withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                    appendPlainWithMediaPaths(token.substring(1, token.length - 1), linkStyle, onOpenPath, verifiedInline)
                }
            }
            token.startsWith("![") -> {
                // 图片：显示 [图片: alt]，href 若是文件可点击
                val alt = token.substringAfter("![").substringBefore("]")
                val href = token.substringAfter("](").substringBeforeLast(")")
                val label = if (alt.isBlank()) "[图片]" else "[图片: $alt]"
                appendLinked(label, href, linkStyle, onOpenPath)
            }
            token.startsWith("[") -> {
                val label = token.substringAfter('[').substringBefore(']')
                val href = token.substringAfter("](").substringBeforeLast(")")
                appendLinked(label, href, linkStyle, onOpenPath)
            }
            else -> append(token)
        }
        cursor = match.range.last + 1
    }
    if (cursor < text.length) {
        appendPlainWithMediaPaths(text.substring(cursor), linkStyle, onOpenPath, verifiedInline)
    }
}

/**
 * 官方对齐：普通正文不再把所有裸路径做成链接，只把经过存在性校验的已知媒体路径
 * （音频/视频/图片，如 opus/mp4/png）显示为可点击，对应官方媒体识别范围。
 */
private fun AnnotatedString.Builder.appendPlainWithMediaPaths(
    text: String,
    linkStyle: SpanStyle,
    onOpenPath: ((String) -> Unit)?,
    verifiedMedia: Set<String>,
) {
    if (text.isEmpty()) return
    if (onOpenPath == null || verifiedMedia.isEmpty()) {
        append(text)
        return
    }
    val matches = filePathMatches(text)
    if (matches.isEmpty()) {
        append(text)
        return
    }
    var cursor = 0
    for (m in matches) {
        if (m.range.first > cursor) append(text.substring(cursor, m.range.first))
        val raw = text.substring(m.range.first, m.range.last + 1)
        val href = cleanMatch(raw)
        val before = text.getOrNull(m.range.first - 1)
        if (href.isBlank() || !looksLikeMediaPath(href) || href !in verifiedMedia ||
            before == '@' || before == '-') {
            append(raw)
        } else {
            withLink(clickableFileLink(href, linkStyle, onOpenPath)) { append(raw) }
        }
        cursor = m.range.last + 1
    }
    if (cursor < text.length) append(text.substring(cursor))
}

private fun clickableFileLink(
    href: String,
    style: SpanStyle,
    onOpenPath: (String) -> Unit,
): LinkAnnotation.Clickable = LinkAnnotation.Clickable(
    tag = href,
    styles = TextLinkStyles(style = style),
    linkInteractionListener = object : LinkInteractionListener {
        override fun onClick(link: LinkAnnotation) {
            onOpenPath(href)
        }
    },
)

private fun AnnotatedString.Builder.appendLinked(
    label: String,
    href: String,
    linkStyle: SpanStyle,
    onOpenPath: ((String) -> Unit)?,
) {
    if (href.isBlank()) {
        append(label)
        return
    }
    when {
        isHttpLink(href) -> {
            val ann = LinkAnnotation.Url(
                href,
                TextLinkStyles(style = linkStyle),
            )
            withLink(ann) { append(label) }
        }
        isLikelyFileHref(href) && onOpenPath != null -> {
            withLink(clickableFileLink(href, linkStyle, onOpenPath)) { append(label) }
        }
        isLikelyFileHref(href) -> {
            // 没有回调时也保留样式，至少可见
            withStyle(linkStyle) { append(label) }
        }
        else -> withStyle(linkStyle) { append(label) }
    }
}

private fun inlinePlain(text: String): String = text
    .replace("`", "")
    .replace("**", "")
    .replace("*", "")

private fun estimateColWidth(texts: List<String>, compact: Boolean): androidx.compose.ui.unit.Dp {
    // 粗略估算：ASCII 按 1，CJK/全角按 2，避免中文表格被压成细条
    val maxUnits = texts.maxOfOrNull { s ->
        s.sumOf { ch ->
            when {
                ch.code in 0x2E80..0x9FFF || ch.code in 0xFF00..0xFFEF || ch.code in 0x3000..0x303F -> 2
                else -> 1
            } as Int
        }
    } ?: 0
    val unit = if (compact) 5 else 6
    val min = if (compact) 56 else 72
    val max = if (compact) 320 else 420
    return (maxUnits * unit).coerceIn(min, max).dp
}

@Composable
private fun MarkdownTable(
    line: Line.Table,
    codeColor: Color,
    linkColor: Color,
    compact: Boolean,
    onOpenPath: ((String) -> Unit)?,
    verifiedInline: Set<String>,
) {
    val colCount = line.headers.size.coerceAtLeast(1)
    val widths = (0 until colCount).map { c ->
        estimateColWidth(
            listOf(line.headers.getOrElse(c) { "" }) + line.rows.map { it.getOrElse(c) { "" } },
            compact,
        )
    }
    // 网格线统一 1dp：以前每个格子自己画 0.5dp 边框，相邻两边叠成 1dp、
    // 靠外一侧只有 0.5dp，接缝粗细不齐才是表头错位的根源。
    // 表格边框：浅色用灰 #9E9E9E / 65%，深色用 #BDBDBD / 45%；不用纯黑/纯白。
    val grid = if (MiuixTheme.colorScheme.background.luminanceIsDark()) {
        Color(0xFFBDBDBD).copy(alpha = 0.45f)
    } else {
        Color(0xFF9E9E9E).copy(alpha = 0.65f)
    }
    val headerBg = MiuixTheme.colorScheme.secondaryContainerVariant
    val stripeBg = MiuixTheme.colorScheme.secondaryContainer
    val padH = if (compact) 6.dp else 8.dp
    val padV = if (compact) 4.dp else 6.dp
    val fontSize = AndrocTextSize.Detail
    Box(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp)
            .border(1.dp, grid, RoundedCornerShape(8.dp))
            .clip(RoundedCornerShape(8.dp)),
    ) {
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            Column {
                TableRow(
                    cells = line.headers,
                    widths = widths,
                    aligns = line.aligns,
                    fontSize = fontSize,
                    padH = padH,
                    padV = padV,
                    header = true,
                    bg = headerBg,
                    grid = grid,
                    codeColor = codeColor,
                    linkColor = linkColor,
                    onOpenPath = onOpenPath,
                    verifiedInline = verifiedInline,
                    dividerAbove = false,
                )
                if (line.rows.isEmpty()) {
                    TableRow(
                        cells = List(colCount) { "" },
                        widths = widths,
                        aligns = line.aligns,
                        fontSize = fontSize,
                        padH = padH,
                        padV = padV,
                        header = false,
                        bg = Color.Transparent,
                        grid = grid,
                        codeColor = codeColor,
                        linkColor = linkColor,
                        onOpenPath = onOpenPath,
                        verifiedInline = verifiedInline,
                        dividerAbove = true,
                    )
                }
                line.rows.forEachIndexed { r, row ->
                    TableRow(
                        cells = row,
                        widths = widths,
                        aligns = line.aligns,
                        fontSize = fontSize,
                        padH = padH,
                        padV = padV,
                        header = false,
                        bg = if (r % 2 == 0) Color.Transparent else stripeBg,
                        grid = grid,
                        codeColor = codeColor,
                        linkColor = linkColor,
                        onOpenPath = onOpenPath,
                        verifiedInline = verifiedInline,
                        dividerAbove = true,
                    )
                }
            }
        }
    }
}

/**
 * 一行表格：所有格子用同一高度（IntrinsicSize.Min + fillMaxHeight），
 * 竖线由格子之间的 1dp Box 画、横线由 drawBehind 画，接缝处处一致。
 */
@Composable
private fun TableRow(
    cells: List<String>,
    widths: List<Dp>,
    aligns: List<Int>,
    fontSize: TextUnit,
    padH: Dp,
    padV: Dp,
    header: Boolean,
    bg: Color,
    grid: Color,
    codeColor: Color,
    linkColor: Color,
    onOpenPath: ((String) -> Unit)?,
    verifiedInline: Set<String>,
    dividerAbove: Boolean,
) {
    Row(
        Modifier
            .background(bg)
            .height(IntrinsicSize.Min)
            .drawBehind {
                if (dividerAbove) {
                    drawLine(grid, Offset(0f, 0f), Offset(size.width, 0f), strokeWidth = 1.dp.toPx())
                }
            },
    ) {
        widths.forEachIndexed { c, w ->
            if (c > 0) {
                Box(Modifier.width(1.dp).fillMaxHeight().background(grid))
            }
            Box(Modifier.width(w).fillMaxHeight()) {
                LinkableText(
                    inline(cells.getOrElse(c) { "" }, codeColor, linkColor, onOpenPath, verifiedInline),
                    style = MiuixTheme.textStyles.footnote1.copy(
                        fontSize = fontSize,
                        fontWeight = if (header) FontWeight.SemiBold else FontWeight.Normal,
                        color = MiuixTheme.colorScheme.onSurface,
                        textAlign = when (aligns.getOrElse(c) { -1 }) {
                            0 -> TextAlign.Center
                            1 -> TextAlign.End
                            else -> TextAlign.Start
                        },
                    ),
                    modifier = Modifier.padding(horizontal = padH, vertical = padV),
                    onOpenPath = onOpenPath,
                )
            }
        }
    }
}

@Composable
private fun rememberInline(
    text: String,
    codeColor: Color,
    linkColor: Color,
    onOpenPath: ((String) -> Unit)?,
    verifiedInline: Set<String>,
): AnnotatedString {
    // 回调只影响是否加链接注解；注解本身由当前回调处理，
    // 所以缓存键用「有没有回调 + 已校验可打开的路径集合」，滚动复用时不重跑正则。
    val canOpen = onOpenPath != null
    return remember(text, codeColor, linkColor, canOpen, verifiedInline) {
        inline(text, codeColor, linkColor, onOpenPath, verifiedInline)
    }
}

@Composable
private fun MarkdownLines(
    text: String,
    codeColor: Color,
    linkColor: Color,
    compact: Boolean,
    onOpenPath: ((String) -> Unit)?,
) {
    val lines = remember(text) { parseLines(text) }
    val base = if (compact) {
        MiuixTheme.textStyles.footnote1.copy(
            fontSize = AndrocTextSize.Detail,
            lineHeight = AndrocTextSize.DetailLineHeight,
        )
    } else {
        MiuixTheme.textStyles.body1
    }
    // 对齐官方 code_paths：路径先做形状判断，再异步确认文件存在后才显示为链接/媒体卡片。
    val checkPath = LocalMarkdownPathChecker.current
    val candidates = remember(text) { markdownPathCandidates(text) }
    var verifiedInline by remember(text, checkPath) { mutableStateOf<Set<String>>(emptySet()) }
    if (checkPath != null && candidates.isNotEmpty()) {
        LaunchedEffect(text, checkPath) {
            val existing = checkPath(candidates.map { it.query })
            val result = candidates.filter { it.query in existing }.mapTo(mutableSetOf()) { it.key }
            if (verifiedInline != result) verifiedInline = result
        }
    }
    // 一个文本块只用一个 SelectionContainer：以前每个 Markdown 行一个，
    // 一屏几十个选择容器是滚动时的主要组合开销之一。
    SelectionContainer {
        Column(Modifier.fillMaxWidth()) {
            lines.forEach { line ->
                when (line) {
                    is Line.Heading -> LinkableText(
                        rememberInline(line.text, codeColor, linkColor, onOpenPath, verifiedInline),
                        style = if (compact) {
                            when (line.level) {
                                1 -> MiuixTheme.textStyles.subtitle
                                2 -> MiuixTheme.textStyles.body2
                                else -> MiuixTheme.textStyles.body2
                            }
                        } else {
                            when (line.level) {
                                1 -> MiuixTheme.textStyles.title3
                                2 -> MiuixTheme.textStyles.title4
                                else -> MiuixTheme.textStyles.subtitle
                            }
                        },
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(top = if (compact) 4.dp else 6.dp, bottom = 2.dp),
                        onOpenPath = onOpenPath,
                    )
                    is Line.Quote -> Row(
                        Modifier
                            .fillMaxWidth()
                            .height(IntrinsicSize.Min)
                            .padding(vertical = 2.dp),
                    ) {
                        Box(
                            Modifier
                                .width(3.dp)
                                .fillMaxHeight()
                                .background(MiuixTheme.colorScheme.primary.copy(alpha = 0.55f), RoundedCornerShape(2.dp)),
                        )
                        LinkableText(
                            rememberInline(line.text, codeColor, linkColor, onOpenPath, verifiedInline),
                            style = base,
                            fontStyle = FontStyle.Italic,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            modifier = Modifier.padding(start = 8.dp),
                            onOpenPath = onOpenPath,
                        )
                    }
                    is Line.ListItem -> Row(
                        Modifier.padding(start = (line.indent * 12).dp, top = 1.dp, bottom = 1.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Text(
                            if (line.marker in listOf("-", "*", "+")) "•" else line.marker,
                            style = base,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            modifier = Modifier.width(if (compact) 16.dp else 18.dp),
                        )
                        LinkableText(
                            rememberInline(line.text, codeColor, linkColor, onOpenPath, verifiedInline),
                            style = base,
                            modifier = Modifier.weight(1f),
                            onOpenPath = onOpenPath,
                        )
                    }
                    is Line.Table -> MarkdownTable(line, codeColor, linkColor, compact, onOpenPath, verifiedInline)
                    is Line.Image -> MarkdownImageCard(line.alt, line.src, compact, onOpenPath)
                    is Line.MediaLink ->
                        if (line.path in verifiedInline && onOpenPath != null) {
                            MarkdownMediaLinkCard(line.path, compact, onOpenPath)
                        } else {
                            Text(
                                line.path,
                                style = base,
                                fontFamily = FontFamily.Monospace,
                                color = MiuixTheme.colorScheme.onSurface,
                            )
                        }
                    Line.Rule -> HorizontalDivider(Modifier.padding(vertical = if (compact) 4.dp else 6.dp))
                    Line.Gap -> Spacer(Modifier.height(if (compact) 4.dp else 6.dp))
                    is Line.Para -> LinkableText(
                        rememberInline(line.text, codeColor, linkColor, onOpenPath, verifiedInline),
                        style = base,
                        modifier = Modifier.padding(vertical = 1.dp),
                        onOpenPath = onOpenPath,
                    )
                }
            }
        }
    }
}

/**
 * Markdown 里的图片：卡片式显示（圆角 + 说明 + 点击放大）。
 * 远程 / data: URI 自己下载解码；本地路径交给文件卡片（onOpenPath）。
 */
@Composable
private fun MarkdownImageCard(
    alt: String,
    src: String,
    compact: Boolean,
    onOpenPath: ((String) -> Unit)?,
) {
    val remote = src.startsWith("data:") ||
        src.startsWith("http://") ||
        src.startsWith("https://")
    var bitmap by remember(src) { mutableStateOf(cachedImage(src)) }
    var failed by remember(src) { mutableStateOf(false) }
    var viewerOpen by remember(src) { mutableStateOf(false) }
    LaunchedEffect(src) {
        if (bitmap == null && remote) {
            val loaded = loadImageBitmap(src)
            if (loaded == null) failed = true else bitmap = loaded
        }
    }
    val title = alt.ifBlank {
        src.substringAfterLast('/').substringBefore('?').ifBlank { "图片" }
    }
    val shape = RoundedCornerShape(12.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .padding(vertical = if (compact) 3.dp else 5.dp)
            .background(MiuixTheme.colorScheme.secondaryContainer, shape)
            .border(1.dp, MiuixTheme.colorScheme.outline.copy(alpha = 0.20f), shape)
            .clip(shape)
            // 图片是异步解码的：加载完成时高度会从占位长到图片高度，平滑过去而不是跳一下
            .animateContentSize(tween(durationMillis = 160)),
    ) {
        val shown = bitmap
        Box(
            Modifier
                .fillMaxWidth()
                .heightIn(min = if (compact) 72.dp else 96.dp, max = if (compact) 220.dp else 320.dp)
                .then(
                    when {
                        shown != null -> Modifier.clickableNoRipple { viewerOpen = true }
                        !remote && onOpenPath != null -> Modifier.clickableNoRipple { onOpenPath.invoke(src) }
                        else -> Modifier
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            when {
                shown != null -> Image(
                    bitmap = shown.asImageBitmap(),
                    contentDescription = title,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxWidth(),
                )
                remote && !failed -> AppSpinner()
                else -> Text(
                    if (failed) "图片加载失败" else "本地图片",
                    style = MiuixTheme.textStyles.footnote2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    modifier = Modifier.padding(vertical = 12.dp),
                )
            }
        }
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                title,
                style = MiuixTheme.textStyles.footnote2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            val hint = when {
                shown != null -> "点击放大"
                remote && !failed -> "加载中"
                failed -> "无法加载"
                else -> "点击打开"
            }
            Text(
                hint,
                style = MiuixTheme.textStyles.footnote2,
                color = if (shown != null) MiuixTheme.colorScheme.primary
                else MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.7f),
            )
        }
    }
    val openBitmap = bitmap
    if (viewerOpen && openBitmap != null) {
        ZoomableImageDialog(openBitmap, title) { viewerOpen = false }
    }
}

/** Markdown 里独占一行的媒体/文件路径：渲染成可直接点开查看器的卡片（音频 opus、视频、图片等）。 */
@Composable
private fun MarkdownMediaLinkCard(
    path: String,
    compact: Boolean,
    onOpenPath: ((String) -> Unit)?,
) {
    val name = path.substringAfterLast('/').substringAfterLast('\\').ifBlank { path }
    val ext = name.substringAfterLast('.', "").lowercase()
    val icon = when {
        ext in OFFICIAL_AUDIO_EXTS -> MiuixIcons.Symbol.Music1
        ext in OFFICIAL_VIDEO_EXTS -> MiuixIcons.Symbol.Video
        else -> MiuixIcons.Symbol.MiuixImageIcon
    }
    val kindLabel = when {
        ext in OFFICIAL_AUDIO_EXTS -> "音频"
        ext in OFFICIAL_VIDEO_EXTS -> "视频"
        else -> "图片"
    }
    val shape = RoundedCornerShape(10.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = if (compact) 3.dp else 5.dp)
            .clip(shape)
            .background(MiuixTheme.colorScheme.secondaryContainer)
            .border(1.dp, MiuixTheme.colorScheme.outline.copy(alpha = 0.20f), shape)
            .clickableNoRipple { onOpenPath?.invoke(path) }
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        Box(
            Modifier
                .size(32.dp)
                .background(MiuixTheme.colorScheme.surface.copy(alpha = 0.65f), RoundedCornerShape(8.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Symbol(
                icon,
                contentDescription = null,
                tint = MiuixTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp),
            )
        }
        Column(Modifier.weight(1f)) {
            Text(
                name,
                style = if (compact) MiuixTheme.textStyles.footnote1 else MiuixTheme.textStyles.body1,
                color = MiuixTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                "$kindLabel · 点击打开",
                style = MiuixTheme.textStyles.footnote2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Symbol(
            MiuixIcons.Symbol.ChevronForward,
            contentDescription = null,
            tint = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.6f),
            modifier = Modifier.size(16.dp),
        )
    }
}

@Composable
fun MarkdownText(
    text: String,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    onOpenPath: ((String) -> Unit)? = null,
) {
    val blocks = remember(text) { splitBlocks(text) }
    val codeColor = MiuixTheme.colorScheme.primary
    val linkColor = MiuixTheme.colorScheme.secondary
    val mono = MiuixTheme.colorScheme.onSurface

    Column(modifier.fillMaxWidth()) {
        blocks.forEach { block ->
            when (block) {
                is Block.Code -> {
                    val context = LocalContext.current
                    var copied by remember(block.code) { mutableStateOf(false) }
                    LaunchedEffect(copied) {
                        if (copied) {
                            delay(1500)
                            copied = false
                        }
                    }
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                            .background(
                                MiuixTheme.colorScheme.secondaryContainer,
                                RoundedCornerShape(8.dp),
                            ),
                    ) {
                        // 头部：左边语言，右边复制按钮
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(start = 10.dp, end = 4.dp, top = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                block.lang,
                                style = MiuixTheme.textStyles.footnote2,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                if (copied) "已复制" else "复制",
                                style = MiuixTheme.textStyles.footnote2,
                                color = if (copied) MiuixTheme.colorScheme.onSurfaceVariantSummary
                                else MiuixTheme.colorScheme.primary,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable {
                                        copyBlockToClipboard(context, block.code)
                                        copied = true
                                    }
                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        }
                        SelectionContainer {
                            Text(
                                block.code,
                                fontFamily = FontFamily.Monospace,
                                fontSize = AndrocTextSize.Detail,
                                lineHeight = AndrocTextSize.DetailLineHeight,
                                color = mono,
                                modifier = Modifier
                                    .horizontalScroll(rememberScrollState())
                                    .padding(horizontal = 10.dp, vertical = 7.dp),
                            )
                        }
                    }
                }
                is Block.Text -> MarkdownLines(block.text, codeColor, linkColor, compact, onOpenPath)
            }
        }
    }
}

/** 代码块右上角的复制：把整块代码原样写进系统剪贴板。 */
private fun copyBlockToClipboard(context: Context, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText("OpenCode code", text))
}


// ---------------------------------------------------------------------------
// 文本里的路径：点一下就打开文件卡片。
// 支持：file:// URI、~/…、/…（绝对）、以及常见的相对路径（含 / 或带扩展名），
// 不要求以 / 开头。解析时按当前会话目录补全相对路径。
// ---------------------------------------------------------------------------

private val FILE_URI_RE = Regex("""file://[^\s"'`<>)\]]+""")

// 绝对/家目录路径：~ 或 / 开头，至少一段
private val ABS_PATH_RE = Regex("""(?:~|/)[\w.@%+\-]+(?:/[\w.@%+\-]+)*""")

// 相对路径：形如 src/foo.kt、./foo、../foo、a/b/c.ts、README.md（带扩展名的单段）
// 规则：由 [\w.@%+-] 和 / 组成，包含 / 或包含“看起来像扩展名”的 .xxx 结尾，
// 且不以 http(s):// 开头（避免误伤链接），前面不是 URL/协议的一部分。
private val REL_PATH_RE = Regex(
    """(?<![A-Za-z0-9_:/])(?:\./|\.\./)?[\w.@%+\-]+(?:/[\w.@%+\-]+)+(?:[?#][^\s"'`<>)\]]*)?""" +
        """|(?<![A-Za-z0-9_:/])(?:\./|\.\./)?[\w@%+\-]+(?:\.[\w@%+\-]+)*\.[A-Za-z0-9]{1,10}(?::\d+(?::\d+)?)?(?![A-Za-z0-9_])""",
)

private val TRAILING_JUNK = charArrayOf('.', ',', ';', ':', ')', ']', '}', '"', '\'', '>', '，', '。', '：', '）', '】', '」')

private val WIN_PATH_RE = Regex("""[A-Za-z]:[\\/][^\s"'`<>)\]]+""")

private val KNOWN_FILE_EXTS: Set<String> = buildSet {
    addAll(AppModel.AUDIO_EXTS)
    addAll(AppModel.VIDEO_EXTS)
    addAll(AppModel.IMAGE_EXTS)
    addAll(AppModel.ARCHIVE_EXTS)
    addAll(AppModel.FONT_EXTS)
    addAll(AppModel.HTML_EXTS)
    addAll(
        setOf(
            "txt", "md", "markdown", "mdx", "rst", "adoc", "tex", "bib", "json", "jsonc",
            "json5", "yaml", "yml", "toml", "xml", "xsl", "csv", "tsv", "ini", "cfg", "conf",
            "env", "log", "kt", "kts", "java", "py", "rs", "go", "ts", "tsx", "js", "jsx",
            "mjs", "cjs", "mts", "cts", "c", "h", "cpp", "hpp", "cs", "sh", "bash", "zsh",
            "fish", "ps1", "bat", "cmd", "gradle", "groovy", "properties", "sql", "proto",
            "graphql", "gql", "prisma", "css", "scss", "sass", "less", "vue", "svelte",
            "astro", "php", "rb", "swift", "scala", "lua", "dart", "ex", "exs", "erl",
            "hs", "ml", "clj", "r", "pdf", "apk", "aab", "jar", "zip", "tar", "gz", "tgz",
            "bz2", "xz", "7z", "rar", "diff", "patch", "lock", "sum", "map", "wasm",
            "sqlite", "sqlite3", "db", "svg", "ttf", "otf", "ttc", "woff", "woff2", "eot",
            "avif", "ico", "ogv", "tiff", "tif", "flv", "wmv", "m4b", "srt", "vtt", "ass",
        ),
    )
}

/** 官方 media/parse.rs 的媒体扩展名白名单。 */
private val OFFICIAL_IMAGE_EXTS: Set<String> =
    setOf("png", "jpeg", "jpg", "gif", "webp", "svg", "avif", "bmp", "ico")
private val OFFICIAL_VIDEO_EXTS: Set<String> =
    setOf("mp4", "m4v", "mov", "webm", "ogv")
private val OFFICIAL_AUDIO_EXTS: Set<String> =
    setOf("mp3", "wav", "ogg", "opus", "m4a", "aac", "flac")
private val OFFICIAL_MEDIA_EXTS: Set<String> = OFFICIAL_IMAGE_EXTS + OFFICIAL_VIDEO_EXTS + OFFICIAL_AUDIO_EXTS

private val COMMON_PATH_NAMES: Set<String> = setOf(
    "CHANGELOG", "CODEOWNERS", "Containerfile", "Dockerfile", "Gemfile", "Justfile",
    "LICENSE", "Makefile", "Procfile", "README", "Rakefile", "Vagrantfile",
)

private val HASH_LINE_FRAGMENT = Regex("""^[Ll]\d+(?:[Cc]\d+)?(?:-L?\d+(?:[Cc]\d+)?)?$""")
private val COLON_LINE_TAIL = Regex("""^\d+(?::\d+)?(?:-\d+(?::\d+)?)?:?$""")

private fun Char.isAsciiLetter(): Boolean = this in 'a'..'z' || this in 'A'..'Z'
private fun Char.isAsciiLetterOrDigit(): Boolean = isAsciiLetter() || this in '0'..'9'

/** 官方 code_paths::path_line_suffix：去掉 `#L12`、`#L12C5-L20`、`:12`、`:12:5`、`:12-20`。 */
private fun stripPathLineSuffix(input: String): String {
    val hash = input.indexOf('#')
    if (hash >= 0 && HASH_LINE_FRAGMENT.matches(input.substring(hash + 1))) {
        return input.substring(0, hash)
    }
    var i = input.indexOf(':')
    while (i >= 0) {
        val path = input.substring(0, i)
        val drive = path.length <= 2 && path.isNotEmpty() && path[0].isAsciiLetter() &&
            path.drop(1).all { it == ':' }
        if (!drive && COLON_LINE_TAIL.matches(input.substring(i + 1))) {
            return path
        }
        i = input.indexOf(':', i + 1)
    }
    return input
}

private fun hasUrlScheme(text: String): Boolean {
    val idx = text.indexOf("://")
    if (idx <= 0) return false
    val head = text.substring(0, idx)
    return head.first().isAsciiLetter() && head.drop(1).all { it.isAsciiLetterOrDigit() || it in "+.-" }
}

private fun isRootPathText(path: String): Boolean {
    if (path == "/") return true
    return path.length == 3 && path[0].isAsciiLetter() && path[1] == ':' &&
        (path[2] == '/' || path[2] == '\\')
}

/** 官方 code_paths::reads_as_path：行内代码是否像路径（之后仍需存在性校验）。 */
private fun readsAsPath(text: String): Boolean {
    if (text.isEmpty() || text.trim() != text) return false
    if (text.any { it.isWhitespace() && it != ' ' }) return false
    if (hasUrlScheme(text)) return false
    if (text.any { it in "{}<>\"'`;=|&*," }) return false
    val hasSpace = text.contains(' ')
    if (hasSpace) {
        if (text.startsWith("- ") || text.startsWith("$ ") || text.contains('?') || text.contains('$')) return false
        if (listOf(" /", "/ ", " \\", "\\ ", ": ", " -").any { text.contains(it) }) return false
    }
    if (text.startsWith("//") || text.startsWith("\\\\")) return false
    val path = stripPathLineSuffix(text)
    if (hasSpace) {
        return (path.contains('/') || path.contains('\\')) && path.any { it.isAsciiLetter() }
    }
    if (isRootPathText(path)) return true
    if (path in COMMON_PATH_NAMES) return true
    return (path.contains('.') || path.contains('/') || path.contains('\\')) && path.any { it.isAsciiLetter() }
}

private data class PathCandidate(val key: String, val query: String)

/**
 * 提取一个 Markdown 文本块里需要做存在性校验的路径：
 * 1. 行内代码里形状像路径的（官方 reads_as_path）；
 * 2. 普通正文里出现、扩展名在官方媒体白名单内的裸路径。
 * 键用于内联渲染判断，query 是实际去查文件系统的路径（去掉 :12 / #L12 行号）。
 */
private fun markdownPathCandidates(text: String): List<PathCandidate> {
    // 裸媒体路径必须含扩展名，其他候选只来自行内代码。
    if ('.' !in text && '`' !in text) return emptyList()
    val out = mutableListOf<PathCandidate>()
    val seen = mutableSetOf<String>()
    fun add(key: String, query: String = stripPathLineSuffix(key)) {
        if (key.isNotBlank() && seen.add(key)) out += PathCandidate(key, query)
    }
    if (text.contains('`')) {
        var fenced = false
        for (line in text.lines()) {
            val lead = line.trimStart()
            if (lead.startsWith("```") || lead.startsWith("~~~")) {
                fenced = !fenced
                continue
            }
            if (fenced) continue
            val parts = line.split('`')
            var i = 1
            while (i + 1 < parts.size) {
                val code = parts[i].trim()
                if (readsAsPath(code)) add(code)
                i += 2
            }
        }
    }
    if ('.' !in text) return out
    for (m in filePathMatches(text)) {
        val cleaned = cleanMatch(m.value)
        if (cleaned.isNotBlank() && looksLikeMediaPath(cleaned)) add(cleaned)
    }
    return out
}

private fun looksLikeMediaPath(s: String): Boolean {
    val compact = stripPathLineSuffix(s.trim()).trimEnd('/')
    val base = compact.substringAfterLast('/').substringAfterLast('\\')
    val dot = base.lastIndexOf('.')
    if (dot <= 0 || dot == base.lastIndex) return false
    val ext = base.substring(dot + 1).lowercase()
    return ext in OFFICIAL_MEDIA_EXTS
}

/** 整行是官方认可媒体路径（可包一层反引号）时返回清理后的路径。 */
private fun parseMediaLinkLine(line: String): String? {
    val raw = line.trim()
    val wrapped = raw.length > 2 && raw.startsWith("`") && raw.endsWith("`")
    val s = if (wrapped) raw.substring(1, raw.length - 1) else raw
    if (s.isEmpty() || (!wrapped && s.any { it.isWhitespace() })) return null
    if (s.startsWith("@") || s.startsWith("-")) return null
    if (!readsAsPath(s)) return null
    val path = stripPathLineSuffix(s).trimEnd('/')
    if (!looksLikeMediaPath(path)) return null
    return path
}

private fun cleanMatch(raw: String): String {
    var s = raw
    while (s.isNotEmpty() && s.last() in TRAILING_JUNK) s = s.dropLast(1)
    return stripPathLineSuffix(s)
}

private fun filePathMatches(text: String): List<MatchResult> {
    val found = mutableListOf<MatchResult>()
    val taken = mutableListOf<IntRange>()
    for (re in listOf(FILE_URI_RE, WIN_PATH_RE, ABS_PATH_RE, REL_PATH_RE)) {
        for (m in re.findAll(text)) {
            val range = m.range
            if (taken.any { it.first <= range.last && range.first <= it.last }) continue
            val raw = m.value
            val cleaned = cleanMatch(raw)
            if (cleaned.isBlank() || cleaned == "." || cleaned == ".." || cleaned.all { it == '/' }) continue
            if (re === REL_PATH_RE && !looksLikeFilePath(cleaned)) continue
            val before = text.getOrNull(range.first - 1)
            if (before != null && (before.isLetterOrDigit() || before == '_')) continue
            val tokenStart = text.lastIndexOfAny(
                charArrayOf(' ', '\n', '\t', '\r', '(', '（', '[', '「', '"', '\''),
                range.first,
            ) + 1
            val prefix = text.substring(tokenStart, range.first)
            val tokenEnd = text.indexOfAny(
                charArrayOf(' ', '\n', '\t', '\r', ')', '）', ']', '」', '"', '\''),
                range.last + 1,
            ).let { if (it < 0) text.length else it }
            val token = text.substring(tokenStart, tokenEnd)
            val scheme = Regex("""^[a-zA-Z][a-zA-Z0-9+.-]*://""")
            if (scheme.containsMatchIn(token) && !token.startsWith("file://")) continue
            if (prefix.endsWith("/") || prefix.endsWith("\\")) continue
            if (re === REL_PATH_RE && !raw.contains('/')) {
                if (raw.contains('@')) continue
                if (Regex("""^[A-Za-z0-9-]+(?:\.[A-Za-z0-9-]+)+$""").matches(raw)) {
                    val ext = raw.substringAfterLast('.').lowercase()
                    if (ext !in KNOWN_FILE_EXTS) continue
                }
            }
            found += m
            taken += range
        }
    }
    return found.sortedBy { it.range.first }
}

/** 返回 offset 落在哪个路径上；优先 file://，其次绝对/家目录，其次相对路径。 */
fun pathAt(text: String, offset: Int): String? {
    for (re in listOf(FILE_URI_RE, ABS_PATH_RE, REL_PATH_RE)) {
        for (m in re.findAll(text)) {
            if (offset in m.range) {
                val cleaned = cleanMatch(m.value)
                // 过滤掉明显不是文件路径的东西（纯数字/版本号等）
                if (cleaned == "." || cleaned == ".." || cleaned.all { it == '/' }) continue
                if (re === REL_PATH_RE && !looksLikeFilePath(cleaned)) continue
                return cleaned
            }
        }
    }
    return null
}

private fun looksLikeFilePath(s: String): Boolean {
    // 显式路径前缀：绝对路径、家目录、./ ../、Windows 盘符，即使没有扩展名也认。
    if (s.startsWith("./") || s.startsWith("../") || s.startsWith("~/") ||
        s.startsWith("/") || s.startsWith("~") ||
        Regex("""^[A-Za-z]:[\\/]""").containsMatchIn(s)) return true
    // 相对路径必须像文件：末段带合法扩展名。以前只要含 '/' 就认，
    // 导致 text/plain、and/or、文本/文本 这类普通词被当成可点开的文件路径。
    val last = s.substringAfterLast('/').substringAfterLast('\\')
    if (last.isEmpty()) return false
    val dot = last.lastIndexOf('.')
    if (dot <= 0 || dot == last.lastIndex) return false
    val ext = last.substring(dot + 1).lowercase()
    if (ext.length !in 1..10) return false
    if (ext.any { !it.isLetterOrDigit() }) return false
    return ext.any { it.isLetter() }
}

/**
 * 把 Markdown/工具里的原始路径解析成可交给文件 API 的绝对路径。
 * - file:// → 去协议并解码
 * - ~/ → 展开 home
 * - / 开头 → 原样
 * - 其余 → 相对 baseDir（会话目录）
 */
fun resolveFileRef(raw: String, baseDir: String, homeDir: String): String {
    var s = raw.trim()
    if (s.startsWith("file://", ignoreCase = true)) {
        s = s.substring(7)
        // file:///C:/... (Windows 风格)
        if (Regex("""^/[A-Za-z]:""").containsMatchIn(s)) s = s.removePrefix("/")
        s = runCatching { java.net.URLDecoder.decode(s, "UTF-8") }.getOrElse { s }
        s = s.substringBefore('?')
    }
    val hash = s.indexOf('#')
    if (hash >= 0) s = s.substring(0, hash)
    s = collapseFsPath(stripPathLineSuffix(cleanMatch(s)))
    val home = normPath(homeDir).trimEnd('/')
    return when {
        s == "~" || s == "~/" -> home.ifBlank { s }
        s.startsWith("~/") -> if (home.isNotBlank()) home + s.drop(1) else s
        isAbsolutePath(s) -> s
        else -> {
            // 相对路径（不以 / 开头）：优先按会话目录补全；没有会话目录就按 HOME，
            // 否则服务端会按自己的工作目录解析，打开错文件或直接 404。
            val base = normPath(baseDir).trimEnd('/')
            when {
                base.isNotBlank() -> joinPath(base, s)
                home.isNotBlank() -> joinPath(home, s)
                else -> s
            }
        }
    }
}

@Composable
private fun LinkableText(
    annotated: AnnotatedString,
    style: TextStyle,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    fontStyle: FontStyle? = null,
    fontWeight: FontWeight? = null,
    onOpenPath: ((String) -> Unit)? = null,
) {
    // 不挂自定义 tap 手势：它会吞掉长按，导致 Markdown 文本无法选择/复制。
    Text(
        annotated,
        style = style,
        modifier = modifier,
        color = color,
        fontStyle = fontStyle,
        fontWeight = fontWeight,
    )
}
