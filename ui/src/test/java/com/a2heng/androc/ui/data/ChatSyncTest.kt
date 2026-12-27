package com.a2heng.androc.ui.data

import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.*
import org.junit.Test

class ChatSyncTest {
    @Test fun missingLiveStepNeverUsesAnEarlierReply() {
        val earlier = Msg("old", "assistant", 1L, text = "相同开头")
        val user = Msg("user", "user", 2L)
        val new = Msg("new", "assistant", 3L, text = "相同")
        val history = listOf(earlier, user)
        assertNull(history.liveAssistant("new"))
        assertNull(history.liveAssistant("user"))
        assertSame(earlier, history.liveAssistant(""))
        val updated = history + new
        assertSame(new, updated.liveAssistant("new"))
        assertSame(earlier, updated.liveAssistant("old"))
        assertSame(new, updated.liveAssistant(" "))
        assertEquals("开头", remainingText("相同开头", updated.liveAssistant("new")!!))
    }

    @Test fun oneActiveReadAndLastEventWins() = runBlocking {
        val response = CompletableDeferred<Set<String>>()
        val applied = mutableListOf<Set<String>>()
        var calls = 0
        val sync = ActiveSessionSync(this, { calls++; response.await() }, { applied.add(it) })
        val readers = List(3) { async(start = CoroutineStart.UNDISPATCHED) { sync.refresh() } }
        sync.noteEvent("old", false)
        sync.noteEvent("new", true)
        sync.noteEvent("new", false)
        sync.noteEvent("next", true)
        response.complete(setOf("old", "unchanged"))
        readers.forEach { assertTrue(it.await()) }
        assertEquals(1, calls)
        assertEquals(1L, sync.revision)
        assertEquals(listOf(setOf("unchanged", "next")), applied)
        assertTrue(sync.refresh())
        assertEquals(2, calls)
        assertEquals(setOf("old", "unchanged"), applied.last())
    }

    @Test fun failedOrCancelledReadDoesNotClearActiveSessions() = runBlocking {
        var applied = false
        val broken = ActiveSessionSync(this, { throw IOException() }, { applied = true })
        assertFalse(broken.refresh())
        assertEquals(0L, broken.revision)
        val started = CompletableDeferred<Unit>()
        val response = CompletableDeferred<Set<String>>()
        val sync = ActiveSessionSync(this, { started.complete(Unit); response.await() }, { applied = true })
        val reader = async { sync.refresh() }
        started.await()
        sync.cancel()
        response.complete(emptySet())
        reader.join()
        assertTrue(reader.isCancelled)
        assertFalse(applied)
    }

    private fun event(type: String, text: String, sid: String = "s", step: String = "a", part: String = "p") =
        buildJsonObject {
            put("type", type)
            put("data", buildJsonObject {
                put("sessionID", sid)
                put("assistantMessageID", step)
                put("partID", part)
                put("delta", text)
            })
        }

    @Test fun burstNeverCrossesControlSessionStepOrPart() = runBlocking {
        val channel = Channel<JsonObject>(Channel.UNLIMITED)
        val delta = "session.text.delta.1"
        val input = listOf(
            event(delta, "你"), event(delta, "好"), event(delta, " ", sid = "other"),
            event(delta, "A"), event(delta, "B", step = "b"), event(delta, "C", part = "q"),
            event("session.reasoning.delta", "D"), event("session.reasoning.delta", "E"),
            event("session.text.ended", "end"), event(delta, "F"), event(delta, "G", sid = ""),
        )
        input.forEach { channel.send(it) }
        channel.close()
        val output = mutableListOf<String>()
        channel.consumeChatEvents { e, combined -> output += combined ?: e.obj("data")!!.str("delta")!! }
        assertEquals(listOf("你好", " ", "A", "B", "C", "DE", "end", "F", "G"), output)
        assertEquals("session.text.delta", eventName(delta))
        assertEquals("session.v2.delta", eventName("session.v2.delta"))
    }

    @Test fun boundedBurstPreservesEveryCharacterAndFirstEventDoesNotWait() = runBlocking {
        val channel = Channel<JsonObject>(Channel.UNLIMITED)
        val single = CompletableDeferred<String>()
        val output = mutableListOf<String>()
        val reader = async(start = CoroutineStart.UNDISPATCHED) {
            channel.consumeChatEvents { e, combined ->
                val delta = combined ?: e.obj("data")!!.str("delta")!!
                output.add(delta)
                single.complete(delta)
            }
        }
        channel.send(event("session.text.delta", "first"))
        assertEquals("first", kotlinx.coroutines.withTimeout(2000) { single.await() })
        repeat(129) { channel.send(event("session.text.delta", "x")) }
        channel.close()
        reader.await()
        assertEquals(listOf(5, 64, 64, 1), output.map { it.length })
        assertEquals("first" + "x".repeat(129), output.joinToString(""))
    }

    @Test fun malformedPagesDoNotMasqueradeAsEmptyHistory() {
        val bad = listOf("null", "{}", """{"data":{}}""", """{"data":[null]}""",
            """{"data":[{"type":"user"}]}""", """{"data":[{"id":"m"}]}""")
        for (input in bad) {
            assertThrows(IOException::class.java) { parseMessagePage(Json.parseToJsonElement(input)) }
        }
        val valid = parseMessagePage(Json.parseToJsonElement("""{"data":[],"cursor":{"next":"older"}}"""))
        assertEquals(MessagesPage(emptyList(), "older"), valid)
    }

    @Test fun partialTextIsNotHiddenByCommonPrefix() {
        val prefix = "甲".repeat(96)
        val tail = "乙".repeat(96)
        val persisted = Msg("a", "assistant", 1L, parts = listOf(Part.Text(prefix)))
        assertEquals(tail, remainingText(prefix + tail, persisted))
        assertEquals("", remainingText(prefix, persisted))
        assertEquals(tail, remainingText(tail, persisted))
        val divergent = "甲".repeat(40) + "不同"
        assertEquals(divergent, remainingText(divergent, persisted))
        val multi = persisted.copy(parts = listOf(Part.Text(prefix), Part.Reasoning(""), Part.Text(tail)))
        assertEquals("续", remainingText(prefix + tail + "续", multi))
        assertEquals("", remainingText(tail, multi))
    }

    @Test fun identicalTailIsReusedAndChangesReplaceOnlyOneRow() {
        val old = List(4000) { Msg("m$it", "assistant", it.toLong(), text = "text $it") }
        val page = old.takeLast(40).asReversed().map { it.copy() }
        val window = MessageWindow(page.first().id, page, null, joined = true)
        assertSame(old, mergeMessageWindow(old, window))
        val changed = page.toMutableList()
        changed[8] = changed[8].copy(text = "changed")
        val merged = mergeMessageWindow(old, window.copy(rows = changed))
        assertEquals("changed", merged[old.lastIndex - 8].text)
        assertEquals(1, merged.indices.count { merged[it] !== old[it] })
        assertEquals("text 3991", old[3991].text)
    }
}
