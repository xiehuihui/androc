package com.a2heng.androc

import android.content.Context
import android.util.Log
import com.a2heng.androc.ui.data.AutomationBridge
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.Locale

/**
 * Loopback automation API (developer tool).
 *
 * GET  /state                    -> {ui, connected, serverUrl, local, saved}
 * POST /connect?url=&password=   -> connect/remember a server
 * POST /start-local              -> start the installed component and connect
 *
 * Bound to 127.0.0.1:42100, token header X-Androc-Token: androc-local-dev.
 * This is a development surface; it is not exposed on the LAN.
 */
object AutomationServer {
    private const val TAG = "AutomationServer"
    private const val PORT = 42100
    private const val TOKEN = "androc-local-dev"

    @Volatile
    private var started = false

    @Volatile
    private var context: Context? = null

    @Synchronized
    @JvmStatic
    fun start(ctx: Context?) {
        if (ctx != null) context = ctx.applicationContext
        if (started) return
        started = true
        Thread({ loop() }, "automation-api").apply {
            isDaemon = true
            start()
        }
    }

    private fun loop() {
        try {
            ServerSocket(PORT, 8, InetAddress.getByName("127.0.0.1")).use { server ->
                Log.i(TAG, "automation API on 127.0.0.1:$PORT")
                while (true) {
                    val socket = server.accept()
                    Thread({ handle(socket) }, "automation-conn").start()
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "server failed", e)
            started = false
        }
    }

    private fun handle(socket: Socket) {
        try {
            socket.use { s ->
                BufferedInputStream(s.getInputStream()).use { input ->
                    BufferedOutputStream(s.getOutputStream()).use { out ->
                        val request = readLine(input) ?: return
                        val parts = request.split(" ")
                        val method = if (parts.isNotEmpty()) parts[0].uppercase(Locale.US) else ""
                        val target = if (parts.size > 1) parts[1] else "/"
                        val headers = HashMap<String, String>()
                        var line = readLine(input)
                        while (line != null && line.isNotEmpty()) {
                            val i = line.indexOf(':')
                            if (i > 0) {
                                headers[line.substring(0, i).trim().lowercase(Locale.US)] =
                                    line.substring(i + 1).trim()
                            }
                            line = readLine(input)
                        }
                        if (TOKEN != headers["x-androc-token"]) {
                            respond(out, 401, "{\"error\":\"token\"}")
                            return
                        }
                        val contentLength = headers["content-length"]?.toIntOrNull() ?: 0
                        val bodyBytes = ByteArray(minOf(contentLength, 1 shl 20).coerceAtLeast(0))
                        var bodyRead = 0
                        while (bodyRead < bodyBytes.size) {
                            val n = input.read(bodyBytes, bodyRead, bodyBytes.size - bodyRead)
                            if (n <= 0) break
                            bodyRead += n
                        }
                        val requestBody = String(bodyBytes, 0, bodyRead, StandardCharsets.UTF_8)
                        val q = target.indexOf('?')
                        val path = if (q < 0) target else target.substring(0, q)
                        val query = if (q < 0) "" else target.substring(q + 1)
                        val params = parseQuery(query)

                        val body: String = when {
                            path == "/state" -> AutomationBridge.state()
                            path == "/connect" && method == "POST" -> AutomationBridge.connect(
                                params["url"] ?: "",
                                params["password"] ?: "",
                            )
                            path == "/start-local" && method == "POST" -> AutomationBridge.startLocal()
                            path == "/update/check" -> AutomationBridge.updateCheck()
                            path == "/update/download" && method == "POST" -> AutomationBridge.updateDownload()
                            path == "/ping" -> "{\"ok\":true}"
                            path == "/logs" -> JSONObject()
                                .put("log", NativeRuntime.logTail(context))
                                .toString()
                            path == "/proxy" -> proxy(
                                params["path"] ?: "/api/info",
                                method,
                                requestBody,
                            )
                            path == "/musl" -> {
                                val ctx = context
                                JSONObject()
                                    .put("available", ctx != null && MuslRootfs.available(ctx))
                                    .put(
                                        "output",
                                        if (ctx == null) "" else MuslRootfs.run(
                                            ctx,
                                            params["cmd"] ?: "echo ok",
                                        ),
                                    )
                                    .toString()
                            }
                            path == "/plugins" -> JSONObject()
                                .put("plugins", JSONArray())
                                .put("note", "components are downloaded on demand")
                                .toString()
                            path == "/plugin/install" || path == "/plugin/uninstall" -> JSONObject()
                                .put("ok", false)
                                .put("message", "插件已移除；运行时组件改为按需下载安装")
                                .toString()
                            path == "/components" -> {
                                val ctx = context
                                val arr = JSONArray()
                                if (ctx != null) {
                                    for (c in PackManager.snapshot(ctx)) {
                                        arr.put(JSONObject()
                                            .put("id", c.id)
                                            .put("installed", c.installed)
                                            .put("phase", c.phase)
                                            .put("doneBytes", c.doneBytes)
                                            .put("totalBytes", c.totalBytes)
                                            .put("speedBytes", c.speedBytes)
                                            .put("phaseProgress", c.phaseProgress)
                                            .put("message", c.message)
                                            .put("error", c.error))
                                    }
                                }
                                JSONObject().put("components", arr).toString()
                            }
                            path == "/components/install" && method == "POST" -> {
                                val ctx = context
                                val id = params["module"] ?: params["id"] ?: ""
                                if (ctx == null || PackCatalog.module(id) == null) {
                                    JSONObject().put("ok", false).put("message", "unknown module").toString()
                                } else {
                                    PackManager.install(ctx, id)
                                    JSONObject().put("ok", true).put("message", "started $id").toString()
                                }
                            }
                            path == "/components/cancel" && method == "POST" -> {
                                val ctx = context
                                val id = params["module"] ?: params["id"] ?: ""
                                if (ctx != null) PackManager.cancel(ctx, id)
                                JSONObject().put("ok", true).toString()
                            }
                            path == "/components/uninstall" && method == "POST" -> {
                                val ctx = context
                                val id = params["module"] ?: params["id"] ?: ""
                                if (ctx == null) {
                                    JSONObject().put("ok", false).put("message", "no context").toString()
                                } else {
                                    val err = PackManager.uninstall(ctx, id)
                                    JSONObject().put("ok", err == null).put("message", err ?: "uninstalled").toString()
                                }
                            }
                            path == "/local" -> {
                                val ctx = context
                                JSONObject()
                                    .put("installed", ctx != null && NativeRuntime.installed(ctx))
                                    .put("version", if (ctx == null) "" else NativeRuntime.installedVersion(ctx))
                                    .put("running", NativeRuntime.running())
                                    .put("url", "http://127.0.0.1:" + (if (ctx == null) 0 else NativeRuntime.port(ctx)))
                                    .toString()
                            }
                            else -> {
                                respond(out, 404, "{\"error\":\"not found\"}")
                                return
                            }
                        }
                        respond(out, 200, body)
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "request failed", e)
        }
    }

    private fun proxy(apiPath: String, method: String, requestBody: String): String {
        val ctx = context ?: return "{\"error\":\"no context\"}"
        val port = NativeRuntime.port(ctx)
        val url = "http://127.0.0.1:$port" + (if (apiPath.startsWith("/")) apiPath else "/$apiPath")
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 2000
        c.readTimeout = 15000
        c.useCaches = false
        val auth = Base64.getEncoder().encodeToString(
            ("opencode:" + LocalRuntime.serverPassword(ctx)).toByteArray(StandardCharsets.UTF_8),
        )
        c.setRequestProperty("Authorization", "Basic $auth")
        c.setRequestProperty("Accept", "application/json")
        if ("POST" == method) {
            c.requestMethod = "POST"
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            val payload = requestBody.toByteArray(StandardCharsets.UTF_8)
            c.setFixedLengthStreamingMode(payload.size)
            c.outputStream.write(payload)
            c.outputStream.close()
        }
        val code = c.responseCode
        val input: InputStream? = if (code >= 400) c.errorStream else c.inputStream
        val out = ByteArrayOutputStream()
        if (input != null) {
            val buf = ByteArray(1 shl 16)
            var n = input.read(buf)
            while (n > 0) {
                out.write(buf, 0, n)
                n = input.read(buf)
            }
            input.close()
        }
        c.disconnect()
        if (code >= 400) {
            return JSONObject().put("status", code)
                .put("body", out.toString("UTF-8")).toString()
        }
        return out.toString("UTF-8")
    }

    private fun parseQuery(query: String?): Map<String, String> {
        val out = HashMap<String, String>()
        if (query.isNullOrEmpty()) return out
        for (pair in query.split("&")) {
            val i = pair.indexOf('=')
            val k = if (i < 0) pair else pair.substring(0, i)
            val v = if (i < 0) "" else pair.substring(i + 1)
            out[URLDecoder.decode(k, "UTF-8")] = URLDecoder.decode(v, "UTF-8")
        }
        return out
    }

    private fun readLine(input: InputStream): String? {
        val sb = StringBuilder()
        var c = input.read()
        while (c >= 0) {
            if (c == '\n'.code) break
            if (c != '\r'.code) sb.append(c.toChar())
            if (sb.length > 8192) break
            c = input.read()
        }
        return if (c < 0 && sb.isEmpty()) null else sb.toString()
    }

    private fun respond(out: OutputStream, code: Int, body: String) {
        val bytes = body.toByteArray(StandardCharsets.UTF_8)
        val head = "HTTP/1.1 $code ${if (code == 200) "OK" else "Error"}\r\n" +
            "Content-Type: application/json; charset=utf-8\r\n" +
            "Content-Length: ${bytes.size}\r\n" +
            "Connection: close\r\n\r\n"
        out.write(head.toByteArray(StandardCharsets.UTF_8))
        out.write(bytes)
        out.flush()
    }
}
