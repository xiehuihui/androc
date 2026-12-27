package com.a2heng.androc.ui.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Surface
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.Card as MiuixCard
import top.yukonga.miuix.kmp.basic.CardDefaults as MiuixCardDefaults
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Compress
import top.yukonga.miuix.kmp.icon.symbol.Error1
import top.yukonga.miuix.kmp.symbol.Symbol
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.a2heng.androc.ui.data.AppModel
import com.a2heng.androc.ui.data.Msg
import com.a2heng.androc.ui.data.Part
import com.a2heng.androc.ui.data.formatCost
import com.a2heng.androc.ui.data.friendlyError
import com.a2heng.androc.ui.data.formatTokens
import com.a2heng.androc.ui.data.rateLabel
import kotlinx.coroutines.delay

internal data class PartEntry(val part: Part, val rate: Double?)

/** 一个网格段：text 非空表示正文段，否则是一串要放进贪吃蛇网格的卡片。 */

internal data class EntryGroup(
    val text: String?,
    val entries: List<PartEntry>,
    /** 整宽卡片（子代理任务）：不和其它胶囊挤在一行。 */
    val fullWidth: Boolean = false,
)

internal fun entryGroups(entries: List<PartEntry>): List<EntryGroup> {
    val out = mutableListOf<EntryGroup>()
    var run = mutableListOf<PartEntry>()
    fun flush() {
        if (run.isNotEmpty()) {
            out += EntryGroup(null, run)
            run = mutableListOf()
        }
    }
    for (entry in entries) {
        val part = entry.part
        if (part is Part.Text) {
            flush()
            out += EntryGroup(part.text, emptyList())
        } else if (part is Part.Tool && isSubagentTool(part.name)) {
            // 子代理任务卡整宽，并且把卡片行流断开（跟压缩/报错同级）
            flush()
            out += EntryGroup(null, listOf(entry), fullWidth = true)
        } else {
            run += entry
        }
    }
    flush()
    return out
}

/** 按「最矮的列」分配卡片：下一张自动补进上一行留下的空位。 */

private fun bucketEntries(entries: List<PartEntry>, level: String, columns: Int): List<List<PartEntry>> {
    val buckets = List(columns) { mutableListOf<PartEntry>() }
    val heights = IntArray(columns)
    entries.forEach { entry ->
        // 严格贪吃蛇：所有卡片（含思考）都补到当前最矮的列，横屏利用率最高
        val index = heights.indices.minByOrNull { heights[it] } ?: 0
        buckets[index] += entry
        heights[index] += partLines(entry.part, level)
    }
    return buckets
}

/** 连续的多条普通 assistant 消息合并成一个网格渲染，卡片不再按消息分界。 */

internal data class MsgRun(val messages: List<Msg>)

/** 一个 run 里所有要画的条目，按时间正序（旧→新）。 */
internal fun runEntries(messages: List<Msg>): List<PartEntry> = buildList {
    messages.reversed().forEach { msg ->
        msg.parts.forEach {
            // 模型隐藏思考时 text 为空：不占位、不画空白思考胶囊
            if (it is Part.Reasoning && it.text.isBlank()) return@forEach
            add(PartEntry(it, msg.tokens?.hitRate))
        }
        // 和 MessageItem 一样：只有顶层 text、没有 parts 的消息也要显示正文
        if (msg.parts.isEmpty() && msg.text.isNotBlank()) {
            add(PartEntry(Part.Text(msg.text), msg.tokens?.hitRate))
        }
    }
}

/**
 * 扁平化后 LazyColumn 的一行：正文、一排卡片、整宽卡片，或还没拆分的整个 run。
 * 行级 item 让 LazyColumn 只组合屏幕内的行，而不是一个 run 的全部卡片。
 */
internal sealed interface RunRow {
    val key: String
    val type: String

    data class Text(override val key: String, val text: String) : RunRow {
        override val type: String get() = "chat-text"
    }

    data class Cards(
        override val key: String,
        val entries: List<PartEntry>,
        val columns: Int,
    ) : RunRow {
        override val type: String get() = "chat-cards"
    }

    data class Full(override val key: String, val entry: PartEntry) : RunRow {
        override val type: String get() = "chat-full"
    }

    /** 「无」档：模型的正文，按 Markdown 正常渲染。 */
    data class NoneBody(override val key: String, val text: String) : RunRow {
        override val type: String get() = "chat-none-text"
    }

    /** 「无」档：工具/思考的统计，跨 run 合并后的一行。 */
    data class NoneInfo(override val key: String, val text: String) : RunRow {
        override val type: String get() = "chat-info"
    }

    data class Run(override val key: String, val run: MsgRun) : RunRow {
        override val type: String get() = "chat-run"
    }
}

/** 把一个 run 的条目拆成 LazyColumn 的行，保持原来的分组/断行语义。 */
internal fun flattenEntries(entries: List<PartEntry>, runKey: String, columns: Int): List<RunRow> {
    val out = mutableListOf<RunRow>()
    entryGroups(entries).forEachIndexed { gi, group ->
        val text = group.text
        when {
            group.fullWidth -> group.entries.forEach { entry ->
                out += RunRow.Full("$runKey:f$gi", entry)
            }
            text != null -> out += RunRow.Text("$runKey:t$gi", text)
            else -> group.entries.chunked(columns).forEachIndexed { ri, row ->
                out += RunRow.Cards("$runKey:g$gi:r$ri", row, columns)
            }
        }
    }
    return out
}

/**
 * 整个聊天列表的行序列。
 * - 「无」档每个 run 只有一段汇总，不拆；
 * - 已经结束的普通 assistant run 拆成行级 item（真正虚拟化）；
 * - 正在流式输出的 run 保持整块，displayMessage 的实时思考注入不受影响。
 */
internal fun chatRows(
    runs: List<MsgRun>,
    columns: Int,
    detail: String,
    liveRunKey: String?,
    summaryStart: Int = 0,
): List<RunRow> {
    if (detail == "none") return noneRows(runs, summaryStart)
    return runs.flatMap { run ->
        val key = run.messages.last().id
        val plain = run.messages.all {
            it.isAssistant && it.error == null && !it.isCompaction && !it.isError
        }
        if (plain && key != liveRunKey) {
            // LazyColumn 是反向布局（0 在底部）：run 内的行要倒着发，最新的行离底部最近
            flattenEntries(runEntries(run.messages), key, columns).reversed()
        } else {
            listOf(RunRow.Run(key, run))
        }
    }
}

/**
 * 「无」档的行序列：整体摊平，工具/思考的统计跨 run 合并成一行。
 * 正在流式的 run 也放进同一条流里：统计行只会原地累加，不会先出现两行再突然并成一行。
 */
private fun noneRows(runs: List<MsgRun>, summaryStart: Int): List<RunRow> {
    val out = mutableListOf<RunRow>()
    val entries = mutableListOf<PartEntry>()
    var seq = summaryStart
    fun flush() {
        if (entries.isEmpty()) return
        noneSegments(entries.map { it.part }, "").forEach { seg ->
            out += when (seg) {
                is NoneSegment.Body -> RunRow.NoneBody("none:${seq++}", seg.text)
                is NoneSegment.Info -> RunRow.NoneInfo("none:${seq++}", seg.text)
            }
        }
        entries.clear()
    }
    runs.asReversed().forEach { run ->
        val key = run.messages.last().id
        val plain = run.messages.all {
            it.isAssistant && it.error == null && !it.isCompaction && !it.isError
        }
        if (plain) {
            run.messages.reversed().forEach { msg ->
                msg.parts.forEach { part ->
                    if (part is Part.Reasoning && part.text.isBlank()) return@forEach
                    entries += PartEntry(part, msg.tokens?.hitRate)
                }
                if (msg.parts.isEmpty() && msg.text.isNotBlank()) {
                    entries += PartEntry(Part.Text(msg.text), msg.tokens?.hitRate)
                }
            }
        } else {
            flush()
            out += RunRow.Run(key, run)
        }
    }
    flush()
    // 反向布局：最新的行排在最前
    return out.reversed()
}

/** 历史分界放在完整的用户行或错误行之后，不把相邻的助手卡片拆开。 */
internal fun historyEnd(messages: List<Msg>, liveId: String, sending: Boolean): Int {
    val live = if (liveId.isNotBlank()) messages.indexOfLast { it.id == liveId } else -1
    val end = when {
        live >= 0 -> live
        sending -> messages.indexOfLast { it.isAssistant }.takeIf { it >= 0 } ?: messages.size
        else -> messages.size
    }
    for (i in end - 1 downTo 0) {
        if (!messages[i].isAssistant || messages[i].error != null) return i + 1
    }
    return 0
}

/** 只缓存当前屏幕的一份历史布局，列数、档位和历史内容任一变化就重算。 */
internal class ChatHistory(messages: List<Msg>, private val columns: Int, private val detail: String) {
    private val rows = chatRows(buildRuns(messages.asReversed()), columns, detail, null)
    private val summaries = if (detail == "none") {
        rows.count { it is RunRow.NoneBody || it is RunRow.NoneInfo }
    } else 0

    fun withRecent(messages: List<Msg>, liveId: String, sending: Boolean): List<RunRow> {
        if (messages.isEmpty()) return rows
        val runs = buildRuns(messages.asReversed())
        val liveKey = liveRunKey(runs, liveId) ?: if (sending) {
            runs.firstOrNull { run -> run.messages.any { it.isAssistant } }?.messages?.last()?.id
        } else null
        val recent = chatRows(runs, columns, detail, liveKey, summaries)
        if (rows.isEmpty()) return recent
        // LazyColumn 只取当前可见的行，避免每次工具进度变化都复制历史数组。
        return object : AbstractList<RunRow>() {
            override val size = recent.size + rows.size
            override fun get(index: Int) = if (index < recent.size) recent[index] else rows[index - recent.size]
        }
    }
}

/** 正在流式输出的那个 run 的 key（没有就是 null），它不参与扁平化。 */
internal fun liveRunKey(runs: List<MsgRun>, liveAssistantID: String): String? {
    if (liveAssistantID.isBlank()) return null
    return runs.firstOrNull { run -> run.messages.any { it.id == liveAssistantID } }
        ?.messages?.last()?.id
}

internal fun buildRuns(messages: List<Msg>): List<MsgRun> {
    val out = mutableListOf<MsgRun>()
    var run = mutableListOf<Msg>()
    var runParts = 0
    // 一个 run 里的卡片是一次性全部组合的（LazyColumn 只虚拟化到 run）；
    // 不设上限时一个很长的回复会变成一个巨大的 item，滑动就卡。
    val maxRunParts = 80
    fun flush() {
        if (run.isNotEmpty()) {
            out += MsgRun(run)
            run = mutableListOf()
            runParts = 0
        }
    }
    for (msg in messages) {
        // 连续的 assistant 消息都合并；正文在 PartsMasonry 里单独占一行断开，
        // 正文后面的卡片继续和下一批卡片共用同一个行流，不会被拆成两段
        val plain = msg.isAssistant && msg.error == null
        if (plain) {
            val cost = msg.parts.size.coerceAtLeast(1)
            if (run.isNotEmpty() && runParts + cost > maxRunParts) flush()
            run += msg
            runParts += cost
        } else {
            flush()
            out += MsgRun(listOf(msg))
        }
    }
    flush()
    return out
}

/** 「无」档的一段：正文按 Markdown 正常渲染，工具/思考折成一行小字。 */
private sealed interface NoneSegment {
    data class Body(val text: String) : NoneSegment
    data class Info(val text: String) : NoneSegment
}

private fun noneSegments(parts: List<Part>, text: String): List<NoneSegment> {
    val out = mutableListOf<NoneSegment>()
    // 按名称计数：读取 ×3、搜索 ×2…；用 LinkedHashMap 保留第一次出现的顺序
    val tools = LinkedHashMap<String, Int>()
    var think = 0
    // 一段连续的工具/思考（中间没有正文）合并成一块，而不是每来一个 part 就单起一行
    fun flush() {
        if (think == 0 && tools.isEmpty()) return
        val lines = mutableListOf<String>()
        if (think > 0) lines += "思考 ×$think"
        if (tools.isNotEmpty()) {
            lines += "使用 " + tools.entries.joinToString("、") { (name, n) -> "$name ×$n" }
        }
        out += NoneSegment.Info(lines.joinToString("\n"))
        think = 0
        tools.clear()
    }
    parts.forEach {
        when (it) {
            is Part.Reasoning -> if (it.text.isNotBlank()) think++
            is Part.Tool -> {
                val name = toolDisplayName(it.name)
                tools[name] = (tools[name] ?: 0) + 1
            }
            is Part.Text -> if (it.text.isNotBlank()) {
                flush()
                out += NoneSegment.Body(it.text.trim())
            }
        }
    }
    flush()
    if (out.isEmpty() && text.isNotBlank()) out += NoneSegment.Body(text.trim())
    return out
}

@Composable
private fun NoneSummary(segments: List<NoneSegment>) {
    if (segments.isEmpty()) return
    Column(Modifier.fillMaxWidth()) {
        segments.forEach {
            when (it) {
                // 和小/中/大一样走 Markdown 正文
                is NoneSegment.Body -> AssistantTextBlock(it.text)
                is NoneSegment.Info -> top.yukonga.miuix.kmp.basic.Text(
                    it.text,
                    style = MiuixTheme.textStyles.footnote2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    modifier = Modifier.padding(vertical = 2.dp),
                )
            }
        }
    }
}

@Composable
internal fun ConversationCard(
    title: String,
    body: String,
    detail: String,
    icon: top.yukonga.miuix.kmp.symbol.VariableSymbol,
    isError: Boolean = false,
    markdown: Boolean = false,
    status: String? = null,
    previewLines: Int = 4,
    /** 重要卡片（如上下文压缩）：图标和字号放大一号，但仍然不是胶囊。 */
    emphasis: Boolean = false,
    onClose: (() -> Unit)? = null,
    onOpen: (() -> Unit)? = null,
) {
    if (body.isBlank()) return
    val context = LocalContext.current
    val statusText = status ?: if (isError) "失败" else "完成"
    val statusColor = when {
        isError -> MiuixTheme.colorScheme.error
        statusText.contains("重试") -> Sky
        else -> Accent
    }
    if (detail == "compact") {
        // 错误与重要提示在精简模式下也必须能直接读到内容，不能只剩一行「错误 12」
        if (isError || emphasis) {
            val tint = if (isError) MiuixTheme.colorScheme.error else MiuixTheme.colorScheme.primary
            var expanded by rememberSaveable(body) { mutableStateOf(false) }
            MiuixCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 3.dp)
                    .clickableNoRipple {
                        if (onOpen != null) onOpen() else expanded = !expanded
                    },
                insideMargin = androidx.compose.foundation.layout.PaddingValues(0.dp),
                colors = MiuixCardDefaults.defaultColors(
                    color = tint.copy(alpha = if (isError) 0.12f else 0.08f),
                ),
            ) {
                Row(Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
                    Symbol(
                        icon,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp).padding(top = 1.dp),
                        tint = tint,
                    )
                    Spacer(Modifier.width(7.dp))
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = title,
                                style = MiuixTheme.textStyles.footnote1,
                                fontWeight = FontWeight.SemiBold,
                                color = if (isError) tint else MiuixTheme.colorScheme.onSurface,
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = statusText,
                                style = MiuixTheme.textStyles.footnote2,
                                color = statusColor,
                            )
                        }
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = body,
                            style = MiuixTheme.textStyles.footnote1,
                            color = MiuixTheme.colorScheme.onSurface,
                            maxLines = if (expanded) Int.MAX_VALUE else if (isError) 3 else 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            return
        }
        // 普通状态行：一行，点击打开卡片；复制/展开都在详情卡里，行尾不再放按钮
        Row(
            Modifier
                .fillMaxWidth()
                .clickableNoRipple { onOpen?.invoke() }
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Symbol(
                icon,
                contentDescription = null,
                modifier = Modifier.size(12.dp),
                tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
            Spacer(Modifier.width(5.dp))
            Text(
                text = title,
                style = MiuixTheme.textStyles.footnote2,
                fontWeight = FontWeight.Medium,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = compactCount(body.length),
                style = MiuixTheme.textStyles.footnote2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.8f),
                maxLines = 1,
                modifier = Modifier.weight(1f),
            )
        }
        return
    }
    var expanded by rememberSaveable(body) { mutableStateOf(false) }
    val showFull = detail == "expanded" || expanded
    MiuixCard(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 2.dp)
            .clickableNoRipple {
                if (onOpen != null) onOpen() else expanded = true
            },
        insideMargin = androidx.compose.foundation.layout.PaddingValues(0.dp),
        colors = MiuixCardDefaults.defaultColors(
            color = if (isError) MiuixTheme.colorScheme.error.copy(alpha = 0.10f)
            else MiuixTheme.colorScheme.surfaceContainer,
        ),
    ) {
        Column(Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Symbol(
                    icon,
                    contentDescription = null,
                    modifier = Modifier.size(if (emphasis) 18.dp else 14.dp),
                    tint = if (isError) MiuixTheme.colorScheme.error
                    else MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
                Spacer(Modifier.width(if (emphasis) 8.dp else 6.dp))
                Text(
                    text = title,
                    style = if (emphasis) MiuixTheme.textStyles.subtitle
                    else MiuixTheme.textStyles.body2,
                    fontWeight = if (emphasis) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (isError) MiuixTheme.colorScheme.error
                    else MiuixTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = statusText,
                    style = MiuixTheme.textStyles.footnote2,
                    color = statusColor,
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "${body.length} 字",
                    style = MiuixTheme.textStyles.footnote2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    maxLines = 1,
                    modifier = Modifier.weight(1f),
                )
                if (!showFull && onOpen != null) {
                    ActionChip("展开") { onOpen.invoke() }
                    Spacer(Modifier.width(4.dp))
                }
                ActionChip("复制") { copyToClipboard(context, body) }
                if (onClose != null) {
                    Text(
                        text = "关闭",
                        style = MiuixTheme.textStyles.footnote2,
                        fontWeight = FontWeight.SemiBold,
                        color = MiuixTheme.colorScheme.primary,
                        modifier = Modifier
                            .clickableNoRipple(onClose)
                            .padding(start = 8.dp),
                    )
                }
            }
            LeftAccent(
                accent = if (isError) MiuixTheme.colorScheme.error.copy(alpha = 0.7f)
                else if (emphasis) MiuixTheme.colorScheme.primary
                else MiuixTheme.colorScheme.primary.copy(alpha = 0.7f),
                modifier = Modifier.padding(top = 4.dp),
            ) {
                if (showFull) {
                    if (markdown) {
                        // 正文按 Markdown 渲染，用正常字号（不压到 10.5sp）
                        Column(Modifier.padding(top = 2.dp)) {
                            AssistantText(body, null)
                        }
                    } else {
                        Text(
                            text = body,
                            style = if (emphasis) MiuixTheme.textStyles.body1
                            else MiuixTheme.textStyles.footnote1,
                            color = if (isError) MiuixTheme.colorScheme.error
                            else MiuixTheme.colorScheme.onSurface,
                        )
                    }
                } else {
                    Text(
                        text = body,
                        style = if (emphasis) MiuixTheme.textStyles.body1
                        else MiuixTheme.textStyles.footnote1,
                        color = if (isError) MiuixTheme.colorScheme.error
                        // 重要卡片用正文色，不用浅灰
                        else if (emphasis) MiuixTheme.colorScheme.onSurface
                        else MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        maxLines = previewLines,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

@Composable
internal fun MessageItem(
    msg: Msg,
    detail: String,
    model: AppModel,
    baseDir: String = "",
    onBackground: () -> Unit = {},
    onOpenReasoning: (String) -> Unit = {},
    onLongPressUser: (Msg) -> Unit = {},
    onOpenTool: (Part.Tool) -> Unit = {},
    onOpenPath: ((String) -> Unit)? = null,
    onOpenCard: (String, String, Boolean) -> Unit = { _, _, _ -> },
    onOpenSubagent: ((Part.Tool) -> Unit)? = null,
) {
    val haptics = LocalHapticFeedback.current
    val context = LocalContext.current
    if (msg.isError) {
        ConversationCard(
            title = "错误",
            body = friendlyError(msg.error ?: msg.text.ifBlank { "请求失败" }),
            detail = detail,
            icon = MiuixIcons.Symbol.Error1,
            isError = true,
            onOpen = { onOpenCard("错误", msg.error ?: msg.text, true) },
        )
        return
    }
    if (msg.isCompaction) {
        if (msg.error != null) {
            ConversationCard(
                title = "上下文压缩失败",
                body = msg.error,
                detail = detail,
                icon = MiuixIcons.Symbol.Compress,
                isError = true,
                emphasis = true,
                onOpen = { onOpenCard("上下文压缩失败", msg.error ?: "", true) },
            )
        } else {
            ConversationCard(
                title = "上下文压缩",
                body = msg.text,
                detail = detail,
                icon = MiuixIcons.Symbol.Compress,
                markdown = true,
                emphasis = true,
                previewLines = 5,
                onOpen = { onOpenCard("上下文压缩", msg.text, true) },
            )
        }
        return
    }
    // 「无」档：不画任何胶囊，只给一行数量汇总
    if (detail == "none" && msg.error == null && !msg.isUser) {
        NoneSummary(noneSegments(msg.parts, msg.text))
        return
    }
    if (msg.isUser) {
        Row(
            Modifier.fillMaxWidth().padding(vertical = 2.dp),
            horizontalArrangement = Arrangement.End,
        ) {
            top.yukonga.miuix.kmp.basic.Card(
                modifier = Modifier
                    // 窄屏（手机）直接占满整行、左右对齐；宽屏（平板）封顶后靠右。
                    // 600dp 是舒适的行宽上限，普通手机宽度到不了，所以永远占满。
                    .widthIn(max = 600.dp)
                    .combinedClickable(
                        onClick = {},
                        onLongClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            onLongPressUser(msg)
                        },
                    ),
                cornerRadius = 16.dp,
                // 用户消息在所有显示档位下完全一致，不随小/中/大/无变化
                insideMargin = androidx.compose.foundation.layout.PaddingValues(
                    horizontal = 13.dp,
                    vertical = 9.dp,
                ),
                colors = top.yukonga.miuix.kmp.basic.CardDefaults.defaultColors(
                    // 用户消息直接用主题色，不再用淡到看不清的 14% 底
                    color = MiuixTheme.colorScheme.primary,
                    contentColor = MiuixTheme.colorScheme.onPrimary,
                ),
            ) {
                if (msg.images.isNotEmpty()) {
                    DataUriImageStrip(msg.images, 104.dp, "消息图片")
                    Spacer(Modifier.height(4.dp))
                }
                Text(
                    msg.text,
                    style = MiuixTheme.textStyles.body1,
                    color = MiuixTheme.colorScheme.onPrimary,
                )
            }
        }
        return
    }

    Column(Modifier.fillMaxWidth()) {
        // 重试/网络状态不画卡片：它是瞬时的，卡片会在列表底部反复出现消失、把内容顶来顶去。
        // 状态改由输入框上方的实时状态行显示（见 StreamStatusRow）。
        val errText = msg.error
        // 出错的 assistant 消息通常还带着 reasoning/工具部分，不能要求「内容为空」才显示错误卡，
        // 否则错误就整条消失（只有那一小段思考卡）。
        if (errText != null) {
            ConversationCard(
                title = "错误",
                body = friendlyError(errText),
                detail = detail,
                icon = MiuixIcons.Symbol.Error1,
                isError = true,
                onOpen = { onOpenCard("错误", errText, true) },
            )
        }
        val entries = buildList {
            msg.parts.forEach {
                // 空 reasoning（text 为空串）不渲染：否则界面上会多出一个空白「思考」胶囊，
                // 而且它总跟在正在运行的 Shell 后面，看起来像卡住。（2026-12-06 用户报告）
                if (it is Part.Reasoning && it.text.isBlank()) return@forEach
                add(PartEntry(it, msg.tokens?.hitRate))
            }
            if (msg.parts.isEmpty() && msg.text.isNotBlank()) add(PartEntry(Part.Text(msg.text), msg.tokens?.hitRate))
        }
        PartsMasonry(
            entries = entries,
            detail = detail,
            model = model,
            onOpenReasoning = onOpenReasoning,
            onOpenTool = onOpenTool,
            baseDir = baseDir,
            onBackground = onBackground,
            onOpenPath = onOpenPath,
            onOpenSubagent = onOpenSubagent,
        )
    }
}

/** 共享的贪吃蛇网格：把一串卡片（可跨多条 assistant 消息）按最矮列排布，正文单独成段。 */

@Composable
private fun PartsMasonry(
    entries: List<PartEntry>,
    detail: String,
    model: AppModel,
    onOpenReasoning: (String) -> Unit,
    onOpenTool: (Part.Tool) -> Unit,
    baseDir: String = "",
    onBackground: () -> Unit = {},
    onOpenPath: ((String) -> Unit)? = null,
    onOpenSubagent: ((Part.Tool) -> Unit)? = null,
) {
    // 多个分组（正文/网格段）必须有 Column 容器，否则会全部叠在同一个位置
    Column(Modifier.fillMaxWidth()) {
    remember(entries) { entryGroups(entries) }.forEach { group ->
        val text = group.text
        if (group.fullWidth) {
            group.entries.forEach { entry ->
                val part = entry.part
                if (part is Part.Tool) {
                    SubagentCard(
                        part = part,
                        rate = entry.rate,
                        onOpen = if (onOpenSubagent != null) {
                            { onOpenSubagent(part) }
                        } else {
                            { onOpenTool(part) }
                        },
                    )
                }
            }
        } else if (text != null) {
            // 正文永远单独占一行：前后留出间距，卡片的行流在这里强制断开
            AssistantTextBlock(text, onOpenPath)
        } else {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val gap = 3.dp
                val columns = capsuleColumns(detail, maxWidth)
                // 严格贪吃蛇：按卡片顺序一行填满 columns 个，再开始下一行
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 1.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    group.entries.chunked(columns).forEach { rowEntries ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(gap),
                            verticalAlignment = Alignment.Top,
                        ) {
                            rowEntries.forEach { entry ->
                                Box(Modifier.weight(1f)) {
                                    when (val part = entry.part) {
                                        is Part.Reasoning -> ReasoningBlock(
                                            part.text,
                                            detail,
                                            onOpenReasoning = onOpenReasoning,
                                            rate = entry.rate,
                                        )
                                        is Part.Tool -> ToolBlock(
                                            part,
                                            detail,
                                            onOpenTool,
                                            entry.rate,
                                            baseDir,
                                            onBackground,
                                            onOpenPath,
                                            model = model,
                                        )
                                        else -> {}
                                    }
                                }
                            }
                            // 最后一行不足列数时补空位，保证每张卡宽度一致
                            repeat(columns - rowEntries.size) {
                                Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }
    }
    }
}

/** 连续 assistant 消息合并后的渲染：所有 parts 共享一个贪吃蛇网格，卡片之间没有消息分界。 */

@Composable
internal fun AssistantRunItem(
    messages: List<Msg>,
    detail: String,
    model: AppModel,
    baseDir: String,
    onBackground: () -> Unit,
    onOpenReasoning: (String) -> Unit,
    onOpenTool: (Part.Tool) -> Unit,
    onOpenPath: ((String) -> Unit)? = null,
    onOpenSubagent: ((Part.Tool) -> Unit)? = null,
) {
    // 「无」档：整段只留一行数量汇总
    if (detail == "none") {
        val chronological = messages.reversed()
        NoneSummary(
            noneSegments(
                chronological.flatMap { it.parts },
                chronological.joinToString("\n") { it.text },
            ),
        )
        return
    }
    // run 里都是不带正文的连续 assistant 消息：按时间正序（旧→新）放进同一个贪吃蛇网格，
    // 后面的卡自动补进前面的空位。
    val entries = remember(messages) { runEntries(messages) }
    PartsMasonry(
        entries = entries,
        detail = detail,
        model = model,
        onOpenReasoning = onOpenReasoning,
        onOpenTool = onOpenTool,
        baseDir = baseDir,
        onBackground = onBackground,
        onOpenPath = onOpenPath,
        onOpenSubagent = onOpenSubagent,
    )
}

/** 渲染扁平化后的某一行；未拆分的 run 仍然走原来的整块渲染。 */
@Composable
internal fun ChatRowContent(
    row: RunRow,
    frozenReasoning: String?,
    model: AppModel,
    detail: String,
    baseDir: String,
    onBackground: () -> Unit,
    onOpenReasoning: (String) -> Unit,
    onOpenTool: (Part.Tool) -> Unit,
    onOpenPath: ((String) -> Unit)?,
    onOpenCard: (String, String, Boolean) -> Unit,
    onOpenSubagent: ((Part.Tool) -> Unit)?,
    onLongPressUser: (Msg) -> Unit,
) {
    val pathChecker: suspend (List<String>) -> Set<String> = remember(model, model.serverUrl, baseDir) {
        { paths -> model.existingPaths(paths, baseDir) }
    }
    CompositionLocalProvider(
        LocalMarkdownPathChecker provides pathChecker,
    ) {
        when (row) {
        is RunRow.Text -> AssistantTextBlock(row.text, onOpenPath)
        is RunRow.NoneBody -> AssistantTextBlock(row.text, onOpenPath)
        is RunRow.NoneInfo -> top.yukonga.miuix.kmp.basic.Text(
            row.text,
            style = MiuixTheme.textStyles.footnote2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            modifier = Modifier.padding(vertical = 2.dp),
        )
        is RunRow.Full -> {
            val part = row.entry.part
            if (part is Part.Tool) {
                SubagentCard(
                    part = part,
                    rate = row.entry.rate,
                    onOpen = if (onOpenSubagent != null) {
                        { onOpenSubagent(part) }
                    } else {
                        { onOpenTool(part) }
                    },
                )
            }
        }
        is RunRow.Cards -> Row(
            Modifier.fillMaxWidth().padding(vertical = 1.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalAlignment = Alignment.Top,
        ) {
            row.entries.forEach { entry ->
                Box(Modifier.weight(1f)) {
                    when (val part = entry.part) {
                        is Part.Reasoning -> ReasoningBlock(
                            part.text,
                            detail,
                            onOpenReasoning = onOpenReasoning,
                            rate = entry.rate,
                        )
                        is Part.Tool -> ToolBlock(
                            part,
                            detail,
                            onOpenTool,
                            entry.rate,
                            baseDir,
                            onBackground,
                            onOpenPath,
                            model = model,
                        )
                        else -> {}
                    }
                }
            }
            // 最后一行不足列数时补空位，保证每张卡宽度一致
            repeat(row.columns - row.entries.size) {
                Spacer(Modifier.weight(1f))
            }
        }
        is RunRow.Run -> {
            val run = row.run
            if (run.messages.size == 1) {
                MessageItem(
                    msg = model.displayMessage(run.messages[0], frozenReasoning),
                    detail = detail,
                    model = model,
                    baseDir = baseDir,
                    onBackground = onBackground,
                    onOpenReasoning = onOpenReasoning,
                    onLongPressUser = onLongPressUser,
                    onOpenTool = onOpenTool,
                    onOpenPath = onOpenPath,
                    onOpenCard = onOpenCard,
                    onOpenSubagent = onOpenSubagent,
                )
            } else {
                AssistantRunItem(
                    messages = run.messages.map { model.displayMessage(it, frozenReasoning) },
                    detail = detail,
                    model = model,
                    baseDir = baseDir,
                    onBackground = onBackground,
                    onOpenReasoning = onOpenReasoning,
                    onOpenTool = onOpenTool,
                    onOpenPath = onOpenPath,
                    onOpenSubagent = onOpenSubagent,
                )
            }
        }
        }
    }
}

@Composable
private fun AssistantText(text: String, onOpenPath: ((String) -> Unit)? = null) {
    if (text.isBlank()) return
    val modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)
    val plain = remember(text) { plainMarkdownParagraph(text) }
    if (plain != null) {
        SelectionContainer(modifier) {
            Text(plain, style = MiuixTheme.textStyles.body1, modifier = Modifier.padding(vertical = 1.dp))
        }
    } else {
        MarkdownText(text, modifier, onOpenPath = onOpenPath)
    }
}

/**
 * 正文在聊天流里的统一容器：全宽、上下留白固定。
 * 流式区和消息网格共用，正文从下面搬进消息时高度不变（否则会跳一下）。
 */

@Composable
private fun AssistantTextBlock(text: String, onOpenPath: ((String) -> Unit)? = null) {
    if (text.isBlank()) return
    Box(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        AssistantText(text, onOpenPath)
    }
}

/** 工具卡片正文最多预览的行数：超过就显示「… 展开」，所有工具共用这一个阈值。 */

@Composable
private fun Footer(msg: Msg) {
    val tokens = msg.tokens ?: return
    val dark = MiuixTheme.colorScheme.background.luminanceIsDark()
    val color = rateColor(tokens.hitRate, dark)
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(top = 2.dp, bottom = 2.dp),
    ) {
        Box(
            Modifier
                .size(7.dp)
                .background(color, RoundedCornerShape(4.dp)),
        )
        Text(
            "命中 ${rateLabel(tokens.hitRate)}",
            style = MiuixTheme.textStyles.footnote2,
            color = color,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            "in ${formatTokens(tokens.input)} · cache ${formatTokens(tokens.cacheRead)} · out ${formatTokens(tokens.outputAll)}",
            style = MiuixTheme.textStyles.footnote2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
        if (msg.cost > 0) {
            Text(
                formatCost(msg.cost),
                style = MiuixTheme.textStyles.footnote2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
    }
}

@Composable
internal fun LiveBubble(
    model: AppModel,
    text: String,
    sending: Boolean,
    onOpenPath: ((String) -> Unit)? = null,
) {
    Column(Modifier.fillMaxWidth()) {
        // 思考卡只从消息网格中出，底部不订阅逐字变化的思考内容。
        val remaining = model.liveTextRemainder(text)
        if (remaining.isNotBlank()) {
            AssistantTextBlock(remaining, onOpenPath)
        } else if (sending) {
            // 重试/网络抖动只在这里显示，不占消息列表：位置固定，不会把上面的卡片顶来顶去。
            // 左边是正常状态（思考中 / 第 N 步 / 执行工具），右边是尝试性的网络状态。
            val retryMsg = model.messages.lastOrNull()?.takeIf { it.isAssistant && it.retryAttempt != null }
            var now by remember { mutableStateOf(System.currentTimeMillis()) }
            LaunchedEffect(retryMsg?.retryAt) {
                if (retryMsg != null) {
                    while (true) {
                        delay(1000)
                        now = System.currentTimeMillis()
                    }
                }
            }
            // 服务端的 retry 字段可能在一轮重试成功后仍然残留在最后一条消息上。
            // 只把它当成「预定重试时间还没到」的瞬时状态：到点后（或已有内容时）不再显示。
            val retry = retryMsg?.takeIf { m ->
                val at = m.retryAt
                if (at != null) now < at + 2_000
                else m.text.isBlank() && m.parts.isEmpty()
            }
            val network = if (retry != null) {
                buildString {
                    append("重试 ").append(retry.retryAttempt)
                    retry.retryAt?.let { at ->
                        append(" · ").append(((at - now) / 1000).coerceAtLeast(0)).append("s")
                    }
                }
            } else {
                model.networkState
            }
            Row(
                Modifier.fillMaxWidth().padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircularProgressIndicator(modifier = Modifier.size(12.dp), strokeWidth = 1.5.dp)
                Spacer(Modifier.width(8.dp))
                // 常态状态靠左
                Text(
                    model.statusLine.ifBlank { "正在生成…" },
                    style = MiuixTheme.textStyles.footnote2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                // 尝试性的网络状态靠右，不抢正文的位置
                if (!network.isNullOrBlank()) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        network,
                        style = MiuixTheme.textStyles.footnote2,
                        fontSize = AndrocTextSize.Badge,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.75f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.End,
                    )
                }
            }
        }
    }
}

/**
 * 子代理会话的只读页：完整沿用聊天里的卡片样式，默认「小」档，没有输入框、模型/模式选择。
 * 内容每 2s 拉一次，子代理还在跑的时候能看到它长出来。
 */
