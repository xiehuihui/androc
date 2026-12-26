package com.a2heng.androc.ui.data

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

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
