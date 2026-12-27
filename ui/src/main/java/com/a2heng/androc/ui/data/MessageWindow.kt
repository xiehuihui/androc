package com.a2heng.androc.ui.data

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.io.IOException

/** 缺少必要字段不能当成空历史，否则一次坏响应就会清除已确认的窗口。 */
internal fun parseMessagePage(body: JsonElement): MessagesPage {
    val page = body as? JsonObject ?: throw IOException("消息页格式错误")
    val data = page["data"] as? JsonArray ?: throw IOException("消息页缺少记录")
    val rows = data.map { element ->
        val row = element as? JsonObject ?: throw IOException("消息记录格式错误")
        if (row.str("id").isNullOrBlank() || row.str("type").isNullOrBlank()) {
            throw IOException("消息缺少标识或类型")
        }
        parseMessage(row)
    }
    return MessagesPage(rows, page.obj("cursor")?.str("next"))
}

internal fun List<Msg>.liveAssistant(id: String): Msg? {
    val matchLatest = id.isBlank()
    return lastOrNull { it.isAssistant && (matchLatest || it.id == id) }
}

/** 服务端正文可能只是流式正文的前缀，前 40 字相同不能证明已经全部落盘。 */
internal fun remainingText(live: String, msg: Msg): String {
    var offset = 0
    for (part in msg.parts) {
        if (part !is Part.Text || part.text.isEmpty()) continue
        if (live.startsWith(part.text, offset)) {
            offset += part.text.length
            if (offset == live.length) return ""
        } else if (part.text.startsWith(live) && offset == 0) {
            return ""
        }
    }
    if (offset > 0) return live.substring(offset)
    if (msg.text.isBlank()) return live
    return if (msg.text.startsWith(live)) "" else live.removePrefix(msg.text)
}

internal fun visibleMessage(msg: Msg): Boolean = when {
    msg.isUser || msg.isError -> true
    msg.isAssistant -> msg.parts.isNotEmpty() || msg.text.isNotBlank() || msg.error != null
    msg.isCompaction -> msg.text.isNotBlank() || msg.error != null
    else -> false
}

/** 服务端倒序，head 始终取自过滤前的响应，不能用 SSE 提前插入的用户行判断连续性。 */
internal data class MessageWindow(
    val head: String?,
    val rows: List<Msg>,
    val next: String?,
    val joined: Boolean,
)

// 旧页头可能已被提交回退删除。限制自动追赶，未连接的历史仍可从新游标上翻。
private const val MAX_CATCH_UP_PAGES = 8

internal suspend fun readMessageWindow(
    anchor: String?,
    cursor: String? = null,
    revert: String = "",
    fetch: suspend (String?) -> MessagesPage,
): MessageWindow {
    val visited = mutableSetOf<String>()
    val rows = mutableListOf<Msg>()
    var next = cursor
    var head: String? = null
    var joined = false
    var visible = false
    var beforeRevert = revert.isBlank() || cursor != null
    do {
        currentCoroutineContext().ensureActive()
        val page = fetch(next)
        for (msg in page.messages) {
            if (!beforeRevert) {
                if (msg.id == revert) beforeRevert = true
                continue
            }
            if (head == null && msg.id.isNotBlank()) head = msg.id
            if (msg.id == anchor) joined = true
            if (visibleMessage(msg)) {
                rows.add(msg)
                visible = true
            } else if (msg.shellCompletion != null) {
                rows.add(msg)
            }
        }
        next = page.next?.takeIf { it.isNotBlank() }
        if (next == null) break
        check(next != cursor && visited.add(next)) { "消息分页游标重复" }
        // 初次加载和上翻都要跳过整页隐藏消息，否则没有可供触发上翻的行。
        if (beforeRevert && visible &&
            (anchor == null || joined || visited.size >= MAX_CATCH_UP_PAGES)
        ) break
    } while (true)
    check(beforeRevert) { "未找到消息回退边界" }
    return MessageWindow(head, rows, next, joined)
}

/** 依照服务端顺序补齐缺行，也更新同 ID 内容。保留本地错误卡和响应期间到达的事件。 */
internal fun mergeMessageWindow(
    previous: List<Msg>,
    window: MessageWindow,
    atStart: List<Msg> = previous,
): List<Msg> {
    // 高频路径：整页与已显示的末尾逐条对齐。内容不变就直接复用原列表，
    // 只变更了同 ID 的工具或正文时也只替换变更行。错位或跨页则走通用合并。
    val rows = window.rows
    if (window.joined && rows.size <= previous.size) {
        var changed: ArrayList<Msg>? = null
        var aligned = true
        for (i in rows.indices) {
            val index = previous.lastIndex - i
            val old = previous[index]
            val fresh = rows[i]
            if (old.id != fresh.id || !visibleMessage(fresh)) {
                aligned = false
                break
            }
            if (old != fresh) {
                if (changed == null) changed = ArrayList(previous)
                changed[index] = fresh
            }
        }
        if (aligned) return changed ?: previous
    }

    val positions = mutableMapOf<String, Int>()
    val fresh = window.rows.asReversed().filter {
        visibleMessage(it) && positions.putIfAbsent(it.id, positions.size) == null
    }
    // 未接上旧页头时不能直接拼接两个区间。新游标负责上翻，保留本地错误和在途用户事件。
    if (!window.joined) {
        val oldIds = if (atStart === previous) null else atStart.mapTo(hashSetOf()) { it.id }
        return fresh + previous.filter {
            it.id !in positions && (it.isError || (it.isUser && oldIds != null && it.id !in oldIds))
        }
    }
    val result = ArrayList<Msg>(maxOf(previous.size, fresh.size))
    var index = 0
    for (old in previous) {
        val position = positions[old.id]
        if (position == null) {
            result.add(old)
        } else {
            while (index <= position) result.add(fresh[index++])
        }
    }
    while (index < fresh.size) result.add(fresh[index++])
    return result
}
