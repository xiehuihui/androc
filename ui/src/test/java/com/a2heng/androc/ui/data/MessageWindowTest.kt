package com.a2heng.androc.ui.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class MessageWindowTest {
    private fun row(n: Int) = Msg("m$n", "user", n.toLong(), "text$n")
    private fun page(rows: List<Msg>, offset: String?): MessagesPage {
        val start = offset?.toInt() ?: 0
        val end = minOf(start + 40, rows.size)
        return MessagesPage(rows.subList(start, end), end.takeIf { it < rows.size }?.toString())
    }

    @Test fun recoversGapAndPreservesOlderCursor() = runBlocking {
        for (gap in listOf(0, 1, 39, 40, 41, 44, 81, 123)) {
            val server = (80 + gap downTo 1).map(::row)
            val old = (41..80).map(::row)
            val calls = mutableListOf<String?>()
            val window = readMessageWindow("m80") { calls.add(it); page(server, it) }
            assertTrue(window.joined)
            assertEquals(1 + gap / 40, calls.size)
            assertEquals(server.first().id, window.head)
            val optimistic = if (gap > 0) old + server.first() else old
            val latest = mergeMessageWindow(optimistic, window)
            assertEquals(server.asReversed(), (1..40).map(::row) + latest)
        }
    }

    @Test fun rawHeadSurvivesFilteringAndSameIdGrowth() = runBlocking {
        val short = row(1).copy(role = "assistant", text = "x".repeat(96))
        val long = short.copy(text = "x".repeat(192))
        val idle = row(2).copy(role = "idle")
        val initial = readMessageWindow(null) { MessagesPage(listOf(idle, short), null) }
        assertEquals(idle.id, initial.head)
        val error = row(0).copy(role = "error", error = "retry")
        val update = readMessageWindow(initial.head) { MessagesPage(listOf(idle, long), "older") }
        assertTrue(update.joined)
        assertEquals(listOf(error, long), mergeMessageWindow(listOf(error, short), update))
    }

    @Test fun hiddenPagesDoNotStopHistoryOrExposeRevertedRows() = runBlocking {
        val hidden = row(3).copy(role = "assistant", text = "")
        val older = readMessageWindow(null, "first") {
            if (it == "first") MessagesPage(listOf(hidden), "second") else MessagesPage(listOf(row(2)), null)
        }
        assertNull(older.next)
        assertEquals(listOf(row(2)), older.rows)
        val window = readMessageWindow(null, revert = "m2") {
            if (it == null) MessagesPage(listOf(row(3)), "b") else MessagesPage(listOf(row(2), row(1)), null)
        }
        assertEquals(listOf(row(1)), window.rows)
        assertEquals("m1", window.head)
    }

    @Test fun staleHeadCannotSpliceDisjointHistory() = runBlocking {
        val server = (400 downTo 1).map(::row)
        val window = readMessageWindow("deleted") { page(server, it) }
        assertFalse(window.joined)
        assertEquals("320", window.next)
        assertEquals(server.take(320), window.rows)
        val old = listOf(row(0), row(-1).copy(role = "error"))
        val merged = mergeMessageWindow(old + row(401), window, old)
        assertEquals(server.take(320).asReversed() + old.last() + row(401), merged)
    }

    @Test fun firstPageKeepsConcurrentUserAfterServerRows() = runBlocking {
        val window = readMessageWindow(null) { MessagesPage(listOf(row(2), row(1)), null) }
        assertEquals((1..3).map(::row), mergeMessageWindow(listOf(row(3)), window, emptyList()))
    }

    @Test fun slowFetchCoalescesButTerminalConfirmationWins() {
        val reload = MessageReload()
        assertEquals(350L, reload.schedule(0, false, false))
        assertEquals(100L, reload.schedule(20, true, false))
        assertNull(reload.schedule(30, true, false))
        assertFalse(reload.onDeadline(busy = true))
        repeat(10) { assertFalse(reload.onPoll(busy = true)) }
        assertTrue(reload.pending)
        reload.onFetchStarted()
        assertFalse(reload.pending)
        assertEquals(280L, reload.schedule(200, true, false))
        assertNull(reload.schedule(210, false, true))
        assertNull(reload.schedule(215, false, false))
        assertTrue(reload.onDeadline(busy = true))
        assertFalse(reload.pending)
    }

    @Test fun invalidCursorOrTransportFailureDoesNotPublishPartialResults() = runBlocking {
        val cycle = runCatching {
            readMessageWindow("absent") { MessagesPage(listOf(row(2)), "same") }
        }
        assertTrue(cycle.exceptionOrNull() is IllegalStateException)
        val failed = runCatching {
            readMessageWindow("m1") { if (it != null) throw IOException() else MessagesPage(listOf(row(2)), "b") }
        }
        assertTrue(failed.exceptionOrNull() is IOException)
    }
}
