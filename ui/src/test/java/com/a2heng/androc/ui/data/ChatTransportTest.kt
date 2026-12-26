package com.a2heng.androc.ui.data

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import kotlinx.coroutines.flow.produceIn
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 只在 JVM 测试中创建临时回环服务，经过真实 HTTP、SSE 读取器与 JSON 解析。 */
class ChatTransportTest {
    @Test(timeout = 15000)
    fun burstDisconnectAndPageRecovery() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val tokens = List(512) { "片段$it" }
        val events = buildString {
            append(": heartbeat\n\n")
            tokens.forEach {
                append("""data: {"type":"session.text.delta.1","data":{"sessionID":"s","delta":"$it"}}""")
                append("\n\n")
            }
        }
        val content = tokens.joinToString("")
        val tools = (39 downTo 1).joinToString(",") {
            """{"type":"assistant","id":"t$it","content":[{"type":"tool","id":"call$it","name":"read","state":{"status":"completed"}}]}"""
        }
        val first = """{"data":[{"type":"assistant","id":"final","content":[{"type":"text","text":"$content"}]},$tools],"cursor":{"next":"more+1"}}"""
        val second = """{"data":[{"type":"user","id":"new","text":"question"},{"type":"user","id":"old","text":"before"}]}"""
        server.createContext("/") { exchange ->
            val sse = exchange.requestURI.path == "/api/event"
            val body = when {
                sse -> events
                exchange.requestURI.rawQuery?.contains("cursor=more%2B1") == true -> second
                else -> first
            }.toByteArray()
            exchange.responseHeaders.add("Content-Type", if (sse) "text/event-stream" else "application/json")
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            val client = OcClient("http://127.0.0.1:${server.address.port}", "")
            val live = StringBuilder()
            client.events().produceIn(this).consumeChatEvents { event, merged ->
                assertEquals("session.text.delta", eventName(event.str("type")!!))
                live.append(merged ?: event.obj("data")!!.str("delta"))
            }
            assertEquals(content, live.toString())
            val window = readMessageWindow("old") { client.messagesPage("s", cursor = it) }
            assertTrue(window.joined)
            val before = listOf(Msg("old", "user", 0), Msg("new", "user", 1))
            val result = mergeMessageWindow(before, window)
            assertEquals(listOf("old", "new") + (1..39).map { "t$it" } + "final", result.map { it.id })
            assertEquals(content, (result.last().parts.single() as Part.Text).text)
            assertEquals(39, result.flatMap { it.parts }.filterIsInstance<Part.Tool>().size)
        } finally {
            server.stop(0)
        }
    }
}
