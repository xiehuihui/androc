package com.a2heng.androc.ui.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

// ---------------------------------------------------------------------------
// 解析层：opencode 的 HTTP API 返回的是松散 JSON，而且版本之间字段会变。
// 这里全部用 JsonElement 手工取值，缺字段就用默认值，保证旧/新服务端都不崩。
// ---------------------------------------------------------------------------

fun JsonObject.str(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content

fun JsonObject.long(key: String): Long =
    (this[key] as? JsonPrimitive)?.longOrNull ?: 0L

fun JsonObject.dbl(key: String): Double =
    (this[key] as? JsonPrimitive)?.doubleOrNull ?: 0.0

fun JsonObject.bool(key: String): Boolean =
    (this[key] as? JsonPrimitive)?.booleanOrNull ?: false

fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

fun JsonObject.arr(key: String): List<JsonElement> = (this[key] as? JsonArray)?.toList() ?: emptyList()

fun JsonObject.pretty(): String = toString()

data class Tokens(
    val input: Long = 0,
    val output: Long = 0,
    val reasoning: Long = 0,
    val cacheRead: Long = 0,
    val cacheWrite: Long = 0,
) {
    /** 命中率口径与 42003 看板一致：cache.read / (input + cache.read) */
    val hitRate: Double
        get() {
            val d = input + cacheRead
            return if (d <= 0) 0.0 else cacheRead * 100.0 / d
        }

    val outputAll: Long get() = output + reasoning

    fun plus(other: Tokens) = Tokens(
        input = input + other.input,
        output = output + other.output,
        reasoning = reasoning + other.reasoning,
        cacheRead = cacheRead + other.cacheRead,
        cacheWrite = cacheWrite + other.cacheWrite,
    )

    companion object {
        fun from(o: JsonObject?): Tokens? {
            if (o == null) return null
            val cache = o.obj("cache")
            return Tokens(
                input = o.long("input"),
                output = o.long("output"),
                reasoning = o.long("reasoning"),
                cacheRead = cache?.long("read") ?: 0,
                cacheWrite = cache?.long("write") ?: 0,
            )
        }
    }
}

data class ModelRef(
    val id: String = "",
    val providerID: String = "",
    val variant: String? = null,
) {
    val label: String get() = id.ifBlank { providerID }.ifBlank { "?" }

    fun toJson(): JsonObject = kotlinx.serialization.json.buildJsonObject {
        put("id", JsonPrimitive(id))
        put("providerID", JsonPrimitive(providerID))
        if (variant != null) put("variant", JsonPrimitive(variant))
    }

    companion object {
        fun from(e: JsonElement?): ModelRef? {
            val o = e as? JsonObject ?: return null
            val id = o.str("id") ?: o.str("modelID") ?: return null
            // 服务端会把「默认档」写成 variant: "default"，统一归一成 null
            val variant = o.str("variant")?.takeIf { it.isNotBlank() && it != "default" }
            return ModelRef(id, o.str("providerID") ?: "", variant)
        }
    }
}

/** 一页消息 + 继续往更早翻的游标。 */
data class MessagesPage(
    val messages: List<Msg>,
    val next: String?,
)

/** 官方 `/api/session` 分页响应（游标可前后翻）。 */
data class SessionsPage(
    val sessions: List<SessionInfo>,
    val next: String? = null,
    val previous: String? = null,
)

/** 官方 v2.6.3 `/api/experimental/session/:id/asset` 索引里的一项。 */
data class SessionAsset(
    val id: String,
    val sessionID: String,
    val messageID: String,
    val source: String,
    val type: String,
    val mime: String,
    val name: String = "",
    val key: String = "",
    val blobID: String? = null,
    val path: String? = null,
    val environmentID: String? = null,
    val bytes: Long? = null,
    val durationMs: Long? = null,
    val text: String? = null,
    val created: Long = 0,
    val updated: Long = 0,
) {
    companion object {
        fun from(o: JsonObject): SessionAsset? {
            val id = o.str("id") ?: return null
            val time = o.obj("time")
            return SessionAsset(
                id = id,
                sessionID = o.str("sessionID") ?: "",
                messageID = o.str("messageID") ?: "",
                source = o.str("source") ?: "",
                type = o.str("type") ?: "",
                mime = o.str("mime") ?: "",
                name = o.str("name") ?: "",
                key = o.str("key") ?: "",
                blobID = o.str("blobID"),
                path = o.str("path"),
                environmentID = o.str("environmentID"),
                bytes = (o["bytes"] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.longOrNull,
                durationMs = (o["durationMs"] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.longOrNull,
                text = o.str("text"),
                created = time?.long("created") ?: 0L,
                updated = time?.long("updated") ?: 0L,
            )
        }
    }
}

data class SessionAssetsPage(
    val assets: List<SessionAsset>,
    val next: String? = null,
    val counts: Map<String, Long> = emptyMap(),
)

/**
 * 统一预览目标：文件页路径、聊天文件引用、会话媒体资产（blob 或路径）都归到这里，
 * 由 AppModel.openPreview 统一读取字节并交给 FilePreviewContent 渲染。
 */
data class PreviewTarget(
    val title: String,
    val subtitle: String = "",
    val path: String? = null,
    val blobID: String? = null,
    val mimeHint: String = "",
    val sizeHint: Long = 0L,
    val kindHint: String = "",
    val textHint: String? = null,
    val sessionID: String? = null,
    /** 旧消息（media_blob 开启前）资产没有 blobID，按 messageID 从消息原文的 data: URI 兜底取字节。 */
    val messageID: String? = null,
    val assetKey: String = "",
    val assetName: String = "",
    /** 相对路径 / Markdown 文件引用补全时的基准目录。 */
    val baseDir: String = "",
    /** 本地下载文件预览：直接读取 files/downloads 里的文件，不走服务端。 */
    val localPath: String? = null,
)

data class SessionInfo(
    val id: String = "",
    /** 子代理会话的父会话 id；顶层会话为空。子会话不进会话列表，只在 task 卡里打开。 */
    val parentID: String = "",
    val title: String = "",
    val projectID: String = "",
    val directory: String = "",
    val agent: String = "",
    val model: ModelRef? = null,
    val cost: Double = 0.0,
    val tokens: Tokens? = null,
    val created: Long = 0,
    val updated: Long = 0,
    val busySince: Long = 0,
    val outcome: String? = null,
    /** 已暂存（但还没提交）的回退边界；非空时这条及之后的消息在 UI 里隐藏。 */
    val revertMessageID: String = "",
    /** 归档时间；非空表示已归档。 */
    val archivedAt: Long? = null,
    /** 最近一次执行结束时间；用于告诉服务端「这条已经看过了」。 */
    val idleAt: Long = 0,
) {
    val busy: Boolean get() = busySince > 0
    val archived: Boolean get() = archivedAt != null
    val shortTitle: String get() = title.ifBlank { "未命名会话" }

    companion object {
        fun from(o: JsonObject): SessionInfo {
            val time = o.obj("time")
            return SessionInfo(
                id = o.str("id") ?: "",
                parentID = o.str("parentID") ?: "",
                title = o.str("title") ?: "",
                projectID = o.str("projectID") ?: "",
                directory = normPath(o.obj("location")?.str("directory") ?: ""),
                agent = o.str("agent") ?: "",
                model = ModelRef.from(o["model"]),
                cost = o.dbl("cost"),
                tokens = Tokens.from(o.obj("tokens")),
                created = time?.long("created") ?: 0,
                updated = time?.long("updated") ?: 0,
                busySince = time?.long("busy") ?: 0,
                outcome = o.str("outcome"),
                revertMessageID = o.obj("revert")?.str("messageID").orEmpty(),
                // long() 对缺失字段返回 0，不能直接用来判断「有没有归档」
                archivedAt = (time?.get("archived") as? JsonPrimitive)?.longOrNull,
                idleAt = time?.long("idle") ?: 0,
            )
        }
    }
}

// ---------------------------------------------------------------------------
// 上下文用量（/api/experimental/session/:id/context/usage）
// ---------------------------------------------------------------------------

data class ContextCacheTokens(
    val input: Long = 0,
    val cacheRead: Long = 0,
    val cacheWrite: Long = 0,
) {
    val total: Long get() = input + cacheRead + cacheWrite

    companion object {
        fun from(o: JsonObject?): ContextCacheTokens? =
            o?.let {
                ContextCacheTokens(
                    input = it.long("input"),
                    cacheRead = it.long("cacheRead"),
                    cacheWrite = it.long("cacheWrite"),
                )
            }
    }
}

data class ContextMediaDim(val width: Long, val height: Long, val mime: String)

data class ContextMedia(
    val count: Int = 0,
    val bytes: Long = 0,
    val dims: List<ContextMediaDim> = emptyList(),
)

data class ContextPromptPart(
    val label: String = "",
    val source: String = "",
    val chars: Long = 0,
    val tokens: Long = 0,
    val text: String? = null,
)

data class ContextPrompt(
    val source: String = "",
    val system: List<ContextPromptPart> = emptyList(),
    val tools: List<ContextPromptPart> = emptyList(),
)

data class ContextRef(
    val kind: String = "",
    val source: String = "",
    val messageID: String = "",
    val partID: String = "",
    val index: Int? = null,
    val name: String = "",
    val toolName: String = "",
)

data class ContextBucketItem(
    val id: String = "",
    val label: String = "",
    val tokens: Long = 0,
    val chars: Long = 0,
    val ref: ContextRef? = null,
    val inTok: Long? = null,
    val outTok: Long? = null,
)

data class ContextBucket(
    val id: String,
    val tokens: Long,
    val count: Int = 0,
    val items: List<ContextBucketItem> = emptyList(),
    val inTok: Long? = null,
    val outTok: Long? = null,
)

data class ContextStep(
    val seq: Int = 0,
    val messageID: String = "",
    val prompt: Long = 0,
    val input: Long = 0,
    val output: Long = 0,
    val reasoning: Long = 0,
    val cacheRead: Long = 0,
    val cacheWrite: Long = 0,
    val delta: Long = 0,
    val primary: String = "",
    val label: String = "",
)

private fun parseContextRef(o: JsonObject?): ContextRef? {
    o ?: return null
    val kind = o.str("kind") ?: return null
    return ContextRef(
        kind = kind,
        source = o.str("source") ?: "",
        messageID = o.str("messageID") ?: "",
        partID = o.str("partID") ?: "",
        index = (o["index"] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content?.toIntOrNull(),
        name = o.str("name") ?: "",
        toolName = o.str("toolName") ?: "",
    )
}

private fun parsePromptPart(item: JsonElement): ContextPromptPart? {
    val p = item as? JsonObject ?: return null
    return ContextPromptPart(
        label = p.str("label") ?: "",
        source = p.str("source") ?: "",
        chars = p.long("chars"),
        tokens = p.long("tokens"),
        text = p.str("text"),
    )
}

data class ContextUsage(
    val estimatedTotal: Long,
    val limit: Long,
    val measured: Long = 0,
    val compactionTrigger: Long = 0,
    val reserve: Long = 0,
    val lastOutput: Long = 0,
    val lastReasoning: Long = 0,
    val model: String,
    val providerID: String = "",
    val compacted: Boolean,
    val compactionCount: Int,
    val buckets: List<ContextBucket>,
    val cacheLast: ContextCacheTokens = ContextCacheTokens(),
    val cacheSession: ContextCacheTokens = ContextCacheTokens(),
    val cacheMisses: Int = 0,
    val media: ContextMedia = ContextMedia(),
    val prompt: ContextPrompt = ContextPrompt(),
    val steps: List<ContextStep> = emptyList(),
    val throughSeq: Long = 0,
) {
    /** 兼容旧界面/旧测试的会话级缓存口径。 */
    val cacheInput: Long get() = cacheSession.input
    val cacheRead: Long get() = cacheSession.cacheRead
    val activeTotal: Long get() = if (measured > 0) measured else estimatedTotal
    val percent: Double get() = if (limit <= 0) 0.0 else activeTotal * 100.0 / limit

    companion object {
        fun from(o: JsonObject): ContextUsage {
            val window = o.obj("window")
            val model = window?.obj("model")
            val cacheObj = o.obj("cache")
            val cacheLast = ContextCacheTokens.from(cacheObj?.obj("last")) ?: ContextCacheTokens()
            val cacheSession = ContextCacheTokens.from(cacheObj?.obj("session")) ?: ContextCacheTokens()
            val mediaObj = o.obj("media")
            val promptObj = o.obj("prompt")
            val buckets = o.arr("buckets").mapNotNull { item ->
                val b = item as? JsonObject ?: return@mapNotNull null
                ContextBucket(
                    id = b.str("id") ?: "",
                    tokens = b.long("tokens"),
                    count = b.long("count").toInt(),
                    items = b.arr("items").mapNotNull { rawItem ->
                        val it = rawItem as? JsonObject ?: return@mapNotNull null
                        ContextBucketItem(
                            id = it.str("id") ?: "",
                            label = it.str("label") ?: "",
                            tokens = it.long("tokens"),
                            chars = it.long("chars"),
                            ref = parseContextRef(it.obj("ref")),
                            inTok = (it["inTok"] as? JsonPrimitive)?.takeIf { v -> v !is JsonNull }?.longOrNull,
                            outTok = (it["outTok"] as? JsonPrimitive)?.takeIf { v -> v !is JsonNull }?.longOrNull,
                        )
                    },
                    inTok = (b["inTok"] as? JsonPrimitive)?.takeIf { v -> v !is JsonNull }?.longOrNull,
                    outTok = (b["outTok"] as? JsonPrimitive)?.takeIf { v -> v !is JsonNull }?.longOrNull,
                )
            }.sortedByDescending { it.tokens }
            return ContextUsage(
                estimatedTotal = o.long("estimatedTotal"),
                limit = window?.long("limit") ?: 0,
                measured = window?.long("measured") ?: 0,
                compactionTrigger = window?.long("compactionTrigger") ?: 0,
                reserve = window?.long("reserve") ?: 0,
                lastOutput = window?.long("lastOutput") ?: 0,
                lastReasoning = window?.long("lastReasoning") ?: 0,
                model = model?.str("modelID") ?: model?.str("id") ?: "",
                providerID = model?.str("providerID") ?: "",
                compacted = o.bool("compacted"),
                compactionCount = o.long("compactionCount").toInt(),
                buckets = buckets,
                cacheLast = cacheLast,
                cacheSession = cacheSession,
                cacheMisses = cacheObj?.long("misses")?.toInt() ?: 0,
                media = ContextMedia(
                    count = mediaObj?.long("count")?.toInt() ?: 0,
                    bytes = mediaObj?.long("bytes") ?: 0,
                    dims = mediaObj?.arr("dims")?.mapNotNull { d ->
                        val dim = d as? JsonObject ?: return@mapNotNull null
                        ContextMediaDim(
                            width = dim.long("width"),
                            height = dim.long("height"),
                            mime = dim.str("mime") ?: "",
                        )
                    }.orEmpty(),
                ),
                prompt = ContextPrompt(
                    source = promptObj?.str("source") ?: "",
                    system = promptObj?.arr("system")?.mapNotNull(::parsePromptPart).orEmpty(),
                    tools = promptObj?.arr("tools")?.mapNotNull(::parsePromptPart).orEmpty(),
                ),
                steps = o.arr("steps").mapNotNull { item ->
                    val s = item as? JsonObject ?: return@mapNotNull null
                    ContextStep(
                        seq = s.long("seq").toInt(),
                        messageID = s.str("messageID") ?: "",
                        prompt = s.long("prompt"),
                        input = s.long("input"),
                        output = s.long("output"),
                        reasoning = s.long("reasoning"),
                        cacheRead = s.long("cacheRead"),
                        cacheWrite = s.long("cacheWrite"),
                        delta = s.long("delta"),
                        primary = s.str("primary") ?: "",
                        label = s.str("label") ?: "",
                    )
                },
                throughSeq = o.long("throughSeq"),
            )
        }
    }
}

data class SessionStats(
    val sessions: Int,
    val subagents: Int,
    val prompts: Int,
    val steps: Int,
    val cost: Double,
    val tokens: Tokens?,
    val activeDays: Int,
    val streak: Int,
) {
    companion object {
        fun from(o: JsonObject): SessionStats = SessionStats(
            sessions = o.long("sessions").toInt(),
            subagents = o.long("subagents").toInt(),
            prompts = o.long("prompts").toInt(),
            steps = o.long("steps").toInt(),
            cost = o.dbl("cost"),
            tokens = Tokens.from(o.obj("tokens")),
            activeDays = o.long("activeDays").toInt(),
            streak = o.long("streak").toInt(),
        )
    }
}

data class ContextRawPart(
    val index: Int,
    val slot: String,
    val role: String,
    val title: String,
    val tokens: Long,
    val chars: Long = 0,
    val wire: String = "",
    val category: String = "",
    val offsetTokens: Long = 0,
    val meta: String = "",
    val ref: ContextRef? = null,
    val text: String? = null,
)

data class ContextRaw(
    val measuredPrompt: Long,
    val source: String,
    val parts: List<ContextRawPart>,
    val throughSeq: Long = 0,
    val model: String = "",
) {
    companion object {
        fun from(o: JsonObject): ContextRaw = ContextRaw(
            measuredPrompt = o.long("measuredPrompt"),
            source = o.str("source") ?: "",
            parts = o.arr("parts").mapNotNull { item ->
                val p = item as? JsonObject ?: return@mapNotNull null
                ContextRawPart(
                    index = p.long("index").toInt(),
                    slot = p.str("slot") ?: "",
                    role = p.str("role") ?: "",
                    title = p.str("title") ?: "",
                    tokens = p.long("tokens"),
                    chars = p.long("chars"),
                    wire = p.str("wire") ?: "",
                    category = p.str("category") ?: "",
                    offsetTokens = p.long("offsetTokens"),
                    meta = p.str("meta") ?: "",
                    ref = parseContextRef(p.obj("ref")),
                    text = p.str("text"),
                )
            },
            throughSeq = o.long("throughSeq"),
            model = o.obj("model")?.let { "${it.str("providerID").orEmpty()}/${it.str("id").orEmpty()}".trim('/') } ?: "",
        )
    }
}

// ---------------------------------------------------------------------------
// 消息内容
// ---------------------------------------------------------------------------

sealed interface Part {
    data class Text(val text: String) : Part
    data class Reasoning(val text: String) : Part
    data class Tool(
        val toolID: String,
        val name: String,
        val status: String,
        val input: String,
        val output: String,
        val error: String,
        val diff: String = "",
        val images: List<String> = emptyList(),
        val payload: String = "",
        val exitCode: Long? = null,
        val truncated: Boolean = false,
        /** shell 工具结果元数据里的 shellID：命令被移到后台后才有；用来追踪后台运行状态与真实输出。 */
        val shellID: String = "",
        /** shell 工具结果元数据里的 status（后台命令返回时为 running）。 */
        val shellStatus: String = "",
    ) : Part {
        /**
         * 已被移到后台的 shell：工具调用本身已经结束（completed），
         * 但命令仍在后台运行；前台正在执行的 shell 仍是 status=running，不算。
         */
        val isBackgroundShell: Boolean
            get() = name.lowercase() in setOf("shell", "bash", "sh") &&
                status != "running" && shellID.isNotBlank() &&
                (shellStatus == "running" || output.contains("Command moved to the background"))
    }
}

/** 后台 shell 完成通知（服务端 synthetic 消息）里提取出的最终结果。 */
data class ShellCompletion(
    val shellID: String,
    val state: String,
    val output: String,
)

data class Msg(
    val id: String,
    val role: String, // user / assistant / system / ...
    val created: Long,
    val text: String = "",
    val parts: List<Part> = emptyList(),
    val images: List<String> = emptyList(),
    val tokens: Tokens? = null,
    val cost: Double = 0.0,
    val model: ModelRef? = null,
    val agent: String = "",
    val finish: String? = null,
    val error: String? = null,
    val retryAttempt: Int? = null,
    val retryAt: Long? = null,
    val retryError: String? = null,
    /** 服务端后台 shell 完成通知：不渲染成消息，只给原 shell 工具卡回填“后台完成”和结果输出。 */
    val shellCompletion: ShellCompletion? = null,
) {
    val isUser get() = role == "user"
    val isAssistant get() = role == "assistant"
    val isCompaction get() = role == "compaction"
    val isError get() = role == "error"
}

private fun toolContentText(state: JsonObject): String {
    val sb = StringBuilder()
    for (item in state.arr("content")) {
        val o = item as? JsonObject ?: continue
        val t = o.str("text")
        if (t != null) {
            if (sb.isNotEmpty()) sb.append('\n')
            // 单个工具输出可能很大（read 一个文件），截断避免手机内存被吃光
            sb.append(t.take(8000))
        } else {
            val uri = o.str("uri")
            if (uri != null && uri.startsWith("data:")) {
                // 图片/附件由 ChatScreen 单独渲染，这里不要重复成文字占位
                continue
            }
            val path = o.str("path") ?: o.str("filename")
            if (path != null) {
                if (sb.isNotEmpty()) sb.append('\n')
                sb.append(path)
            }
        }
        if (sb.length > 12000) break
    }
    return sb.toString()
}

private fun toolInputText(state: JsonObject): String {
    val input = state["input"] ?: return ""
    return when (input) {
        is JsonPrimitive -> input.content
        is JsonObject -> {
            // 常见工具优先显示最有信息量的一行
            val keys = listOf("command", "filePath", "path", "pattern", "url", "description", "prompt")
            val best = keys.firstNotNullOfOrNull { k -> input.str(k) }
            best ?: input.toString()
        }
        else -> input.toString()
    }
}

private val IMAGE_PATH = Regex(
    """(?:^|\s)((?:/|file://)[^\s"'<>]+\.(?:png|jpe?g|webp|gif))""",
    RegexOption.IGNORE_CASE,
)

private fun fileToDataUri(raw: String): String? {
    val path = raw.removePrefix("file://")
    val f = java.io.File(path)
    if (!f.isFile || f.length() > 8L * 1024 * 1024) return null
    val mime = when (f.extension.lowercase()) {
        "jpg", "jpeg" -> "image/jpeg"
        "webp" -> "image/webp"
        "gif" -> "image/gif"
        else -> "image/png"
    }
    return "data:$mime;base64," +
        android.util.Base64.encodeToString(f.readBytes(), android.util.Base64.NO_WRAP)
}

private fun parseToolImages(state: JsonObject): List<String> =
    state.arr("content").mapNotNull { item ->
        val o = item as? JsonObject ?: return@mapNotNull null
        val type = o.str("type") ?: ""
        val mime = o.str("mime") ?: o.str("mimeType") ?: o.str("mediaType") ?: ""
        val uri = o.str("uri") ?: o.str("url") ?: o.str("image") ?: ""
        val data = o.str("data") ?: o.str("base64") ?: ""
        when {
            // file / image with a data: URI (built-in read tool)
            uri.startsWith("data:image") -> uri
            // MCP image: { type: "image", data: "...", mimeType: "image/png" }
            data.isNotBlank() -> "data:${mime.ifBlank { "image/png" }};base64,$data"
            // local image path returned as file:// URI
            (uri.startsWith("file://") || type == "file") &&
                (mime.startsWith("image/") || uri.matches(Regex(".*\\.(png|jpe?g|webp|gif)$", RegexOption.IGNORE_CASE))) ->
                fileToDataUri(uri)
            // MCP text result: "saved to /path/image.png"
            type == "text" -> o.str("text")?.let { IMAGE_PATH.find(it)?.groupValues?.get(1) }
                ?.let(::fileToDataUri)
            else -> null
        }
    }.filterNotNull().take(4)

private fun parseToolDiff(state: JsonObject): String {
    val files = state.obj("metadata")?.arr("files") ?: return ""
    return files.mapNotNull { (it as? JsonObject)?.str("patch") }.joinToString("\n")
}

private fun parsePart(e: JsonElement): Part? {
    val o = e as? JsonObject ?: return null
    return when (o.str("type")) {
        "text" -> Part.Text(o.str("text") ?: "")
        "reasoning" -> Part.Reasoning(o.str("text") ?: "")
        "tool" -> {
            val state = o.obj("state") ?: JsonObject(emptyMap())
            val meta = state.obj("metadata")
            val name = o.str("name") ?: "tool"
            val input = state.obj("input")
            Part.Tool(
                toolID = o.str("id") ?: "",
                name = name,
                status = state.str("status") ?: "unknown",
                input = toolInputText(state),
                output = toolContentText(state),
                error = state.obj("error")?.str("message") ?: state.str("error") ?: "",
                diff = parseToolDiff(state),
                images = parseToolImages(state),
                payload = if (name == "write") input?.str("content") ?: "" else "",
                exitCode = meta?.let { if ("exit" in it) it.long("exit") else null },
                truncated = meta?.bool("truncated") ?: false,
                shellID = meta?.str("shellID") ?: "",
                shellStatus = meta?.str("status") ?: "",
            )
        }
        else -> null
    }
}

/** 从 SessionError 对象里取出最有信息量的详情（message / type / response.body）。 */
fun errorDetail(err: JsonObject?): String {
    if (err == null) return ""
    return listOfNotNull(
        err.str("message"),
        err.str("type"),
        err.obj("response")?.str("body")?.take(300),
    ).filter { it.isNotBlank() }.distinct().joinToString("：")
}

/** 把常见的服务端/网络错误转成中文；未知错误保留原文并加前缀。 */
fun localizeError(raw: String?): String {
    val m = raw?.trim().orEmpty()
    if (m.isEmpty()) return "请求失败（无错误详情）"
    val l = m.lowercase()
    return when {
        l.contains("region") || l.contains("country") || l.contains("not available in your") ->
            "当前地区不可用"
        l.contains("rate limit") || l.contains("too many requests") ->
            "请求过于频繁，请稍后重试"
        l.contains("quota") || l.contains("usage limit") || l.contains("usage cap") ->
            "已达到使用上限，请稍后再试"
        l.contains("model unavailable") || l.contains("no-route") || l.contains("no route") ||
            l.contains("model not found") -> "模型不可用（未开放或没有权限）"
        l.contains("econnreset") || l.contains("connection lost") || l.contains("socket") ->
            "网络连接中断，请重试"
        l.contains("unauthorized") || l.contains("401") || l.contains("invalid api key") ||
            l.contains("invalid key") -> "认证失败，请检查 API key"
        l.contains("forbidden") || l.contains("403") -> "没有权限访问该模型"
        l.contains("timeout") || l.contains("timed out") -> "请求超时"
        l.contains("network") || l.contains("unable to resolve") ||
            l.contains("failed to connect") || l.contains("connection") -> "网络连接失败"
        l.contains("internal server") || l.contains("502") || l.contains("503") ||
            l.contains("504") || l.contains("500") -> "服务器错误，请稍后重试"
        else -> "服务器错误：$m"
    }
}

private fun backgroundResultOutput(raw: String): String {
    // 服务端格式：<background-result ...>\n<body>\n</background-result>
    // command 属性里可能有换行/重定向符，但属性收尾固定是 ">\n，用它切掉整个开标签。
    val marker = "\">\n"
    val start = raw.indexOf(marker)
    if (start < 0) return raw
    var body = raw.substring(start + marker.length)
    if (body.endsWith("\n</background-result>")) body = body.removeSuffix("\n</background-result>")
    return body
}

fun parseMessage(o: JsonObject): Msg {
    val type = o.str("type") ?: "unknown"
    val time = o.obj("time")
    val created = time?.long("created") ?: 0
    return when (type) {
        "user" -> Msg(
            id = o.str("id") ?: "",
            role = "user",
            created = created,
            text = o.str("text") ?: "",
            images = o.arr("files").mapNotNull { item ->
                val f = item as? JsonObject ?: return@mapNotNull null
                val mime = f.str("mime") ?: ""
                val data = f.str("data") ?: return@mapNotNull null
                if (mime.startsWith("image/")) "data:$mime;base64,$data" else null
            },
        )
        "assistant" -> Msg(
            id = o.str("id") ?: "",
            role = "assistant",
            created = created,
            parts = o.arr("content").mapNotNull(::parsePart),
            tokens = Tokens.from(o.obj("tokens")),
            cost = o.dbl("cost"),
            model = ModelRef.from(o["model"]),
            agent = o.str("agent") ?: "",
            finish = o.str("finish"),
            // 没有 error 对象就不要构造错误文案：流式第一帧 parts 还是空的，
            // 否则会先冒出一张「请求失败（无错误详情）」的卡，几十毫秒后又消失（高度抖动）。
            // 用户中断（aborted）不是错误，不画错误卡
            error = o.obj("error")?.takeIf { it.str("type") != "aborted" }
                ?.let { localizeError(errorDetail(it)) },
            retryAttempt = o.obj("retry")?.let { r ->
                (r["attempt"] as? JsonPrimitive)?.content?.toIntOrNull()
            },
            retryAt = o.obj("retry")?.long("at"),
            retryError = o.obj("retry")?.obj("error")?.let { localizeError(errorDetail(it)) },
        )
        "compaction" -> Msg(
            id = o.str("id") ?: "",
            role = "compaction",
            created = created,
            text = o.str("summary") ?: o.str("text") ?: "",
            finish = o.str("status"),
            error = o.obj("error")?.str("message"),
        )
        "idle" -> {
            // 本轮失败结束时服务端只给一个 idle 消息（带 error、没有正文）：
            // 以前当成未知类型丢掉，用户就什么提示都看不到（额度上限/地区限制/模型不可用都走这里）。
            val err = o.obj("error")?.takeIf { it.str("type") != "aborted" }
            if (err == null) Msg(
                id = o.str("id") ?: "",
                role = "idle",
                created = created,
                text = o.str("text") ?: o.str("summary") ?: "",
            ) else Msg(
                id = o.str("id") ?: "",
                role = "error",
                created = created,
                error = localizeError(errorDetail(err)),
            )
        }
        else -> {
            val meta = o.obj("metadata")
            val shellID = meta?.str("shellID").orEmpty()
            val shellCompletion = if (type == "synthetic" && meta?.str("source") == "shell" && shellID.isNotBlank()) {
                ShellCompletion(
                    shellID = shellID,
                    state = meta.str("state") ?: "",
                    output = backgroundResultOutput(o.str("text") ?: ""),
                )
            } else {
                null
            }
            Msg(
                id = o.str("id") ?: "",
                role = type,
                created = created,
                text = o.str("text") ?: o.str("summary") ?: "",
                shellCompletion = shellCompletion,
            )
        }
    }
}

// ---------------------------------------------------------------------------
// 权限 / 表单 / 文件 / PTY
// ---------------------------------------------------------------------------

data class PermissionReq(
    val id: String,
    val sessionID: String,
    val action: String,
    val resources: List<String>,
    val message: String,
    val source: String,
)

fun parsePermission(o: JsonObject) = PermissionReq(
    id = o.str("id") ?: "",
    sessionID = o.str("sessionID") ?: "",
    action = o.str("action") ?: "",
    resources = o.arr("resources").mapNotNull { (it as? JsonPrimitive)?.content },
    message = o.str("message") ?: "",
    source = o.obj("source")?.str("type") ?: o.str("source") ?: "",
)

data class FormOption(val value: String, val label: String, val description: String)

data class FormCondition(val key: String, val op: String, val value: String)

data class FormField(
    val key: String,
    val type: String,
    val title: String,
    val description: String,
    val required: Boolean,
    val options: List<FormOption>,
    val defaultText: String?,
    val defaultBool: Boolean?,
    val placeholder: String,
    val hidden: Boolean = false,
    val externalUrl: String = "",
    val format: String = "",
    val whenConditions: List<FormCondition> = emptyList(),
    val defaultList: List<String> = emptyList(),
    val custom: Boolean = false,
)

data class FormInfo(
    val id: String,
    val sessionID: String,
    val title: String,
    val fields: List<FormField>,
)

fun parseForm(o: JsonObject) = FormInfo(
    id = o.str("id") ?: "",
    sessionID = o.str("sessionID") ?: "",
    title = o.str("title") ?: "需要你的选择",
    fields = o.arr("fields").mapNotNull { item ->
        val f = item as? JsonObject ?: return@mapNotNull null
        FormField(
            key = f.str("key") ?: return@mapNotNull null,
            type = f.str("type") ?: "string",
            title = f.str("title") ?: f.str("key") ?: "",
            description = f.str("description") ?: "",
            required = f.bool("required"),
            options = f.arr("options").mapNotNull { opt ->
                val obj = opt as? JsonObject ?: return@mapNotNull null
                FormOption(
                    value = obj.str("value") ?: return@mapNotNull null,
                    label = obj.str("label") ?: obj.str("value") ?: "",
                    description = obj.str("description") ?: "",
                )
            },
            defaultText = (f["default"] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content,
            defaultBool = (f["default"] as? JsonPrimitive)?.booleanOrNull,
            placeholder = f.str("placeholder") ?: "",
            hidden = f.bool("hidden"),
            externalUrl = f.str("url") ?: "",
            format = f.str("format") ?: "",
            custom = f.bool("custom"),
            defaultList = (f["default"] as? JsonArray)?.mapNotNull {
                (it as? JsonPrimitive)?.takeIf { p -> p !is JsonNull }?.content
            }.orEmpty(),
            whenConditions = f.arr("when").mapNotNull { cond ->
                val c = cond as? JsonObject ?: return@mapNotNull null
                val key = c.str("key") ?: return@mapNotNull null
                FormCondition(
                    key = key,
                    op = c.str("op") ?: "eq",
                    value = (c["value"] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content ?: "",
                )
            },
        )
    },
)

/**
 * 统一路径分隔符：Windows 服务端返回 `D:\a\b`，界面和比较逻辑都按 `/` 走。
 * 不统一的话 `substringBeforeLast('/')` 找不到分隔符，「上一级」就原地踏步。
 */
fun normPath(raw: String): String {
    if (raw.isEmpty()) return raw
    if (!raw.contains('\\')) return raw
    val unc = raw.startsWith("\\\\") || raw.startsWith("//")
    var s = raw.replace('\\', '/')
    while (s.contains("//")) s = s.replace("//", "/")
    return if (unc) "/$s" else s
}

/** 折叠路径里的 `.` 和可消的 `..` 段，保留根/盘符（输入按 / 分隔）。 */
fun collapseFsPath(raw: String): String {
    val p = normPath(raw)
    if (!p.contains("/.")) return p
    val drive = Regex("^[A-Za-z]:").find(p)?.value
    val root = when {
        p.startsWith("/") -> "/"
        drive != null -> "$drive/"
        else -> ""
    }
    val rest = when {
        p.startsWith("/") -> p.drop(1)
        drive != null -> p.removePrefix("$drive/")
        else -> p
    }
    val parts = ArrayDeque<String>()
    for (part in rest.split('/')) {
        when (part) {
            "", "." -> {}
            ".." -> if (parts.isNotEmpty() && parts.last() != "..") {
                parts.removeLast()
            } else if (root.isEmpty()) {
                parts.addLast("..")
            }
            else -> parts.addLast(part)
        }
    }
    val joined = parts.joinToString("/")
    return when {
        root == "/" -> "/$joined"
        root.isNotEmpty() -> if (joined.isEmpty()) root else root + joined
        else -> joined
    }
}

/** 绝对路径：`/...`、Windows 盘符 `C:/...` 或 UNC（已由 normPath 转成 `//...`）。 */
fun isAbsolutePath(path: String): Boolean {
    val p = normPath(path)
    return p.startsWith("/") || Regex("^[A-Za-z]:($|/)").containsMatchIn(p)
}

/** 把服务端返回的相对路径补到基准目录上；已经是绝对路径就原样返回。 */
fun joinPath(base: String, relative: String): String {
    val r = normPath(relative)
    if (r.isBlank()) return normPath(base)
    if (isAbsolutePath(r)) return r
    val b = normPath(base).trimEnd('/')
    return if (b.isBlank()) r else "$b/" + r.trimStart('/')
}

data class FsEntry(
    val path: String,
    val type: String,
    /** 文件体积（字节）；目录或尚未取到元数据时为 null。 */
    val size: Long? = null,
    /** 最后修改时间（毫秒时间戳）；目录或尚未取到元数据时为 null。 */
    val mtime: Long? = null,
) {
    val name: String get() = path.trimEnd('/').substringAfterLast('/').ifBlank { path }
    val isDir: Boolean get() = type == "directory"
}

/** fs.read HEAD 探测到的文件元数据。 */
data class FsStat(val size: Long? = null, val mtime: Long? = null)

/** 解析后的路径信息：用于区分文件（进预览）和文件夹（进文件页浏览）。 */
data class FsPathInfo(val path: String, val isDirectory: Boolean)

/** `/api/fs/read` 返回的原始内容（服务端是流式字节 + MIME，不是 JSON）。 */
data class FsFile(val mime: String, val bytes: ByteArray)

/** 分段读取返回：请求范围字节 + 整个文件总大小（来自 Content-Range）。 */
data class RemoteRangeChunk(val mime: String, val bytes: ByteArray, val totalSize: Long)

data class Queued(val id: String, val text: String, val delivery: String = "queue")

data class CommandInfo(val name: String, val description: String)

data class UpdateInfo(val tag: String, val pageUrl: String, val apkUrl: String?)

data class ShellInfo(
    val id: String,
    val command: String,
    val status: String,
    val sessionID: String = "",
    // 服务端 time.started（毫秒时间戳），用来在悬浮球里显示已经跑了多久
    val started: Long = 0L,
    val completed: Long = 0L,
    val exit: Long? = null,
    val signal: String = "",
)

/**
 * 后台 shell 的运行状态与真实输出（不把工具结果里的 "Command moved to the background" 当输出）。
 * key 是 shellID，供聊天里的 shell 胶囊和详情卡共用。
 */
data class BackgroundShellState(
    val info: ShellInfo,
    val output: String = "",
    val cursor: Int = 0,
    val size: Int = 0,
    val outputLoaded: Boolean = false,
) {
    val running: Boolean get() = info.status == "running" || info.status.isEmpty()
    val done: Boolean get() = !running
}

/** shell 输出的一页：output 是本页内容，cursor 读到这里，size 是已捕获的总字节数。 */
data class ShellOutputPage(
    val output: String,
    val cursor: Int,
    val size: Int,
)

/**
 * 服务端 `/goal` 插件的目标状态（`opencode.goal` RPC）。
 * 只在 status == "active" 时显示气泡；paused/complete 由卡片或消息体现。
 */
data class GoalState(
    val id: String,
    val objective: String,
    val status: String,
    val reason: String = "",
    val rounds: Int = 0,
    val maxRounds: Int = 0,
    val updatedAt: Long = 0L,
) {
    val isActive: Boolean get() = status == "active"
}

fun parseGoal(o: JsonObject): GoalState? {
    val id = o.str("id") ?: return null
    return GoalState(
        id = id,
        objective = o.str("objective") ?: "",
        status = o.str("status") ?: "",
        reason = o.str("reason") ?: "",
        rounds = o.long("rounds").toInt(),
        maxRounds = o.long("maxRounds").toInt(),
        updatedAt = o.long("updatedAt"),
    )
}

/** 通过 prompt 的 files 字段发送的图片（inline base64）。 */
data class Attachment(val name: String, val mime: String, val base64: String)

/** 从系统分享面板进来的一次性内容。 */
data class SharedPayload(val text: String?, val image: Attachment?)

/** 连接的三种来源：本机内核 / 局域网 / 公网远程。 */
enum class ConnectionKind(val label: String) {
    Local("本机"),
    Lan("局域网"),
    Remote("远程"),
}

/**
 * 登录页保存的连接。只在真正连上过服务端之后才写入，
 * 列表里选中即可把地址和密码一起填回来。
 */
data class SavedConnection(
    val url: String,
    val password: String,
    val kind: ConnectionKind = ConnectionKind.Lan,
)

/** 按地址给连接分类：回环是本机，私网/单标签主机是局域网，其余算远程。 */
fun connectionKindOf(url: String): ConnectionKind {
    val host = runCatching { java.net.URI(url).host }.getOrNull()?.lowercase() ?: return ConnectionKind.Lan
    if (host == "127.0.0.1" || host == "localhost" || host == "::1" || host == "[::1]") {
        return ConnectionKind.Local
    }
    if (host == "localhost" || host.endsWith(".local") || !host.contains('.')) return ConnectionKind.Lan
    val parts = host.trim('[', ']').split('.')
    if (parts.size == 4 && parts.all { it.toIntOrNull()?.let { v -> v in 0..255 } == true }) {
        val a = parts[0].toInt()
        val b = parts[1].toInt()
        if (a == 10 || (a == 172 && b in 16..31) || (a == 192 && b == 168) || a == 127) {
            return ConnectionKind.Lan
        }
    }
    return ConnectionKind.Remote
}

/** 模型 Provider / 集成（官方 /api/integration）。 */
data class IntegrationMethod(
    val id: String,
    val type: String,
    val label: String,
    val envNames: List<String> = emptyList(),
)

data class IntegrationInfo(
    val id: String,
    val name: String,
    val connections: Int,
    val methods: List<IntegrationMethod>,
    val credentialIDs: List<String> = emptyList(),
) {
    val connected: Boolean get() = connections > 0
    val keyMethod: IntegrationMethod? get() = methods.firstOrNull { it.type == "key" }
    val oauthMethod: IntegrationMethod? get() = methods.firstOrNull { it.type == "oauth" }
    val envMethod: IntegrationMethod? get() = methods.firstOrNull { it.type == "env" }
}

data class PtyInfo(
    val id: String,
    val title: String,
    val command: String,
    val status: String,
    val pid: Long,
    val cwd: String,
    val exitCode: Long,
    val sessionID: String = "",
    val persistent: Boolean = false,
    val userTitle: String? = null,
    val foregroundProcess: String? = null,
    val cols: Int = 0,
    val rows: Int = 0,
    val outputTail: Long = 0,
    val outputHead: Long = 0,
)

/** 聚合终端列表的一行：终端 + 它所属会话的项目名。 */
data class PtyOverviewEntry(
    val pty: PtyInfo,
    val sessionID: String,
    val projectName: String,
    val sessionTitle: String = "",
    val sessionDirectory: String = "",
)

fun parsePersistentPty(o: JsonObject): PtyInfo {
    val size = o.obj("size")
    val output = o.obj("output")
    return PtyInfo(
        id = o.str("id") ?: "",
        title = o.str("title") ?: o.str("command") ?: "终端",
        command = o.str("command") ?: "shell",
        status = o.str("status") ?: "running",
        pid = o.long("pid"),
        cwd = o.str("cwd") ?: "",
        exitCode = o.long("exitCode"),
        sessionID = o.str("sessionID") ?: "",
        persistent = true,
        userTitle = o.str("userTitle"),
        foregroundProcess = o.str("foregroundProcess"),
        cols = size?.long("cols")?.toInt() ?: 0,
        rows = size?.long("rows")?.toInt() ?: 0,
        outputTail = output?.long("tail") ?: 0L,
        outputHead = output?.long("head") ?: 0L,
    )
}

// ---------------------------------------------------------------------------
// 缓存统计（App 内直连计算，规则与 42003 看板一致）
// ---------------------------------------------------------------------------

data class CacheStep(
    val id: String,
    val time: Long,
    val tokens: Tokens,
    val cost: Double,
    val model: String,
) {
    val rate: Double get() = tokens.hitRate
}

/** ZIP/APK 里的一个条目。 */
data class ZipItem(val name: String, val size: Long, val isDir: Boolean)

enum class DownloadStatus { Downloading, Done, Failed }

sealed interface DownloadStartResult {
    data class Started(val id: String) : DownloadStartResult
    data class AlreadyDownloading(val id: String) : DownloadStartResult
    /** 已有同名/同源下载文件，需要用户确认是否重新下载并覆盖。 */
    data class NeedsOverwrite(val id: String) : DownloadStartResult
}

/** 最近下载列表里的一项（文件列表下载、下载后分享共用）。 */
data class DownloadItem(
    val id: String,
    val name: String,
    val sourcePath: String = "",
    val blobID: String = "",
    val localPath: String = "",
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val progress: Float = 0f,
    val status: DownloadStatus = DownloadStatus.Downloading,
    val error: String = "",
    val createdAt: Long = 0L,
)

/** 远端 APK 元信息（只读清单与中央目录，不下载完整 APK）。 */
data class ApkInfo(
    val label: String = "",
    val packageName: String = "",
    val versionName: String = "",
    val versionCode: Long = 0L,
    val minSdk: Int = 0,
    val targetSdk: Int = 0,
    val permissions: List<String> = emptyList(),
    val sizeBytes: Long = 0L,
    val entryCount: Int = 0,
)

/** openFile 的扩展预览类型；不支持的类型继续走文本/二进制。 */
sealed interface SpecialPreview {
    data class Pdf(val file: java.io.File) : SpecialPreview
    data class Archive(val entries: List<ZipItem>, val text: String) : SpecialPreview
    data class Apk(val info: ApkInfo) : SpecialPreview
    data class Font(val file: java.io.File) : SpecialPreview
    data class Html(val content: String, val svg: Boolean) : SpecialPreview
    data class Hex(val dump: String) : SpecialPreview
}

data class SessionCache(
    val session: SessionInfo,
    val steps: List<CacheStep>,
    /** 会话级聚合（服务端 session.tokens）；为空时才退回用 steps 求和。 */
    val aggregate: Tokens? = null,
) {
    val totals: Tokens
        get() = aggregate ?: steps.fold(Tokens()) { acc, s -> acc.plus(s.tokens) }
    val cost: Double get() = if (session.cost > 0) session.cost else steps.sumOf { it.cost }
    val rate: Double get() = totals.hitRate
    val lastRate: Double get() = steps.lastOrNull()?.rate ?: 0.0
}

fun stepsOf(messages: List<Msg>): List<CacheStep> =
    messages.filter { it.isAssistant && it.tokens != null }
        .map {
            CacheStep(
                id = it.id,
                time = it.created,
                tokens = it.tokens!!,
                cost = it.cost,
                model = it.model?.label ?: "",
            )
        }
        .sortedBy { it.time }

/**
 * Agent 名字：这些是专业术语，保留英文 id + 中文后缀，例如「Build 构建」。
 * 未知名字原样返回，不硬翻。
 */
fun agentLabel(name: String): String = when (name.lowercase()) {
    "build" -> "Build 构建"
    "plan" -> "Plan 规划"
    "general" -> "General 通用"
    "explore" -> "Explore 探索"
    "review" -> "Review 评审"
    else -> name
}

/** Agent 描述汉化：内置 Agent 给出固定中文，未知的保留服务端原文。 */
fun agentDescription(id: String, desc: String): String = when (id.lowercase()) {
    "build" -> "默认 Agent：按配置的权限执行工具、编辑文件。"
    "general" -> "通用 Agent：研究复杂问题、并行执行多步任务。"
    "explore" -> "探索 Agent：按文件名或关键字快速搜索代码库。"
    "plan" -> "规划 Agent：只读地探索代码库、制定工作计划。"
    "review" -> "评审 Agent：审查改动与代码质量。"
    else -> desc
}

// ---------------------------------------------------------------------------
// OpenCode Go 额度（官方 /api/experimental/usage/limits + Console 的每日用量）
// ---------------------------------------------------------------------------

/** 一个额度窗口：5 小时 / 本周 / 本月。 */
data class GoMeter(
    val percent: Double,
    val limited: Boolean,
    val resetsAt: Long,
)

data class GoLimits(
    val rolling: GoMeter?,
    val weekly: GoMeter?,
    val monthly: GoMeter?,
) {
    val available: Boolean get() = rolling != null || weekly != null || monthly != null
}

data class UsageLimitsInfo(
    val workspaceName: String,
    val usageURL: String,
    val go: GoLimits?,
)

private fun parseGoMeter(e: JsonElement?): GoMeter? {
    val o = e as? JsonObject ?: return null
    val percent = o.dbl("percent")
    return GoMeter(
        percent = percent.coerceIn(0.0, 100.0),
        limited = o.bool("limited"),
        resetsAt = o.long("resetsAt"),
    )
}

fun parseUsageLimits(o: JsonObject?): UsageLimitsInfo? {
    if (o == null) return null
    val workspace = o.obj("workspace") ?: return null
    val go = o.obj("go")?.let {
        GoLimits(
            rolling = parseGoMeter(it["rolling"]),
            weekly = parseGoMeter(it["weekly"]),
            monthly = parseGoMeter(it["monthly"]),
        )
    }
    return UsageLimitsInfo(
        workspaceName = workspace.str("name") ?: "OpenCode Console",
        usageURL = workspace.str("usageURL") ?: "",
        go = go?.takeIf { it.available },
    )
}

/** Console 的每日用量：MicroCents（1e-8 美元）和 token/请求数。 */
data class GoDailyPoint(
    val date: java.time.LocalDate,
    val costMicroCents: Long,
    val tokens: Long,
    val requests: Long,
)

data class GoActivity(
    val start: java.time.LocalDate,
    val daily: List<GoDailyPoint>,
)

fun parseGoActivity(o: JsonObject?): GoActivity? {
    if (o == null) return null
    val start = runCatching {
        java.time.Instant.parse(o.str("startsAt") ?: "").atZone(java.time.ZoneOffset.UTC).toLocalDate()
    }.getOrNull() ?: return null
    val daily = o.arr("daily").mapNotNull { item ->
        val p = item as? JsonObject ?: return@mapNotNull null
        val date = runCatching { java.time.LocalDate.parse(p.str("date") ?: "") }.getOrNull()
            ?: return@mapNotNull null
        GoDailyPoint(
            date = date,
            costMicroCents = p.str("totalCostMicroCents")?.toLongOrNull() ?: 0L,
            tokens = p.str("totalTokens")?.toLongOrNull() ?: 0L,
            requests = p.str("totalRequests")?.toLongOrNull() ?: 0L,
        )
    }.sortedBy { it.date }
    return GoActivity(start, daily)
}

/** 从 `/api/credential` 里找出当前激活的 OpenCode Console 凭据（只用于读取额度）。 */
data class ConsoleCredential(
    val server: String,
    val access: String,
    val orgID: String,
)

fun parseConsoleCredential(entries: List<JsonElement>): ConsoleCredential? {
    val entry = entries.mapNotNull { it as? JsonObject }
        .firstOrNull {
            it.str("integrationID") == "opencode" && it.bool("active")
        } ?: return null
    val value = entry.obj("value") ?: return null
    val metadata = value.obj("metadata")
    val orgID = metadata?.str("orgID") ?: metadata?.str("orgId") ?: return null
    val access = when (value.str("type")) {
        "oauth" -> value.str("access")
        "key" -> value.str("key")
        else -> null
    } ?: return null
    val server = metadata?.str("server")?.trimEnd('/') ?: "https://opencode.ai/console"
    return ConsoleCredential(server, access, orgID)
}

fun formatTokens(n: Long): String = when {
    n >= 1_000_000 -> String.format(java.util.Locale.getDefault(), "%.2fM", n / 1_000_000.0)
    n >= 1_000 -> String.format(java.util.Locale.getDefault(), "%.1fk", n / 1_000.0)
    else -> n.toString()
}

fun formatCost(c: Double): String = when {
    c <= 0.0 -> "$0"
    c < 0.01 -> String.format(java.util.Locale.getDefault(), "$%.4f", c)
    else -> String.format(java.util.Locale.getDefault(), "$%.2f", c)
}

fun rateLabel(rate: Double): String = String.format(java.util.Locale.getDefault(), "%.1f%%", rate)

fun rateColorHint(rate: Double): String = when {
    rate >= 99.9 -> "极好"
    rate >= 99 -> "很好"
    rate >= 98 -> "较好"
    rate >= 95 -> "一般"
    rate >= 90 -> "偏低"
    rate >= 80 -> "差"
    else -> "很差"
}

private val ANSI_CSI = Regex("\u001B\\[[0-9;?]*[ -/]*[@-~]")
private val ANSI_OSC = Regex("\u001B\\][^\u0007]*\u0007")

/** 终端输出里的 ANSI 转义序列在普通 Text 里会变成乱码，显示前清掉。 */
fun stripAnsi(input: String): String =
    ANSI_CSI.replace(ANSI_OSC.replace(input, ""), "").replace("\r\n", "\n").replace('\r', '\n')

// ---------------------------------------------------------------------------
// VCS / Git（/api/vcs*，location 作用域）
// ---------------------------------------------------------------------------

data class VcsBranch(val current: String = "", val default: String = "")

data class VcsInfo(
    val provider: String = "",
    val branch: VcsBranch = VcsBranch(),
) {
    val isGit: Boolean get() = provider.equals("git", ignoreCase = true)
    val label: String get() = branch.current.ifBlank { branch.default }.ifBlank { "—" }
}

data class VcsFileStatus(
    val file: String = "",
    val additions: Int = 0,
    val deletions: Int = 0,
    val status: String = "", // added|deleted|modified
)

data class VcsDiffFile(
    val file: String = "",
    val patch: String = "",
    val additions: Int = 0,
    val deletions: Int = 0,
    val status: String = "",
    val more: Boolean = false,
)

private fun JsonObject.vcsDataObj(): JsonObject =
    // opencode server 常返回 {location, data:{...}}；也兼容直接返回对象
    (this["data"] as? JsonObject) ?: this

fun parseVcsInfo(o: JsonObject?): VcsInfo {
    if (o == null) return VcsInfo()
    val d = o.vcsDataObj()
    val b = d.obj("branch")
    return VcsInfo(
        provider = d.str("provider") ?: o.str("provider") ?: "",
        branch = VcsBranch(
            current = b?.str("current") ?: d.str("current") ?: "",
            default = b?.str("default") ?: d.str("default") ?: "",
        ),
    )
}

fun parseVcsFileStatus(o: JsonObject): VcsFileStatus = VcsFileStatus(
    file = o.str("file") ?: "",
    additions = (o.long("additions")).toInt(),
    deletions = (o.long("deletions")).toInt(),
    status = o.str("status") ?: "",
)

fun parseVcsDiffFile(o: JsonObject): VcsDiffFile = VcsDiffFile(
    file = o.str("file") ?: "",
    patch = o.str("patch") ?: "",
    additions = (o.long("additions")).toInt(),
    deletions = (o.long("deletions")).toInt(),
    status = o.str("status") ?: "",
    more = o.bool("more"),
)

/**
 * 把单条消息 JSON 渲染成原文弹窗里的文本；按 ref 优先截取对应 part。
 * 官方 context/raw 的消息项不内嵌正文，移动端在展开时懒加载 /api/session/:id/message/:mid。
 */
fun renderContextMessage(o: JsonObject, ref: ContextRef?): String {
    val type = o.str("type") ?: ""
    if (type == "user") {
        val text = o.str("text").orEmpty()
        val files = o.arr("files").mapNotNull { item ->
            val f = item as? JsonObject ?: return@mapNotNull null
            f.str("name")?.takeIf { it.isNotBlank() }
                ?: f.str("filename")?.takeIf { it.isNotBlank() }
                ?: f.str("mime")?.takeIf { it.isNotBlank() }
        }
        return buildString {
            append(text)
            if (files.isNotEmpty()) {
                if (isNotEmpty()) append("\n\n")
                append("附件：").append(files.joinToString("、"))
            }
        }.ifBlank { "(空消息)" }
    }
    if (type == "compaction") {
        return o.str("summary") ?: o.str("text") ?: o.toString()
    }
    val content = o.arr("content").filterIsInstance<JsonObject>()
    if (content.isNotEmpty() && (type == "assistant" || o["content"] != null)) {
        val selected: List<JsonObject> = when {
            ref?.kind == "part" && !ref.partID.isNullOrBlank() ->
                content.filter { it.str("id") == ref.partID }.ifEmpty { content }
            ref?.kind == "part" && ref.index != null ->
                content.getOrNull(ref.index)?.let(::listOf) ?: content
            ref?.kind == "part" && !ref.toolName.isNullOrBlank() ->
                content.filter {
                    it.str("type") == "tool" && it.str("name") == ref.toolName
                }.ifEmpty { content }
            else -> content
        }
        return selected.joinToString("\n\n") { part ->
            val pType = part.str("type").orEmpty()
            when (pType) {
                "text" -> part.str("text").orEmpty()
                "reasoning" -> "[思考]\n" + part.str("text").orEmpty()
                "tool" -> {
                    val state = part.obj("state")
                    val name = part.str("name") ?: "tool"
                    buildString {
                        append("工具：").append(name)
                        state?.obj("input")?.let { input ->
                            val text = prettyJson(input)
                            if (text.isNotBlank() && text != "{}") append("\n输入：").append(text)
                        }
                        val out = state?.let { toolContentText(it) }.orEmpty()
                        if (out.isNotBlank()) append("\n输出：").append(out)
                        val err = state?.obj("error")?.str("message") ?: state?.str("error")
                        if (!err.isNullOrBlank()) append("\n错误：").append(err)
                    }
                }
                "compaction" -> part.str("text").orEmpty()
                else -> prettyJson(part)
            }
        }.ifBlank { "(空消息)" }
    }
    return o.str("text") ?: o.str("summary") ?: o.str("message")
        ?: o.obj("content")?.let { prettyJson(it) } ?: prettyJson(o).ifBlank { "(空消息)" }
}

private fun prettyJson(o: JsonObject): String = runCatching {
    kotlinx.serialization.json.Json { prettyPrint = true }.encodeToString(JsonObject.serializer(), o)
}.getOrElse { o.toString() }

/**
 * 文本解码：先严格 UTF-8，失败再按国标 GB18030（兼容 GBK/GB2312），最后宽松 UTF-8 兜底。
 * 服务端 `/api/fs/read` 给的是原始字节，所以这里能自己判断编码。
 */
fun decodeText(bytes: ByteArray): String {
    val clean = if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
        bytes.copyOfRange(3, bytes.size)
    } else {
        bytes
    }
    val strict = Charsets.UTF_8.newDecoder()
        .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
        .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
    return try {
        strict.decode(java.nio.ByteBuffer.wrap(clean)).toString()
    } catch (_: Exception) {
        try {
            String(clean, java.nio.charset.Charset.forName("GB18030"))
        } catch (_: Exception) {
            String(clean, Charsets.UTF_8)
        }
    }
}

/** 前 8KB 里出现 NUL 就当成二进制，不硬当文本渲染。 */
fun looksBinary(bytes: ByteArray): Boolean {
    val n = minOf(bytes.size, 8192)
    for (i in 0 until n) if (bytes[i] == 0.toByte()) return true
    return false
}
