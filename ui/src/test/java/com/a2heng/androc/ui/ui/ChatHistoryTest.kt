package com.a2heng.androc.ui.ui

import com.a2heng.androc.ui.data.Msg
import com.a2heng.androc.ui.data.Part
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class ChatHistoryTest {
    @Test fun plainParagraphPreservesIndentAndDefersFormattingAndPaths() {
        assertEquals("  流式输出", plainMarkdownParagraph("  流式输出  "))
        assertEquals("回复 42", plainMarkdownParagraph("回复 42"))
        for (input in listOf(
            "  ", "# 标题", "  > 引用", "  1) 有序", "1. 有序", "- 项目", "+ 项目",
            "___", "---", "**粗体**", "斜体 *x*", "~~删除~~", "`src/main`", "```kt",
            "![图](a)", "[链接](ref)", "打开 file.mp4", "/demo/a.png", "| 列 |\n| -- |", "a\nb",
        )) assertNull(input, plainMarkdownParagraph(input))
    }

    private fun assistant(i: Int) = Msg("a$i", "assistant", i.toLong(), parts = listOf(
        Part.Reasoning("think $i"),
        Part.Tool("tool$i", "read", "completed", "input", "out$i", ""),
        Part.Text("body $i"),
    ))

    @Test fun matchesFullLayoutAcrossModesStepsAndRunLimits() {
        val long = (1..90).map(::assistant)
        val user = Msg("u", "user", 100L, text = "question")
        val error = Msg("err", "error", 101L, error = "retry")
        val histories = listOf(emptyList(), long, long + user, long + user + assistant(100),
            long + error + assistant(101) + user + assistant(102))
        for (messages in histories) for (mode in listOf("none", "compact", "full", "expanded")) {
            val runs = buildRuns(messages.asReversed())
            for (id in listOf("", "a40", "a102", "pending")) for (sending in listOf(false, true)) {
                val live = liveRunKey(runs, id) ?: if (sending) {
                    runs.firstOrNull { run -> run.messages.any { it.isAssistant } }?.messages?.last()?.id
                } else null
                val expected = chatRows(runs, 2, mode, live)
                val split = historyEnd(messages, id, sending)
                val actual = ChatHistory(messages.take(split), 2, mode).withRecent(messages.drop(split), id, sending)
                assertEquals(expected, actual)
                assertEquals(actual.size, actual.map { it.key }.distinct().size)
            }
        }
    }

    @Test fun updatingLatestReplyKeepsHistoryRows() {
        val fixed = listOf(assistant(1), Msg("u", "user", 2L))
        val history = ChatHistory(fixed, 2, "compact")
        val old = history.withRecent(listOf(assistant(3)), "a3", true)
        val fresh = history.withRecent(listOf(assistant(4)), "a4", true)
        for (i in 1 until old.size) assertSame(old[i], fresh[i])
    }
}
