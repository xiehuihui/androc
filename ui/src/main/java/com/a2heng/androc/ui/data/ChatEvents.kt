package com.a2heng.androc.ui.data

import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.JsonObject

private val eventVersion = Regex("\\.\\d+$")

internal fun eventName(raw: String): String =
    if (raw.lastOrNull()?.isDigit() == true) raw.replace(eventVersion, "") else raw

private fun JsonObject.deltaData(): JsonObject? {
    val raw = str("type") ?: return null
    val name = eventName(raw)
    if (name != "session.text.delta" && name != "session.reasoning.delta") return null
    val data = obj("data") ?: obj("properties") ?: return null
    return data.takeIf { !it.str("sessionID").isNullOrBlank() && it.str("delta") != null }
}

/**
 * 只合并已在 SSE 通道排队的连续增量。不等待下一条，不跨会话、步骤、内容块或控制事件。
 * 一轮最多读 64 条，避免持续输入时迟迟不提交文本。
 */
internal suspend fun ReceiveChannel<JsonObject>.consumeChatEvents(
    handle: (JsonObject, String?) -> Unit,
) {
    var pending: JsonObject? = null
    try {
        while (true) {
            currentCoroutineContext().ensureActive()
            val event = pending ?: receiveCatching().getOrNull() ?: break
            pending = null
            val first = event.deltaData()
            var text: StringBuilder? = null
            if (first != null) {
                for (i in 1 until 64) {
                    val next = tryReceive().getOrNull() ?: break
                    val data = next.deltaData()
                    if (data == null || next["type"] != event["type"] ||
                        data["sessionID"] != first["sessionID"] ||
                        data["assistantMessageID"] != first["assistantMessageID"] ||
                        data["partID"] != first["partID"] || data["id"] != first["id"]
                    ) {
                        pending = next
                        break
                    }
                    if (text == null) text = StringBuilder(first.str("delta").orEmpty())
                    text.append(data.str("delta"))
                }
            }
            handle(event, text?.toString())
        }
    } finally {
        cancel()
    }
}
