package com.a2heng.androc.ui.data

import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.io.IOException
import java.util.concurrent.TimeUnit

class ApiException(val code: Int, message: String) : Exception(message)

/**
 * opencode HTTP API 的极薄封装。
 *
 * 认证是 Basic：用户名固定 `opencode`，密码就是服务端 `OPENCODE_PASSWORD`。
 * 服务端没设密码时不会带 Authorization 头。
 */
class OcClient(
    rawBase: String,
    private val password: String,
    /** 网络/限流/5xx 重试时回调：attempt 从 1 开始，code 为 null 表示 IO 异常。 */
    private val onRetry: ((attempt: Int, code: Int?, reason: String) -> Unit)? = null,
    /** 一次请求最终成功/失败（重试结束后）回调，用来清掉界面上的重试提示。 */
    private val onRetryEnd: (() -> Unit)? = null,
) {

    val base: String = normalize(rawBase)

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        explicitNulls = false
    }

    private val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    /** console.opencode.ai 等外部 API 需要正常超时，不能沿用 SSE 的无限 readTimeout。 */
    private val externalHttp = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    private val authHeader: String? =
        if (password.isNotEmpty()) Credentials.basic("opencode", password) else null

    private fun request(path: String): Request.Builder {
        val b = Request.Builder().url(base + path)
        authHeader?.let { b.header("Authorization", it) }
        return b
    }

    /**
     * 普通请求带整体超时：SSE 用无限 readTimeout 可以，但普通 GET/POST 如果碰上
     * 半开的局域网连接，没有超时就会永远挂着（界面一直「同步中」）。
     */
    private suspend fun execute(
        req: Request,
        timeoutMs: Long = 30_000L,
        maxRetries: Int = MAX_RETRIES,
    ): Response {
        var attempt = 0
        while (true) {
            currentCoroutineContext().ensureActive()
            try {
                val call = http.newCall(req)
                call.timeout().timeout(timeoutMs, TimeUnit.MILLISECONDS)
                val resp = call.execute()
                if (isRetryable(resp.code) && attempt < maxRetries) {
                    val retryAfter = resp.header("Retry-After")
                        ?.toLongOrNull()?.times(1000)?.coerceIn(200L, 10_000L)
                    resp.close()
                    currentCoroutineContext().ensureActive()
                    val wait = retryAfter ?: backoff(attempt)
                    onRetry?.invoke(attempt + 1, resp.code, "HTTP ${resp.code}")
                    delay(wait)
                    attempt++
                    continue
                }
                if (attempt > 0) onRetryEnd?.invoke()
                return resp
            } catch (e: IOException) {
                currentCoroutineContext().ensureActive()
                // 超时说明连接多半已经死了：只再试一次，别让界面等上几分钟
                val maxAttempts = if (e is java.net.SocketTimeoutException) minOf(1, maxRetries) else maxRetries
                if (attempt >= maxAttempts) {
                    if (attempt > 0) onRetryEnd?.invoke()
                    throw e
                }
                val wait = backoff(attempt)
                onRetry?.invoke(attempt + 1, null, e.message ?: e.javaClass.simpleName)
                delay(wait)
                attempt++
            }
        }
    }

    private fun isRetryable(code: Int): Boolean =
        code == 408 || code == 429 || code in 500..599

    private fun backoff(attempt: Int): Long =
        minOf(1000L shl attempt, 8000L) + kotlin.random.Random.nextLong(0, 250)

    suspend fun get(path: String, maxRetries: Int = MAX_RETRIES): JsonElement {
        val resp = execute(request(path).get().build(), maxRetries = maxRetries)
        return resp.use {
            currentCoroutineContext().ensureActive()
            readJson(it)
        }
    }

    suspend fun post(
        path: String,
        body: JsonElement? = null,
        timeoutMs: Long = 30_000L,
        maxRetries: Int = MAX_RETRIES,
    ): JsonElement? {
        val payload = (body ?: JsonObject(emptyMap())).toString()
        val req = request(path)
            .post(payload.toRequestBody("application/json".toMediaType()))
            .build()
        val resp = execute(req, timeoutMs, maxRetries)
        return resp.use { r ->
            if (!r.isSuccessful) throw errorOf(r)
            val text = r.body?.string().orEmpty()
            if (text.isBlank()) null else json.parseToJsonElement(text)
        }
    }

    suspend fun put(path: String, body: JsonElement, maxRetries: Int = MAX_RETRIES): JsonElement? {
        val req = request(path)
            .put(body.toString().toRequestBody("application/json".toMediaType()))
            .build()
        val resp = execute(req, maxRetries = maxRetries)
        return resp.use { r ->
            if (!r.isSuccessful) throw errorOf(r)
            val text = r.body?.string().orEmpty()
            if (text.isBlank()) null else json.parseToJsonElement(text)
        }
    }

    suspend fun patch(path: String, body: JsonElement, maxRetries: Int = MAX_RETRIES): JsonElement? {
        val req = request(path)
            .patch(body.toString().toRequestBody("application/json".toMediaType()))
            .build()
        val resp = execute(req, maxRetries = maxRetries)
        return resp.use { r ->
            if (!r.isSuccessful) throw errorOf(r)
            val text = r.body?.string().orEmpty()
            if (text.isBlank()) null else json.parseToJsonElement(text)
        }
    }

    suspend fun delete(path: String, maxRetries: Int = MAX_RETRIES) {
        val resp = execute(request(path).delete().build(), maxRetries = maxRetries)
        resp.use { r -> if (!r.isSuccessful) throw errorOf(r) }
    }

    private fun readJson(resp: Response): JsonElement {
        if (!resp.isSuccessful) throw errorOf(resp)
        val text = resp.body?.string().orEmpty()
        if (text.isBlank()) return JsonObject(emptyMap())
        return json.parseToJsonElement(text)
    }

    private fun errorOf(resp: Response): ApiException {
        val body = try {
            resp.body?.string().orEmpty()
        } catch (_: Exception) {
            ""
        }
        val detail = try {
            val o = json.parseToJsonElement(body) as? JsonObject
            o?.str("message")
                ?: o?.obj("error")?.str("message")
                ?: o?.obj("error")?.str("type")
                ?: o?.str("_tag")
                ?: body.take(300)
        } catch (_: Exception) {
            body.take(300)
        }
        return ApiException(resp.code, "HTTP ${resp.code}: $detail")
    }

    // ---- 便捷接口 -----------------------------------------------------------

    /** 服务端的根目录（/api/location 的 directory），用来显示 ~ 相对路径。 */
    suspend fun locationRoot(): String =
        normPath((get("/api/location") as? JsonObject)?.str("directory") ?: "")

    /** 真正在跑的会话：/api/session/active 返回 { data: { ses_x: {type:"running"} } } */
    suspend fun activeSessionIds(): Set<String> {
        val body = get("/api/session/active") as? JsonObject
        val data = body?.obj("data") ?: throw IOException("会话运行状态响应不完整")
        return data.keys
    }

    suspend fun session(id: String): SessionInfo? =
        unwrapObject(get("/api/session/$id"))?.let(SessionInfo::from)

    suspend fun messages(sessionID: String): List<Msg> =
        messagesPage(sessionID, limit = 200).messages

    /**
     * 分页读取消息（对齐官方前端的做法）：
     * - 首屏 `order=desc, limit=20/40` 拿最新一页，响应里的 cursor.next 用来继续往更早翻；
     * - 翻旧消息只带 cursor，不带 order。
     */
    suspend fun messagesPage(
        sessionID: String,
        limit: Int = 40,
        order: String = "desc",
        cursor: String? = null,
        type: String? = null,
    ): MessagesPage {
        val query = buildString {
            append("?limit=").append(limit)
            if (cursor != null) {
                append("&cursor=").append(java.net.URLEncoder.encode(cursor, "UTF-8"))
            } else {
                append("&order=").append(order)
            }
            if (!type.isNullOrBlank()) append("&type=").append(urlEncode(type))
        }
        val body = get("/api/session/$sessionID/message$query")
        currentCoroutineContext().ensureActive()
        return parseMessagePage(body)
    }

    /** 完整历史：从最新一页开始，按 cursor.next 一页页往前翻（上限 20 页，防死循环）。 */
    suspend fun allMessages(sessionID: String, pageSize: Int = 200): List<Msg> {
        val out = mutableListOf<Msg>()
        var cursor: String? = null
        var pages = 0
        while (pages < 20) {
            val page = messagesPage(sessionID, limit = pageSize, cursor = cursor)
            out += page.messages
            cursor = page.next ?: break
            pages++
        }
        return out
    }

    suspend fun prompt(
        sessionID: String,
        text: String,
        delivery: String? = null,
        attachments: List<Attachment> = emptyList(),
        id: String? = null,
        skills: List<String> = emptyList(),
        agents: List<JsonElement> = emptyList(),
        metadata: JsonObject? = null,
        resume: Boolean? = null,
    ) {
        val body = buildJsonObject {
            if (!id.isNullOrBlank()) put("id", JsonPrimitive(id))
            put("text", JsonPrimitive(text))
            if (delivery != null) put("delivery", JsonPrimitive(delivery))
            if (resume != null) put("resume", JsonPrimitive(resume))
            if (metadata != null) put("metadata", metadata)
            if (skills.isNotEmpty()) {
                put("skills", buildJsonArray { skills.forEach { add(buildJsonObject { put("id", JsonPrimitive(it)) }) } })
            }
            if (agents.isNotEmpty()) put("agents", JsonArray(agents))
            if (attachments.isNotEmpty()) {
                put(
                    "files",
                    buildJsonArray {
                        attachments.forEach { a ->
                            add(
                                buildJsonObject {
                                    // v2.2.5 实际校验的是 files[].uri（data URI），
                                    // openapi.json 里的 data/source 反而会报 Missing key uri
                                    put("uri", JsonPrimitive("data:${a.mime};base64,${a.base64}"))
                                    put("mime", JsonPrimitive(a.mime))
                                    put("name", JsonPrimitive(a.name))
                                },
                            )
                        }
                    },
                )
            }
        }
        post("/api/session/$sessionID/prompt", body)
    }

    suspend fun inbox(sessionID: String): List<JsonObject> =
        unwrapArray(get("/api/session/$sessionID/inbox")).mapNotNull { it as? JsonObject }

    /** 更改待发送项的投递方式（queue / steer）；steer 会唤醒当前会话。 */
    suspend fun updateInbox(sessionID: String, inboxID: String, delivery: String) {
        patch(
            "/api/session/$sessionID/inbox/$inboxID",
            buildJsonObject { put("delivery", JsonPrimitive(delivery)) },
        )
    }

    /** 单条消息（官方上下文明细懒加载片段用）。 */
    suspend fun sessionMessage(sessionID: String, messageID: String): Msg? =
        unwrapObject(get("/api/session/$sessionID/message/$messageID"))
            ?.let(::parseMessage)

    /** 单条消息的原始 JSON（原文弹窗按 ref 精确取文本）。 */
    suspend fun sessionMessageJson(sessionID: String, messageID: String): JsonObject? =
        unwrapObject(get("/api/session/$sessionID/message/$messageID"))

    /** 最近一次压缩之后的活跃上下文消息。 */
    suspend fun sessionContext(sessionID: String): List<Msg> =
        unwrapArray(get("/api/session/$sessionID/context"))
            .mapNotNull { (it as? JsonObject)?.let(::parseMessage) }

    /** v2.6.3 新 API：会话展示过的图片/视频/音频/文档资产索引（需 session_asset flag）。 */
    suspend fun sessionAssets(
        sessionID: String,
        types: List<String> = emptyList(),
        order: String? = null,
        counts: Boolean? = null,
        source: String? = null,
        messageID: String? = null,
        distinct: Boolean? = null,
        limit: Int? = null,
        cursor: String? = null,
    ): SessionAssetsPage {
        val params = mutableListOf<Pair<String, String?>>()
        if (order != null) params.add("order" to order)
        if (counts != null) params.add("counts" to if (counts) "true" else "false")
        if (source != null) params.add("source" to source)
        if (messageID != null) params.add("messageID" to messageID)
        if (distinct != null) params.add("distinct" to if (distinct) "true" else "false")
        if (limit != null) params.add("limit" to limit.toString())
        if (cursor != null) params.add("cursor" to cursor)
        val base = encodeQuery(params)
        val typeQuery = if (types.isEmpty()) "" else types.joinToString("&") { "type=" + urlEncode(it) }
        val q = when {
            base.isBlank() && typeQuery.isBlank() -> ""
            base.isBlank() -> "?$typeQuery"
            typeQuery.isBlank() -> base
            else -> "$base&$typeQuery"
        }
        val body = get("/api/experimental/session/$sessionID/asset$q") as? JsonObject
            ?: return SessionAssetsPage(emptyList())
        val assets = body.arr("data").mapNotNull { (it as? JsonObject)?.let(SessionAsset::from) }
        val next = body.obj("cursor")?.str("next")
        val countsMap = body.obj("counts")?.let { obj ->
            obj.keys.associateWith { key -> obj.long(key) }
        }.orEmpty()
        return SessionAssetsPage(assets, next, countsMap)
    }

    /** 等会话空闲（官方 /experimental/session/:id/wait），超时交给调用方的协程。 */
    suspend fun waitSession(sessionID: String, timeoutMs: Long = 10 * 60 * 1000L) {
        post("/api/experimental/session/$sessionID/wait", timeoutMs = timeoutMs)
    }

    /** 不改历史地临时生成一段文本（官方 session.generate，带 files/skills）。 */
    suspend fun sessionGenerate(
        sessionID: String,
        prompt: String,
        attachments: List<Attachment> = emptyList(),
        skills: List<String> = emptyList(),
    ): JsonObject? {
        val body = buildJsonObject {
            put("prompt", JsonPrimitive(prompt))
            if (attachments.isNotEmpty()) {
                put("files", buildJsonArray {
                    attachments.forEach { a ->
                        add(buildJsonObject {
                            put("uri", JsonPrimitive("data:${a.mime};base64,${a.base64}"))
                            put("mime", JsonPrimitive(a.mime))
                            put("name", JsonPrimitive(a.name))
                        })
                    }
                })
            }
            if (skills.isNotEmpty()) {
                put("skills", buildJsonArray { skills.forEach { add(buildJsonObject { put("id", JsonPrimitive(it)) }) } })
            }
        }
        val resp = post("/api/session/$sessionID/generate", body)
        return (resp as? JsonObject)?.obj("data") ?: (resp as? JsonObject)
    }

    suspend fun activateSkill(sessionID: String, skillID: String, resume: Boolean? = null) {
        post(
            "/api/experimental/session/$sessionID/skill",
            buildJsonObject {
                put("id", JsonPrimitive(skillID))
                if (resume != null) put("resume", JsonPrimitive(resume))
            },
        )
    }

    suspend fun addSynthetic(sessionID: String, payload: JsonObject) {
        post("/api/session/$sessionID/synthetic", payload)
    }

    /** 在会话上下文中运行一条 shell 命令（结果会出现在会话记录里）。 */
    suspend fun sessionShell(sessionID: String, payload: JsonObject) {
        post("/api/session/$sessionID/shell", payload)
    }

    suspend fun setSessionEnvironment(sessionID: String, variables: Map<String, String>) {
        put(
            "/api/session/$sessionID/environment",
            buildJsonObject {
                put("variables", buildJsonObject { variables.forEach { (k, v) -> put(k, JsonPrimitive(v)) } })
            },
        )
    }

    suspend fun instructionEntries(sessionID: String): List<JsonObject> =
        unwrapArray(get("/api/experimental/session/$sessionID/instructions/entries")).mapNotNull { it as? JsonObject }

    suspend fun putInstructionEntry(sessionID: String, key: String, value: JsonElement) {
        put(
            "/api/experimental/session/$sessionID/instructions/entries/${urlEncode(key)}",
            buildJsonObject { put("value", value) },
        )
    }

    suspend fun removeInstructionEntry(sessionID: String, key: String) {
        delete("/api/experimental/session/$sessionID/instructions/entries/${urlEncode(key)}")
    }

    suspend fun commands(directory: String? = null): List<CommandInfo> {
        val query = encodeQuery(listOf("location[directory]" to directory))
        return unwrapArray(get("/api/command$query")).mapNotNull { item ->
            val o = item as? JsonObject ?: return@mapNotNull null
            val name = o.str("name") ?: return@mapNotNull null
            CommandInfo(name, o.str("description") ?: "")
        }
    }

    data class CompactResult(val status: String, val error: String?)

    suspend fun compact(sessionID: String): CompactResult {
        // 压缩要跑一轮模型，可能好几分钟：给足超时
        val body = post("/api/session/$sessionID/compact", timeoutMs = 10 * 60 * 1000L)
        val data = (body as? JsonObject)?.obj("data")
        val status = data?.str("status") ?: "completed"
        val error = data?.obj("error")?.str("message")
        return CompactResult(status, error)
    }

    /** 等价于原版 Ctrl+B：把当前阻塞执行的 shell 移到后台观察。 */
    suspend fun background(sessionID: String) {
        post("/api/session/$sessionID/background")
    }

    suspend fun reloadConfig() {
        post("/api/location/reload")
    }

    /** 在项目目录初始化 Git；已经有仓库时服务端返回 409。 */
    suspend fun initVcs(directory: String? = null, provider: String? = null) {
        val q = encodeQuery(
            listOf(
                "location[directory]" to directory,
                "provider" to provider,
            ),
        )
        post("/api/vcs/init$q")
    }

    private fun locationQuery(directory: String?): String =
        if (directory.isNullOrBlank()) "" else
            "?location%5Bdirectory%5D=" + urlEncode(directory)

    private fun encodeQuery(params: List<Pair<String, String?>>): String {
        val encoded = params.mapNotNull { (key, value) ->
            value?.takeIf { it.isNotBlank() }?.let { urlEncode(key) + "=" + urlEncode(it) }
        }
        return if (encoded.isEmpty()) "" else "?" + encoded.joinToString("&")
    }

    private suspend fun deleteJson(path: String, body: JsonElement?) {
        val payload = body?.toString().orEmpty()
        val req = if (body == null) {
            request(path).delete().build()
        } else {
            request(path).delete(payload.toRequestBody("application/json".toMediaType())).build()
        }
        val resp = execute(req)
        resp.use { if (!it.isSuccessful) throw errorOf(it) }
    }

    // ---- 便捷接口 -----------------------------------------------------------

    /**
     * 会话列表分页（官方 v2.6.3 支持 limit/search/archived/directory/subpath/cursor）。
     * 不传过滤条件时保持旧行为；cursor 会自带上一页的过滤与排序。
     */
    suspend fun sessionListPage(
        limit: Int? = null,
        search: String? = null,
        archived: Boolean? = null,
        directory: String? = null,
        project: String? = null,
        subpath: String? = null,
        cursor: String? = null,
    ): SessionsPage {
        val q = encodeQuery(
            listOf(
                "limit" to limit?.toString(),
                "search" to search,
                "archived" to archived?.let { if (it) "true" else "false" },
                "directory" to directory,
                "project" to project,
                "subpath" to subpath,
                "cursor" to cursor,
            ),
        )
        val body = get("/api/session$q")
        if (body is JsonObject) {
            val sessions = unwrapArray(body).mapNotNull { (it as? JsonObject)?.let(SessionInfo::from) }
            val cursorObj = body.obj("cursor")
            return SessionsPage(
                sessions = sessions,
                next = cursorObj?.str("next"),
                previous = cursorObj?.str("previous"),
            )
        }
        return SessionsPage(unwrapArray(body).mapNotNull { (it as? JsonObject)?.let(SessionInfo::from) })
    }

    suspend fun sessionList(): List<SessionInfo> = sessionListPage(limit = 200).sessions
    suspend fun vcsInfo(directory: String): VcsInfo =
        parseVcsInfo(get("/api/vcs" + locationQuery(directory), maxRetries = 0) as? JsonObject)

    suspend fun vcsStatus(directory: String): List<VcsFileStatus> =
        unwrapArray(get("/api/vcs/status" + locationQuery(directory), maxRetries = 0)).mapNotNull { item ->
            (item as? JsonObject)?.let { parseVcsFileStatus(it) }
        }

    suspend fun vcsBase(directory: String): JsonObject? =
        unwrapObject(get("/api/vcs/base" + locationQuery(directory), maxRetries = 0))

    suspend fun vcsDiff(
        directory: String,
        mode: String = "working",
        base: String? = null,
        context: Int? = null,
        untracked: String? = null,
    ): List<VcsDiffFile> {
        val q = encodeQuery(
            listOf(
                "location[directory]" to directory,
                "mode" to mode,
                "base" to base,
                "context" to context?.toString(),
                "untracked" to untracked,
            ),
        )
        return unwrapArray(get("/api/vcs/diff$q", maxRetries = 0)).mapNotNull { item ->
            (item as? JsonObject)?.let { parseVcsDiffFile(it) }
        }
    }

    suspend fun vcsBranches(
        directory: String? = null,
        search: String? = null,
        limit: Int? = null,
    ): List<String> = unwrapArray(
        get(
            "/api/vcs/branch" + encodeQuery(
                listOf(
                    "location[directory]" to directory,
                    "search" to search,
                    "limit" to limit?.toString(),
                ),
            ),
            maxRetries = 0,
        ),
    ).mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p !is JsonNull }?.content }

    private fun parseShellInfo(o: JsonObject): ShellInfo? {
        val time = o.obj("time")
        return ShellInfo(
            id = o.str("id") ?: return null,
            command = o.str("command") ?: "",
            status = o.str("status") ?: "",
            // ShellTool 会把来源会话放在 metadata.sessionID，用它在客户端按会话过滤悬浮球
            sessionID = o.obj("metadata")?.str("sessionID") ?: "",
            // 有的版本给 number，有的给 double，统一取 long
            started = time?.long("started") ?: 0L,
            completed = time?.long("completed") ?: 0L,
            exit = (o["exit"] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content?.toLongOrNull(),
            signal = o.str("signal") ?: "",
        )
    }

    suspend fun shells(directory: String? = null): List<ShellInfo> =
        unwrapArray(get("/api/shell" + locationQuery(directory))).mapNotNull { item ->
            (item as? JsonObject)?.let(::parseShellInfo)
        }

    /** 单个 shell 的状态（含已结束但仍保留在服务端的后台命令）；404 返回 null，其它错误照常抛出。 */
    suspend fun shellInfo(id: String, directory: String? = null): ShellInfo? =
        try {
            shellGet(id, directory)?.let(::parseShellInfo)
        } catch (e: ApiException) {
            if (e.code == 404) null else throw e
        }

    suspend fun shellOutput(id: String, directory: String? = null): String {
        val page = shellOutputPage(id, directory, cursor = 0, limit = 65536) ?: return ""
        return page.output
    }

    /**
     * 分页读 shell 输出（服务端是按 cursor 的文件分页，默认从 0 开始、每页 64KB）。
     * 只读第一页会永远看不到新输出，所以调用方自己维护 cursor 并取尾部。
     */
    suspend fun shellOutputPage(
        id: String,
        directory: String? = null,
        cursor: Int = 0,
        limit: Int = 65536,
    ): ShellOutputPage? {
        val q = locationQuery(directory).let {
            val base = if (it.isBlank()) "?" else "$it&"
            base + "cursor=$cursor&limit=$limit"
        }
        val e = get("/api/shell/$id/output$q")
        if (e !is JsonObject) return null
        // 真实结构：{ location, data: { output, cursor, size, truncated } }
        val data = e.obj("data") ?: return null
        return ShellOutputPage(
            output = data.str("output") ?: "",
            cursor = data.long("cursor")?.toInt() ?: cursor,
            size = data.long("size")?.toInt() ?: 0,
        )
    }

    suspend fun stopShell(id: String, directory: String? = null) {
        delete("/api/shell/$id" + locationQuery(directory))
    }

    suspend fun shellGet(id: String, directory: String? = null): JsonObject? =
        unwrapObject(get("/api/shell/$id" + locationQuery(directory)))

    /**
     * 读取会话的 /goal 状态（插件 RPC `opencode.goal/get`）。
     * 老版本服务端没有这个 RPC 时返回 null，不影响其它功能。
     */
    suspend fun goal(sessionID: String, directory: String? = null): GoalState? {
        val body = buildJsonObject {
            put("input", buildJsonObject { put("sessionID", sessionID) })
        }
        val resp = post("/api/rpc/opencode.goal/get" + locationQuery(directory), body) as? JsonObject
            ?: return null
        val output = resp.obj("output") ?: return null
        return parseGoal(output)
    }

    suspend fun runCommand(
        sessionID: String,
        name: String,
        text: String,
        delivery: String? = null,
        attachments: List<Attachment> = emptyList(),
        skills: List<String> = emptyList(),
        agents: List<JsonElement> = emptyList(),
    ) {
        val body = buildJsonObject {
            put("name", JsonPrimitive(name))
            put("text", JsonPrimitive(text))
            if (delivery != null) put("delivery", JsonPrimitive(delivery))
            if (skills.isNotEmpty()) {
                put("skills", buildJsonArray { skills.forEach { add(buildJsonObject { put("id", JsonPrimitive(it)) }) } })
            }
            if (agents.isNotEmpty()) put("agents", JsonArray(agents))
            if (attachments.isNotEmpty()) {
                put(
                    "files",
                    buildJsonArray {
                        attachments.forEach { a ->
                            add(
                                buildJsonObject {
                                    put("uri", JsonPrimitive("data:${a.mime};base64,${a.base64}"))
                                    put("mime", JsonPrimitive(a.mime))
                                    put("name", JsonPrimitive(a.name))
                                },
                            )
                        }
                    },
                )
            }
        }
        post("/api/session/$sessionID/command", body)
    }

    suspend fun cancelInbox(sessionID: String, inboxID: String) {
        delete("/api/session/$sessionID/inbox/$inboxID")
    }

    suspend fun runShell(command: String, cwd: String? = null, directory: String? = null) {
        val body = buildJsonObject {
            put("command", JsonPrimitive(command))
            if (!cwd.isNullOrBlank()) put("cwd", JsonPrimitive(cwd))
        }
        post("/api/shell" + encodeQuery(listOf("location[directory]" to directory)), body)
    }

    /** 停止会话当前执行；resume=true 时按官方语义继续执行队列里的 steer/待发送内容。 */
    suspend fun interrupt(sessionID: String, resume: Boolean = false) {
        post("/api/session/$sessionID/interrupt" + if (resume) "?resume=true" else "")
    }

    suspend fun stageRevert(sessionID: String, messageID: String, files: Boolean) {
        post(
            "/api/session/$sessionID/revert/stage",
            buildJsonObject {
                put("messageID", JsonPrimitive(messageID))
                put("files", JsonPrimitive(files))
            },
        )
    }

    suspend fun commitRevert(sessionID: String) {
        post("/api/session/$sessionID/revert/commit")
    }

    suspend fun clearRevert(sessionID: String) {
        delete("/api/session/$sessionID/revert")
    }

    suspend fun createSession(
        directory: String? = null,
        id: String? = null,
        parentID: String? = null,
        title: String? = null,
        agent: String? = null,
        model: ModelRef? = null,
        metadata: JsonObject? = null,
        permissions: JsonElement? = null,
    ): SessionInfo? {
        val body = buildJsonObject {
            if (!id.isNullOrBlank()) put("id", JsonPrimitive(id))
            if (!parentID.isNullOrBlank()) put("parentID", JsonPrimitive(parentID))
            if (!title.isNullOrBlank()) put("title", JsonPrimitive(title))
            if (!agent.isNullOrBlank()) put("agent", JsonPrimitive(agent))
            if (model != null) put("model", model.toJson())
            if (metadata != null) put("metadata", metadata)
            if (permissions != null) put("permissions", permissions)
            if (!directory.isNullOrBlank()) {
                put("location", buildJsonObject { put("directory", JsonPrimitive(directory)) })
            }
        }
        return unwrapObject(post("/api/session", body))?.let(SessionInfo::from)
    }

    suspend fun deleteSession(id: String) = delete("/api/session/$id")

    /** 当前会话的上下文占用明细（支持 topItems 与 includeText 原文片段）。 */
    suspend fun contextUsage(
        sessionID: String,
        topItems: Int? = null,
        includeText: Boolean = false,
    ): ContextUsage? {
        val q = encodeQuery(
            listOf(
                "topItems" to topItems?.toString(),
                "includeText" to if (includeText) "true" else null,
            ),
        )
        return unwrapObject(get("/api/experimental/session/$sessionID/context/usage$q"))
            ?.let(ContextUsage::from)
    }

    /** 本轮会话改动的文件与补丁；支持官方 from/to/context 回合范围参数。 */
    suspend fun sessionDiff(
        id: String,
        from: String? = null,
        to: String? = null,
        context: Int? = null,
    ): List<VcsDiffFile> {
        val q = encodeQuery(
            listOf(
                "from" to from,
                "to" to to,
                "context" to context?.toString(),
            ),
        )
        return unwrapArray(get("/api/session/$id/diff$q")).mapNotNull { item ->
            (item as? JsonObject)?.let { parseVcsDiffFile(it) }
        }
    }

    /** 会话统计：数量、步骤、token、花费、活跃天数（支持时间范围与时区）。 */
    suspend fun sessionStats(
        from: Long? = null,
        to: Long? = null,
        tz: String? = null,
    ): SessionStats? {
        val q = encodeQuery(
            listOf(
                "from" to from?.toString(),
                "to" to to?.toString(),
                "tz" to tz,
            ),
        )
        return unwrapObject(get("/api/experimental/session/stats$q"))?.let(SessionStats::from)
    }

    /** 上下文原文：system / tools / messages 的逐段占用（默认带 prompt 原文，方便原文弹窗展开）。 */
    suspend fun contextRaw(sessionID: String, includePrompt: Boolean = true): ContextRaw? {
        val q = if (includePrompt) "?includePrompt=true" else ""
        return unwrapObject(get("/api/experimental/session/$sessionID/context/raw$q"))
            ?.let(ContextRaw::from)
    }

    /** 导出完整会话转录（JSON 文本）。 */
    suspend fun exportSession(id: String, sanitize: Boolean = false): String? {
        val q = if (sanitize) "?sanitize=true" else ""
        return unwrapObject(get("/api/experimental/session/$id/export$q"))?.toString()
    }

    /** 导入导出过的会话转录。 */
    suspend fun importSession(transfer: JsonObject): SessionInfo? =
        unwrapObject(post("/api/experimental/session/import", transfer))?.let(SessionInfo::from)

    /** 从某个会话分叉；before 为空表示复制完整历史。 */
    suspend fun forkSession(id: String, before: String? = null): SessionInfo? {
        val body = buildJsonObject {
            if (before != null) put("before", JsonPrimitive(before))
        }
        return unwrapObject(post("/api/session/$id/fork", body))?.let(SessionInfo::from)
    }

    suspend fun renameSession(id: String, title: String) {
        patch("/api/session/$id", buildJsonObject { put("title", JsonPrimitive(title)) })
    }

    suspend fun archiveSession(id: String, archived: Boolean) {
        patch("/api/session/$id", buildJsonObject { put("archived", JsonPrimitive(archived)) })
    }

    suspend fun updateSession(
        id: String,
        title: String? = null,
        metadata: JsonObject? = null,
        permissions: JsonElement? = null,
        archived: Boolean? = null,
    ) {
        patch(
            "/api/session/$id",
            buildJsonObject {
                if (title != null) put("title", JsonPrimitive(title))
                if (metadata != null) put("metadata", metadata)
                if (permissions != null) put("permissions", permissions)
                if (archived != null) put("archived", JsonPrimitive(archived))
            },
        )
    }

    suspend fun moveSession(id: String, directory: String, delivery: String? = null) {
        post(
            "/api/session/$id/move",
            buildJsonObject {
                put("directory", JsonPrimitive(directory))
                if (!delivery.isNullOrBlank()) put("delivery", JsonPrimitive(delivery))
            },
        )
    }

    /** 告诉服务端：这次 idle 已经看过了。 */
    suspend fun markViewed(id: String, idle: Long) {
        post("/api/session/$id/view", buildJsonObject { put("idle", JsonPrimitive(idle)) })
    }

    suspend fun setModel(sessionID: String, model: ModelRef) {
        post(
            "/api/session/$sessionID/model",
            buildJsonObject { put("model", model.toJson()) },
        )
    }

    suspend fun setAgent(sessionID: String, agent: String) {
        post(
            "/api/session/$sessionID/agent",
            buildJsonObject { put("agent", JsonPrimitive(agent)) },
        )
    }

    suspend fun agents(directory: String? = null): List<JsonObject> =
        unwrapArray(get("/api/agent" + locationQuery(directory))).mapNotNull { it as? JsonObject }

    suspend fun agent(agentID: String, directory: String? = null): JsonObject? =
        unwrapObject(get("/api/agent/${urlEncode(agentID)}" + locationQuery(directory)))

    suspend fun providerList(directory: String? = null): List<JsonObject> =
        unwrapArray(get("/api/provider" + locationQuery(directory))).mapNotNull { it as? JsonObject }

    suspend fun provider(providerID: String, directory: String? = null): JsonObject? =
        unwrapObject(get("/api/provider/${urlEncode(providerID)}" + locationQuery(directory)))

    suspend fun models(directory: String? = null, types: List<String> = emptyList()): List<JsonObject> {
        val base = locationQuery(directory)
        val typeQuery = if (types.isEmpty()) "" else types.joinToString("&") { "types=" + urlEncode(it) }
        val q = when {
            base.isBlank() && typeQuery.isBlank() -> ""
            base.isBlank() -> "?$typeQuery"
            typeQuery.isBlank() -> base
            else -> "$base&$typeQuery"
        }
        return unwrapArray(get("/api/model$q")).mapNotNull { it as? JsonObject }
    }

    suspend fun defaultModel(directory: String? = null): ModelRef? {
        val body = get("/api/model/default" + locationQuery(directory)) as? JsonObject ?: return null
        val data = body["data"] as? JsonObject ?: return null
        val id = data.str("id") ?: return null
        return ModelRef(id, data.str("providerID") ?: "")
    }

    /**
     * 在所有内核上都可用：读 /api/config 找到最高优先级的配置文件，
     * 用 experimental fs.write 写入 model，然后等服务端 config.updated
     * 重载 provider。返回 false 表示服务端没有可写的配置文档。
     */
    suspend fun setDefaultModel(ref: ModelRef): Boolean {
        val entries = configEntries()
        val path = entries.asReversed()
            .mapNotNull { (it as? JsonObject)?.str("path") }
            .firstOrNull { it.isNotBlank() }
            ?: return false
        val raw = getBytes("/api/fs/read" + encodePath(path))
        val text = raw.toString(Charsets.UTF_8)
        val obj = (json.parseToJsonElement(text) as? JsonObject)?.toMutableMap()
            ?: mutableMapOf()
        val value = buildString {
            append(ref.providerID)
            append('/')
            append(ref.id)
            ref.variant?.let { append('#'); append(it) }
        }
        obj["model"] = JsonPrimitive(value)
        val body = JsonObject(obj).toString().toByteArray(Charsets.UTF_8)
        postBytes("/api/experimental/fs/write?path=" + urlEncode(path), body)
        repeat(20) {
            kotlinx.coroutines.delay(250)
            if (defaultModel() == ref) return true
        }
        return true
    }

    suspend fun configEntries(directory: String? = null): List<JsonElement> =
        unwrapArray(get("/api/config" + locationQuery(directory)))

    /** 服务端可用的 shell（终端/执行命令的下拉选项）。 */
    suspend fun configShells(): List<JsonObject> =
        unwrapArray(get("/api/config/shell")).mapNotNull { it as? JsonObject }

    /** 修改最高优先级全局配置文档中的支持字段。 */
    suspend fun updateConfig(patch: JsonObject) {
        patch("/api/experimental/config", patch)
    }

    /** 服务端给当前 UI 的能力开关（如 mcp_apps / env_secrets / no_project）。 */
    suspend fun flags(directory: String? = null): Map<String, Boolean> {
        val body = get("/api/experimental/flag" + locationQuery(directory)) as? JsonObject ?: return emptyMap()
        val data = body.obj("data") ?: body
        return data.keys.associateWith { key -> data.bool(key) }
    }

    // ---- OpenCode Go 额度 ---------------------------------------------------

    /** 官方的 Go allowance / Console budgets；没登录 Console 时 data 为 null。 */
    suspend fun usageLimits(directory: String? = null): UsageLimitsInfo? =
        parseUsageLimits(unwrapObject(get("/api/experimental/usage/limits" + locationQuery(directory))))

    /** 服务端保存的集成凭据（含密钥，只在内存里用于读 Go 用量，不落盘、不打印）。 */
    suspend fun credentials(): List<JsonElement> = unwrapArray(get("/api/credential"))

    suspend fun createCredential(payload: JsonObject): JsonObject? =
        unwrapObject(post("/api/credential", payload))

    suspend fun updateCredentialLabel(credentialID: String, label: String) {
        patch("/api/credential/${urlEncode(credentialID)}", buildJsonObject { put("label", JsonPrimitive(label)) })
    }

    suspend fun activateCredential(credentialID: String) {
        post("/api/credential/${urlEncode(credentialID)}/activate")
    }

    suspend fun deleteCredential(credentialID: String) {
        delete("/api/credential/${urlEncode(credentialID)}")
    }

    /**
     * Console 的 Go 每日用量。`/api/experimental/usage/limits` 只给当前百分比，
     * 官网那条累计曲线来自 Console 的 `/api/activity/go`；这里用同一份数据画图。
     */
    suspend fun goActivity(credential: ConsoleCredential): GoActivity? {
        val req = Request.Builder()
            .url(credential.server.trimEnd('/') + "/api/activity/go")
            .header("Authorization", "Bearer ${credential.access}")
            .header("x-org-id", credential.orgID)
            .header("Accept", "application/json")
            .get()
            .build()
        val resp = externalHttp.newCall(req).execute()
        return resp.use { r ->
            val text = r.body?.string().orEmpty()
            if (!r.isSuccessful) throw ApiException(r.code, "HTTP ${r.code}: ${text.take(200)}")
            parseGoActivity(json.parseToJsonElement(text) as? JsonObject)
        }
    }

    // ---- provider / integration connect ------------------------------------

    suspend fun integrations(directory: String? = null): List<JsonObject> =
        unwrapArray(get("/api/integration" + locationQuery(directory))).mapNotNull { it as? JsonObject }

    suspend fun integration(integrationID: String, directory: String? = null): JsonObject? =
        unwrapObject(get("/api/integration/${urlEncode(integrationID)}" + locationQuery(directory)))

    suspend fun connectIntegrationKey(
        integrationID: String,
        key: String,
        label: String? = null,
        answer: JsonElement? = null,
        directory: String? = null,
    ) {
        val body = buildJsonObject {
            this.put("key", JsonPrimitive(key))
            if (!label.isNullOrBlank()) this.put("label", JsonPrimitive(label))
            if (answer != null) this.put("answer", answer)
        }
        post("/api/integration/${urlEncode(integrationID)}/connect/key" + locationQuery(directory), body)
    }

    suspend fun connectIntegrationExternal(
        integrationID: String,
        methodID: String,
        label: String? = null,
        answer: JsonElement? = null,
        directory: String? = null,
    ) {
        val body = buildJsonObject {
            this.put("methodID", JsonPrimitive(methodID))
            if (!label.isNullOrBlank()) this.put("label", JsonPrimitive(label))
            if (answer != null) this.put("answer", answer)
        }
        post("/api/integration/${urlEncode(integrationID)}/connect/external" + locationQuery(directory), body)
    }

    suspend fun startOAuth(
        integrationID: String,
        methodID: String,
        label: String? = null,
        answer: JsonElement? = null,
        directory: String? = null,
    ): JsonObject? {
        val body = buildJsonObject {
            this.put("methodID", JsonPrimitive(methodID))
            if (!label.isNullOrBlank()) this.put("label", JsonPrimitive(label))
            if (answer != null) this.put("answer", answer)
        }
        return post("/api/integration/${urlEncode(integrationID)}/connect/oauth" + locationQuery(directory), body) as? JsonObject
    }

    suspend fun oauthStatus(integrationID: String, attemptID: String, directory: String? = null): JsonObject? =
        get(
            "/api/integration/${urlEncode(integrationID)}/connect/oauth/${urlEncode(attemptID)}" +
                locationQuery(directory),
        ) as? JsonObject

    suspend fun completeOAuth(
        integrationID: String,
        attemptID: String,
        code: String?,
        directory: String? = null,
    ) {
        post(
            "/api/integration/${urlEncode(integrationID)}/connect/oauth/${urlEncode(attemptID)}/complete" +
                locationQuery(directory),
            buildJsonObject { if (!code.isNullOrBlank()) this.put("code", JsonPrimitive(code)) },
        )
    }

    suspend fun cancelOAuth(integrationID: String, attemptID: String, directory: String? = null) {
        delete(
            "/api/integration/${urlEncode(integrationID)}/connect/oauth/${urlEncode(attemptID)}" +
                locationQuery(directory),
        )
    }

    suspend fun startCommandConnect(
        integrationID: String,
        methodID: String,
        label: String? = null,
        directory: String? = null,
    ): JsonObject? {
        val body = buildJsonObject {
            this.put("methodID", JsonPrimitive(methodID))
            if (!label.isNullOrBlank()) this.put("label", JsonPrimitive(label))
        }
        return post("/api/integration/${urlEncode(integrationID)}/connect/command" + locationQuery(directory), body) as? JsonObject
    }

    suspend fun commandConnectStatus(integrationID: String, attemptID: String, directory: String? = null): JsonObject? =
        get(
            "/api/integration/${urlEncode(integrationID)}/connect/command/${urlEncode(attemptID)}" +
                locationQuery(directory),
        ) as? JsonObject

    suspend fun cancelCommandConnect(integrationID: String, attemptID: String, directory: String? = null) {
        delete(
            "/api/integration/${urlEncode(integrationID)}/connect/command/${urlEncode(attemptID)}" +
                locationQuery(directory),
        )
    }

    suspend fun addWellKnownIntegration(url: String, directory: String? = null) {
        post(
            "/api/experimental/integration/wellknown" + locationQuery(directory),
            buildJsonObject { this.put("url", JsonPrimitive(url)) },
        )
    }

    private fun encodePath(path: String): String =
        path.split('/').joinToString("/") { urlEncode(it) }

    private suspend fun getBytes(path: String): ByteArray {
        val call = http.newCall(request(path).get().build())
        call.timeout().timeout(5 * 60 * 1000L, TimeUnit.MILLISECONDS)
        val resp = call.execute()
        return resp.use { r ->
            if (!r.isSuccessful) throw errorOf(r)
            r.body?.bytes() ?: ByteArray(0)
        }
    }

    private suspend fun postBytes(path: String, bytes: ByteArray): JsonElement? {
        val req = request(path)
            .post(bytes.toRequestBody("application/json".toMediaType()))
            .build()
        val call = http.newCall(req)
        call.timeout().timeout(5 * 60 * 1000L, TimeUnit.MILLISECONDS)
        val resp = call.execute()
        return resp.use { r ->
            if (!r.isSuccessful) throw errorOf(r)
            val text = r.body?.string().orEmpty()
            if (text.isBlank()) null else json.parseToJsonElement(text)
        }
    }

    suspend fun permissions(directory: String? = null): List<PermissionReq> =
        unwrapArray(get("/api/permission/request" + locationQuery(directory))).mapNotNull {
            (it as? JsonObject)?.let(::parsePermission)
        }

    suspend fun savedPermissions(projectID: String? = null, directory: String? = null): List<JsonObject> {
        val q = encodeQuery(listOf("projectID" to projectID, "location[directory]" to directory))
        return unwrapArray(get("/api/permission/saved$q")).mapNotNull { it as? JsonObject }
    }

    suspend fun updateSavedPermission(id: String, action: String? = null, resource: String? = null): JsonObject? =
        unwrapObject(
            patch(
                "/api/permission/saved/${urlEncode(id)}",
                buildJsonObject {
                    if (action != null) put("action", JsonPrimitive(action))
                    if (resource != null) put("resource", JsonPrimitive(resource))
                },
            ),
        )

    suspend fun removeSavedPermission(id: String) {
        delete("/api/permission/saved/${urlEncode(id)}")
    }

    suspend fun sessionPermissions(sessionID: String): List<PermissionReq> =
        unwrapArray(get("/api/session/$sessionID/permission")).mapNotNull {
            (it as? JsonObject)?.let(::parsePermission)
        }

    suspend fun sessionPermission(sessionID: String, requestID: String): PermissionReq? =
        unwrapObject(get("/api/session/$sessionID/permission/${urlEncode(requestID)}"))
            ?.let(::parsePermission)

    suspend fun createPermissionRequest(sessionID: String, payload: JsonObject): JsonObject? =
        unwrapObject(post("/api/session/$sessionID/permission", payload))

    suspend fun replyPermission(
        sessionID: String,
        requestID: String,
        decision: String,
        message: String? = null,
    ) {
        post(
            "/api/session/$sessionID/permission/$requestID/reply",
            buildJsonObject {
                put("decision", JsonPrimitive(decision))
                if (!message.isNullOrBlank()) put("message", JsonPrimitive(message))
            },
        )
    }

    suspend fun locationForms(directory: String? = null): List<FormInfo> =
        unwrapArray(get("/api/form" + locationQuery(directory))).mapNotNull {
            (it as? JsonObject)?.let(::parseForm)
        }

    suspend fun forms(sessionID: String): List<FormInfo> =
        unwrapArray(get("/api/session/$sessionID/form")).mapNotNull {
            (it as? JsonObject)?.let(::parseForm)
        }

    suspend fun createForm(sessionID: String, payload: JsonObject): FormInfo? =
        unwrapObject(post("/api/session/$sessionID/form", payload))?.let(::parseForm)

    suspend fun getForm(sessionID: String, formID: String): JsonObject? =
        unwrapObject(get("/api/session/$sessionID/form/${urlEncode(formID)}"))

    suspend fun replyForm(sessionID: String, formID: String, answer: JsonElement) {
        post(
            "/api/session/$sessionID/form/$formID/reply",
            buildJsonObject { put("answer", answer) },
        )
    }

    suspend fun cancelForm(sessionID: String, formID: String, message: String? = null) {
        val q = encodeQuery(listOf("message" to message))
        delete("/api/session/$sessionID/form/${urlEncode(formID)}$q")
    }

    /**
     * 列目录。传绝对路径时把它当成 location（`location[directory]`），
     * 这样 `/tmp/opencode` 这种项目外的目录也能列，而且返回的 path 是相对该目录的。
     */
    suspend fun listDir(dir: String?): Pair<String, List<FsEntry>> {
        val q = if (dir.isNullOrBlank()) "" else "?location%5Bdirectory%5D=" + urlEncode(dir)
        val o = get("/api/fs/list$q") as? JsonObject ?: JsonObject(emptyMap())
        val location = normPath(o.obj("location")?.str("directory") ?: dir.orEmpty())
        val entries = o.arr("data").mapNotNull { e ->
            val ob = e as? JsonObject ?: return@mapNotNull null
            FsEntry(normPath(ob.str("path") ?: return@mapNotNull null), ob.str("type") ?: "file")
        }
        return location to entries
    }

    suspend fun readFile(path: String): String = decodeText(readFileRaw(path).bytes)

    /** 递归查找文件（官方 /api/fs/find）。 */
    suspend fun findFiles(
        directory: String? = null,
        query: String? = null,
        type: String? = null,
        limit: Int? = null,
    ): List<FsEntry> {
        val q = encodeQuery(
            listOf(
                "location[directory]" to directory,
                "query" to query,
                "type" to type,
                "limit" to limit?.toString(),
            ),
        )
        return unwrapArray(get("/api/fs/find$q")).mapNotNull { e ->
            val ob = e as? JsonObject ?: return@mapNotNull null
            FsEntry(normPath(ob.str("path") ?: return@mapNotNull null), ob.str("type") ?: "file")
        }
    }

    /** 监听一个文件 24 小时（变化时服务端发 filesystem.changed）。 */
    suspend fun watchFile(path: String, directory: String? = null) {
        post(
            "/api/experimental/fs/watch" + locationQuery(directory),
            buildJsonObject { put("path", JsonPrimitive(path)) },
        )
    }

    suspend fun unwatchFile(path: String, directory: String? = null) {
        deleteJson(
            "/api/experimental/fs/watch" + locationQuery(directory),
            buildJsonObject { put("path", JsonPrimitive(path)) },
        )
    }

    /** 写入文件（自动创建父目录）；返回服务端解析后的绝对路径。 */
    suspend fun writeFile(path: String, bytes: ByteArray, directory: String? = null): String? {
        val q = encodeQuery(
            listOf(
                "location[directory]" to directory,
                "path" to path,
            ),
        )
        val req = request("/api/experimental/fs/write$q")
            .post(bytes.toRequestBody("application/octet-stream".toMediaType()))
            .build()
        val resp = execute(req, timeoutMs = 5 * 60 * 1000L)
        return resp.use { r ->
            if (!r.isSuccessful) throw errorOf(r)
            val text = r.body?.string().orEmpty()
            if (text.isBlank()) null else {
                val o = json.parseToJsonElement(text) as? JsonObject
                val data = (o?.obj("data") ?: o)
                data?.str("path")
            }
        }
    }

    /**
     * 原始字节 + MIME：文本自己按 UTF-8/GB18030 解码，图片直接交给 BitmapFactory。
     * `/api/fs/read` 是 location 作用域的：把文件父目录当 location、文件名当相对路径，
     * 否则项目外的文件会 404（也避免 URL 里的 `..` 被规范化掉）。
     */
    private fun fsReadEndpoint(path: String): String {
        val dir = if (path.startsWith("/")) {
            path.substringBeforeLast('/', "").ifBlank { "/" }
        } else {
            path.substringBeforeLast('/', "")
        }
        val name = path.substringAfterLast('/')
        val q = if (dir.isBlank()) "" else "?location%5Bdirectory%5D=" + urlEncode(dir)
        return "/api/fs/read/" + urlEncode(name) + q
    }

    suspend fun readFileRaw(path: String): FsFile {
        val req = request(fsReadEndpoint(path)).get().build()
        val resp = http.newCall(req).execute()
        return resp.use { r ->
            if (!r.isSuccessful) throw errorOf(r)
            val mime = r.header("Content-Type")?.substringBefore(';')?.trim().orEmpty()
            FsFile(mime, r.body?.bytes() ?: ByteArray(0))
        }
    }

    /** 只取元数据：GET Range 0-0，从 Content-Range / Content-Length 拿体积、Last-Modified 拿修改时间。 */
    suspend fun statFile(path: String): FsStat {
        val req = request(fsReadEndpoint(path))
            .header("Range", "bytes=0-0")
            .get()
            .build()
        val resp = execute(req, timeoutMs = 15_000L, maxRetries = 1)
        return resp.use { r ->
            if (r.code == 416) {
                val total = r.header("Content-Range")?.substringAfterLast('/')?.toLongOrNull()
                return FsStat(total, parseHttpDate(r.header("Last-Modified")))
            }
            if (!r.isSuccessful) throw errorOf(r)
            val size = r.header("Content-Range")?.substringAfterLast('/')?.toLongOrNull()
                ?: r.header("Content-Length")?.toLongOrNull()
            val mtime = parseHttpDate(r.header("Last-Modified"))
            FsStat(size, mtime)
        }
    }

    private fun parseHttpDate(value: String?): Long? {
        if (value.isNullOrBlank()) return null
        return try {
            java.time.ZonedDateTime.parse(value, java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME)
                .toInstant().toEpochMilli()
        } catch (_: Exception) {
            null
        }
    }

    /** 只读指定字节范围（官方 fs.read 支持单段 Range，206 带 Content-Range）。 */
    suspend fun readFileRange(path: String, start: Long, end: Long): RemoteRangeChunk =
        executeRange(
            request(fsReadEndpoint(path))
                .header("Range", "bytes=$start-$end")
                .get()
                .build(),
        )

    /** 只读 blob 的指定字节范围（官方 blob.content 同样支持 Range）。 */
    suspend fun blobContentRange(id: String, start: Long, end: Long): RemoteRangeChunk =
        executeRange(
            request("/api/experimental/blob/${urlEncode(id)}/content")
                .header("Range", "bytes=$start-$end")
                .get()
                .build(),
        )

    private suspend fun executeRange(req: Request): RemoteRangeChunk {
        val resp = execute(req, timeoutMs = 60_000L, maxRetries = 1)
        return resp.use { r ->
            val mime = r.header("Content-Type")?.substringBefore(';')?.trim().orEmpty()
            val contentRange = r.header("Content-Range").orEmpty()
            if (r.code == 416) {
                val total = contentRange.substringAfterLast('/', "").toLongOrNull() ?: -1L
                return RemoteRangeChunk(mime, ByteArray(0), total)
            }
            if (!r.isSuccessful) throw errorOf(r)
            if (r.code != 206) throw IOException("服务端不支持分段读取（HTTP ${r.code}）")
            val total = contentRange.substringAfterLast('/', "").toLongOrNull()
                ?: r.body?.contentLength()?.takeIf { it >= 0 }
                ?: -1L
            RemoteRangeChunk(mime, r.body?.bytes() ?: ByteArray(0), total)
        }
    }

    /** 按需下载整文件到本地（支持从已有 .part 断点续传，用 ETag/If-Range 防止文件变化后拼接错）。 */
    suspend fun downloadFileTo(
        path: String,
        dest: java.io.File,
        resumeFrom: Long = 0L,
        ifRange: String? = null,
        onMeta: (String) -> Unit = {},
        onProgress: (Long, Long) -> Unit,
    ) {
        downloadRequestTo(
            makeRequest = { offset, validator ->
                request(fsReadEndpoint(path)).apply {
                    if (offset > 0L) {
                        header("Range", "bytes=$offset-")
                        validator?.let { header("If-Range", it) }
                    }
                }.get().build()
            },
            dest = dest,
            resumeFrom = resumeFrom,
            ifRange = ifRange,
            onMeta = onMeta,
            onProgress = onProgress,
        )
    }

    suspend fun downloadBlobTo(
        id: String,
        dest: java.io.File,
        resumeFrom: Long = 0L,
        ifRange: String? = null,
        onMeta: (String) -> Unit = {},
        onProgress: (Long, Long) -> Unit,
    ) {
        downloadRequestTo(
            makeRequest = { offset, validator ->
                request("/api/experimental/blob/${urlEncode(id)}/content").apply {
                    if (offset > 0L) {
                        header("Range", "bytes=$offset-")
                        validator?.let { header("If-Range", it) }
                    }
                }.get().build()
            },
            dest = dest,
            resumeFrom = resumeFrom,
            ifRange = ifRange,
            onMeta = onMeta,
            onProgress = onProgress,
        )
    }

    private suspend fun downloadRequestTo(
        makeRequest: (Long, String?) -> Request,
        dest: java.io.File,
        resumeFrom: Long,
        ifRange: String?,
        onMeta: (String) -> Unit,
        onProgress: (Long, Long) -> Unit,
    ) {
        var offset = resumeFrom.coerceAtLeast(0L)
        var validator = ifRange?.takeIf { it.isNotBlank() }
        if (offset > 0L && validator == null) offset = 0L
        while (true) {
            val resp = execute(makeRequest(offset, validator), timeoutMs = 10 * 60 * 1000L, maxRetries = 2)
            var restart = false
            resp.use { r ->
                if (r.code == 416 && offset > 0L) {
                    restart = true
                } else {
                    if (!r.isSuccessful) throw errorOf(r)
                    if (r.code == 200 && offset > 0L) {
                        // Range 不被支持，或 If-Range 校验失败（远端文件已变化）：丢掉旧 .part 从头下。
                        offset = 0L
                        dest.delete()
                    }
                    val body = r.body ?: throw IOException("空响应")
                    val respValidator = r.header("ETag")?.takeIf { it.isNotBlank() }
                        ?: r.header("Last-Modified")?.takeIf { it.isNotBlank() }
                    if (!respValidator.isNullOrBlank()) onMeta(respValidator)
                    val contentRange = r.header("Content-Range")
                    val total = contentRange?.substringAfterLast('/')?.toLongOrNull()
                        ?: r.header("Content-Length")?.toLongOrNull()
                        ?: body.contentLength().takeIf { it >= 0 }
                        ?: -1L
                    dest.parentFile?.mkdirs()
                    if (offset == 0L && dest.exists()) dest.delete()
                    var written = offset
                    body.byteStream().use { input ->
                        java.io.FileOutputStream(dest, offset > 0L).buffered().use { out ->
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val n = input.read(buf)
                                if (n < 0) break
                                out.write(buf, 0, n)
                                written += n
                                onProgress(written, total)
                            }
                        }
                    }
                    return
                }
            }
            if (restart) {
                dest.delete()
                offset = 0L
                validator = null
            }
        }
    }

    // ---- Persistent PTY（官方 v2.6.x 持久终端 API） -------------------------

    suspend fun persistentPtys(sessionID: String): List<JsonObject> =
        unwrapArray(get("/api/experimental/session/$sessionID/terminal", maxRetries = 0))
            .mapNotNull { it as? JsonObject }

    suspend fun createPersistentPty(
        sessionID: String,
        title: String,
        command: String? = null,
        args: List<String> = emptyList(),
        cwd: String? = null,
        env: Map<String, String> = emptyMap(),
        rows: Int? = null,
        cols: Int? = null,
    ): JsonObject? {
        val body = buildJsonObject {
            if (!command.isNullOrBlank()) put("command", JsonPrimitive(command))
            put("args", buildJsonArray { args.forEach { add(JsonPrimitive(it)) } })
            if (!cwd.isNullOrBlank()) put("cwd", JsonPrimitive(cwd))
            put("title", JsonPrimitive(title))
            put("env", buildJsonObject { env.forEach { (k, v) -> put(k, JsonPrimitive(v)) } })
            if (rows != null && cols != null) {
                put("size", buildJsonObject {
                    put("rows", JsonPrimitive(rows))
                    put("cols", JsonPrimitive(cols))
                })
            }
        }
        return unwrapObject(
            post("/api/experimental/session/$sessionID/terminal", body, maxRetries = 0),
        )
    }

    suspend fun persistentPty(ptyID: String): JsonObject? =
        unwrapObject(get("/api/experimental/persistent-pty/${urlEncode(ptyID)}", maxRetries = 0))

    suspend fun updatePersistentPty(
        ptyID: String,
        rows: Int? = null,
        cols: Int? = null,
        title: String? = null,
        attachmentID: String? = null,
    ): JsonObject? {
        val body = buildJsonObject {
            if (!attachmentID.isNullOrBlank()) put("attachmentID", JsonPrimitive(attachmentID))
            if (rows != null && cols != null) {
                put("size", buildJsonObject {
                    put("rows", JsonPrimitive(rows))
                    put("cols", JsonPrimitive(cols))
                })
            }
            if (title != null) put("title", JsonPrimitive(title))
        }
        return unwrapObject(put("/api/experimental/persistent-pty/${urlEncode(ptyID)}", body))
    }

    suspend fun persistentPtySnapshot(ptyID: String): JsonObject? =
        unwrapObject(get("/api/experimental/persistent-pty/${urlEncode(ptyID)}/snapshot", maxRetries = 0))

    suspend fun removePersistentPty(ptyID: String) {
        delete("/api/experimental/persistent-pty/${urlEncode(ptyID)}", maxRetries = 0)
    }

    suspend fun readPersistentPty(sessionID: String, lines: Int? = null): JsonObject? {
        val q = encodeQuery(listOf("lines" to lines?.toString()))
        return unwrapObject(get("/api/experimental/session/$sessionID/terminal/read$q", maxRetries = 0))
    }

    suspend fun persistentPtyTicket(ptyID: String): String? {
        val req = request("/api/experimental/persistent-pty/${urlEncode(ptyID)}/connect-token")
            .header("x-opencode-ticket", "1")
            .post(JsonObject(emptyMap()).toString().toRequestBody("application/json".toMediaType()))
            .build()
        val resp = http.newCall(req).execute()
        return resp.use { r ->
            if (!r.isSuccessful) throw errorOf(r)
            (json.parseToJsonElement(r.body?.string().orEmpty()) as? JsonObject)
                ?.obj("data")?.str("ticket")
        }
    }

    fun persistentPtySocket(
        ptyID: String,
        ticket: String,
        listener: WebSocketListener,
        attachmentID: String? = null,
        cursor: Int? = null,
        role: String? = null,
        takeover: Boolean? = null,
        inputProtocol: Boolean = true,
    ): WebSocket {
        val params = mutableListOf("ticket" to ticket)
        if (!attachmentID.isNullOrBlank()) params.add("attachment_id" to attachmentID)
        if (cursor != null) params.add("cursor" to cursor.toString())
        if (!role.isNullOrBlank()) params.add("role" to role)
        if (takeover != null) params.add("takeover" to if (takeover) "true" else "false")
        if (inputProtocol) params.add("input_protocol" to "1")
        val wsUrl = base.replaceFirst("http://", "ws://").replaceFirst("https://", "wss://") +
            "/api/experimental/persistent-pty/${urlEncode(ptyID)}/connect" + encodeQuery(params)
        return http.newWebSocket(Request.Builder().url(wsUrl).build(), listener)
    }

    suspend fun persistentPtyHandoff(): JsonObject? =
        unwrapObject(post("/api/experimental/persistent-pty/handoff"))

    suspend fun shutdownPersistentPtys() {
        post("/api/experimental/persistent-pty/shutdown")
    }

    // ---- 技能 / MCP / 插件 / Web 搜索 --------------------------------------

    suspend fun skills(directory: String? = null): List<JsonObject> =
        unwrapArray(get("/api/skill" + locationQuery(directory))).mapNotNull { it as? JsonObject }

    suspend fun skillFile(skillID: String, path: String, directory: String? = null): FsFile {
        val encoded = path.split('/').joinToString("/") { urlEncode(it) }
        val req = request("/api/experimental/skill/${urlEncode(skillID)}/file/$encoded" + locationQuery(directory)).get().build()
        val resp = execute(req)
        return resp.use { r ->
            if (!r.isSuccessful) throw errorOf(r)
            FsFile(r.header("Content-Type")?.substringBefore(';')?.trim().orEmpty(), r.body?.bytes() ?: ByteArray(0))
        }
    }

    suspend fun mcpServers(directory: String? = null): List<JsonObject> =
        unwrapArray(get("/api/mcp" + locationQuery(directory))).mapNotNull { it as? JsonObject }

    suspend fun mcpAdd(server: String, config: JsonElement, directory: String? = null) {
        put(
            "/api/experimental/mcp/${urlEncode(server)}" + locationQuery(directory),
            buildJsonObject { put("config", config) },
        )
    }

    suspend fun mcpRemove(server: String, directory: String? = null) {
        delete("/api/experimental/mcp/${urlEncode(server)}" + locationQuery(directory))
    }

    suspend fun mcpConnect(server: String, directory: String? = null) {
        post("/api/experimental/mcp/${urlEncode(server)}/connect" + locationQuery(directory))
    }

    suspend fun mcpDisconnect(server: String, directory: String? = null) {
        post("/api/experimental/mcp/${urlEncode(server)}/disconnect" + locationQuery(directory))
    }

    suspend fun mcpResources(directory: String? = null): JsonObject? =
        unwrapObject(get("/api/mcp/resource" + locationQuery(directory)))

    suspend fun mcpAppResource(
        server: String,
        sessionID: String,
        uri: String,
        directory: String? = null,
    ): JsonObject? = unwrapObject(
        post(
            "/api/experimental/mcp/${urlEncode(server)}/app/resource" + locationQuery(directory),
            buildJsonObject {
                put("sessionID", JsonPrimitive(sessionID))
                put("uri", JsonPrimitive(uri))
            },
        ),
    )

    suspend fun mcpAppCall(
        server: String,
        sessionID: String,
        name: String,
        arguments: JsonObject? = null,
        directory: String? = null,
    ): JsonObject? = unwrapObject(
        post(
            "/api/experimental/mcp/${urlEncode(server)}/app/call" + locationQuery(directory),
            buildJsonObject {
                put("sessionID", JsonPrimitive(sessionID))
                put("name", JsonPrimitive(name))
                if (arguments != null) put("arguments", arguments)
            },
        ),
    )

    suspend fun plugins(directory: String? = null): List<JsonObject> =
        unwrapArray(get("/api/plugin" + locationQuery(directory))).mapNotNull { it as? JsonObject }

    suspend fun pluginGui(id: String, directory: String? = null): JsonObject? =
        unwrapObject(
            get(
                "/api/plugin/gui" + encodeQuery(
                    listOf("location[directory]" to directory, "id" to id),
                ),
            ),
        )

    suspend fun pluginCheck(target: String? = null, directory: String? = null): List<JsonObject> =
        unwrapArray(
            post(
                "/api/plugin/check" + locationQuery(directory),
                buildJsonObject { if (!target.isNullOrBlank()) put("target", JsonPrimitive(target)) },
            ) ?: JsonObject(emptyMap()),
        ).mapNotNull { it as? JsonObject }

    suspend fun pluginUpdate(targets: List<String>, directory: String? = null) {
        post(
            "/api/plugin/update" + locationQuery(directory),
            buildJsonObject { put("targets", buildJsonArray { targets.forEach { add(JsonPrimitive(it)) } }) },
        )
    }

    suspend fun webSearchProviders(directory: String? = null): List<JsonObject> =
        unwrapArray(get("/api/websearch/provider" + locationQuery(directory))).mapNotNull { it as? JsonObject }

    suspend fun webSearch(payload: JsonObject, directory: String? = null): JsonObject? =
        unwrapObject(post("/api/websearch" + locationQuery(directory), payload))

    // ---- 生成 / 语音（官方 generate API） -----------------------------------

    suspend fun generateText(prompt: String, model: ModelRef? = null): String? {
        val body = buildJsonObject {
            put("prompt", JsonPrimitive(prompt))
            if (model != null) put("model", model.toJson())
        }
        return unwrapObject(post("/api/experimental/generate/text", body))?.str("text")
    }

    suspend fun generateImage(payload: JsonObject): JsonObject? =
        unwrapObject(post("/api/experimental/generate/image", payload, timeoutMs = 5 * 60 * 1000L))

    /** v2.6.3 新 API：TTS，返回音频字节 + 媒体类型。 */
    suspend fun generateSpeech(payload: JsonObject): FsFile {
        val req = request("/api/experimental/generate/speech")
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
            .build()
        val resp = execute(req, timeoutMs = 5 * 60 * 1000L)
        return resp.use { r ->
            if (!r.isSuccessful) throw errorOf(r)
            FsFile(r.header("Content-Type")?.substringBefore(';')?.trim().orEmpty(), r.body?.bytes() ?: ByteArray(0))
        }
    }

    /** v2.6.3 新 API：音频转写。payload 形如 {model,audio:{data,mime,name?},language?,prompt?,timestamps?}。 */
    suspend fun generateTranscription(payload: JsonObject): JsonObject? =
        unwrapObject(post("/api/experimental/generate/transcription", payload, timeoutMs = 5 * 60 * 1000L))

    suspend fun generateVideo(payload: JsonObject): JsonObject? =
        unwrapObject(post("/api/experimental/generate/video", payload, timeoutMs = 2 * 60 * 1000L))

    suspend fun generateVideoStatus(id: String): JsonObject? =
        unwrapObject(get("/api/experimental/generate/video/${urlEncode(id)}"))

    // ---- 自动化（官方 experimental/automation） ------------------------------

    suspend fun automations(sessionID: String? = null, directory: String? = null): List<JsonObject> =
        unwrapArray(
            get("/api/experimental/automation" + encodeQuery(listOf("sessionID" to sessionID, "directory" to directory))),
        ).mapNotNull { it as? JsonObject }

    suspend fun automation(id: String): JsonObject? =
        unwrapObject(get("/api/experimental/automation/${urlEncode(id)}"))

    suspend fun createAutomation(payload: JsonObject): JsonObject? =
        unwrapObject(post("/api/experimental/automation", payload))

    /** v2.6.3 新 API：原地修改自动化配置（PATCH）。 */
    suspend fun updateAutomation(id: String, payload: JsonObject): JsonObject? =
        unwrapObject(patch("/api/experimental/automation/${urlEncode(id)}", payload))

    suspend fun pauseAutomation(id: String): JsonObject? =
        unwrapObject(post("/api/experimental/automation/${urlEncode(id)}/pause"))

    suspend fun resumeAutomation(id: String): JsonObject? =
        unwrapObject(post("/api/experimental/automation/${urlEncode(id)}/resume"))

    suspend fun runAutomation(id: String): JsonObject? =
        unwrapObject(post("/api/experimental/automation/${urlEncode(id)}/run"))

    suspend fun deleteAutomation(id: String) {
        delete("/api/experimental/automation/${urlEncode(id)}")
    }

    // ---- Blob / 媒体 / 语音 -------------------------------------------------

    suspend fun blobs(sessionID: String? = null, mime: String? = null, limit: Int? = null, cursor: String? = null): JsonObject? =
        unwrapObject(
            get(
                "/api/experimental/blob" + encodeQuery(
                    listOf("sessionID" to sessionID, "mime" to mime, "limit" to limit?.toString(), "cursor" to cursor),
                ),
            ),
        )

    suspend fun blob(id: String): JsonObject? =
        unwrapObject(get("/api/experimental/blob/${urlEncode(id)}"))

    suspend fun createBlob(
        bytes: ByteArray,
        mime: String,
        sessionID: String? = null,
        name: String? = null,
    ): JsonObject? {
        val q = encodeQuery(listOf("sessionID" to sessionID, "name" to name))
        val req = request("/api/experimental/blob$q")
            .post(bytes.toRequestBody(mime.toMediaType()))
            .build()
        val resp = execute(req, timeoutMs = 5 * 60 * 1000L)
        return resp.use { r ->
            if (!r.isSuccessful) throw errorOf(r)
            val text = r.body?.string().orEmpty()
            if (text.isBlank()) null else unwrapObject(json.parseToJsonElement(text))
        }
    }

    suspend fun updateBlob(id: String, name: String? = null, metadata: JsonObject? = null): JsonObject? =
        unwrapObject(
            patch(
                "/api/experimental/blob/${urlEncode(id)}",
                buildJsonObject {
                    if (name != null) put("name", JsonPrimitive(name))
                    if (metadata != null) put("metadata", metadata)
                },
            ),
        )

    suspend fun blobContent(id: String): FsFile {
        val req = request("/api/experimental/blob/${urlEncode(id)}/content").get().build()
        val resp = execute(req)
        return resp.use { r ->
            if (!r.isSuccessful) throw errorOf(r)
            FsFile(r.header("Content-Type")?.substringBefore(';')?.trim().orEmpty(), r.body?.bytes() ?: ByteArray(0))
        }
    }

    suspend fun deleteBlob(id: String) {
        delete("/api/experimental/blob/${urlEncode(id)}")
    }

    // ---- 后台任务 / 通用 RPC ------------------------------------------------

    suspend fun jobs(
        sessionID: String? = null,
        kind: String? = null,
        status: String? = null,
        descendants: Boolean? = null,
    ): List<JsonObject> =
        unwrapArray(
            get(
                "/api/experimental/job" + encodeQuery(
                    listOf(
                        "sessionID" to sessionID,
                        "kind" to kind,
                        "status" to status,
                        "descendants" to descendants?.let { if (it) "true" else "false" },
                    ),
                ),
            ),
        ).mapNotNull { it as? JsonObject }

    suspend fun cancelJob(id: String) {
        post("/api/experimental/job/${urlEncode(id)}/cancel")
    }

    /** 通用插件 RPC（/api/rpc/:rpcID/:method）。 */
    suspend fun rpcCall(
        rpcID: String,
        method: String,
        input: JsonElement? = null,
        directory: String? = null,
    ): JsonObject? =
        post(
            "/api/rpc/${urlEncode(rpcID)}/${urlEncode(method)}" + locationQuery(directory),
            buildJsonObject { if (input != null) put("input", input) },
        ) as? JsonObject

    // ---- 其余官方接口（按需直接透传，移动端暂未全部接 UI） ------------------

    suspend fun references(directory: String? = null): List<JsonObject> =
        unwrapArray(get("/api/reference" + locationQuery(directory))).mapNotNull { it as? JsonObject }

    suspend fun envSecrets(projectID: String? = null, scope: String? = null): List<JsonObject> =
        unwrapArray(
            get(
                "/api/experimental/secret" + encodeQuery(
                    listOf("projectID" to projectID, "scope" to scope),
                ),
            ),
        ).mapNotNull { it as? JsonObject }

    suspend fun setEnvSecret(payload: JsonObject): JsonObject? =
        unwrapObject(put("/api/experimental/secret", payload))

    suspend fun removeEnvSecret(name: String, scope: String, projectID: String? = null) {
        delete(
            "/api/experimental/secret" + encodeQuery(
                listOf("name" to name, "scope" to scope, "projectID" to projectID),
            ),
        )
    }

    suspend fun migrationV1Status(): JsonObject? = get("/api/experimental/migration/v1") as? JsonObject

    suspend fun debugHeapDump(directory: String? = null): JsonObject? =
        unwrapObject(post("/api/debug/heap-dump" + encodeQuery(listOf("directory" to directory))))

    suspend fun debugLocations(): List<JsonObject> =
        unwrapArray(get("/api/debug/location")).mapNotNull { it as? JsonObject }

    suspend fun debugEvictLocation(directory: String? = null) {
        delete("/api/debug/location" + locationQuery(directory))
    }

    suspend fun machines(): List<JsonObject> =
        unwrapArray(get("/api/experimental/machine")).mapNotNull { it as? JsonObject }

    suspend fun addMachine(payload: JsonObject): JsonObject? =
        unwrapObject(post("/api/experimental/machine", payload))

    suspend fun removeMachine(name: String) {
        delete("/api/experimental/machine/${urlEncode(name)}")
    }

    suspend fun updateMachine(name: String, payload: JsonObject): JsonObject? =
        unwrapObject(post("/api/experimental/machine/${urlEncode(name)}/update", payload))

    suspend fun machineFileTicket(payload: JsonObject): JsonObject? =
        unwrapObject(post("/api/experimental/machine/file/ticket", payload))

    suspend fun machineFileList(payload: JsonObject): JsonObject? =
        unwrapObject(post("/api/experimental/machine/file/list", payload))

    suspend fun pushSettings(): JsonObject? =
        unwrapObject(get("/api/experimental/push"))

    suspend fun registerPushDevice(deviceID: String, payload: JsonObject): JsonObject? =
        unwrapObject(put("/api/experimental/push/device/${urlEncode(deviceID)}", payload))

    suspend fun removePushDevice(deviceID: String) {
        delete("/api/experimental/push/device/${urlEncode(deviceID)}")
    }

    suspend fun updatePushDevice(deviceID: String, payload: JsonObject): JsonObject? =
        unwrapObject(patch("/api/experimental/push/device/${urlEncode(deviceID)}", payload))

    suspend fun setPushDeviceSession(deviceID: String, sessionID: String, payload: JsonObject): JsonObject? =
        unwrapObject(put("/api/experimental/push/device/${urlEncode(deviceID)}/session/${urlEncode(sessionID)}", payload))

    suspend fun removePushDeviceSession(deviceID: String, sessionID: String) {
        delete("/api/experimental/push/device/${urlEncode(deviceID)}/session/${urlEncode(sessionID)}")
    }

    suspend fun setPushSession(sessionID: String, payload: JsonObject): JsonObject? =
        unwrapObject(put("/api/experimental/push/session/${urlEncode(sessionID)}", payload))

    suspend fun removePushSession(sessionID: String) {
        delete("/api/experimental/push/session/${urlEncode(sessionID)}")
    }

    suspend fun setPushSettings(payload: JsonObject): JsonObject? =
        unwrapObject(put("/api/experimental/push/settings", payload))

    suspend fun spaceWrite(payload: JsonObject): JsonObject? =
        post("/api/experimental/space/write", payload) as? JsonObject

    suspend fun spaceSync(payload: JsonObject): JsonObject? =
        post("/api/experimental/space/sync", payload) as? JsonObject

    suspend fun spaceSubscribe(payload: JsonObject): JsonObject? =
        post("/api/experimental/space/subscribe", payload) as? JsonObject

    suspend fun spaceUnsubscribe(payload: JsonObject): JsonObject? =
        post("/api/experimental/space/unsubscribe", payload) as? JsonObject

    suspend fun spaceReset(payload: JsonObject): JsonObject? =
        post("/api/experimental/space/reset", payload) as? JsonObject

    suspend fun worktrees(projectID: String): List<JsonObject> =
        unwrapArray(get("/api/worktree" + encodeQuery(listOf("projectID" to projectID)))).mapNotNull { it as? JsonObject }

    suspend fun createWorktree(payload: JsonObject): JsonObject? =
        unwrapObject(post("/api/worktree", payload))

    suspend fun removeWorktree(payload: JsonObject) {
        deleteJson("/api/worktree", payload)
    }

    suspend fun refreshWorktrees(projectID: String) {
        post("/api/worktree/refresh", buildJsonObject { put("projectID", JsonPrimitive(projectID)) })
    }

    suspend fun artifactProviders(directory: String? = null): List<JsonObject> =
        unwrapArray(get("/api/experimental/artifacts/providers" + locationQuery(directory))).mapNotNull { it as? JsonObject }

    suspend fun artifacts(
        directory: String? = null,
        sessionID: String? = null,
        provider: String? = null,
    ): List<JsonObject> =
        unwrapArray(
            get(
                "/api/experimental/artifacts" + encodeQuery(
                    listOf(
                        "location[directory]" to directory,
                        "sessionID" to sessionID,
                        "provider" to provider,
                    ),
                ),
            ),
        ).mapNotNull { it as? JsonObject }

    suspend fun createArtifact(payload: JsonObject, directory: String? = null): JsonObject? =
        unwrapObject(post("/api/experimental/artifacts" + locationQuery(directory), payload))

    suspend fun artifact(id: String, directory: String? = null): JsonObject? =
        unwrapObject(get("/api/experimental/artifacts/${urlEncode(id)}" + locationQuery(directory)))

    suspend fun updateArtifact(id: String, payload: JsonObject, directory: String? = null): JsonObject? =
        unwrapObject(patch("/api/experimental/artifacts/${urlEncode(id)}" + locationQuery(directory), payload))

    suspend fun deleteArtifact(id: String, directory: String? = null) {
        delete("/api/experimental/artifacts/${urlEncode(id)}" + locationQuery(directory))
    }

    suspend fun artifactView(id: String, path: String, directory: String? = null): FsFile {
        val encoded = path.split('/').joinToString("/") { urlEncode(it) }
        val req = request("/api/experimental/artifacts/${urlEncode(id)}/view/$encoded" + locationQuery(directory)).get().build()
        val resp = execute(req)
        return resp.use { r ->
            if (!r.isSuccessful) throw errorOf(r)
            FsFile(r.header("Content-Type")?.substringBefore(';')?.trim().orEmpty(), r.body?.bytes() ?: ByteArray(0))
        }
    }

    suspend fun generateDecisions(payload: JsonObject, directory: String? = null): JsonObject? =
        unwrapObject(post("/api/experimental/generate/decisions" + locationQuery(directory), payload))

    suspend fun mediaBytes(hash: String): FsFile {
        val req = request("/api/experimental/media/${urlEncode(hash)}").get().build()
        val resp = execute(req)
        return resp.use { r ->
            if (!r.isSuccessful) throw errorOf(r)
            FsFile(r.header("Content-Type")?.substringBefore(';')?.trim().orEmpty(), r.body?.bytes() ?: ByteArray(0))
        }
    }

    suspend fun voiceModels(directory: String? = null): JsonObject? =
        unwrapObject(get("/api/experimental/voice/models" + locationQuery(directory)))

    suspend fun createVoiceSession(payload: JsonObject, directory: String? = null): JsonObject? =
        unwrapObject(post("/api/experimental/voice/session" + locationQuery(directory), payload))

    // ---- 事件流（SSE） ------------------------------------------------------

    /**
     * 订阅 /api/event。上游断开或网络抖动时由调用方重新收集（这里只抛结束）。
     * 每行形如 `data: {...}`，另外有心跳注释行 `: heartbeat`。
     */
    fun events(onActivity: () -> Unit = {}): Flow<JsonObject> = callbackFlow {
        val req = request("/api/event").header("Accept", "text/event-stream").get().build()
        val call = http.newCall(req)
        val lastLineAt = java.util.concurrent.atomic.AtomicLong(System.currentTimeMillis())
        // 服务端每 15s 发一行 `: heartbeat`。超过 45s（3 个心跳）没有任何字节说明连接已经
        // 半开（常见于移动网络 NAT 超时/休眠），主动 cancel 让上层重连。
        val watchdog = Thread {
            try {
                while (!Thread.currentThread().isInterrupted) {
                    Thread.sleep(10_000)
                    if (System.currentTimeMillis() - lastLineAt.get() > 45_000) {
                        try { call.cancel() } catch (_: Exception) {}
                        break
                    }
                }
            } catch (_: InterruptedException) {
            }
        }
        watchdog.isDaemon = true
        watchdog.name = "opencode-events-watchdog"
        watchdog.start()
        val thread = Thread {
            try {
                call.execute().use { resp ->
                    if (!resp.isSuccessful) {
                        trySendBlocking(JsonObject(mapOf("type" to JsonPrimitive("__error"))))
                        close()
                        return@use
                    }
                    val source = resp.body?.source() ?: return@use
                    while (!source.exhausted()) {
                        val line = source.readUtf8Line() ?: break
                        lastLineAt.set(System.currentTimeMillis())
                        onActivity()
                        if (!line.startsWith("data:")) continue
                        val raw = line.removePrefix("data:").trim()
                        if (raw.isEmpty()) continue
                        try {
                            val o = json.parseToJsonElement(raw) as? JsonObject ?: continue
                            if (trySendBlocking(o).isFailure) break
                        } catch (_: Exception) {
                        }
                    }
                }
            } catch (_: Exception) {
            } finally {
                close()
            }
        }
        thread.isDaemon = true
        thread.name = "opencode-events"
        thread.start()
        awaitClose {
            watchdog.interrupt()
            try {
                call.cancel()
            } catch (_: Exception) {
            }
            thread.interrupt()
        }
    }

    suspend fun ping(): JsonElement = get("/api/info")

    /** v2.6.3 新 API：为无项目会话创建持久 scratch 工作目录（需 no_project flag）。 */
    suspend fun scratchLocation(): JsonObject? =
        unwrapObject(post("/api/experimental/location/scratch"))

    /** 生成一次性配对码（POST /api/pair）。 */
    suspend fun createPairingCode(): JsonObject? =
        unwrapObject(post("/api/pair"))

    companion object {
        private const val MAX_RETRIES = 3

        fun normalize(input: String): String {
            var s = input.trim()
            if (s.isEmpty()) return "http://127.0.0.1:42000"
            val lower = s.lowercase()
            if (!lower.startsWith("http://") && !lower.startsWith("https://")) s = "http://$s"
            return s.trimEnd('/')
        }

        /**
         * opencode serve 默认是纯 HTTP。用户把地址填成 https:// 时，TLS 握手会报
         * 「Unable to parse TLS packet header」。只在**私有局域网地址**、并且错误
         * 明确是「对方不是 TLS」时才降级到 http，公网/证书错误一律不降级。
         */
        fun plainHttpFallback(url: String, error: Throwable): String? {
            if (!url.startsWith("https://", ignoreCase = true)) return null
            val msg = (error.message ?: "").lowercase()
            val plain = msg.contains("parse tls packet header") ||
                msg.contains("tls packet") ||
                msg.contains("plaintext") ||
                msg.contains("not an ssl")
            if (!plain) return null
            val host = runCatching { java.net.URI(url).host }.getOrNull()?.lowercase() ?: return null
            if (!isPrivateHost(host)) return null
            return "http://" + url.substring("https://".length)
        }

        private fun isPrivateHost(host: String): Boolean {
            val h = host.trim('[', ']')
            if (h == "localhost" || h.endsWith(".local")) return true
            if (h == "127.0.0.1" || h.startsWith("127.")) return true
            val p = h.split('.')
            if (p.size != 4) return false
            val a = p[0].toIntOrNull() ?: return false
            val b = p[1].toIntOrNull() ?: return false
            if (p.any { it.toIntOrNull() !in 0..255 }) return false
            return a == 10 || (a == 172 && b in 16..31) || (a == 192 && b == 168)
        }

        fun urlEncode(s: String): String =
            java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20")

        fun unwrapArray(e: JsonElement): List<JsonElement> = when (e) {
            is JsonArray -> e.toList()
            is JsonObject -> (e["data"] as? JsonArray)?.toList() ?: emptyList()
            else -> emptyList()
        }

        fun unwrapObject(e: JsonElement?): JsonObject? = when (e) {
            is JsonObject -> (e["data"] as? JsonObject) ?: e
            else -> null
        }
    }
}
