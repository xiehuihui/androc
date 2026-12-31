package com.a2heng.androc.ui.data

import android.app.Application
import com.a2heng.androc.ui.BuildConfig
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast
import androidx.compose.ui.graphics.Color
import org.connectbot.terminal.TerminalDimensions
import org.connectbot.terminal.TerminalEmulator
import org.connectbot.terminal.TerminalEmulatorFactory
import com.a2heng.androc.ui.ConnectionService
import com.a2heng.androc.ui.OverlayBubble
import com.a2heng.androc.ui.ServerModelHost
import com.a2heng.androc.ui.ServerModelWriter
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.produceIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString

class AppModel(app: Application) : AndroidViewModel(app) {

    /**
     * 当前已 started 的 Activity 集合（按实例记录）。
     * 不能用简单计数器：AppModel 通常在首帧组合时才创建，晚于首个 Activity 的 onStart，
     * 首 Activity 没计进去；之后打开独立 ChatActivity 时 ChatActivity onStart +1、根 Activity onStop -1
     * 会把计数减回 0，从而在聊天页可见时误判退到后台（SSE 暂停、对账跳过，消息列表卡住）。
     * 用集合后：未记录的首 Activity stop 不会减掉其它 Activity，只有集合为空才算真正后台。
     */
    private val startedActivities: MutableSet<android.app.Activity> =
        java.util.Collections.newSetFromMap(java.util.WeakHashMap<android.app.Activity, Boolean>())

    init {
        if (BuildConfig.DEBUG) DebugState.attach(this)
        // 页面切到独立 Activity（聊天/文件/缓存…）时，根 Activity 会 onStop，
        // 不能把整个 App 当成退到后台；所有 Activity 共用同一套 SSE、前台恢复和回前台同步逻辑。
        app.registerActivityLifecycleCallbacks(
            object : Application.ActivityLifecycleCallbacks {
                override fun onActivityStarted(activity: android.app.Activity) {
                    val wasBackground = startedActivities.isEmpty() && !appVisible
                    startedActivities.add(activity)
                    if (startedActivities.size == 1) onForeground(returning = wasBackground)
                }

                override fun onActivityStopped(activity: android.app.Activity) {
                    startedActivities.remove(activity)
                    if (startedActivities.isEmpty()) onBackground()
                }

                override fun onActivityCreated(activity: android.app.Activity, savedInstanceState: android.os.Bundle?) {}
                override fun onActivityResumed(activity: android.app.Activity) {}
                override fun onActivityPaused(activity: android.app.Activity) {}
                override fun onActivitySaveInstanceState(activity: android.app.Activity, outState: android.os.Bundle) {}
                override fun onActivityDestroyed(activity: android.app.Activity) {}
            },
        )
    }

    private val prefs = app.getSharedPreferences("opencode-mobile", Application.MODE_PRIVATE)

    // 打开的会话（卷帘里的标签）：只在用户手动 × 或删除会话时才移除，
    // 并且持久化，重启 App 后仍然在。运行中/有后台 shell 不会自动塞进来。
    private fun persistOpenSessions() {
        prefs.edit()
            .putString("open_sessions", openSessions.joinToString("\n") { it.id })
            .apply()
    }

    private fun restoreOpenSessions() {
        if (openSessions.isNotEmpty()) return
        val ids = prefs.getString("open_sessions", "").orEmpty()
            .split('\n')
            .map { it.trim() }
            .filter { it.isNotBlank() }
        if (ids.isEmpty()) return
        val restored = ids.mapNotNull { id -> sessions.firstOrNull { it.id == id } }
        if (restored.isNotEmpty()) openSessions = restored.take(20)
    }

    // ---- 连接 ---------------------------------------------------------------
    var serverUrl by mutableStateOf(prefs.getString("url", "") ?: "")
        private set
    var password by mutableStateOf(prefs.getString("password", "") ?: "")
        private set
    var connected by mutableStateOf(false)
        private set
    var connecting by mutableStateOf(false)
        private set
    /**
     * 自动连接（冷启动 / 切服务器）进行中：此时先留在主界面，
     * 连上了就直接跳过登录页，连不上再退回登录页。
     */
    var autoConnecting by mutableStateOf(false)
        private set
    var connectionError by mutableStateOf<String?>(null)
        private set
    var serverVersion by mutableStateOf("")
        private set
    /** /api/info 返回的 capabilities（如 persistentPty）。 */
    var serverCapabilities by mutableStateOf<Map<String, Boolean>>(emptyMap())
        private set
    val hasPersistentPty: Boolean get() = serverCapabilities["persistentPty"] == true
    /** /api/experimental/flag 返回的 UI 能力开关（no_project / mcp_apps 等）。 */
    var featureFlags by mutableStateOf<Map<String, Boolean>>(emptyMap())
        private set
    var homeDir by mutableStateOf("")
    /** 服务器/本机真正用于“Home”胶囊的目录；远程 Windows 取 %USERPROFILE%。 */
    var filesHome by mutableStateOf("")
        private set
    private var filesHomeTried = false
        private set

    /**
     * 连接过的服务器（地址 + 密码）。只有真正 ping 通过才写入，
     * 登录页可以直接下拉选择并自动回填。
     */
    var savedConnections by mutableStateOf(loadSavedConnections())
        private set

    /** 服务器备注名（按 URL 存）；显示在真实地址前面的主题色胶囊里。 */
    var serverRemarks by mutableStateOf(loadServerRemarks())
        private set

    private fun loadServerRemarks(): Map<String, String> {
        val raw = prefs.getString("server_remarks", "").orEmpty()
        if (raw.isBlank()) return emptyMap()
        return raw.lineSequence().mapNotNull { line ->
            val parts = line.split('|')
            if (parts.size != 2) return@mapNotNull null
            runCatching {
                val url = String(android.util.Base64.decode(parts[0], android.util.Base64.NO_WRAP or android.util.Base64.URL_SAFE))
                val note = String(android.util.Base64.decode(parts[1], android.util.Base64.NO_WRAP or android.util.Base64.URL_SAFE))
                if (url.isBlank() || note.isBlank()) null else url to note
            }.getOrNull()
        }.toMap()
    }

    private fun persistServerRemarks() {
        val enc = { s: String ->
            android.util.Base64.encodeToString(
                s.toByteArray(),
                android.util.Base64.NO_WRAP or android.util.Base64.URL_SAFE,
            )
        }
        prefs.edit()
            .putString(
                "server_remarks",
                serverRemarks.entries.joinToString("\n") { enc(it.key) + "|" + enc(it.value) },
            )
            .apply()
    }

    fun serverRemark(url: String): String = serverRemarks[url].orEmpty()

    fun updateServerRemark(url: String, remark: String) {
        val key = url.trim()
        if (key.isBlank()) return
        val clean = remark.trim().take(80)
        val next = if (clean.isBlank()) serverRemarks - key else serverRemarks + (key to clean)
        serverRemarks = next
        persistServerRemarks()
    }

    /** 底部服务器条固定显示的服务器（按进入顺序稳定排列）。 */
    var pinnedServers by mutableStateOf(
        prefs.getString("pinned_servers", "").orEmpty()
            .split(",")
            .filter { it.isNotBlank() },
    )
        private set

    fun togglePinnedServer(url: String) {
        val next = if (url in pinnedServers) pinnedServers - url else pinnedServers + url
        pinnedServers = next
        prefs.edit().putString("pinned_servers", next.joinToString(",")).apply()
    }

    private fun loadSavedConnections(): List<SavedConnection> {
        val raw = prefs.getString("saved_connections", "").orEmpty()
        if (raw.isBlank()) {
            // 老版本只存了一个 url/password，升级后先把它当成第一条；
            // 用户把列表删空后要尊重空列表，不能再从 url 复活。
            if (prefs.getBoolean("saved_connections_v1", false)) return emptyList()
            val legacyUrl = prefs.getString("url", "").orEmpty()
            if (legacyUrl.isBlank()) return emptyList()
            return listOf(
                SavedConnection(
                    OcClient.normalize(legacyUrl),
                    prefs.getString("password", "").orEmpty(),
                    connectionKindOf(legacyUrl),
                ),
            )
        }
        return raw.lineSequence().mapNotNull { line ->
            val parts = line.split('|')
            if (parts.size < 2) return@mapNotNull null
            runCatching {
                val url = String(android.util.Base64.decode(parts[0], android.util.Base64.NO_WRAP))
                val pwd = String(android.util.Base64.decode(parts[1], android.util.Base64.NO_WRAP))
                val kind = parts.getOrNull(2)
                    ?.let { String(android.util.Base64.decode(it, android.util.Base64.NO_WRAP)) }
                    ?.let { name -> ConnectionKind.entries.firstOrNull { it.name == name } }
                    ?: connectionKindOf(url)
                if (url.isBlank()) null else SavedConnection(url, pwd, kind)
            }.getOrNull()
        }.toList()
    }

    private fun persistSavedConnections() {
        val enc = { s: String ->
            android.util.Base64.encodeToString(s.toByteArray(), android.util.Base64.NO_WRAP)
        }
        prefs.edit()
            .putString(
                "saved_connections",
                savedConnections.joinToString("\n") {
                    val kind = android.util.Base64.encodeToString(
                        it.kind.name.toByteArray(),
                        android.util.Base64.NO_WRAP,
                    )
                    enc(it.url) + "|" + enc(it.password) + "|" + kind
                },
            )
            .putBoolean("saved_connections_v1", true)
            .apply()
    }

    /** 连接成功后调用：同地址只保留一条，最近使用的排在最前。 */
    fun rememberConnection(
        url: String,
        pwd: String,
        kind: ConnectionKind? = null,
    ) {
        val normalized = OcClient.normalize(url)
        if (normalized.isBlank()) return
        val entry = SavedConnection(normalized, pwd, kind ?: connectionKindOf(normalized))
        val next = listOf(entry) + savedConnections.filterNot { it.url == normalized }
        savedConnections = next.take(12)
        persistSavedConnections()
    }

    /** 某个分类下的已保存连接（本机 / 局域网 / 远程），最近使用在前。 */
    fun savedConnectionsOf(kind: ConnectionKind): List<SavedConnection> =
        savedConnections.filter { it.kind == kind }

    fun forgetConnection(url: String) {
        savedConnections = savedConnections.filterNot { it.url == url }
        if (url in serverRemarks) {
            serverRemarks = serverRemarks - url
            persistServerRemarks()
        }
        persistSavedConnections()
    }

    /** 输入地址时按规范化后的地址匹配已保存的连接，用来回填密码。 */
    fun savedConnectionFor(input: String): SavedConnection? {
        if (input.isBlank()) return null
        val normalized = runCatching { OcClient.normalize(input) }.getOrNull() ?: return null
        return savedConnections.firstOrNull { it.url == normalized }
    }

    /**
     * 本机内核还是远程服务器。只用于设置页展示插件，不参与连接逻辑。
     */
    fun isLocalServer(): Boolean = isLocalUrl(serverUrl)

    /** 目录在手机应用私有路径下：即使是通过局域网地址连的本机，也按本机 Git 处理。 */
    private fun isPhoneLocalDir(dir: String): Boolean =
        dir.startsWith("/data/data/") || dir.startsWith("/data/user/0/")

    /** 当前是否使用「手机本机 Git」（目录在应用私有路径下也算）。 */
    val localGitActive: Boolean
        get() = LocalGit.available() &&
            (isLocalUrl(serverUrl) || isPhoneLocalDir(gitDirectory.orEmpty()))

    fun isLocalUrl(url: String): Boolean {
        if (url.isBlank()) return false
        val host = runCatching { java.net.URI(url).host }
            .getOrNull()?.lowercase() ?: return false
        return host == "127.0.0.1" || host == "localhost" ||
            host == "::1" || host == "[::1]"
    }

    /**
     * 连接选择器的顺序：本机永远第一，其余保持“最近使用”顺序。
     */
    fun savedConnectionsSorted(): List<SavedConnection> {
        return savedConnections.sortedByDescending { if (isLocalUrl(it.url)) 1 else 0 }
    }

    /**
     * full 构建把 kernel/tools 都打在 APK 里；standalone UI 构建传 false。
     * PackManager 落地后，这两个值改由安装状态驱动。
     */
    var kernelBundled by mutableStateOf(false)
        private set
    var toolsBundled by mutableStateOf(false)
        private set

    fun setBundled(kernel: Boolean, tools: Boolean) {
        kernelBundled = kernel
        toolsBundled = tools
    }


    /**
     * 切换到另一个已保存的服务器。先断开（取消流、清空当前会话），
     * 再用新地址连接；失败会停在登录页，不会把两个服务器的会话混在一起。
     */
    fun switchTo(saved: SavedConnection) {
        if (saved.url == serverUrl && connected) return
        val keepUi = connected
        disconnect()
        serverUrl = saved.url
        password = saved.password
        if (keepUi) {
            // 不闪回登录页：先把这个服务器上次的列表贴回来，连接在后台完成。
            autoConnecting = true
            sessions = sessionsByServer[saved.url] ?: emptyList()
        }
        connectSmart(saved.url, saved.password)
    }

    fun switchTo(url: String, pwd: String) {
        val normalized = OcClient.normalize(url)
        switchTo(SavedConnection(normalized, pwd, connectionKindOf(normalized)))
    }

    /**
     * 运行中发送方式。opencode 的 delivery 只有 steer / queue，且**默认是 steer**
     * （见 core/src/session/session.ts：input.delivery ?? "steer"）。
     * 「中断后发送」是本 App 的客户端行为，不是 opencode 的 delivery。
     */
    var sendMode by mutableStateOf(
        run {
            if (!prefs.getBoolean("send_mode_v2", false)) {
                prefs.edit()
                    .putString("send_mode", "steer")
                    .putBoolean("send_mode_v2", true)
                    .apply()
            }
            prefs.getString("send_mode", "steer") ?: "steer"
        },
    )
        private set

    /** 退出应用后在桌面显示的会话悬浮窗；需要 SYSTEM_ALERT_WINDOW 权限。 */
    var overlayBubble by mutableStateOf(prefs.getBoolean("overlay_bubble", false))
        private set

    fun updateOverlayBubble(enabled: Boolean) {
        overlayBubble = enabled
        prefs.edit().putBoolean("overlay_bubble", enabled).apply()
        OverlayBubble.refresh(getApplication())
    }

    var overlayOpacity by mutableStateOf(prefs.getString("overlay_opacity", "semi") ?: "semi")
        private set
    var overlayStyle by mutableStateOf(prefs.getString("overlay_style", "follow") ?: "follow")
        private set

    fun updateOverlayOpacity(key: String) {
        overlayOpacity = key
        prefs.edit().putString("overlay_opacity", key).apply()
        OverlayBubble.refresh(getApplication())
    }

    fun updateOverlayStyle(key: String) {
        overlayStyle = key
        prefs.edit().putString("overlay_style", key).apply()
        OverlayBubble.refresh(getApplication())
    }

    /** 聊天显示：compact（精简，工具一行 + 点击气泡看详情）/ full（完整，全部展开） */
    var detailLevel by mutableStateOf(
        (prefs.getString("detail_level", "full") ?: "full").let {
            if (it == "normal" || it == "verbose") "full" else it
        },
    )
        private set

    /** 会话列表排序：true=按文件夹分组，false=按时间 */
    var sessionsGroupByFolder by mutableStateOf(prefs.getBoolean("sessions_group_by_folder", true))
        private set

    /**
     * 平板模式：开启后左右分栏（列表 + 聊天，文件/终端也是双列）；
     * 关闭时哪怕横屏也和手机一样。默认关闭，用户可在设置里打开。
     */
    var tabletMode by mutableStateOf(prefs.getBoolean("tablet_mode", false))
        private set

    /** 平板模式的分栏是否收起（收起后只留最左侧 rail，主区域单列）。 */
    var sidebarCollapsed by mutableStateOf(prefs.getBoolean("sidebar_collapsed", false))
        private set

    /** 聊天底部气泡的位置：bottom（右下角）/ top（右上角）。 */
    var bubblePosition by mutableStateOf(prefs.getString("bubble_position", "bottom") ?: "bottom")
        private set

    /** 主题色：mono（默认）/ dynamic（Material You）/ custom（自定义强调色）/ 预设色名 */
    var themeMode by mutableStateOf(prefs.getString("theme_mode", "mono") ?: "mono")
        private set

    /** 自定义强调色（ARGB）。themeMode == "custom" 时生效。 */
    var themeCustomColor by mutableStateOf(prefs.getLong("theme_custom_color", 0xFF8FA3B8))
        private set

    /** 外观：system（默认）/ light / dark */
    var appearance by mutableStateOf(prefs.getString("appearance", "system") ?: "system")
        private set

    /** 服务端默认模型（只读；新会话的最终兜底） */
    var serverDefaultModel by mutableStateOf<ModelRef?>(null)
        private set

    /** 新会话默认模式；没有会话时在设置里选，创建会话后自动应用 */
    var defaultAgent by mutableStateOf(prefs.getString("default_agent", "") ?: "")

    /** 前端最近使用的模型；新会话优先用它，而不是改服务器默认 */
    var recentModel by mutableStateOf<ModelRef?>(
        run {
            val id = prefs.getString("recent_model_id", "") ?: ""
            val provider = prefs.getString("recent_model_provider", "") ?: ""
            val variant = prefs.getString("recent_model_variant", "")?.takeIf { it.isNotBlank() }
            if (id.isBlank() || provider.isBlank()) null else ModelRef(id, provider, variant)
        },
    )
        private set

    /** 从其它应用分享进来的内容，等聊天页消费 */
    var pendingDraft by mutableStateOf<String?>(null)
        private set
    var pendingAttachment by mutableStateOf<Attachment?>(null)
        private set
    var shells by mutableStateOf<List<ShellInfo>>(emptyList())
        private set

    /**
     * 后台 shell 的状态与真实输出：按 shellID 跟踪。
     * 工具结果里的 "Command moved to the background" 只是提示，不再当输出展示；
     * 这里从 `/api/shell/:id`、`/api/shell/:id/output` 取真实运行状态和结果。
     */
    var backgroundShellStates by mutableStateOf<Map<String, BackgroundShellState>>(emptyMap())
        private set
    private val backgroundShellJobs = mutableMapOf<String, Job>()

    private fun stopBackgroundShellWatches() {
        backgroundShellJobs.values.forEach { it.cancel() }
        backgroundShellJobs.clear()
    }

    /**
     * 服务端后台 shell 结束时会发一条 synthetic 完成通知（含 shellID 和最终结果文本）。
     * 这条通知不显示成消息，而是按 shellID 回填原工具卡：状态变「后台完成」，描述换成真实命令结果。
     * 即使 `/api/shell/:id` 已因保留上限被淘汰，也能靠这里拿到完成态和输出。
     */
    private fun recordShellCompletions(list: List<Msg>) {
        val done = list.mapNotNull { it.shellCompletion }.associateBy { it.shellID }
        if (done.isEmpty()) return
        var next = backgroundShellStates
        done.forEach { (id, completion) ->
            backgroundShellJobs.remove(id)?.cancel()
            val prev = next[id]
            val status = if (completion.state == "cancelled") "killed" else "exited"
            val info = (prev?.info ?: ShellInfo(id = id, command = "", status = status)).copy(status = status)
            val output = completion.output.ifBlank { prev?.output.orEmpty() }
            next = next + (
                id to BackgroundShellState(
                    info = info,
                    output = output,
                    cursor = prev?.cursor ?: 0,
                    size = maxOf(prev?.size ?: 0, output.length),
                    outputLoaded = true,
                )
            )
        }
        backgroundShellStates = next
    }

    /** 当前会话的 /goal 状态；没有目标或服务端不支持时是 null。 */
    var goal by mutableStateOf<GoalState?>(null)
        private set

    fun loadGoal(sessionID: String = current?.id.orEmpty(), directory: String? = current?.directory) {
        if (sessionID.isBlank()) {
            goal = null
            return
        }
        val c = client ?: return
        viewModelScope.launch {
            val fresh = withContext(Dispatchers.IO) {
                runCatching { c.goal(sessionID, directory) }.getOrNull()
            }
            if (client === c && current?.id == sessionID) goal = fresh
        }
    }

    /** 目标的 pause / resume / clear：走服务端 `/goal` 命令，和手动输入命令完全同一条路径。 */
    fun goalControl(action: String) {
        val c = client ?: return
        val s = current ?: return
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { c.runCommand(s.id, "goal", action) }
                if (action == "clear") goal = null
                loadGoal(s.id, s.directory)
                refreshSessions()
            } catch (e: Exception) {
                lastError = friendlyError(e.message)
            }
        }
    }

    fun refreshShells(directory: String? = current?.directory) {
        val c = client ?: return
        viewModelScope.launch {
            try {
                // 只保留正在跑的；跑完的在服务端队列里自然消失，不需要本地留档。
                // 服务端的 shell 是 location 作用域的：会话目录和默认 location 各查一次再合并，
                // 避免同一个会话的 shell 因为创建时的 location 不同而漏掉。
                shells = withContext(Dispatchers.IO) {
                    val scoped = runCatching { c.shells(directory) }.getOrDefault(emptyList())
                    val fallback = if (directory != null) {
                        runCatching { c.shells(null) }.getOrDefault(emptyList())
                    } else {
                        emptyList()
                    }
                    (scoped + fallback).distinctBy { it.id }
                }.filter { it.status.isEmpty() || it.status == "running" }
            } catch (_: Exception) {
            }
        }
    }

    suspend fun loadShellOutput(id: String, cursor: Int = 0, limit: Int = 65536): ShellOutputPage? {
        val c = client ?: return null
        return withContext(Dispatchers.IO) {
            runCatching { c.shellOutputPage(id, current?.directory, cursor, limit) }.getOrNull()
        }
    }

    /**
     * 开始跟踪一个后台 shell：首次取真实状态/尾部输出，运行期间每 1.5 秒补一次；
     * 结束后做最后一次尾部读取并停在终态。重复调用会复用同一个任务。
     */
    fun watchBackgroundShell(id: String, directory: String? = current?.directory) {
        if (id.isBlank()) return
        val known = backgroundShellStates[id]
        if (known != null && known.done && known.outputLoaded) return
        if (backgroundShellJobs[id]?.isActive == true) return
        val c = client ?: return
        backgroundShellJobs[id] = viewModelScope.launch {
            var misses = 0
            try {
                while (true) {
                    // 打开会话首帧 current.directory 可能还没补上；每轮重新读，避免拿空目录去查项目 location。
                    val dir = directory?.takeIf { it.isNotBlank() }
                        ?: current?.directory.orEmpty()
                    val dirs = listOfNotNull(dir.takeIf { it.isNotBlank() }, null).distinct()
                    var info: ShellInfo? = null
                    var transientError = false
                    for (d in dirs) {
                        val attempt = runCatching {
                            withContext(Dispatchers.IO) { c.shellInfo(id, d) }
                        }
                        if (attempt.isSuccess) {
                            info = attempt.getOrNull()
                            if (info != null) break
                        } else {
                            transientError = true
                        }
                    }
                    if (info == null) {
                        if (transientError) {
                            // 网络/服务端临时错误不算 shell 不存在，继续跟踪直到恢复
                            delay(2000)
                            continue
                        }
                        if (dir.isBlank()) {
                            // 会话目录还没补上，等一帧再查
                            delay(1000)
                            continue
                        }
                        misses++
                        if (misses >= 3) {
                            // 服务端已不保留这个 shell（完成太久被保留上限淘汰），且当前页也没拿到完成通知：
                            // 不再一直显示「后台运行中」；若之后加载到完成通知会再回填真实输出。
                            val cur = backgroundShellStates[id]
                            if (cur == null || cur.running) {
                                val infoFallback = (cur?.info ?: ShellInfo(id = id, command = "", status = "exited"))
                                    .copy(status = "exited")
                                backgroundShellStates = backgroundShellStates + (
                                    id to BackgroundShellState(
                                        info = infoFallback,
                                        output = cur?.output.orEmpty(),
                                        cursor = cur?.cursor ?: 0,
                                        size = cur?.size ?: 0,
                                        outputLoaded = cur?.outputLoaded ?: false,
                                    )
                                )
                            }
                            break
                        }
                        delay(1500)
                        continue
                    }
                    misses = 0
                    val prev = backgroundShellStates[id]
                    val base = BackgroundShellState(
                        info = info,
                        output = prev?.output.orEmpty(),
                        cursor = prev?.cursor ?: 0,
                        size = prev?.size ?: 0,
                        outputLoaded = prev?.outputLoaded ?: false,
                    )
                    val next = refreshBackgroundShellOutput(c, id, dirs, base, final = info.status != "running")
                    backgroundShellStates = backgroundShellStates + (id to next)
                    if (info.status != "running") break
                    delay(1500)
                }
            } finally {
                val self = coroutineContext[Job]
                if (backgroundShellJobs[id] === self) backgroundShellJobs.remove(id)
            }
        }
    }

    private suspend fun refreshBackgroundShellOutput(
        c: OcClient,
        id: String,
        dirs: List<String?>,
        state: BackgroundShellState,
        final: Boolean,
    ): BackgroundShellState {
        suspend fun page(cursor: Int, limit: Int): ShellOutputPage? {
            for (dir in dirs) {
                val p = runCatching {
                    withContext(Dispatchers.IO) { c.shellOutputPage(id, dir, cursor, limit) }
                }.getOrNull()
                if (p != null) return p
            }
            return null
        }
        return if (!state.outputLoaded || final) {
            val probe = page(0, 1)
            val size = probe?.size ?: state.size
            val anchor = (size - SHELL_TAIL_BYTES).coerceAtLeast(0)
            val p = page(anchor, SHELL_TAIL_BYTES)
            if (p != null) {
                state.copy(
                    output = p.output.takeLast(SHELL_TAIL_CHARS),
                    cursor = p.cursor,
                    size = p.size,
                    outputLoaded = true,
                )
            } else {
                state
            }
        } else {
            val p = page(state.cursor, SHELL_TAIL_BYTES)
            if (p != null) {
                val appended = if (p.cursor > state.cursor) p.output else ""
                state.copy(
                    output = (state.output + appended).takeLast(SHELL_TAIL_CHARS),
                    cursor = p.cursor,
                    size = p.size,
                )
            } else {
                state
            }
        }
    }

    fun stopShell(id: String) {
        val c = client ?: return
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { c.stopShell(id, current?.directory) }
                refreshShells()
            } catch (e: Exception) {
                lastError = friendlyError(e.message)
            }
        }
    }

    /** 版本号来自包管理器（library 模块没有 BuildConfig.VERSION_NAME）。 */
    val appVersion: String = runCatching {
        app.packageManager.getPackageInfo(app.packageName, 0).versionName.orEmpty()
    }.getOrDefault("")
    var checkingUpdate by mutableStateOf(false)
        private set
    var updateMessage by mutableStateOf<String?>(null)
        private set
    var updateInfo by mutableStateOf<UpdateInfo?>(null)
        private set
    var downloadingUpdate by mutableStateOf(false)
        private set
    var updateProgress by mutableStateOf(0)
        private set

    // ---- 本机扩展组件（OpenCode 运行时 / Android 编译环境） -------------------
    var components by mutableStateOf<List<ComponentStatus>>(emptyList())
        private set

    /** 本机运行时启动进度与实时日志（登录页启动弹窗 / 失败后留在登录页）。 */
    var localStart by mutableStateOf<LocalStartStatus?>(null)
        private set
    private val componentMainHandler = Handler(Looper.getMainLooper())
    private var componentListener: (() -> Unit)? = null

    /** 绑定宿主组件回调并刷新一次状态。可重复调用。 */
    fun refreshComponents() {
        val host = LocalRuntimeHost.components ?: return
        if (componentListener == null) {
            val l: () -> Unit = { refreshComponentsAsync() }
            componentListener = l
            host.addListener(l)
        }
        refreshComponentsAsync()
    }

    private fun refreshComponentsAsync() {
        val host = LocalRuntimeHost.components ?: return
        val list = try {
            host.components()
        } catch (_: Exception) {
            return
        }
        componentMainHandler.post { components = list }
    }

    fun componentById(id: String): ComponentStatus? = components.firstOrNull { it.id == id }

    fun installComponent(id: String) {
        LocalRuntimeHost.components?.install(id)
        refreshComponentsAsync()
    }

    fun cancelComponent(id: String) {
        LocalRuntimeHost.components?.cancel(id)
        refreshComponentsAsync()
    }

    fun uninstallComponent(id: String) {
        LocalRuntimeHost.components?.uninstall(id)
        refreshComponentsAsync()
    }

    fun componentMetered(): Boolean = LocalRuntimeHost.components?.isMetered() ?: false

    var client: OcClient? = null
        private set

    // ---- 会话 ---------------------------------------------------------------
    var sessions by mutableStateOf<List<SessionInfo>>(emptyList())
        private set

    /** 全部会话（含子代理会话）。子会话不进列表，只在 task 卡里点开查看。 */
    private var allSessions: List<SessionInfo> = emptyList()
    var activeIds by mutableStateOf<Set<String>>(emptySet())
        private set
    /** 每个「活跃会话」第一次被观察为 active 的时间；用于稳定的"先活动在上"排序。 */
    var activeSince by mutableStateOf<Map<String, Long>>(emptyMap())
        private set

    /**
     * 置顶会话的固定展示顺序（最早进入置顶的在最前）。
     * 只要置顶还在有效期内，顺序就永远不变：切屏、刷新、退出 App 都保持。
     */
    var activeOrder by mutableStateOf<List<String>>(emptyList())
        private set

    /** 上次运行保存的置顶顺序与最后活跃时间：重启后按原顺序恢复，过期的丢掉。 */
    private val savedPinOrder: List<String> =
        prefs.getString("pin_order", "").orEmpty().split(",").filter { it.isNotBlank() }
    private val savedPinLastSeen: Map<String, Long> =
        prefs.getString("pin_last_seen", "").orEmpty().split(",")
            .mapNotNull { item ->
                val id = item.substringBefore(':')
                val at = item.substringAfter(':', "").toLongOrNull()
                if (id.isBlank() || at == null) null else id to at
            }
            .toMap()

    /** 把当前置顶顺序与最后活跃时间写回磁盘。 */
    private var lastPinPersist = 0L

    private fun persistPins() {
        prefs.edit()
            .putString("pin_order", activeOrder.joinToString(","))
            .putString(
                "pin_last_seen",
                activeOrder.joinToString(",") { "$it:${lastSeenActive[it] ?: 0L}" },
            )
            .apply()
    }

    /**
     * 会话结束后不会立刻变成「不活跃」：最后一次观察到它 active 之后的一个宽限期内
     * 仍算活跃（只影响列表分组/排序，不影响真正的 busy 判断）。
     * 这样刚聊完的会话不会马上掉到下面，两个会话也不会因为其中一个结束而互换位置。
     */
    private val lastSeenActive = mutableMapOf<String, Long>()

    /** 手动「取消置顶」的会话：不再算活跃，直到它下一次真的开始跑。 */
    var hiddenHot by mutableStateOf<Set<String>>(emptySet())
        private set

    init {
        // 恢复上次的置顶顺序：只在有效期内的保留，顺序原样不动。
        val now = System.currentTimeMillis()
        savedPinLastSeen.forEach { (id, at) -> lastSeenActive[id] = at }
        activeOrder = savedPinOrder.filter { id ->
            now - (savedPinLastSeen[id] ?: 0L) < ACTIVE_GRACE_MS
        }
        if (activeOrder != savedPinOrder) persistPins()
    }

    /** 仍然算「活跃」：正在跑，或者刚结束不到 [ACTIVE_GRACE_MS]。 */
    fun isHot(sessionID: String, now: Long = System.currentTimeMillis()): Boolean =
        sessionID !in hiddenHot && (sessionID in activeIds || now - (lastSeenActive[sessionID] ?: 0L) < ACTIVE_GRACE_MS)

    /** 列表菜单里的「取消置顶」：清掉活跃标记，立刻落回普通列表；下次真正运行会自动恢复。 */
    fun cancelHot(sessionID: String) {
        hiddenHot = hiddenHot + sessionID
        lastSeenActive.remove(sessionID)
        if (sessionID in activeSince) activeSince = activeSince - sessionID
        if (sessionID in activeOrder) {
            activeOrder = activeOrder - sessionID
            persistPins()
        }
    }

    private fun applyActiveIds(next: Set<String>) {
        val now = System.currentTimeMillis()
        // 每轮都刷新「最后一次活跃时间」（即便集合没变），否则长时间运行后停止会立刻过期
        if (next.isNotEmpty()) next.forEach { lastSeenActive[it] = now }
        // 会话重新开始跑：清掉手动的「取消置顶」，下一轮结束仍然按活跃展示
        if (hiddenHot.isNotEmpty()) {
            val back = next.filter { it in hiddenHot }
            if (back.isNotEmpty()) hiddenHot = hiddenHot - back.toSet()
        }
        // 固定展示顺序：后加入置顶的排在后面；仍在有效期内的保持原位，绝不重排。
        // 同一轮一起变活跃时按 id 排序，保证结果确定、不会来回颠倒。
        val order = activeOrder.toMutableList()
        next.filter { it !in order && it !in hiddenHot }
            .sorted()
            .forEach { order.add(it) }
        order.removeAll { id -> id !in next && now - (lastSeenActive[id] ?: 0L) >= ACTIVE_GRACE_MS }
        if (order != activeOrder) {
            activeOrder = order
            persistPins()
        } else if (next.isNotEmpty() && now - lastPinPersist >= 30_000L) {
            // 顺序没变，但最后活跃时间在走：定期落盘，重启后置顶不会因为时间戳太旧被误删。
            lastPinPersist = now
            persistPins()
        }
        if (next == activeIds) return
        // 活动集合没变时不要新建 map，避免会话列表因为 activeSince 引用变化整表重组。
        if (activeSince.keys != next) {
            val since = activeSince.toMutableMap()
            next.forEach { if (since[it] == null) since[it] = now }
            // 已经过了宽限期、又不在运行中的，忘掉它的开始时间
            since.keys.toList().forEach { id ->
                if (id !in next && now - (lastSeenActive[id] ?: 0L) >= ACTIVE_GRACE_MS) since.remove(id)
            }
            activeSince = since
        }
        activeIds = next
    }
    var sessionsLoading by mutableStateOf(false)
        private set
    var hasMoreSessions by mutableStateOf(false)
        private set
    var loadingMoreSessions by mutableStateOf(false)
        private set
    private var sessionsNextCursor: String? = null
    private var sessionsSearch = ""
    private var sessionsWithArchived = false
    private var sessionsRefreshGen = 0
    private var sessionsFilterJob: Job? = null
    var current by mutableStateOf<SessionInfo?>(null)

    /** 最近打开过的会话（顶部下拉里展示的“活着的标签页”） */
    var openSessions by mutableStateOf<List<SessionInfo>>(emptyList())
        private set
    var messages by mutableStateOf<List<Msg>>(emptyList())
        private set
    var messagesLoading by mutableStateOf(false)
        private set
    var sending by mutableStateOf(false)
        private set
    var liveText by mutableStateOf("")
        private set
    var liveReasoning by mutableStateOf("")
        private set
    /** 当前流式思考/正文所属的 assistant 消息 ID；换步时先清空，避免把上一步的内容带到下一行 */
    private var liveAssistantID by mutableStateOf("")

    /** 正在流式输出的 assistant 消息 id（空表示没有）；列表用它决定哪个 run 不拆行。 */
    val liveAssistantId: String get() = liveAssistantID
    /** 思考已经 started（可能还没收到第一个 delta）：UI 用它在空文本时先占一张空白卡 */
    var liveReasoningActive by mutableStateOf(false)
        private set
    var statusLine by mutableStateOf("")
        private set
    var queue by mutableStateOf<List<Queued>>(emptyList())
        private set
    /** 是否还能往更早翻页（服务端 cursor.next 非空）。 */
    var hasOlderMessages by mutableStateOf(false)
        private set
    var loadingOlderMessages by mutableStateOf(false)
        private set
    private var olderCursor: String? = null
    private var messageHead: String? = null
    private data class CachedMessages(val messages: List<Msg>, val cursor: String?, val head: String?)
    /** 每个打开过的会话的已加载消息，切回来不重新拉；最多 8 个。 */
    private val sessionMessageCache = mutableMapOf<String, CachedMessages>()
    /** 每个服务器最近一次的会话列表：切换服务器时先显示旧数据，再后台刷新。 */
    private val sessionsByServer = mutableMapOf<String, List<SessionInfo>>()
    val queuedCount: Int get() = queue.size
    var lastError by mutableStateOf<String?>(null)
        private set

    // ---- 权限 / 表单 --------------------------------------------------------
    var permissions by mutableStateOf<List<PermissionReq>>(emptyList())
        private set
    var forms by mutableStateOf<List<FormInfo>>(emptyList())
        private set

    // ---- 会话资产（媒体面板，对齐官方 order=desc&distinct=true&counts=true&limit=24） ----
    var sessionAssets by mutableStateOf<List<SessionAsset>>(emptyList())
        private set
    var sessionAssetsCounts by mutableStateOf<Map<String, Long>>(emptyMap())
        private set
    var sessionAssetsFilter by mutableStateOf("all")
        private set
    var sessionAssetsNext by mutableStateOf<String?>(null)
        private set
    var sessionAssetsCanNewer by mutableStateOf(false)
        private set
    var sessionAssetsLoading by mutableStateOf(false)
        private set
    var sessionAssetsError by mutableStateOf<String?>(null)
        private set
    private var sessionAssetsFor = ""
    private var sessionAssetsCursor: String? = null
    private val sessionAssetsCursors = ArrayDeque<String>()
    private var sessionAssetsJob: Job? = null
    private var sessionAssetsGen = 0

    // ---- 服务端管理（MCP / 插件 / 技能 / 已保存权限） ------------------------
    var mcpServers by mutableStateOf<List<JsonObject>>(emptyList())
        private set
    var mcpLoading by mutableStateOf(false)
        private set
    var mcpError by mutableStateOf<String?>(null)
        private set
    var plugins by mutableStateOf<List<JsonObject>>(emptyList())
        private set
    var pluginsLoading by mutableStateOf(false)
        private set
    var pluginsMessage by mutableStateOf<String?>(null)
        private set
    var skills by mutableStateOf<List<JsonObject>>(emptyList())
        private set
    var skillsLoading by mutableStateOf(false)
        private set
    var savedPermissions by mutableStateOf<List<JsonObject>>(emptyList())
        private set
    var savedPermissionsLoading by mutableStateOf(false)
        private set
    var savedPermissionsError by mutableStateOf<String?>(null)
        private set

    // ---- 后台任务 / 自动化（experimental job & automation） -------------------
    var jobs by mutableStateOf<List<JsonObject>>(emptyList())
        private set
    var jobsLoading by mutableStateOf(false)
        private set
    var jobsError by mutableStateOf<String?>(null)
        private set
    private var jobsSessionID: String? = null
    private var jobsRequestGen = 0
    private var jobsLoaded = false

    var automations by mutableStateOf<List<JsonObject>>(emptyList())
        private set
    var automationsLoading by mutableStateOf(false)
        private set
    var automationsError by mutableStateOf<String?>(null)
        private set

    // ---- 模型 / Agent -------------------------------------------------------
    var agents by mutableStateOf<List<JsonObject>>(emptyList())
        private set
    var models by mutableStateOf<List<JsonObject>>(emptyList())
        private set
    var commands by mutableStateOf<List<CommandInfo>>(emptyList())
        private set
    /** modelID -> context window */
    var contextLimits by mutableStateOf<Map<String, Long>>(emptyMap())
        private set
    /** modelID -> 来源分组：0 免费 / 1 opencode go / 2 opencode console / 3 其它 */
    var modelGroupById by mutableStateOf<Map<String, Int>>(emptyMap())
        private set

    /** 模型 Provider / 集成；用于“连接 API / OAuth”。 */
    var integrations by mutableStateOf<List<IntegrationInfo>>(emptyList())
        private set
    var integrationBusy by mutableStateOf<String?>(null)
        private set

    // ---- OpenCode Go 额度 ---------------------------------------------------
    var goLimits by mutableStateOf<UsageLimitsInfo?>(null)
        private set
    var goActivity by mutableStateOf<GoActivity?>(null)
        private set
    var goUsageLoading by mutableStateOf(false)
        private set
    var goUsageError by mutableStateOf<String?>(null)
        private set
    var goUsageFetchedAt by mutableStateOf(0L)
        private set
    private var goUsageJob: Job? = null

    /**
     * 读取 Go 额度：`/api/experimental/usage/limits` 给三个窗口的百分比，
     * Console 的 `/api/activity/go` 给每日累计曲线。曲线失败不影响百分比。
     */
    fun loadGoUsage(directory: String? = current?.directory, force: Boolean = false) {
        val c = client ?: return
        if (!force && goUsageFetchedAt > 0 && System.currentTimeMillis() - goUsageFetchedAt < 60_000) return
        goUsageJob?.cancel()
        goUsageLoading = true
        goUsageError = null
        goUsageJob = viewModelScope.launch {
            try {
                val limits = withContext(Dispatchers.IO) { c.usageLimits(directory) }
                goLimits = limits
                if (limits?.go == null) {
                    goActivity = null
                    goUsageError = "这个 OpenCode Console 没有 Go 额度"
                    return@launch
                }
                // usage/limits 会顺手刷新过期的 Console 凭据；刷新后再读凭据拿每日用量。
                goActivity = withContext(Dispatchers.IO) {
                    runCatching {
                        val credential = parseConsoleCredential(c.credentials()) ?: return@runCatching null
                        c.goActivity(credential)
                    }.getOrNull()
                }
                goUsageFetchedAt = System.currentTimeMillis()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                goUsageError = e.message ?: "读取 Go 额度失败"
            } finally {
                goUsageLoading = false
            }
        }
    }

    // ---- 缓存看板 -----------------------------------------------------------
    var caches by mutableStateOf<List<SessionCache>>(emptyList())
        private set
    var cacheLoading by mutableStateOf(false)
        private set
    var cacheError by mutableStateOf<String?>(null)
        private set
    var cacheFetchedAt by mutableStateOf(0L)
        private set

    /** 单个会话的缓存详情（从会话列表点命中率进入） */
    var cacheDetail by mutableStateOf<SessionCache?>(null)
        private set
    var cacheDetailLoading by mutableStateOf(false)
        private set
    var cacheDetailError by mutableStateOf<String?>(null)
        private set
    /** 内存缓存：同一个会话第二次打开直接秒开，后台再刷新。 */
    private val cacheDetailCache = mutableMapOf<String, SessionCache>()
    private var cacheDetailJob: Job? = null

    fun loadCacheDetail(session: SessionInfo) {
        val c = client ?: return
        val cached = cacheDetailCache[session.id]
        if (cached != null) {
            cacheDetail = cached
            cacheDetailLoading = false
            cacheDetailError = null
        } else {
            cacheDetailLoading = true
            cacheDetailError = null
        }
        cacheDetailJob?.cancel()
        cacheDetailJob = viewModelScope.launch {
            try {
                // 只取最新一页（200 条）算步骤；总量用服务端的 session.tokens，不再拉全历史
                val page = withContext(Dispatchers.IO) {
                    c.messagesPage(session.id, limit = 100, order = "desc")
                }
                val detail = withContext(Dispatchers.Default) {
                    SessionCache(session, stepsOf(page.messages), session.tokens)
                }
                if (cacheDetailCache.size >= 12) {
                    cacheDetailCache.keys.firstOrNull { it != session.id }?.let { cacheDetailCache.remove(it) }
                }
                cacheDetailCache[session.id] = detail
                if (cacheTarget?.id == session.id) cacheDetail = detail
            } catch (e: Exception) {
                if (cacheTarget?.id == session.id && cached == null) cacheDetailError = e.message
            } finally {
                if (cacheTarget?.id == session.id) cacheDetailLoading = false
            }
        }
    }

    fun clearCacheDetail() {
        cacheDetail = null
        cacheDetailError = null
    }

    // ---- 上下文用量 ---------------------------------------------------------
    var contextUsage by mutableStateOf<ContextUsage?>(null)
        private set
    var contextUsageSessionID by mutableStateOf("")
        private set
    var contextUsageLoading by mutableStateOf(false)
        private set
    var contextUsageError by mutableStateOf<String?>(null)
        private set
    /** 最近看过的会话上下文，切回来先显示缓存再后台刷新；最多保留 6 个（和官方一致）。 */
    private val contextUsageCache = mutableMapOf<String, ContextUsage>()
    private var contextUsageJob: Job? = null

    fun loadContextUsage(sessionID: String? = current?.id, force: Boolean = false) {
        val id = sessionID ?: return
        val c = client ?: return
        val cached = contextUsageCache[id]
        if (contextUsageSessionID != id) {
            contextUsageSessionID = id
            contextRaw = null
            contextRawSessionID = ""
            contextRawError = null
            contextUsage = cached
            contextUsageError = null
            contextUsageLoading = cached == null
        } else if (contextUsage == null && cached != null) {
            contextUsage = cached
            contextUsageLoading = false
        }
        if (!force && cached != null && contextUsageError == null) return
        contextUsageJob?.cancel()
        if (cached == null) contextUsageLoading = true
        contextUsageError = null
        contextUsageJob = viewModelScope.launch {
            try {
                val fresh = withContext(Dispatchers.IO) { c.contextUsage(id) }
                if (fresh == null) {
                    if (contextUsageSessionID == id && cached == null) {
                        contextUsageError = "服务端没有返回上下文用量"
                    }
                    return@launch
                }
                if (contextUsageCache.size >= 6 && id !in contextUsageCache) {
                    contextUsageCache.keys.firstOrNull { it != id && it != current?.id }?.let { contextUsageCache.remove(it) }
                }
                contextUsageCache[id] = fresh
                if (contextUsageSessionID == id) {
                    contextUsage = fresh
                    contextUsageError = null
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (contextUsageSessionID == id) {
                    contextUsageError = friendlyError(e.message)
                    if (contextUsage == null) contextUsageError = contextUsageError ?: e.message
                }
            } finally {
                if (contextUsageSessionID == id) contextUsageLoading = false
            }
        }
    }

    fun invalidateContextUsage(sessionID: String?) {
        val id = sessionID ?: return
        contextUsageCache.remove(id)
        // 当前正打开的详情页直接强制刷新一次，保持命中率/上下文图和对话同步。
        if (contextUsageSessionID == id && cacheTarget?.id == id) {
            loadContextUsage(id, force = true)
        }
    }

    var contextRaw by mutableStateOf<ContextRaw?>(null)
        private set
    var contextRawSessionID by mutableStateOf("")
        private set
    var contextRawLoading by mutableStateOf(false)
        private set
    var contextRawError by mutableStateOf<String?>(null)
        private set
    private var contextRawJob: Job? = null

    fun loadContextRaw(sessionID: String? = current?.id, force: Boolean = false) {
        val id = sessionID ?: return
        val c = client ?: return
        if (!force && contextRawSessionID == id && contextRaw != null) return
        if (contextRawSessionID != id) {
            contextRawSessionID = id
            contextRaw = null
            contextRawMessageTexts = emptyMap()
            contextRawMessageLoading = emptySet()
            contextRawMessageErrors = emptyMap()
            contextRawMessageJsonCache.clear()
        }
        contextRawJob?.cancel()
        contextRawLoading = true
        contextRawError = null
        contextRawJob = viewModelScope.launch {
            try {
                val fresh = withContext(Dispatchers.IO) { c.contextRaw(id) }
                if (contextRawSessionID == id) {
                    contextRaw = fresh
                    contextRawError = if (fresh == null) "服务端没有返回上下文原文" else null
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (contextRawSessionID == id) contextRawError = friendlyError(e.message)
            } finally {
                if (contextRawSessionID == id) contextRawLoading = false
            }
        }
    }

    var contextRawMessageTexts by mutableStateOf<Map<String, String>>(emptyMap())
        private set
    var contextRawMessageLoading by mutableStateOf<Set<String>>(emptySet())
        private set
    var contextRawMessageErrors by mutableStateOf<Map<String, String>>(emptyMap())
        private set
    private val contextRawMessageJsonCache = mutableMapOf<String, JsonObject>()

    fun contextRawRefKey(ref: ContextRef): String =
        listOf(
            ref.kind,
            ref.messageID,
            ref.partID,
            ref.index?.toString().orEmpty(),
            ref.toolName,
        ).joinToString("|")

    /** 原文弹窗展开 message/part/compaction 项时，按 messageID 懒加载正文并缓存。 */
    fun loadContextRawMessage(sessionID: String, ref: ContextRef, force: Boolean = false) {
        val messageID = ref.messageID
        if (messageID.isBlank()) return
        val key = contextRawRefKey(ref)
        if (!force && (contextRawMessageTexts.containsKey(key) || key in contextRawMessageLoading)) return
        val cacheKey = "$sessionID:$messageID"
        contextRawMessageJsonCache[cacheKey]?.let { raw ->
            val text = runCatching { renderContextMessage(raw, ref) }.getOrDefault("")
            contextRawMessageTexts = contextRawMessageTexts + (key to text)
            contextRawMessageErrors = contextRawMessageErrors - key
            return
        }
        val c = client ?: return
        contextRawMessageLoading = contextRawMessageLoading + key
        contextRawMessageErrors = contextRawMessageErrors - key
        viewModelScope.launch {
            try {
                val raw = withContext(Dispatchers.IO) { c.sessionMessageJson(sessionID, messageID) }
                if (raw == null) {
                    contextRawMessageErrors = contextRawMessageErrors + (key to "服务端没有返回这条消息")
                } else {
                    contextRawMessageJsonCache[cacheKey] = raw
                    val text = runCatching { renderContextMessage(raw, ref) }
                        .getOrElse { it.message ?: "渲染消息失败" }
                    contextRawMessageTexts = contextRawMessageTexts + (key to text)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                contextRawMessageErrors = contextRawMessageErrors + (key to friendlyError(e.message))
            } finally {
                contextRawMessageLoading = contextRawMessageLoading - key
            }
        }
    }

    fun clearContextUsage() {
        contextUsageJob?.cancel()
        contextRawJob?.cancel()
        contextUsage = null
        contextUsageSessionID = ""
        contextUsageLoading = false
        contextUsageError = null
        contextRaw = null
        contextRawSessionID = ""
        contextRawLoading = false
        contextRawError = null
        contextRawMessageTexts = emptyMap()
        contextRawMessageLoading = emptySet()
        contextRawMessageErrors = emptyMap()
        contextRawMessageJsonCache.clear()
    }

    var sessionStats by mutableStateOf<SessionStats?>(null)
        private set
    var sessionStatsLoading by mutableStateOf(false)
        private set

    fun loadSessionStats() {
        val c = client ?: return
        if (sessionStatsLoading) return
        sessionStatsLoading = true
        viewModelScope.launch {
            try {
                sessionStats = withContext(Dispatchers.IO) { c.sessionStats() }
            } catch (e: Exception) {
                lastError = friendlyError(e.message)
            } finally {
                sessionStatsLoading = false
            }
        }
    }

    fun clearSessionStats() {
        sessionStats = null
    }

    var sessionDiff by mutableStateOf<List<VcsDiffFile>?>(null)
        private set
    var sessionDiffLoading by mutableStateOf(false)
        private set

    fun loadSessionDiff(id: String? = current?.id) {
        val sid = id ?: return
        val c = client ?: return
        if (sessionDiffLoading) return
        sessionDiffLoading = true
        viewModelScope.launch {
            try {
                sessionDiff = withContext(Dispatchers.IO) { c.sessionDiff(sid) }
            } catch (e: Exception) {
                lastError = friendlyError(e.message)
            } finally {
                sessionDiffLoading = false
            }
        }
    }

    fun clearSessionDiff() {
        sessionDiff = null
    }

    /** 当前打开的缓存详情页（会话列表或对话标题里的命中率胶囊共用） */
    var cacheTarget by mutableStateOf<SessionInfo?>(null)
        private set

    fun openCache(session: SessionInfo) {
        cacheTarget = session
        loadCacheDetail(session)
        loadContextUsage(session.id, force = true)
    }

    fun closeCache() {
        cacheTarget = null
        clearCacheDetail()
        clearContextUsage()
    }

    // ---- 文件 ---------------------------------------------------------------
    /** 宿主指定的“/”；null = 真机根目录（Androc 现在用真实文件系统）。 */
    var fsRootOverride by mutableStateOf<String?>(null)
        private set
    var fsDir by mutableStateOf("")
        private set
    /** 会话 → 上次浏览的目录（按会话记忆，重开会话文件页默认回到这里；首次用会话目录）。 */
    private val sessionFsCache = mutableMapOf<String, String>()
    fun sessionFsDir(sessionId: String?): String? {
        val id = sessionId?.takeIf { it.isNotBlank() } ?: return null
        return sessionFsCache[id]
            ?: prefs.getString("fs_dir_$id", null)?.takeIf { it.isNotBlank() }?.also { sessionFsCache[id] = it }
    }

    fun rememberSessionFsDir(sessionId: String?, path: String?) {
        val id = sessionId?.takeIf { it.isNotBlank() } ?: return
        val p = path?.takeIf { it.isNotBlank() } ?: return
        if (sessionFsCache[id] == p) return
        sessionFsCache[id] = p
        prefs.edit().putString("fs_dir_$id", p).apply()
    }

    private val pathLookup = PathLookup()
    private data class FsListCache(val dir: String, val entries: List<FsEntry>, val at: Long)
    /** 文件页目录缓存：返回/切换目录先显示上一份列表，再后台刷新，避免白屏/闪动。 */
    private val fsListCache = java.util.concurrent.ConcurrentHashMap<String, FsListCache>()
    private fun fsCacheKey(path: String): String = collapseFsPath(path).trimEnd('/').ifBlank { "/" }

    private suspend fun lookupPaths(queries: List<String>, baseDir: String): Map<String, FsPathInfo> {
        val c = client
        return pathLookup.lookup(queries, { resolveAssetPath(it, baseDir) }) { parent ->
            checkNotNull(c).listDir(parent.ifEmpty { null }).second
        }
    }

    suspend fun existingPaths(queries: List<String>, baseDir: String = ""): Set<String> =
        lookupPaths(queries, baseDir).keys

    /** 点击和 Markdown 渲染共用路径补全、目录校验和缓存。 */
    suspend fun resolveFsPathInfo(raw: String, baseDir: String = ""): FsPathInfo? =
        lookupPaths(listOf(raw), baseDir)[raw]

    var fsRoot by mutableStateOf("")
    /** Windows 服务端探测到的盘符根（C:/、D:/…），POSIX 为空。 */
    var fsDrives by mutableStateOf<List<String>>(emptyList())
        private set
    var fsEntries by mutableStateOf<List<FsEntry>>(emptyList())
        private set
    var fsLoading by mutableStateOf(false)
        private set
    var fsError by mutableStateOf<String?>(null)
        private set
    /** Última petición de listado; las respuestas viejas se descartan. */
    private var fsLoadSeq = 0
    private var fsStatJob: Job? = null
    /** 当前统一预览目标；文件路径、会话媒体资产共用这一套加载状态。 */
    /** 预览页临时横屏开关：只是把内容旋转 90° 并切到横屏布局，Activity 本身仍保持竖屏；按内容类别分别持久化记忆。 */
    private fun loadPreviewLandscapeKinds(): Set<String> {
        val saved = prefs.getStringSet("preview_landscape_kinds", null)
        if (saved != null) return saved.toSet()
        // 旧版只有一个全局 preview_landscape 开关：升级时视为音频类设置，避免用户之前打开音频旋转后升级失效。
        val legacy = prefs.getBoolean("preview_landscape", false)
        val initial = if (legacy) setOf("audio") else emptySet()
        prefs.edit().putStringSet("preview_landscape_kinds", initial).remove("preview_landscape").apply()
        return initial
    }

    private var previewLandscapeKinds by mutableStateOf(loadPreviewLandscapeKinds())

    /** 某个预览内容类别当前是否开启临时横屏；类别来自实际渲染类型，不是扩展名。 */
    fun isPreviewLandscape(kind: String): Boolean = kind.isNotBlank() && kind in previewLandscapeKinds

    fun updatePreviewLandscape(kind: String, enabled: Boolean) {
        if (kind.isBlank()) return
        val next = if (enabled) previewLandscapeKinds + kind else previewLandscapeKinds - kind
        if (next == previewLandscapeKinds) return
        previewLandscapeKinds = next
        prefs.edit().putStringSet("preview_landscape_kinds", next).apply()
    }

    /** 文件页列表逆序开关；持久化记忆。 */
    var filesReverseOrder by mutableStateOf(prefs.getBoolean("files_reverse_order", false))
        private set

    fun updateFilesReverseOrder(enabled: Boolean) {
        if (filesReverseOrder == enabled) return
        filesReverseOrder = enabled
        prefs.edit().putBoolean("files_reverse_order", enabled).apply()
    }

    var openPreviewTarget by mutableStateOf<PreviewTarget?>(null)
        private set
    /** 兼容旧调用：目标有路径时返回该路径（无路径的 blob 资产为 null）。 */
    val openFile: String? get() = openPreviewTarget?.path
    var openFileTitle by mutableStateOf("")
        private set
    var openFileSubtitle by mutableStateOf("")
        private set
    var openFileError by mutableStateOf<String?>(null)
        private set
    private var previewJob: Job? = null
    private var previewSeq = 0
    var openFileText by mutableStateOf("")
        private set
    var openFileLoading by mutableStateOf(false)
        private set
    var openFileImage by mutableStateOf<android.graphics.Bitmap?>(null)
        private set
    var openFileMime by mutableStateOf("")
        private set
    var openFileBinary by mutableStateOf(false)
        private set
    var openFileMarkdown by mutableStateOf(false)
        private set
    /** 音视频预览：写到缓存文件后的本地 URI */
    var openFileMediaUri by mutableStateOf<android.net.Uri?>(null)
        private set
    /** "audio" / "video" */
    var openFileMediaKind by mutableStateOf<String?>(null)
        private set
    /** 当前预览的内容类别（按实际渲染类型）：audio/video/image/markdown/text/pdf/archive/apk/font/html/binary。 */
    var openFileKind by mutableStateOf("")
        private set
    var openFileBytesSize by mutableStateOf(0L)
        private set
    /** PDF / 压缩包 / APK / 字体 / HTML / 十六进制等扩展预览。 */
    var openFileSpecial by mutableStateOf<SpecialPreview?>(null)
        private set
    /** 最近下载（文件列表 / APK 预览 / 分享下载共用）；已完成项持久化在 files/downloads 目录。 */
    var downloads by mutableStateOf(
        runCatching { loadDownloadHistory() }.getOrDefault(emptyList()),
    )
        private set
    private val downloadJobs = mutableMapOf<String, Job>()
    private val downloadValidators = java.util.concurrent.ConcurrentHashMap<String, String>()

    // ---- Git / VCS（上下文按钮打开）-----------------------------------------
    var gitDirectory by mutableStateOf<String?>(null)
        private set
    var gitInfo by mutableStateOf(VcsInfo())
        private set
    var gitStatus by mutableStateOf<List<VcsFileStatus>>(emptyList())
        private set
    var gitDiffFiles by mutableStateOf<List<VcsDiffFile>>(emptyList())
        private set
    var gitLoading by mutableStateOf(false)
        private set
    var gitError by mutableStateOf<String?>(null)
    /** 本机 Git 的原始输出/诊断，检测为空时显示在 Git 页里。 */
    var gitDiagnostic by mutableStateOf<String?>(null)
        private set
    var gitSelectedFile by mutableStateOf<String?>(null)
        private set
    var gitMode by mutableStateOf("working") // working | branch | committed
        private set
    var gitBaseLabel by mutableStateOf<String?>(null)
        private set
    var gitBaseRef by mutableStateOf<String?>(null)
        private set
    /** 远端 /api/vcs/branch 返回的分支名；本机 Git 由 LocalGit 直接加载历史/分支。 */
    var gitBranches by mutableStateOf<List<String>>(emptyList())
        private set
    private var gitJob: Job? = null
    private var gitLoadGen = 0

    fun openGit(directory: String) {
        val dir = directory.ifBlank { current?.directory.orEmpty() }.ifBlank { homeDir }
        if (dir.isBlank()) return
        gitDirectory = dir
        gitSelectedFile = null
        gitError = null
        gitInfo = VcsInfo()
        gitStatus = emptyList()
        gitDiffFiles = emptyList()
        gitBaseLabel = null
        gitBaseRef = null
        gitBranches = emptyList()
        gitMode = "working"
        gitDiagnostic = null
        gitLoading = true
        loadGit("working")
    }

    /**
     * 在服务端初始化 Git 仓库。
     *
     * 服务端会缓存「某个 location 有没有 VCS」；如果用户是在终端里手动
     * `git init` 的，这里会先撞到 409（仓库已存在），随后重建 location 缓存，
     * 再读一次就能看到仓库。两种情况都走同一套收尾。
     */
    fun initGit() {
        val dir = gitDirectory ?: return
        if (LocalGit.available() && (isLocalUrl(serverUrl) || isPhoneLocalDir(dir))) {
            viewModelScope.launch {
                gitLoading = true
                gitError = null
                val failure = runCatching {
                    withContext(Dispatchers.IO) { LocalGit.init(dir) }
                }.exceptionOrNull()
                gitLoading = false
                if (failure != null) gitError = failure.message else loadGit("working")
            }
            return
        }
        val c = client ?: return
        viewModelScope.launch {
            gitLoading = true
            gitError = null
            val failure = runCatching {
                withContext(Dispatchers.IO) { c.initVcs(dir) }
            }.exceptionOrNull()
            val conflict = (failure as? ApiException)?.code == 409 ||
                failure?.message?.contains("already", ignoreCase = true) == true
            runCatching { withContext(Dispatchers.IO) { c.reloadConfig() } }
            if (failure != null && !conflict) {
                gitLoading = false
                gitError = failure.message
                return@launch
            }
            loadGit("working")
        }
    }

    /** 手动 `git init` 之后刷新：重建 location 缓存，再读 VCS。 */
    fun reloadGit() {
        if (LocalGit.available() && (isLocalUrl(serverUrl) || isPhoneLocalDir(gitDirectory.orEmpty()))) {
            loadGit("working")
            return
        }
        val c = client ?: return
        viewModelScope.launch {
            gitLoading = true
            gitError = null
            runCatching { withContext(Dispatchers.IO) { c.reloadConfig() } }
            loadGit("working")
        }
    }

    fun closeGit() {
        gitLoadGen++
        gitJob?.cancel()
        gitJob = null
        gitDiagnostic = null
        gitDirectory = null
        gitSelectedFile = null
        gitError = null
        gitLoading = false
        gitBranches = emptyList()
        gitBaseRef = null
    }

    fun loadGit(mode: String = gitMode) {
        val c = client
        val dir = gitDirectory
        gitJob?.cancel()
        if (c == null || dir.isNullOrBlank()) {
            gitLoading = false
            gitError = if (c == null) "尚未连接服务器，无法读取 Git" else "缺少 Git 目录"
            return
        }
        // 本机直接用 proot 里的 git；远端/LAN 仍走 OpenCode 的 /api/vcs。
        val localGit = LocalGit.available() &&
            (isLocalUrl(serverUrl) || isPhoneLocalDir(dir))
        val gen = ++gitLoadGen
        gitLoading = true
        gitError = null
        gitMode = mode
        gitJob = viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    if (localGit) {
                        val snap = LocalGit.snapshot(dir, mode)
                        gitDiagnostic = if (snap.info.provider.isBlank()) LocalGit.lastOutput else null
                        GitLoadResult(snap.info, null, snap.status, snap.diff, emptyList(), emptyList())
                    } else {
                        // 并发请求，避免某一项慢/失败把整个 Git 页拖到一直转圈。
                        val infoDeferred = async { runCatching { c.vcsInfo(dir) } }
                        val baseDeferred = async { runCatching { c.vcsBase(dir) } }
                        val branchesDeferred = async { runCatching { c.vcsBranches(dir, limit = 200) } }
                        val statusDeferred = async {
                            if (mode == "working") {
                                runCatching { c.vcsStatus(dir) }
                            } else {
                                Result.success(emptyList<VcsFileStatus>())
                            }
                        }
                        val diffDeferred = async {
                            runCatching {
                                c.vcsDiff(
                                    dir,
                                    mode,
                                    base = if (mode == "committed") "HEAD~1" else null,
                                    context = 3,
                                    untracked = if (mode == "working") "files" else null,
                                )
                            }
                        }
                        val infoRes = infoDeferred.await()
                        val baseRes = baseDeferred.await()
                        val branchesRes = branchesDeferred.await()
                        val statusRes = statusDeferred.await()
                        val diffRes = diffDeferred.await()
                        val warnings = buildList {
                            infoRes.exceptionOrNull()?.let { add("Git 信息读取失败：${gitErrText(it)}") }
                            if (mode == "working") {
                                statusRes.exceptionOrNull()?.let { add("工作区状态读取失败：${gitErrText(it)}") }
                            }
                            diffRes.exceptionOrNull()?.let { add("差异内容加载失败：${gitErrText(it)}") }
                        }
                        GitLoadResult(
                            info = infoRes.getOrElse { VcsInfo() },
                            base = baseRes.getOrNull(),
                            status = statusRes.getOrElse { emptyList() },
                            diffs = diffRes.getOrElse { emptyList() },
                            branches = branchesRes.getOrElse { emptyList() },
                            warnings = warnings,
                        )
                    }
                }
                if (gen != gitLoadGen) return@launch
                gitInfo = result.info
                gitBaseLabel = result.base?.str("name") ?: result.base?.str("ref") ?: result.base?.str("base")
                gitBaseRef = result.base?.str("ref")
                gitBranches = result.branches
                gitStatus = result.status
                gitDiffFiles = result.diffs
                gitError = result.warnings.takeIf { it.isNotEmpty() }?.joinToString("\n")
                if (gitSelectedFile != null && result.diffs.none { it.file == gitSelectedFile }) {
                    gitSelectedFile = result.diffs.firstOrNull()?.file
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (gen == gitLoadGen) gitError = e.message ?: "加载 Git 信息失败"
            } finally {
                if (gen == gitLoadGen) gitLoading = false
            }
        }
    }

    private fun gitErrText(t: Throwable): String =
        (t.message ?: t.javaClass.simpleName).lineSequence().firstOrNull()?.take(240) ?: "未知错误"

    private data class GitLoadResult(
        val info: VcsInfo,
        val base: JsonObject?,
        val status: List<VcsFileStatus>,
        val diffs: List<VcsDiffFile>,
        val branches: List<String>,
        val warnings: List<String>,
    )

    fun selectGitFile(file: String?) {
        gitSelectedFile = file
    }

    // ---- 终端 ---------------------------------------------------------------
    var ptys by mutableStateOf<List<PtyInfo>>(emptyList())
        private set
    var ptyActive by mutableStateOf<PtyInfo?>(null)
        private set
    var ptyOutput by mutableStateOf("")
        private set
    var ptyConnected by mutableStateOf(false)
        private set
    var ptyConnecting by mutableStateOf(false)
        private set
    var ptyError by mutableStateOf<String?>(null)
        private set
    /** 终端列表读取中。 */
    var ptyLoading by mutableStateOf(false)
        private set
    /** 正在创建终端（防止连点，并给界面即时反馈）。 */
    var ptyCreating by mutableStateOf(false)
        private set
    var ptyEmulator by mutableStateOf<TerminalEmulator?>(null)
        private set
    /** 当前列表是否来自持久终端（服务端支持 persistentPty 且打开了会话）。 */
    var ptyPersistent by mutableStateOf(false)
        private set
    /** 当前没有打开会话时，持久终端借用最近会话。 */
    var ptyUsingRecentSession by mutableStateOf(false)
        private set
    /** 外部入口（会话列表的终端按钮）聚合所有会话的终端。 */
    var ptyOverview by mutableStateOf<List<PtyOverviewEntry>>(emptyList())
        private set
    private var ptyOverviewActive = false

    /** 当前终端列表归属的会话（未打开会话时是借用的最近会话）。 */
    val ptyOwnerSessionID: String
        get() = ptyOwnerSession()?.id.orEmpty()
    val ptyOwnerTitle: String
        get() = ptyOwnerSession()?.let { session ->
            session.title.ifBlank { session.directory.trimEnd('/').substringAfterLast('/') }
        }.orEmpty()
    val ptyOwnerProjectName: String
        get() = ptyOwnerSession()?.let(::sessionProjectName).orEmpty()

    fun setPtyOverviewActive(active: Boolean) {
        ptyOverviewActive = active
    }
    // 终端字号（记住缩放）
    var ptyFontSize by mutableStateOf(prefs.getFloat("pty_font_size", 11f))
        private set
    private fun ptyOwnerSession(): SessionInfo? =
        current?.takeIf { it.id.isNotBlank() }
            ?: sessions.firstOrNull { it.id.isNotBlank() && it.parentID.isBlank() }
            ?: allSessions.firstOrNull { it.id.isNotBlank() && it.parentID.isBlank() }
    private var ptySocket: WebSocket? = null
    private var ptyDecoding = false
    private var ptyLoadGen = 0
    private var ptyCols = 100
    private var ptyRows = 40
    /** 终端视图当前布局尺寸（用户希望的大小；重连后仍保留）。 */
    private var ptyViewCols = 0
    private var ptyViewRows = 0
    /** 正在把服务端尺寸应用到 emulator：此时 onResize 不能回发控制帧。 */
    private var ptyApplyingServerSize = false
    /** 持久终端：是否已收到 replay_complete（之前缓存输入，等回放完再发）。 */
    private var ptyReplayComplete = false
    /** 持久终端是否使用 framed binary input_protocol=1。 */
    private var ptyFramedInput = true
    private var ptyIsController = true
    private val ptyPendingInput = ArrayDeque<ByteArray>()
    private var ptyPendingBytes = 0
    private var ptyAttachmentID = ""

    // 本机 Termux 终端：进程和 emulator 放在 ViewModel，旋转屏幕/切页不丢。
    var localTerminalOpen by mutableStateOf(false)
        private set
    var localTerminalEmulator by mutableStateOf<TerminalEmulator?>(null)
        private set
    var localTerminalStarting by mutableStateOf(false)
        private set
    var localTerminalError by mutableStateOf<String?>(null)
        private set
    private var localTerminalProcess: Process? = null
    private var localTerminalReader: Job? = null

    private var eventJob: Job? = null
    private var reloadJob: Job? = null
    private var reload = MessageReload()
    /** 最近一次收到 SSE 字节（含心跳）的时间；用于判断连接是否半开。 */
    @Volatile
    private var lastEventAt = 0L
    /** App 是否在前台；后台且没有运行中的回合时暂停 SSE 省电。 */
    private var appVisible = true
    private var backgroundedAt = 0L
    /** SSE 断流/回前台后，当前回合的流式文本可能有缺口：先屏蔽增量，靠整页同步和全文结束事件补齐。 */
    private var streamGap = false
    private var gapPollJob: Job? = null
    private var activeSync: ActiveSessionSync? = null

    /** App 是否在前台（界面用来决定要不要做周期对账）。 */
    val inForeground: Boolean get() = appVisible
    private var sessionsJob: Job? = null
    private var connectJob: Job? = null
    private var pairingJob: Job? = null
    private var hadConnected = false
    private val mainHandler = android.os.Handler(Looper.getMainLooper())

    /** 界面内的临时状态条：重试、压缩结果等。 */
    var statusNotice by mutableStateOf<String?>(null)
        private set
    private var statusNoticeJob: Job? = null

    /**
     * 临时的网络状态（重试、重连、离线）：不画卡片、不占消息列表，
     * 只显示在运行状态行的右侧，一个回合结束后自然消失。
     */
    var networkState by mutableStateOf<String?>(null)
        private set

    fun updateNetworkState(text: String?) {
        networkState = text
    }

    fun showNotice(message: String, autoClearMs: Long = 5000) {
        statusNotice = message
        statusNoticeJob?.cancel()
        if (autoClearMs > 0) {
            statusNoticeJob = viewModelScope.launch {
                kotlinx.coroutines.delay(autoClearMs)
                if (statusNotice == message) statusNotice = null
            }
        }
    }

    fun clearNotice() {
        statusNotice = null
        statusNoticeJob?.cancel()
        statusNoticeJob = null
    }

    // =========================================================================
    // 连接
    // =========================================================================

    fun connect(
        url: String,
        pwd: String,
        remember: Boolean = true,
        fromLauncher: Boolean = false,
        kind: ConnectionKind? = null,
    ) {
        // 本机地址统一走 launcher：先启动/准备，再连；不要直接 connect 到还没起来
        // 的 127.0.0.1，避免登录页出现 “Failed to connect”。
        if (!fromLauncher && isLocalUrl(url)) {
            startLocalNow()
            return
        }
        val normalized = OcClient.normalize(url)
        connecting = true
        connectionError = null
        connectJob?.cancel()
        connectJob = viewModelScope.launch {
            try {
                val retryNotice: (Int, Int?, String) -> Unit = { attempt, code, reason ->
                    val what = when {
                        code == 429 -> "服务器限流"
                        code != null -> "服务器错误 $code"
                        else -> "网络错误"
                    }
                    // 尝试性的重试不进消息列表，只在状态行右侧显示
                    updateNetworkState("$what · 重试 $attempt/3")
                    Log.w("AppModel", "request retry $attempt/3: $reason")
                }
                val retryEnd: () -> Unit = { updateNetworkState(null) }
                var target = normalized
                var c = OcClient(target, pwd, retryNotice, retryEnd)
                val info = try {
                    withContext(Dispatchers.IO) { c.ping() } as? JsonObject
                } catch (e: Exception) {
                    // opencode serve 默认是 http://；https:// 打到纯 HTTP 端口时会报
                    // "Unable to parse TLS packet header"。只对私有地址做一次安全降级。
                    val fallback = OcClient.plainHttpFallback(target, e)
                    if (fallback == null) throw e
                    target = fallback
                    c = OcClient(target, pwd, retryNotice, retryEnd)
                    val retried = withContext(Dispatchers.IO) { c.ping() } as? JsonObject
                    Toast.makeText(
                        getApplication(),
                        "服务端是 http，已自动改用 $target",
                        Toast.LENGTH_LONG,
                    ).show()
                    retried
                }
                // 文件路径跟着服务器走：切走前保存，切回来后恢复。
                if (serverUrl != target || password != pwd) {
                    if (current != null) closeSession()
                    sessionMessageCache.clear()
                }
                if (serverUrl != target) {
                    if (serverUrl.isNotBlank()) {
                        fsStateByServer[serverUrl] = FsState(fsRootOverride, fsDir, homeDir)
                    }
                    val saved = fsStateByServer[target]
                    fsRootOverride = saved?.root
                    fsDir = saved?.dir ?: ""
                    homeDir = saved?.home ?: ""
                    fsEntries = emptyList()
                    fsError = null
                    fsDirBySession.clear()
                    fsDrives = emptyList()
                }
                serverUrl = target
                password = pwd
                recentModel = loadRecentFor(target)
                client = c
                activeSync?.cancel()
                activeSync = ActiveSessionSync(
                    viewModelScope,
                    fetch = { withContext(Dispatchers.IO) { c.activeSessionIds() } },
                    apply = ::applyActiveIds,
                )
                pathLookup.invalidate()
                goLimits = null
                goActivity = null
                goUsageFetchedAt = 0L
                goUsageError = null
                serverVersion = info?.str("version") ?: ""
                serverCapabilities = info?.obj("capabilities")?.let { cap ->
                    cap.keys.associateWith { key -> cap.bool(key) }
                }.orEmpty()
                featureFlags = emptyMap()
                runCatching { withContext(Dispatchers.IO) { c.locationRoot() } }
                    .onSuccess { homeDir = it }
                ensureDrives()
                connected = true
                connecting = false
                autoConnecting = false
                hadConnected = true
                localStart = null
                updateNetworkState(null)
                if (remember) {
                    prefs.edit().putString("url", target).putString("password", pwd).apply()
                    // 只有真正连上才进「已保存」，避免把打错的地址留在列表里
                    rememberConnection(target, pwd, kind)
                }
                retryJob?.cancel()
                retryDelay = 5_000L
                ConnectionService.start(getApplication())
                refreshSessions(force = true)
                loadPermissions()
                loadMeta()
                loadFeatureFlags()
                startEvents()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val errText = friendlyError(e.message ?: e.javaClass.simpleName)
                connecting = false
                autoConnecting = false
                connected = false
                connectionError = errText
                localStart = localStart?.let { st ->
                    val logs = (st.logs + "连接失败：$errText").takeLast(80)
                    st.copy(stage = "连接失败", progress = 100, logs = logs, done = true)
                }
                // 登录页第一次连不上就停在这里，不要一直「连接中」；
                // 只有用过一段时间后掉线才自动退避重连。
                if (hadConnected) {
                    // 远程/局域网掉线：状态行右侧显示正在重连，不弹卡片
                    updateNetworkState("连接断开 · 正在重连…")
                    scheduleReconnect()
                } else {
                    stopRetry()
                }
            }
        }
    }

    /**
     * 用户改配置 / 点取消时打断正在进行的连接。
     * 打断后停在登录页，不自动重试。
     */
    fun cancelConnect() {
        connectJob?.cancel()
        connectJob = null
        pairingJob?.cancel()
        pairingJob = null
        pairing = false
        stopRetry()
        hadConnected = false
        connecting = false
        autoConnecting = false
        connectionError = null
        localStart = null
    }

    private fun stopRetry() {
        retryJob?.cancel()
        retryJob = null
        retryDelay = 5_000L
    }

    fun disconnect() {
        connectJob?.cancel()
        connectJob = null
        pairingJob?.cancel()
        pairingJob = null
        pairing = false
        pairingError = null
        stopRetry()
        hadConnected = false
        connecting = false
        autoConnecting = false
        localStart = null
        ConnectionService.stop(getApplication())
        eventJob?.cancel()
        eventJob = null
        resetMessageRequests()
        sessionMessageCache.clear()
        messageHead = null
        olderCursor = null
        hasOlderMessages = false
        lastEventAt = 0L
        clearStreamGap()
        activeSync?.cancel()
        activeSync = null
        backgroundedAt = 0L
        sessionsJob?.cancel()
        sessionsFilterJob?.cancel()
        sessionsNextCursor = null
        hasMoreSessions = false
        loadingMoreSessions = false
        detachPty()
        stopBackgroundShellWatches()
        backgroundShellStates = emptyMap()
        client = null
        pathLookup.invalidate()
        connected = false
        connectionError = null
        lastError = null
        statusNotice = null
        current = null
        messages = emptyList()
        sessions = emptyList()
        allSessions = emptyList()
        openSessions = emptyList()
        caches = emptyList()
        permissions = emptyList()
        forms = emptyList()
        serverVersion = ""
        serverCapabilities = emptyMap()
        featureFlags = emptyMap()
        jobs = emptyList()
        jobsLoading = false
        jobsError = null
        jobsSessionID = null
        jobsRequestGen++
        automations = emptyList()
        automationsLoading = false
        automationsError = null
    }

    fun loadFeatureFlags(directory: String? = null) {
        val c = client ?: return
        viewModelScope.launch {
            val flags = withContext(Dispatchers.IO) {
                runCatching { c.flags(directory) }.getOrDefault(emptyMap())
            }
            if (flags.isNotEmpty()) featureFlags = flags
        }
    }

    fun autoConnect() {
        if (serverUrl.isBlank() || connected || connecting) return
        // 先跳过登录页：连上了就直接进主界面，连不上再退回登录页
        autoConnecting = true
        // 本机：先走 launcher（准备/启动），好了再 connect；远程：立即重连。
        if (isLocalUrl(serverUrl)) startLocalNow() else connectSmart(serverUrl, password)
    }

    /**
     * 冷启动恢复上次连接：远程服务器直接后台连，先不显示登录页；
     * 本机首次启动仍显示登录页上的启动进度。
     */
    fun resumeLastConnection(hostUrl: String?, hostPassword: String?) {
        val last = serverUrl
        when {
            last.isNotBlank() && !isLocalUrl(last) -> {
                autoConnecting = true
                connect(last, password, remember = false)
            }
            !hostUrl.isNullOrBlank() -> connect(hostUrl, hostPassword.orEmpty(), remember = false)
            else -> autoConnect()
        }
    }

    /**
     * Local URLs are not just HTTP: the component owns the process. If it is
     * installed, start it first and connect when healthy; otherwise fall back
     * to a plain HTTP connect (and show the normal error).
     */
    /** 本机模式：直接启动并连接，不弹安装/校验对话框。 */
    fun startLocalNow() {
        if (connecting) return
        val launcher = LocalRuntimeHost.launcher ?: run {
            connectionError = "当前版本没有本机模式"
            autoConnecting = false
            return
        }
        val ocInstalled = LocalRuntimeHost.components?.components()
            ?.firstOrNull { it.id == "oc" }?.installed
        if (ocInstalled == false) {
            connectionError = "请先下载并安装 OpenCode 运行时"
            autoConnecting = false
            return
        }
        connecting = true
        connectionError = null
        localStart = LocalStartStatus(stage = "准备启动本机运行时…", progress = 0)
        launcher.start(
            { localUrl, localPwd ->
                componentMainHandler.post {
                    localStart = localStart?.copy(stage = "连接 OpenCode…", progress = 96)
                    connect(localUrl, localPwd, remember = true, fromLauncher = true)
                }
            },
            { message ->
                componentMainHandler.post {
                    connecting = false
                    autoConnecting = false
                    localStart = localStart?.let { st ->
                        val logs = (st.logs + "启动失败：$message").takeLast(80)
                        st.copy(stage = "启动失败", progress = 100, logs = logs, done = true)
                    }
                    connectionError = "本机 OpenCode 启动失败：$message"
                }
            },
            { status -> componentMainHandler.post { localStart = status } },
        )
    }

    fun connectSmart(url: String, pwd: String, remember: Boolean = true) {
        if (isLocalUrl(url)) {
            startLocalNow()
            return
        }
        connect(url, pwd, remember)
    }

    // ---- 远程配对 -----------------------------------------------------------
    // 官方 opencode 的远程接入是「一次性配对链接 / 二维码」：链接里只有 code，
    // 兑换后服务端发一个 30 天会话令牌，令牌直接当 Basic auth 密码保存。
    // 与手动填地址+密码共用同一套 savedConnections，只是 kind = Remote。

    var pairing by mutableStateOf(false)
        private set
    var pairingError by mutableStateOf<String?>(null)
        private set

    /** 粘贴或扫码得到的配对内容：链接或 `{code,urls}` JSON。 */
    fun connectPairingLink(raw: String) {
        val link = Pairing.parse(raw)
        if (link == null) {
            pairing = false
            pairingError = "不是有效的配对链接：应为 http(s)://…/auth/connect/<code>，或二维码里的 JSON"
            return
        }
        pairingJob?.cancel()
        pairing = true
        pairingError = null
        connectionError = null
        pairingJob = viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { Pairing.redeem(link) }
            if (!isActive) return@launch
            pairing = false
            result.onSuccess { session ->
                connect(session.url, session.token, remember = true, kind = ConnectionKind.Remote)
            }.onFailure { e ->
                pairingError = e.message ?: friendlyError(e.javaClass.simpleName)
            }
        }
    }

    fun cancelPairing() {
        pairingJob?.cancel()
        pairingJob = null
        pairing = false
    }

    fun clearPairingError() {
        pairingError = null
    }

    fun clearError() {
        lastError = null
    }

    fun updateSendMode(mode: String) {
        sendMode = mode
        prefs.edit().putString("send_mode", mode).apply()
    }

    /** 从聊天里请求切到某个主 tab（0 会话 / 1 文件 / 2 终端 / 3 设置）。 */
    var requestedTab by mutableStateOf<Int?>(null)
        private set

    fun requestTab(tab: Int) {
        requestedTab = tab
    }

    fun clearTabRequest() {
        requestedTab = null
    }

    fun updateDetailLevel(level: String) {
        detailLevel = level
        prefs.edit().putString("detail_level", level).apply()
    }

    fun updateSessionsGroupByFolder(grouped: Boolean) {
        sessionsGroupByFolder = grouped
        prefs.edit().putBoolean("sessions_group_by_folder", grouped).apply()
    }

    fun updateTabletMode(enabled: Boolean) {
        tabletMode = enabled
        prefs.edit().putBoolean("tablet_mode", enabled).apply()
    }

    fun updateSidebarCollapsed(collapsed: Boolean) {
        sidebarCollapsed = collapsed
        prefs.edit().putBoolean("sidebar_collapsed", collapsed).apply()
    }

    fun updateBubblePosition(position: String) {
        bubblePosition = if (position == "top") "top" else "bottom"
        prefs.edit().putString("bubble_position", bubblePosition).apply()
    }

    fun updateThemeMode(mode: String) {
        themeMode = mode
        prefs.edit().putString("theme_mode", mode).apply()
    }

    /** 选色盘应用：保存自定义颜色并切到 custom。 */
    fun updateThemeCustomColor(argb: Long) {
        themeCustomColor = argb
        themeMode = "custom"
        prefs.edit()
            .putLong("theme_custom_color", argb)
            .putString("theme_mode", "custom")
            .apply()
    }

    fun updateAppearance(mode: String) {
        appearance = mode
        prefs.edit().putString("appearance", mode).apply()
    }

    fun useRecentModel(ref: ModelRef) = rememberRecentModel(ref)

    /** 输入框草稿：按会话持久化，退出聊天/杀进程后仍在。 */
    fun draft(sessionID: String): String =
        if (sessionID.isBlank()) "" else prefs.getString("draft_$sessionID", "").orEmpty()

    fun saveDraft(sessionID: String, text: String) {
        if (sessionID.isBlank()) return
        if (text.isEmpty()) prefs.edit().remove("draft_$sessionID").apply()
        else prefs.edit().putString("draft_$sessionID", text).apply()
    }

    fun rememberRecentModel(ref: ModelRef) {
        recentModel = ref
        val key = serverUrl.ifBlank { "global" }
        prefs.edit()
            .putString("recent_model_id", ref.id)
            .putString("recent_model_provider", ref.providerID)
            .putString("recent_model_variant", ref.variant ?: "")
            .putString("recent_model_id@$key", ref.id)
            .putString("recent_model_provider@$key", ref.providerID)
            .putString("recent_model_variant@$key", ref.variant ?: "")
            .apply()
    }

    /** 最近模型按服务器隔离，切到本机不会沿用远程的模型。 */
    private fun loadRecentFor(url: String): ModelRef? {
        val key = url.ifBlank { "global" }
        val id = prefs.getString("recent_model_id@$key", "") ?: ""
        val provider = prefs.getString("recent_model_provider@$key", "") ?: ""
        val variant = prefs.getString("recent_model_variant@$key", "")?.takeIf { it.isNotBlank() }
        return if (id.isBlank() || provider.isBlank()) null else ModelRef(id, provider, variant)
    }

    /**
     * 新会话的兜底：最近使用 > 免费的第一个 > 服务器默认。
     * 只有“最近使用”是前端记忆，其余都来自服务器当前状态。
     */
    fun fallbackModel(): ModelRef? {
        val recent = recentModel?.takeIf { ref ->
            models.any {
                it.str("id") == ref.id && it.str("providerID") == ref.providerID
            }
        }
        return recent ?: firstFreeModel() ?: serverDefaultModel
    }

    fun firstFreeModel(): ModelRef? {
        val free = models.firstOrNull { o ->
            val id = o.str("id") ?: return@firstOrNull false
            val provider = o.str("providerID") ?: return@firstOrNull false
            modelGroupById["$provider/$id"] == 0
        } ?: models.firstOrNull() ?: return null
        val id = free.str("id") ?: return null
        val provider = free.str("providerID") ?: return null
        return ModelRef(id, provider)
    }

    fun updateServerDefaultModel(model: ModelRef?) {
        if (model == null) return
        val c = client
        if (c == null) {
            Toast.makeText(getApplication(), "还没有连接服务器", Toast.LENGTH_LONG).show()
            return
        }
        viewModelScope.launch {
            val ok = try {
                withContext(Dispatchers.IO) { c.setDefaultModel(model) }
            } catch (e: Exception) {
                lastError = friendlyError(e.message)
                false
            }
            if (ok) {
                serverDefaultModel = model
                Toast.makeText(getApplication(), "已更新服务器默认模型", Toast.LENGTH_SHORT).show()
                loadMeta()
                return@launch
            }
            // 服务端没开放 experimental fs.write 时，本机可以直接写配置文件。
            val writer = ServerModelHost.writer
            if (isLocalServer() && writer != null) {
                writer.setDefaultModel(model.providerID, model.id, model.variant,
                    object : ServerModelWriter.Callback {
                        override fun onResult(ok: Boolean, message: String) {
                            Toast.makeText(
                                getApplication(),
                                message,
                                if (ok) Toast.LENGTH_SHORT else Toast.LENGTH_LONG,
                            ).show()
                            if (ok) {
                                serverDefaultModel = model
                                viewModelScope.launch {
                                    delay(2500)
                                    if (!connected && serverUrl.isNotBlank()) {
                                        connect(serverUrl, password)
                                    }
                                }
                            }
                        }
                    })
            } else {
                Toast.makeText(
                    getApplication(),
                    "服务器没有开放配置写入 API；远程端请在服务器修改",
                    Toast.LENGTH_LONG,
                ).show()
            }
        }
    }

    fun loadIntegrations() {
        val c = client ?: return
        viewModelScope.launch {
            val prev = integrations
            val loaded = withContext(Dispatchers.IO) {
                runCatching {
                    c.integrations().mapNotNull { o ->
                        val id = o.str("id") ?: return@mapNotNull null
                        val methods = (o["methods"] as? JsonArray)?.mapNotNull { raw ->
                            val m = raw as? JsonObject ?: return@mapNotNull null
                            val type = m.str("type") ?: return@mapNotNull null
                            val envs = (m["names"] as? JsonArray)?.mapNotNull {
                                (it as? JsonPrimitive)?.content?.takeIf { s -> s.isNotBlank() }
                            } ?: emptyList()
                            IntegrationMethod(
                                id = m.str("id") ?: "",
                                type = type,
                                label = m.str("label") ?: type,
                                envNames = envs,
                            )
                        } ?: emptyList()
                        val conns = (o["connections"] as? JsonArray) ?: JsonArray(emptyList())
                        val credentialIDs = conns.mapNotNull { raw ->
                            val c = raw as? JsonObject ?: return@mapNotNull null
                            if (c.str("type") == "credential") c.str("id") else null
                        }
                        IntegrationInfo(
                            id = id,
                            name = o.str("name") ?: id,
                            connections = conns.size,
                            methods = methods,
                            credentialIDs = credentialIDs,
                        )
                    }
                }
            }
            loaded.onSuccess { integrations = it }
                .onFailure { e ->
                    if (prev.isEmpty()) {
                        Toast.makeText(
                            getApplication(),
                            "读取 Provider 失败：${e.message ?: e.javaClass.simpleName}",
                            Toast.LENGTH_LONG,
                        ).show()
                    }
                }
        }
    }

    fun connectIntegrationKey(info: IntegrationInfo, key: String, label: String? = null) {
        val c = client ?: return
        integrationBusy = info.id
        viewModelScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) { c.connectIntegrationKey(info.id, key, label) }
            }
            integrationBusy = null
            val ok = result.isSuccess
            val err = result.exceptionOrNull()?.message?.takeIf { it.isNotBlank() }
            Toast.makeText(
                getApplication(),
                if (ok) "${info.name} 已连接" else "连接失败：${err ?: "请检查 API key"}",
                if (ok) Toast.LENGTH_SHORT else Toast.LENGTH_LONG,
            ).show()
            if (ok) {
                loadIntegrations()
                loadMeta()
            }
        }
    }

    fun disconnectIntegration(info: IntegrationInfo) {
        val c = client ?: return
        integrationBusy = info.id
        viewModelScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    if (info.credentialIDs.isEmpty()) return@withContext false
                    info.credentialIDs.forEach { cred -> c.deleteCredential(cred) }
                    true
                }
            }
            integrationBusy = null
            val ok = result.getOrDefault(false)
            val err = result.exceptionOrNull()?.message
            Toast.makeText(
                getApplication(),
                if (ok) "${info.name} 已断开" else "断开失败：${err ?: "未知错误"}",
                if (ok) Toast.LENGTH_SHORT else Toast.LENGTH_LONG,
            ).show()
            if (ok) {
                loadIntegrations()
                loadMeta()
            }
        }
    }

    fun startOAuthConnect(
        info: IntegrationInfo,
        method: IntegrationMethod,
        onAttempt: (JsonObject?) -> Unit,
    ) {
        val c = client ?: return
        integrationBusy = info.id
        viewModelScope.launch {
            val attempt = runCatching {
                withContext(Dispatchers.IO) { c.startOAuth(info.id, method.id) }
            }.getOrNull()
            integrationBusy = null
            onAttempt(attempt)
        }
    }

    fun pollOAuth(
        info: IntegrationInfo,
        attemptID: String,
        onResult: (Boolean, String) -> Unit,
    ) {
        val c = client ?: return
        viewModelScope.launch {
            repeat(120) {
                delay(1000)
                val status = runCatching {
                    withContext(Dispatchers.IO) { c.oauthStatus(info.id, attemptID) }
                }.getOrNull()
                when (status?.str("status")) {
                    "complete" -> {
                        loadIntegrations()
                        loadMeta()
                        onResult(true, "已连接")
                        return@launch
                    }
                    "failed" -> {
                        onResult(false, status.str("message") ?: "授权失败")
                        return@launch
                    }
                    "expired" -> {
                        onResult(false, "授权已过期")
                        return@launch
                    }
                }
            }
            onResult(false, "授权超时")
        }
    }

    fun completeOAuth(info: IntegrationInfo, attemptID: String, code: String) {
        val c = client ?: return
        viewModelScope.launch {
            val ok = runCatching {
                withContext(Dispatchers.IO) { c.completeOAuth(info.id, attemptID, code) }
            }.isSuccess
            Toast.makeText(
                getApplication(),
                if (ok) "授权已提交" else "授权提交失败",
                if (ok) Toast.LENGTH_SHORT else Toast.LENGTH_LONG,
            ).show()
            if (ok) {
                loadIntegrations()
                loadMeta()
            }
        }
    }

    fun cancelOAuth(info: IntegrationInfo, attemptID: String) {
        val c = client ?: return
        viewModelScope.launch {
            runCatching { withContext(Dispatchers.IO) { c.cancelOAuth(info.id, attemptID) } }
        }
    }

    fun applyShare(text: String?, image: Attachment?) {
        if (!text.isNullOrBlank()) pendingDraft = text
        if (image != null) pendingAttachment = image
    }
    fun consumeDraft(): Pair<String?, Attachment?> {
        val result = pendingDraft to pendingAttachment
        pendingDraft = null
        pendingAttachment = null
        return result
    }

    fun checkUpdate() {
        if (checkingUpdate) return
        checkingUpdate = true
        updateMessage = "检查中…"
        viewModelScope.launch {
            try {
                val info = withContext(Dispatchers.IO) { UpdateClient.latest() }
                if (info == null) {
                    updateMessage = "没有找到 Release"
                } else {
                    updateInfo = info
                    updateMessage = if (UpdateClient.isNewer(appVersion, info.tag)) {
                        "发现新版本 ${info.tag}"
                    } else {
                        "已是最新版本 v$appVersion"
                    }
                }
            } catch (e: Exception) {
                updateMessage = "检查失败：" + friendlyError(e.message)
            } finally {
                checkingUpdate = false
            }
        }
    }

    fun downloadUpdate() {
        val info = updateInfo ?: return
        val url = info.apkUrl
        if (url == null) {
            updateMessage = "这个版本没有 APK 附件"
            return
        }
        if (downloadingUpdate) return
        downloadingUpdate = true
        updateProgress = 0
        viewModelScope.launch {
            try {
                val dir = java.io.File(getApplication<Application>().cacheDir, "update").apply { mkdirs() }
                val dest = java.io.File(dir, "androc-${info.tag.removePrefix("v")}.apk")
                withContext(Dispatchers.IO) {
                    UpdateClient.download(url, dest) { p -> updateProgress = p }
                }
                installApk(dest)
                updateMessage = "已下载，交给系统安装"
            } catch (e: Exception) {
                updateMessage = "下载失败：" + (e.message ?: "")
            } finally {
                downloadingUpdate = false
            }
        }
    }

    private fun installApk(file: java.io.File) {
        val ctx = getApplication<Application>()
        val uri = androidx.core.content.FileProvider.getUriForFile(
            ctx,
            ctx.packageName + ".fileprovider",
            file,
        )
        val intent = android.content.Intent(android.content.Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        ctx.startActivity(intent)
    }

    // ---- 自动重连（退避，避免频繁打服务端） --------------------------------
    private var retryJob: Job? = null
    private var retryDelay = 5_000L

    private fun scheduleReconnect() {
        if (!hadConnected) return
        if (retryJob?.isActive == true) return
        if (serverUrl.isBlank()) return
        val delayMs = retryDelay
        retryDelay = (retryDelay * 2).coerceAtMost(60_000L)
        retryJob = viewModelScope.launch {
            delay(delayMs)
            if (hadConnected && !connected && !connecting && serverUrl.isNotBlank()) {
                if (isLocalUrl(serverUrl)) startLocalNow() else connect(serverUrl, password)
            }
        }
    }

    /** 手动重连：立即尝试，不等待退避。 */
    fun retryNow() {
        retryJob?.cancel()
        retryDelay = 5_000L
        if (serverUrl.isBlank()) return
        if (isLocalUrl(serverUrl)) startLocalNow() else connect(serverUrl, password)
    }

    /** 回到前台时调用：只在已经连过、掉线的情况下补一次；登录页上连不上就不重试。 */
    fun retryIfNeeded() {
        if (hadConnected && !connected && !connecting && serverUrl.isNotBlank()) retryNow()
    }

    /**
     * 确保前台保活服务在跑。Androc 在 Activity.onCreate 里就会自动连接，
     * 此时应用还不算可见，`startForegroundService` 可能被系统拒绝（异常被吞掉），
     * 退到后台后 SSE 就断了。回到前台再补一次，失败也无副作用。
     */
    fun ensureKeepAlive() {
        if (connected) ConnectionService.start(getApplication())
    }

    /**
     * 和服务端对账：当前会话如果已经不在运行中，就清掉「运行中」状态并补拉一次。
     * SSE 漏事件（半开、重连、NAT 超时）时靠它自愈，不用退出会话再进。
     */
    fun reconcileActiveState() {
        if (!connected) return
        ensureEventsRunning()
        val c = client ?: return
        val cur = current ?: return
        val sync = activeSync ?: return
        viewModelScope.launch {
            if (!sync.refresh() || client !== c || current?.id != cur.id) return@launch
            if (cur.id !in activeIds && sending) {
                sending = false
                liveReasoningActive = false
                statusLine = ""
                clearStreamGap()
                scheduleReload(terminal = true)
            } else {
                if (cur.id in activeIds) sending = true
                scheduleReload()
            }
        }
    }

    private fun noteActiveEvent(sid: String, active: Boolean) {
        activeSync?.noteEvent(sid, active)
        applyActiveIds(if (active) activeIds + sid else activeIds - sid)
    }

    /**
     * 从后台 / 锁屏回到前台：SSE 可能已经断了一段时间，界面上的「正在思考 / 第 N 步」
     * 是旧事件攒出来的，会和服务端实际状态对不上。这里强制同步一次运行状态和最新消息。
     */
    fun refreshOnResume() {
        if (!connected) {
            retryIfNeeded()
            return
        }
        val c = client ?: return
        val sync = activeSync ?: return
        refreshSessions()
        viewModelScope.launch {
            val refreshed = sync.refresh()
            if (client !== c) return@launch
            if (refreshed) {
                val cur = current
                if (cur != null && cur.id !in activeIds) {
                    sending = false
                    liveText = ""
                    liveReasoning = ""
                    liveReasoningActive = false
                    liveAssistantID = ""
                    statusLine = ""
                    clearStreamGap()
                } else if (cur != null && cur.id in activeIds) {
                    sending = true
                }
            }
            if (reload.onPoll(messageJob?.isActive == true)) loadMessages(silent = true)
            loadInbox()
            refreshShells(current?.directory)
            loadGoal()
            loadMeta(current?.directory)
            resumePtyIfNeeded()
        }
    }

    // =========================================================================
    // 会话
    // =========================================================================

    /** 按 id 找会话（含子代理会话）。 */
    fun sessionById(id: String): SessionInfo? = allSessions.firstOrNull { it.id == id }

    /**
     * task/subagent 卡片对应的子会话：优先用工具输出里的会话 id，其次用父会话 + 标题（= description）匹配。
     */
    fun subagentSession(part: com.a2heng.androc.ui.data.Part.Tool, parentID: String): SessionInfo? {
        if (parentID.isBlank()) return null
        val idPattern = Regex("ses_[A-Za-z0-9]{8,}")
        val byId = (idPattern.find(part.output)?.value ?: idPattern.find(part.input)?.value)
        if (byId != null) allSessions.firstOrNull { it.id == byId }?.let { return it }
        val desc = part.input.trim()
        val kids = allSessions.filter { it.parentID == parentID }
        if (kids.isEmpty()) return null
        if (desc.isBlank()) return kids.maxByOrNull { it.updated }
        return kids.firstOrNull { it.title.trim() == desc }
            ?: kids.firstOrNull { it.title.trim().startsWith(desc.take(12)) && desc.take(12).isNotBlank() }
            ?: kids.maxByOrNull { it.updated }
    }

    /** 只读拉取某个会话的消息（子代理查看页用），按时间正序。 */
    suspend fun sessionMessages(sessionID: String): List<Msg> {
        val c = client ?: return emptyList()
        return try {
            val list = withContext(Dispatchers.IO) { c.allMessages(sessionID, pageSize = 200) }
            list.filter(::visibleMessage).asReversed()
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun refreshSessions(force: Boolean = false) {
        val c = client ?: return
        if (!force && sessionsJob?.isActive == true) return
        if (force) sessionsJob?.cancel()
        sessionsNextCursor = null
        hasMoreSessions = false
        loadingMoreSessions = false
        val query = sessionsSearch
        val withArchived = sessionsWithArchived
        val gen = ++sessionsRefreshGen
        val sync = activeSync ?: return
        val revision = sync.revision
        sessionsJob = viewModelScope.launch {
            sessionsLoading = true
            try {
                val page = withContext(Dispatchers.IO) {
                    c.sessionListPage(
                        limit = 100,
                        search = query.takeIf { it.isNotBlank() },
                        archived = if (withArchived) null else false,
                    )
                }
                if (client !== c || gen != sessionsRefreshGen) return@launch
                val byId = allSessions.associateBy { it.id }
                val all = page.sessions.sortedByDescending { it.updated }.map { fresh ->
                    val old = byId[fresh.id]
                    if (fresh.model == null && old?.model != null) fresh.copy(model = old.model) else fresh
                }
                allSessions = all
                sessionsNextCursor = page.next
                hasMoreSessions = page.next != null
                // 子代理会话不出现在会话列表里（它们从 task 卡里点开看）
                val nextSessions = all.filter { it.parentID.isBlank() }
                sessionsByServer[serverUrl] = nextSessions
                if (nextSessions != sessions) sessions = nextSessions
                current?.let { cur ->
                    sessions.firstOrNull { it.id == cur.id }?.let { fresh ->
                        current = if (fresh.model == null && cur.model != null) fresh.copy(model = cur.model) else fresh
                    }
                }
                openSessions = openSessions.map { old ->
                    sessions.firstOrNull { it.id == old.id } ?: old
                }
                restoreOpenSessions()
                // 列表读取期间若已有成功对账，直接复用；否则加入在途请求或发起一次。
                if (sync.revision == revision) sync.refresh()
                if (client !== c || gen != sessionsRefreshGen) return@launch
                // 请求成功说明连接是好的：清掉之前瞬时失败留下的陈旧连接错误
                if (connectionError != null) connectionError = null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!connected) connectionError = friendlyError(e.message)
                else lastError = friendlyError(e.message)
            } finally {
                if (gen == sessionsRefreshGen) sessionsLoading = false
            }
        }
    }

    /** 会话列表的服务端搜索 / 归档过滤（输入防抖）。 */
    fun updateSessionFilter(query: String, includeArchived: Boolean) {
        val nextQuery = query.trim()
        if (nextQuery == sessionsSearch && includeArchived == sessionsWithArchived) return
        sessionsSearch = nextQuery
        sessionsWithArchived = includeArchived
        sessionsFilterJob?.cancel()
        sessionsFilterJob = viewModelScope.launch {
            delay(if (nextQuery.isBlank()) 0 else 260)
            refreshSessions(force = true)
        }
    }

    /** 往更早翻下一 page 会话（服务端游标）。 */
    fun loadMoreSessions() {
        val c = client ?: return
        val cursor = sessionsNextCursor ?: return
        if (loadingMoreSessions || !hasMoreSessions) return
        loadingMoreSessions = true
        val gen = sessionsRefreshGen
        val query = sessionsSearch
        val withArchived = sessionsWithArchived
        viewModelScope.launch {
            try {
                val page = withContext(Dispatchers.IO) {
                    c.sessionListPage(
                        limit = 100,
                        search = query.takeIf { it.isNotBlank() },
                        archived = if (withArchived) null else false,
                        cursor = cursor,
                    )
                }
                if (gen != sessionsRefreshGen || sessionsNextCursor != cursor) return@launch
                val merged = (allSessions + page.sessions).distinctBy { it.id }.sortedByDescending { it.updated }
                allSessions = merged
                sessionsNextCursor = page.next
                hasMoreSessions = page.next != null
                val nextSessions = merged.filter { it.parentID.isBlank() }
                sessionsByServer[serverUrl] = nextSessions
                if (nextSessions != sessions) sessions = nextSessions
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastError = friendlyError(e.message)
            } finally {
                loadingMoreSessions = false
            }
        }
    }

    private val fsDirBySession = mutableMapOf<String, String>()
    private data class FsState(val root: String?, val dir: String, val home: String)
    private val fsStateByServer = mutableMapOf<String, FsState>()

    /** 最新 ChatActivity 的令牌；旧 Activity 晚销毁时不能清掉新页面。 */
    var activeChatToken: String? = null
    /** 最新 PreviewActivity 的令牌；旧预览页晚销毁时不能清掉/取消新打开的预览。 */
    var activePreviewToken: String? = null

    /**
     * 合并「当前会话 / 命中 / 使用率」两页后，底部合并框都走同一张官方 Context 页，
     * 统一读取 `session.tokens`（和会话列表同源），不再用最近一页消息拼一个偏高数字。
     */
    fun openSession(session: SessionInfo, force: Boolean = false) {
        // 已经在当前会话里再点一次列表：不要重新打开、重新拉消息（右侧会闪）。
        // ChatActivity 重开同一个会话时 force=true，必须重新装载，否则旧页被清空后是空白。
        if (!force && current?.id == session.id) return
        // ChatActivity 的 Intent 只带 id/title/directory；用列表里的完整会话补回
        // tokens/model/cost 等字段，避免首帧拿不到 session.tokens。
        val resolved = if (session.tokens == null && session.model == null) {
            sessionById(session.id) ?: sessions.firstOrNull { it.id == session.id } ?: session
        } else {
            session
        }
        resetMessageRequests()
        val previousId = current?.id
        if (previousId != null && previousId != resolved.id) stopBackgroundShellWatches()
        current?.let { prev ->
            saveMessageCache(prev.id)
            if (prev.id != resolved.id) {
                if (fsDir.isNotBlank()) fsDirBySession[prev.id] = fsDir
            }
        }
        current = resolved
        // 持久终端按会话隔离：切到别的会话时先断开旧的，避免把上一个会话的终端带过来。
        if (previousId != resolved.id) {
            if (ptyActive != null) detachPty()
            ptys = emptyList()
            ptyError = null
            ptyUsingRecentSession = false
        }
        // 每个会话保留自己的文件浏览路径，新会话从空路径开始。
        fsDir = fsDirBySession[resolved.id] ?: ""
        openSessions = (listOf(resolved) + openSessions.filterNot { it.id == resolved.id }).take(20)
        persistOpenSessions()
        val cached = sessionMessageCache[resolved.id]
        messages = applyRevertBoundary(cached?.messages ?: emptyList(), resolved.revertMessageID)
        messageHead = cached?.head
        olderCursor = cached?.cursor
        hasOlderMessages = olderCursor != null
        loadingOlderMessages = false
        liveText = ""
        liveReasoning = ""
        liveAssistantID = ""
        liveReasoningActive = false
        statusLine = ""
        clearNotice()
        clearStreamGap()
        sending = isActive(resolved.id)
        goal = null
        lastError = null
        // 列表刷新时 updated 可能已经变了；记下这次打开的是谁，下面的异步只回填同一个会话。
        val openedID = resolved.id
        val openedClient = client
        // 首帧就可能显示过期的 tokens：后台取一次单会话最新数据（和 /api/session 列表同结构）。
        viewModelScope.launch {
            val fresh = withContext(Dispatchers.IO) {
                runCatching { openedClient?.session(openedID) }.getOrNull()
            } ?: return@launch
            if (client !== openedClient || current?.id != openedID) return@launch
            val cur = current ?: return@launch
            val merged = fresh.copy(
                model = fresh.model ?: cur.model,
                tokens = fresh.tokens ?: cur.tokens,
            )
            current = merged
            sessions = sessions.map { if (it.id == openedID) merged else it }
            allSessions = allSessions.map { if (it.id == openedID) merged else it }
            openSessions = openSessions.map { if (it.id == openedID) merged else it }
        }
        // 有缓存就先显示，再静默刷新最新一页（只拉最新 40 条）
        loadMessages(silent = cached != null)
        ensureEventsRunning()
        // 让首帧先渲染（消息壳），再拉表单和队列，避免一次挤在同一帧。
        viewModelScope.launch {
            delay(120)
            if (client === openedClient && current?.id == resolved.id) {
                loadForms(resolved.id)
                loadInbox()
                loadGoal(resolved.id, resolved.directory)
                // 已结束且不是运行中：把这次 idle 标记为已查看
                if (!resolved.busy && resolved.idleAt > 0) {
                    runCatching {
                        withContext(Dispatchers.IO) {
                            openedClient?.markViewed(resolved.id, resolved.idleAt)
                        }
                    }
                }
            }
        }
    }

    fun closeSession() {
        stopBackgroundShellWatches()
        saveMessageCache(current?.id)
        resetMessageRequests()
        messageHead = null
        current = null
        messages = emptyList()
        olderCursor = null
        hasOlderMessages = false
        loadingOlderMessages = false
        liveText = ""
        liveReasoning = ""
        liveAssistantID = ""
        liveReasoningActive = false
        statusLine = ""
        clearNotice()
        clearStreamGap()
        sending = false
        forms = emptyList()
        goal = null
    }

    private fun saveMessageCache(id: String?) {
        if (id.isNullOrBlank()) return
        sessionMessageCache[id] = CachedMessages(messages, olderCursor, messageHead)
        if (sessionMessageCache.size > 8) {
            val victim = sessionMessageCache.keys.firstOrNull { it != current?.id } ?: return
            sessionMessageCache.remove(victim)
        }
    }

    /** 关闭「打开的会话」里的一个：如果是当前会话，就切到下一个，没有就回到列表。 */
    fun closeOpenSession(id: String) {
        openSessions = openSessions.filterNot { it.id == id }
        persistOpenSessions()
        if (current?.id == id) {
            val next = openSessions.firstOrNull()
            if (next != null) openSession(next) else closeSession()
        }
    }

    /** 退出多会话切换状态：全部关掉，回到会话列表。 */
    fun closeAllOpenSessions() {
        openSessions = emptyList()
        persistOpenSessions()
        closeSession()
    }

    private var messageJob: Job? = null
    private var olderJob: Job? = null

    private fun resetMessageRequests() {
        inboxJob?.cancel()
        inboxJob = null
        inboxPending = false
        queue = emptyList()
        reloadJob?.cancel()
        reloadJob = null
        reload = MessageReload()
        messageJob?.cancel()
        messageJob = null
        olderJob?.cancel()
        olderJob = null
        messagesLoading = false
        loadingOlderMessages = false
    }

    fun loadMessages(silent: Boolean = false) {
        val c = client ?: return
        val s = current ?: return
        val anchor = messageHead
        val atStart = messages
        messageJob?.cancel()
        reload.onFetchStarted()
        if (!silent) messagesLoading = true
        messageJob = viewModelScope.launch {
            try {
                val (window, prepared) = withContext(Dispatchers.IO) {
                    val page = readMessageWindow(anchor, revert = s.revertMessageID) { cursor ->
                        c.messagesPage(s.id, cursor = cursor)
                    }
                    page to mergeMessageWindow(applyRevertBoundary(atStart, s.revertMessageID), page, atStart)
                }
                if (!isActive || client !== c || current?.id != s.id ||
                    current?.revertMessageID != s.revertMessageID
                ) return@launch
                recordShellCompletions(window.rows)
                // 上翻或 SSE 可能在网络请求期间改过列表，只有这时才需要在主线程重新合并。
                val rendered = if (messages === atStart) prepared else {
                    mergeMessageWindow(applyRevertBoundary(messages, s.revertMessageID), window, atStart)
                }
                // 只有「当前这一步」的 assistant 消息已经带上了思考/正文，才清掉流式内容；
                // 用消息时间 >= 流式开始时间判断，避免拿上一步的消息误清，造成卡片消失/闪动。
                // 只认「当前流式步骤」的那条 assistant 消息，避免拿上一步的消息误清/误留。
                // 和官方 merge 一致：服务端副本只是流式文本的前缀（比我们已显示的短）时，
                // 保留已经流式显示的内容，不能回退成更短的一段。
                val liveMsg = if (liveText.isEmpty() && liveReasoning.isEmpty()) null
                else rendered.liveAssistant(liveAssistantID)
                val fetchedText = liveMsg?.let { msg ->
                    msg.parts.filterIsInstance<Part.Text>().joinToString("") { it.text }
                        .ifBlank { msg.text }
                }.orEmpty()
                val fetchedReasoning = liveMsg?.let { msg ->
                    msg.parts.filterIsInstance<Part.Reasoning>().joinToString("\n\n") { it.text }
                }.orEmpty()
                val reasoningSettled = liveReasoning.isBlank() ||
                    (fetchedReasoning.isNotBlank() && fetchedReached(liveReasoning, fetchedReasoning))
                val textSettled = liveText.isBlank() ||
                    (fetchedText.isNotBlank() && fetchedReached(liveText, fetchedText))
                // 消息与流式内容放在**同一个快照**里提交：否则中间会有一帧同时存在两张卡片，
                // 下一帧流式卡片消失，看起来就是「卡片活了又死、上下间隙忽大忽小」。
                androidx.compose.runtime.snapshots.Snapshot.withMutableSnapshot {
                    if (rendered !== messages) messages = rendered
                    if (reasoningSettled) liveReasoning = ""
                    if (textSettled) liveText = ""
                }
                if (streamGap) {
                    val latestAssistant = rendered.lastOrNull { it.isAssistant }
                    val curActive = sending || (current?.id?.let { it in activeIds } == true)
                    if (!curActive || (latestAssistant?.finish != null && liveAssistantID.isBlank())) {
                        clearStreamGap()
                    } else {
                        ensureGapPoll()
                    }
                }
                autoBackgroundIfPending()
                messageHead = window.head
                if (!window.joined) {
                    olderJob?.cancel()
                    loadingOlderMessages = false
                    olderCursor = window.next
                }
                hasOlderMessages = olderCursor != null
                // 服务端没给会话存 model 时，从最后一条 assistant 消息里回填，
                // 这样标题胶囊和会话列表的模型前缀都能显示出来。
                if (current?.model == null) {
                    rendered.lastOrNull { it.isAssistant && it.model != null }?.model?.let { m ->
                        current?.let { cur ->
                            current = cur.copy(model = m)
                            sessions = sessions.map { if (it.id == cur.id) it.copy(model = m) else it }
                            openSessions = openSessions.map { if (it.id == cur.id) it.copy(model = m) else it }
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!silent) lastError = friendlyError(e.message)
            } finally {
                if (isActive) {
                    messagesLoading = false
                    messageJob = null
                    if (reload.pending) loadMessages(silent = true)
                }
            }
        }
    }

    /**
     * 服务端拉回来的整段文本是否已经追上（>=）本地流式文本。
     * 比较去掉空白后的前缀，兼容流式拼接时多出来的换行/分段。
     */
    private fun fetchedReached(live: String, fetched: String): Boolean {
        if (live.isBlank()) return true
        if (fetched.isBlank()) return false
        if (fetched.startsWith(live) || fetched.contains(live)) return true
        val l = live.filterNot { it.isWhitespace() }
        val f = fetched.filterNot { it.isWhitespace() }
        if (l.isEmpty()) return true
        return f.isNotEmpty() && (f.startsWith(l) || f.contains(l))
    }

    /** 服务端不会替客户端隐藏已回退的消息：从回退边界（含）开始全部不显示。 */
    private fun applyRevertBoundary(list: List<Msg>, boundary: String?): List<Msg> {
        if (boundary.isNullOrBlank()) return list
        val index = list.indexOfFirst { it.id == boundary }
        return if (index < 0) list else list.subList(0, index).toList()
    }

    /** 往更早翻一页（滚动到消息列表顶部时调用）。 */
    fun loadOlderMessages() {
        if (loadingOlderMessages || !hasOlderMessages) return
        val c = client ?: return
        val s = current ?: return
        val cursor = olderCursor ?: return
        loadingOlderMessages = true
        olderJob = viewModelScope.launch {
            try {
                val window = withContext(Dispatchers.IO) {
                    readMessageWindow(null, cursor) { next -> c.messagesPage(s.id, cursor = next) }
                }
                if (!isActive || client !== c || current?.id != s.id || olderCursor != cursor) return@launch
                recordShellCompletions(window.rows)
                val ids = messages.mapTo(hashSetOf()) { it.id }
                val incoming = window.rows.asReversed().filter { visibleMessage(it) && ids.add(it.id) }
                messages = incoming + messages
                olderCursor = window.next
                hasOlderMessages = olderCursor != null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastError = friendlyError(e.message)
            } finally {
                if (isActive) loadingOlderMessages = false
            }
        }
    }

    private fun appendErrorMessage(sessionID: String, message: String) {
        if (current?.id != sessionID) return
        val text = localizeError(message)
        val lastUser = messages.indexOfLast { it.isUser }
        val lastAssistant = messages.indexOfLast { it.isAssistant }
        // 错误属于“这句话”：如果已经有回复，插在回复之前；否则接在这句话后面。
        val insertAt = when {
            lastUser < 0 -> messages.size
            lastAssistant > lastUser -> lastUser + 1
            else -> messages.size
        }
        val neighbour = messages.getOrNull(insertAt)
        if (neighbour?.isError == true && neighbour.error == text) return
        val err = Msg(
            id = "err_${System.currentTimeMillis()}_${messages.size}",
            role = "error",
            created = System.currentTimeMillis(),
            error = text,
        )
        val copy = messages.toMutableList()
        copy.add(insertAt.coerceIn(0, copy.size), err)
        messages = copy
    }

    /** 本轮最终成功时，清掉过程中记录的临时错误（重试后成功就不该再显示）。 */
    private fun clearTurnErrors() {
        val lastUser = messages.indexOfLast { it.isUser }
        if (lastUser < 0) return
        messages = messages.filterIndexed { idx, m -> !(idx > lastUser && m.isError) }
    }

    fun sendPrompt(text: String, attachments: List<Attachment> = emptyList()) {
        if (text.isBlank() && attachments.isEmpty()) return
        val body = text.ifBlank { "请看这张图片" }
        deliver { id, mode -> prompt(id, body, mode, attachments) }
    }

    fun runCommand(name: String, text: String, attachments: List<Attachment> = emptyList()) {
        deliver { id, mode -> runCommand(id, name, text, mode, attachments) }
    }

    private fun isCurrent(c: OcClient, s: SessionInfo) = client === c && current?.id == s.id

    /** 普通消息和命令走同一条发送路径。切换聊天后请求仍送达原会话，回调不更新新页面。 */
    private fun deliver(send: suspend OcClient.(String, String?) -> Unit) {
        val c = client ?: return
        val s = current ?: return
        val mode = if (isActive(s.id)) sendMode else "direct"
        val queued = mode == "queue" || mode == "steer"
        lastError = null
        ensureEventsRunning()
        if (!queued) {
            sending = true
            liveText = ""
            liveReasoning = ""
            liveAssistantID = ""
            liveReasoningActive = false
        }
        viewModelScope.launch {
            try {
                if (s.revertMessageID.isNotBlank()) {
                    withContext(Dispatchers.IO) { runCatching { c.commitRevert(s.id) } }
                    if (isCurrent(c, s)) current = current?.copy(revertMessageID = "")
                }
                withContext(Dispatchers.IO) {
                    if (mode == "interrupt") {
                        c.interrupt(s.id)
                        delay(300)
                    }
                    c.send(s.id, mode.takeIf { queued })
                }
                when (mode) {
                    "queue" -> {
                        delay(300)
                        if (isCurrent(c, s)) loadInbox()
                    }
                    "steer", "interrupt" -> Unit
                    else -> {
                        delay(350)
                        if (isCurrent(c, s) && reload.onPoll(messageJob?.isActive == true)) {
                            loadMessages(silent = true)
                        }
                    }
                }
                if (client === c) refreshSessions()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!isCurrent(c, s)) return@launch
                appendErrorMessage(s.id, e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName)
                if (!queued) sending = false
            }
        }
    }

    private var inboxJob: Job? = null
    private var inboxPending = false

    /** 队列事件密集时只补读一次，旧请求不能把已撤回的内容放回队列。 */
    fun loadInbox() {
        val c = client ?: return
        val s = current ?: return
        if (inboxJob?.isActive == true) {
            inboxPending = true
            return
        }
        inboxJob = viewModelScope.launch {
            do {
                inboxPending = false
                val list = try {
                    withContext(Dispatchers.IO) { c.inbox(s.id) }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                if (!isCurrent(c, s)) return@launch
                if (list != null && !inboxPending) {
                    queue = list.filter { it.str("type") == "user" }.map {
                        Queued(
                            id = it.str("id") ?: "",
                            text = it.obj("payload")?.str("text") ?: "",
                            delivery = it.str("delivery") ?: "queue",
                        )
                    }
                    autoBackgroundIfPending()
                }
            } while (inboxPending)
        }
    }

    fun cancelQueued(id: String) = removeQueued(id, null)

    fun withdrawQueued(id: String, onDone: (String) -> Unit) = removeQueued(id, onDone)

    /** 撤回编辑与取消共用服务端删除，只有撤回才需要恢复原文。 */
    private fun removeQueued(id: String, restore: ((String) -> Unit)?) {
        val c = client ?: return
        val s = current ?: return
        val item = queue.firstOrNull { it.id == id }
        if (restore != null && item == null) return
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { c.cancelInbox(s.id, id) }
                if (client !== c) return@launch
                if (current?.id != s.id) {
                    if (restore != null && item != null) {
                        val lines = listOf(draft(s.id), item.text).filter { it.isNotBlank() }
                        saveDraft(s.id, lines.joinToString("\n"))
                    }
                    return@launch
                }
                if (inboxJob?.isActive == true) inboxPending = true
                queue = queue.filterNot { it.id == id }
                if (item != null) restore?.invoke(item.text)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (isCurrent(c, s)) lastError = friendlyError(e.message)
            }
        }
    }

    /**
     * opencode 的 revert：长按已发出的用户消息时使用。
     * files=true 连文件改动一起还原；false 只回退对话。
     */
    /**
     * 回退（暂存，不提交）：和官方 UI 一样，先把边界 stage 到服务端，消息在界面上隐藏，
     * 输入框回填这条消息；发送新消息时才 commit（永久删除），在那之前可以“撤销回退”。
     */
    fun revertTo(messageID: String, files: Boolean, text: String = "") {
        val c = client ?: return
        val s = current ?: return
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    // 正在跑的时候 stage 会失败；先停一下（官方也是 interrupt + wait）
                    runCatching { c.interrupt(s.id) }
                    c.stageRevert(s.id, messageID, files)
                }
                if (!isCurrent(c, s)) return@launch
                inboxJob?.cancel()
                queue = emptyList()
                liveText = ""
                liveReasoning = ""
                // 立即本地截断，列表里不再看到回退点之后的内容
                messages = messages.takeWhile { it.id != messageID }
                current = current?.copy(revertMessageID = messageID)
                sessions = sessions.map { if (it.id == s.id) it.copy(revertMessageID = messageID) else it }
                if (text.isNotBlank()) pendingDraft = text
                loadMessages(silent = true)
                refreshSessions()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (isCurrent(c, s)) lastError = "回退失败：" + (e.message ?: "")
            }
        }
    }

    /** 撤销回退：清掉暂存边界，消息重新出现（文件如果 stage 时还原过，也会一起恢复）。 */
    fun clearRevert() {
        val c = client ?: return
        val s = current ?: return
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { c.clearRevert(s.id) }
                if (!isCurrent(c, s)) return@launch
                current = current?.copy(revertMessageID = "")
                sessions = sessions.map { if (it.id == s.id) it.copy(revertMessageID = "") else it }
                loadMessages(silent = true)
                refreshSessions()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (isCurrent(c, s)) lastError = "撤销回退失败：" + (e.message ?: "")
            }
        }
    }

    /** 提交暂存回退：永久删除边界之后的消息。官方在发送新消息时自动做这一步。 */
    fun commitRevert() {
        val c = client ?: return
        val s = current ?: return
        if (s.revertMessageID.isBlank()) return
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { c.commitRevert(s.id) }
                if (!isCurrent(c, s)) return@launch
                current = current?.copy(revertMessageID = "")
                sessions = sessions.map { if (it.id == s.id) it.copy(revertMessageID = "") else it }
                loadMessages(silent = true)
                refreshSessions()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (isCurrent(c, s)) lastError = "提交回退失败：" + (e.message ?: "")
            }
        }
    }

    /**
     * 官方停止语义：中断当前回合，并让服务端继续发送等待中的 steer / Pending
     * （interrupt?resume=true；普通排队的下一轮消息按官方规则仍留在队列里）。
     */
    fun interrupt() {
        val c = client ?: return
        val s = current ?: return
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { c.interrupt(s.id, resume = true) }
                // 立刻对账：用户点了 Stop 就应该看到当前回合结束、Pending 被接着发上去。
                delay(120)
                if (isCurrent(c, s)) {
                    loadInbox()
                    reconcileActiveState()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (isCurrent(c, s)) lastError = friendlyError(e.message)
            }
        }
    }

    fun createSession(directory: String? = null, onCreated: ((SessionInfo) -> Unit)? = null) {
        val c = client ?: return
        viewModelScope.launch {
            try {
                val dir = expandSessionDir(directory)
                    ?: expandSessionDir(current?.directory)
                    ?: expandSessionDir(sessions.firstOrNull()?.directory)
                createSessionIn(c, dir, onCreated)
            } catch (e: Exception) {
                lastError = friendlyError(e.message)
            }
        }
    }

    /** 无项目会话：先向服务端申请持久 scratch 工作目录，再建会话（需 no_project flag）。 */
    fun createScratchSession(onCreated: ((SessionInfo) -> Unit)? = null) {
        val c = client ?: return
        viewModelScope.launch {
            try {
                val ref = withContext(Dispatchers.IO) { c.scratchLocation() }
                val dir = ref?.str("directory") ?: ref?.obj("data")?.str("directory")
                    ?: throw IllegalStateException("服务端没有返回临时目录")
                createSessionIn(c, dir, onCreated)
            } catch (e: Exception) {
                lastError = friendlyError(e.message)
            }
        }
    }

    private suspend fun createSessionIn(
        c: OcClient,
        dir: String?,
        onCreated: ((SessionInfo) -> Unit)?,
    ) {
        var s = withContext(Dispatchers.IO) { c.createSession(dir) }
        if (s != null && s.model == null) {
            val chosen = fallbackModel()
            if (chosen != null) {
                runCatching {
                    withContext(Dispatchers.IO) { c.setModel(s.id, chosen) }
                }
                val fresh = withContext(Dispatchers.IO) {
                    runCatching { c.session(s.id) }.getOrNull()
                }
                s = fresh ?: s.copy(model = chosen)
            }
        }
        if (s != null && defaultAgent.isNotBlank() && s.agent.isBlank()) {
            runCatching {
                withContext(Dispatchers.IO) { c.setAgent(s.id, defaultAgent) }
            }
            s = s.copy(agent = defaultAgent)
        }
        refreshSessions()
        if (s != null) {
            openSession(s)
            onCreated?.invoke(s)
        }
    }

    /** 新建会话对话框里浏览目录用，不影响「文件」页签的状态。 */
    suspend fun browseDirs(path: String?): Pair<String, List<FsEntry>> {
        val c = client ?: return "" to emptyList()
        return withContext(Dispatchers.IO) { c.listDir(absoluteFsPath(path) ?: "") }
    }

    /** 并发为文件条目补充体积和修改时间（HEAD fs.read，不传内容）；目录保持原样。 */
    suspend fun fillFsStats(entries: List<FsEntry>, dir: String): List<FsEntry> {
        val c = client ?: return entries
        val files = entries.filter { !it.isDir }
        if (files.isEmpty()) return entries
        return withContext(Dispatchers.IO) {
            val updated = java.util.concurrent.ConcurrentHashMap<String, FsEntry>()
            kotlinx.coroutines.coroutineScope {
                val limit = kotlinx.coroutines.sync.Semaphore(6)
                files.forEach { entry ->
                    launch {
                        limit.withPermit {
                            val stat = runCatching { c.statFile(joinPath(dir, entry.path)) }.getOrNull()
                            if (stat != null) {
                                updated[entry.path] = entry.copy(size = stat.size, mtime = stat.mtime)
                            }
                        }
                    }
                }
            }
            entries.map { updated[it.path] ?: it }
        }
    }

    /** 在指定目录下新建文件夹（走服务端的 shell，随后让对话框自己刷新）。 */
    fun createFolder(parent: String, name: String, onDone: () -> Unit) {
        val c = client ?: return
        val base = expandUserPath(parent) ?: parent
        val target = base.trimEnd('/') + "/" + name.trim().trim('/')
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    c.runShell("mkdir -p -- " + shellQuote(target), base)
                }
                fsListCache.clear()
                delay(400)
                onDone()
            } catch (e: Exception) {
                lastError = friendlyError(e.message)
            }
        }
    }

    private fun shellQuote(s: String) = "'" + s.replace("'", "'\\''") + "'"

    /** 重命名文件或文件夹（和新建文件夹一样走服务端 shell）。 */
    fun renamePath(path: String, newName: String, onDone: () -> Unit) {
        val c = client ?: return
        val clean = newName.trim().trim('/')
        if (clean.isEmpty()) return
        val oldAbs = expandUserPath(path) ?: path
        val parent = oldAbs.trimEnd('/').substringBeforeLast('/').ifBlank { "/" }
        val newAbs = parent.trimEnd('/') + "/" + clean
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    c.runShell(
                        "mv -- " + shellQuote(oldAbs) + " " + shellQuote(newAbs),
                        parent,
                    )
                }
                fsListCache.clear()
                delay(400)
                onDone()
            } catch (e: Exception) {
                lastError = friendlyError(e.message)
            }
        }
    }

    /** 导出会话转录；失败返回 null 并记到 lastError。 */
    suspend fun exportSession(id: String): String? {
        val c = client ?: return null
        return try {
            withContext(Dispatchers.IO) { c.exportSession(id) }
        } catch (e: Exception) {
            lastError = friendlyError(e.message)
            null
        }
    }

    /** 导入会话转录；成功后刷新列表并打开新会话。 */
    suspend fun importSession(jsonText: String): SessionInfo? {
        val c = client ?: return null
        return try {
            val transfer = kotlinx.serialization.json.Json.parseToJsonElement(jsonText) as? JsonObject
                ?: return null
            val imported = withContext(Dispatchers.IO) { c.importSession(transfer) }
            if (imported != null) {
                refreshSessions()
                openSession(imported)
            }
            imported
        } catch (e: Exception) {
            lastError = friendlyError(e.message)
            null
        }
    }

    /** 分叉会话：完整复制历史到新会话并打开它。 */
    fun forkSession(id: String) {
        val c = client ?: return
        viewModelScope.launch {
            try {
                val forked = withContext(Dispatchers.IO) { c.forkSession(id) }
                if (forked != null) {
                    refreshSessions()
                    openSession(forked)
                }
            } catch (e: Exception) {
                lastError = friendlyError(e.message)
            }
        }
    }

    fun renameSession(id: String, title: String) {
        val c = client ?: return
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { c.renameSession(id, title) }
                refreshSessions()
            } catch (e: Exception) {
                lastError = friendlyError(e.message)
            }
        }
    }

    fun moveSession(id: String, directory: String) {
        val c = client ?: return
        val dir = directory.trim()
        if (dir.isBlank()) return
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { c.moveSession(id, dir) }
                refreshSessions()
            } catch (e: Exception) {
                lastError = friendlyError(e.message)
            }
        }
    }

    fun archiveSession(id: String, archived: Boolean) {
        val c = client ?: return
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { c.archiveSession(id, archived) }
                refreshSessions()
            } catch (e: Exception) {
                lastError = friendlyError(e.message)
            }
        }
    }

    fun deleteSession(id: String) {
        val c = client ?: return
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { c.deleteSession(id) }
                openSessions = openSessions.filterNot { it.id == id }
                persistOpenSessions()
                if (current?.id == id) closeSession()
                refreshSessions()
            } catch (e: Exception) {
                lastError = friendlyError(e.message)
            }
        }
    }

    fun setModel(model: ModelRef) {
        val c = client ?: return
        val s = current ?: return
        viewModelScope.launch {
            try {
                // 官方行为：切模型前先提交暂存回退，避免旧消息留下来
                var base = s
                if (s.revertMessageID.isNotBlank()) {
                    withContext(Dispatchers.IO) { runCatching { c.commitRevert(s.id) } }
                    base = s.copy(revertMessageID = "")
                }
                withContext(Dispatchers.IO) { c.setModel(s.id, model) }
                current = base.copy(model = model)
                rememberRecentModel(model)
                refreshSessions()
            } catch (e: Exception) {
                lastError = friendlyError(e.message)
            }
        }
    }

    fun setAgent(agent: String) {
        val c = client ?: return
        val s = current ?: return
        viewModelScope.launch {
            try {
                var base = s
                if (s.revertMessageID.isNotBlank()) {
                    withContext(Dispatchers.IO) { runCatching { c.commitRevert(s.id) } }
                    base = s.copy(revertMessageID = "")
                }
                withContext(Dispatchers.IO) { c.setAgent(s.id, agent) }
                current = base.copy(agent = agent)
                refreshSessions()
            } catch (e: Exception) {
                lastError = friendlyError(e.message)
            }
        }
    }

    /**
     * 模型/模式的唯一入口：聊天和设置都走这里，避免两个页面各改各的。
     * 有会话就改会话（服务端 + 本地状态），没有会话就记成新会话默认。
     */
    fun chooseModel(ref: ModelRef) {
        if (current != null) setModel(ref) else rememberRecentModel(ref)
    }

    fun chooseAgent(agent: String) {
        if (current != null) {
            setAgent(agent)
        } else {
            defaultAgent = agent
            prefs.edit().putString("default_agent", agent).apply()
        }
    }

    // =========================================================================
    // 事件流
    // =========================================================================

    private fun startEvents() {
        eventJob?.cancel()
        lastEventAt = System.currentTimeMillis()
        eventJob = viewModelScope.launch {
            var backoff = 1000L
            while (connected) {
                val c = client ?: break
                val before = System.currentTimeMillis()
                try {
                    c.events { lastEventAt = System.currentTimeMillis() }
                        .produceIn(this)
                        .consumeChatEvents { event, combined ->
                            if (client === c) {
                                if (connectionError != null) connectionError = null
                                handleEvent(event, combined)
                            }
                        }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                }
                if (!connected) break
                // 断流期间可能漏了增量：恢复后走整页同步，不让半截流式文本混进中间。
                armStreamGap()
                // 正常断流（服务端 30s 一次连接上限之类）从 1s 重试；
                // 如果连接刚建立就断，才退避，避免空转。
                if (System.currentTimeMillis() - before > 20_000) backoff = 1000L
                delay(backoff)
                backoff = (backoff * 2).coerceAtMost(10_000)
                refreshSessions()
            }
        }
    }

    private fun ensureEventsRunning() {
        if (!connected || !appVisible) return
        if (eventJob?.isActive != true) startEvents()
    }

    /** 回到前台：补保活、补一次同步；SSE 如果半开或间隔太久就立刻重连并整页补齐。 */
    fun onForeground(returning: Boolean = false) {
        val wasVisible = appVisible
        appVisible = true
        val now = System.currentTimeMillis()
        val streamAlive = eventJob?.isActive == true && lastEventAt > 0 && now - lastEventAt <= 20_000L
        val hadGap = if (returning || !wasVisible) !streamAlive else false
        backgroundedAt = 0L
        ensureKeepAlive()
        if (hadGap) armStreamGap()
        refreshOnResume()
        if (connected) {
            val stale = eventJob?.isActive != true || now - lastEventAt > 20_000L
            if (hadGap || stale) {
                if (eventJob?.isActive == true) eventJob?.cancel()
                eventJob = null
                startEvents()
            } else {
                ensureEventsRunning()
            }
        }
    }

    /** 退到后台：有回合在跑就保持 SSE；空闲时暂停，回来再重连并同步。 */
    fun onBackground() {
        appVisible = false
        backgroundedAt = System.currentTimeMillis()
        gapPollJob?.cancel()
        gapPollJob = null
        maybePauseEvents()
    }

    private fun maybePauseEvents() {
        if (appVisible) return
        if (sending || activeIds.isNotEmpty()) return
        if (eventJob?.isActive == true) {
            eventJob?.cancel()
            eventJob = null
        }
    }

    private fun armStreamGap() {
        if (!connected) return
        streamGap = true
        ensureGapPoll()
    }

    private fun clearStreamGap() {
        if (!streamGap && gapPollJob == null) return
        streamGap = false
        gapPollJob?.cancel()
        gapPollJob = null
    }

    /**
     * 断流后整页同步可能仍在运行中：如果当前会话还在生成，就以 1.2s 的节奏补页，
     * 直到 step/execution 结束事件把缺口封上。定额期间增量事件不直接拼进流式文本，
     * 避免出现「前半截丢了、后半截从中间开始」的错位。
     */
    private fun ensureGapPoll() {
        if (!streamGap || !connected) return
        if (gapPollJob?.isActive == true) return
        gapPollJob = viewModelScope.launch {
            while (streamGap && connected &&
                (sending || (current?.id?.let { it in activeIds } == true))
            ) {
                delay(1200)
                if (streamGap && current != null && reload.onPoll(messageJob?.isActive == true)) {
                    loadMessages(silent = true)
                }
            }
            gapPollJob = null
        }
    }

    /**
     * 把还在流式的思考放进「当前步骤」的消息 part 里（空 reasoning 就替换，没有就放最前），
     * 让卡片从第一帧起就在正确位置（shell 前面、同一行），而不是掉到最底部的流式区。
     */
    fun displayMessage(msg: Msg, frozenReasoning: String? = null): Msg {
        if (!msg.isAssistant || liveAssistantID.isBlank() || msg.id != liveAssistantID) return msg
        val reasoning = frozenReasoning ?: liveReasoning
        if (reasoning.isBlank()) return msg
        val index = msg.parts.indexOfFirst { it is Part.Reasoning }
        if (index < 0) return msg.copy(parts = listOf(Part.Reasoning(reasoning)) + msg.parts)
        val existing = msg.parts[index] as Part.Reasoning
        if (existing.text.isNotBlank() && (existing.text.length >= reasoning.length ||
            !reasoning.startsWith(existing.text) || msg.parts.count { it is Part.Reasoning } != 1)
        ) return msg
        val parts = msg.parts.toMutableList()
        parts[index] = Part.Reasoning(reasoning)
        return msg.copy(parts = parts)
    }

    // 新步骤还没有落盘时，未命中也要复用。只有消息窗口或步骤变化才需要重新查找。
    private val persistedLiveAssistant by derivedStateOf { messages.liveAssistant(liveAssistantID) }

    fun liveTextRemainder(text: String): String {
        if (text.isBlank()) return ""
        val msg = persistedLiveAssistant ?: return text
        return remainingText(text, msg)
    }

    /** 新的 assistant 消息开始：清掉上一步残留的流式内容，卡片不会重复上一行 */
    private fun resetLiveIfNewStep(assistantMessageID: String?) {
        val id = assistantMessageID ?: return
        if (id.isBlank() || id == liveAssistantID) return
        liveAssistantID = id
        liveReasoning = ""
        liveText = ""
    }

    private fun handleEvent(event: JsonObject, combinedDelta: String?) {
        val rawType = event.str("type") ?: return
        if (rawType == "__error") {
            updateNetworkState("正在重连…")
            return
        }
        // 新版服务端会给 durable 事件带聚合版本后缀，如 session.text.ended.1；
        // 统一去掉末尾的 .<数字>，避免只认旧名字导致整段事件被忽略。
        val type = eventName(rawType)
        // job 进度事件（带聚合后缀的已在上面剥掉）：直接更新列表，避免频繁全量拉取。
        if (type == "experimental.job.updated") {
            val info = (event.obj("data") ?: event.obj("properties"))?.obj("info") ?: event.obj("info")
            if (info != null) {
                mergeJob(info)
            } else {
                loadJobs(jobsSessionID)
            }
            return
        }
        // 桌面 TUI、工作树、实验空间与移动端无关：显式忽略，而不是漏进 session.* 兜底刷新。
        if (type.startsWith("tui.") || type.startsWith("experimental.") ||
            type.startsWith("worktree.") || type.startsWith("workspace.") ||
            type == "lsp.updated" || type == "global.disposed" || type == "location.shutdown"
        ) {
            return
        }
        val data = event.obj("data") ?: event.obj("properties") ?: JsonObject(emptyMap())
        var sessionID = data.str("sessionID")
        if (sessionID == null) {
            sessionID = data.obj("info")?.str("sessionID") ?: data.str("id")
        }

        // 会话媒体索引发生变化：面板正在看同一个会话就刷新。
        if (type.startsWith("session.asset.")) {
            val sid = data.str("sessionID") ?: sessionID ?: current?.id ?: return
            if (sessionAssetsFor == sid) loadSessionAssets(sid, force = true)
            return
        }

        if (type == "server.connected") {
            clearNotice()
            updateNetworkState(null)
            refreshSessions()
            loadPermissions()
            loadInbox()
            loadGoal()
            // 重连后补一次消息：断流期间可能漏掉了 delta/工具事件。
            if (current != null && reload.onPoll(messageJob?.isActive == true)) loadMessages(silent = true)
            // 断流期间可能漏掉了「本轮结束」：按服务端的真实运行状态对账，
            // 否则界面会一直停在「运行中 / 同步中」。
            reconcileActiveState()
            return
        }

        // /goal 插件在每次写入时广播：状态、轮次、完成/暂停原因都在 data.goal 里。
        if (type == "rpc.opencode.goal.changed") {
            val sid = data.str("sessionID") ?: return
            if (current?.id == sid) {
                goal = data.obj("goal")?.let { parseGoal(it) }
            }
            return
        }

        // 回退的暂存/撤销/提交：刷新会话里的 revert 边界，消息列表由 loadMessages 过滤。
        if (type == "session.revert.staged" || type == "session.revert.cleared" ||
            type == "session.revert.committed"
        ) {
            val sid = data.str("sessionID") ?: return
            if (current?.id == sid) {
                refreshSessions()
                if (type != "session.revert.staged") loadMessages(silent = true)
            }
            if (sessionAssetsFor == sid) loadSessionAssets(sid, force = true)
            return
        }

        if (type.startsWith("permission.") || type == "session.permissions") {
            loadPermissions()
            return
        }

        if (type.startsWith("session.inbox.")) {
            loadInbox()
            return
        }

        if (type.startsWith("form.")) {
            sessionID?.let { loadForms(it) }
            current?.id?.takeIf { it != sessionID }?.let { loadForms(it) }
            return
        }

        if (type == "model.updated" || type == "provider.updated" || type == "config.updated" ||
            type == "agent.updated" || type == "command.updated"
        ) {
            // 模型/供应商/配置变了：和 Web 版一样立刻刷新模型、Agent、命令列表
            scheduleMetaReload()
            return
        }

        if (type == "session.updated" || type == "session.created" || type == "session.deleted" ||
            type == "session.renamed" || type == "session.moved" ||
            type == "session.archived" || type == "session.unarchived" ||
            type == "session.forked" || type == "session.metadata.updated" ||
            type == "session.model.selected" || type == "session.agent.selected"
        ) {
            refreshSessions()
            return
        }

        // 2.5 的消息事件：part 完成后刷新一次，和 Web 端保持一致
        if (type == "message.updated" || type == "message.part.updated" ||
            type == "message.part.removed" || type == "message.removed"
        ) {
            val owner = data.str("sessionID") ?: data.obj("info")?.str("sessionID")
                ?: data.obj("part")?.str("sessionID")
            if (owner == null || owner == current?.id) scheduleReload()
            return
        }

        // 后台 shell 的增删退出直接反映到悬浮胶囊
        if (type.startsWith("shell.") ||
            type == "session.shell.started" || type == "session.shell.ended"
        ) {
            refreshShells()
            return
        }

        // 终端会话增删
        if (type.startsWith("pty.") || type.startsWith("persistent-pty.")) {
            if (ptyOverviewActive) loadAllPtys() else loadPtys()
            return
        }

        // Provider / 凭据变化
        if (type == "integration.updated" || type == "credential.updated" ||
            type == "credential.switched"
        ) {
            loadIntegrations()
            return
        }

        // 插件、技能、MCP、安装状态变化：刷新元数据
        if (type == "installation.updated" || type == "plugin.updated" ||
            type == "skill.updated" || type.startsWith("mcp.")
        ) {
            scheduleMetaReload()
            return
        }

        if (type == "project.updated" || type == "session.instructions.updated") {
            refreshSessions()
            scheduleMetaReload()
            return
        }

        // 文件系统变化：只在文件页确实打开时，防抖刷新当前目录
        if (type == "filesystem.changed") {
            pathLookup.invalidate()
            scheduleFsReload()
            return
        }

        // 本地 runtime 的部分事件没有 sessionID；只有一个当前会话时按当前会话处理。
        val sid = sessionID ?: current?.id ?: return

        if (current?.id != sid) {
            // 其他会话只更新运行状态，不触碰当前聊天的流式内容和消息。
            when (type) {
                "session.execution.started" -> noteActiveEvent(sid, true)
                "session.execution.succeeded", "session.execution.interrupted",
                "session.execution.failed", "session.idle", "session.error" -> noteActiveEvent(sid, false)
                "session.status" -> when (data.obj("status")?.str("type")) {
                    "busy" -> noteActiveEvent(sid, true)
                    "idle" -> noteActiveEvent(sid, false)
                }
            }
            return
        }

        when (type) {
            // 官方前端直接拿用户消息事件落一行：发送后立刻可见，不用等下一次整页刷新。
            "session.user.message", "session.prompted" -> {
                val pid = data.str("messageID") ?: ""
                val text = data.str("text") ?: ""
                if (pid.isNotBlank() && messages.none { it.id == pid }) {
                    val created = data.obj("time")?.long("created")
                        ?.takeIf { it > 0 } ?: System.currentTimeMillis()
                    messages = messages + Msg(id = pid, role = "user", created = created, text = text)
                }
            }
            "session.text.started" -> {
                resetLiveIfNewStep(data.str("assistantMessageID"))
                if (liveText.isNotEmpty() && !liveText.endsWith("\n")) liveText += "\n"
            }
            "session.text.delta" -> {
                if (!streamGap) liveText += combinedDelta ?: data.str("delta") ?: ""
            }
            "session.text.ended" -> {
                data.str("text")?.let { full ->
                    if (liveText.length < full.length) liveText = full
                }
                scheduleReload()
            }
            "session.reasoning.started" -> {
                resetLiveIfNewStep(data.str("assistantMessageID"))
                liveReasoningActive = true
                if (liveReasoning.isNotEmpty()) liveReasoning += "\n\n"
                // 卡片出现的时机跟着事件走，不攒到下一次节流刷新
                scheduleReload(immediate = true)
            }
            "session.reasoning.delta" -> {
                if (!streamGap) liveReasoning += combinedDelta ?: data.str("delta") ?: ""
            }
            "session.reasoning.ended" -> {
                data.str("text")?.let { full ->
                    if (liveReasoning.length < full.length) liveReasoning = full
                }
                // 思考已经结束：不再需要空白占位卡（等 shell 时不会再多出一张空思考）
                liveReasoningActive = false
                scheduleReload()
            }
            "session.execution.started" -> {
                sending = true
                noteActiveEvent(sid, true)
                statusLine = "正在思考…"
            }
            "session.step.started" -> {
                sending = true
                noteActiveEvent(sid, true)
                resetLiveIfNewStep(data.str("assistantMessageID"))
                val n = data.str("ordinal") ?: data.str("step") ?: data.str("index")
                statusLine = if (n.isNullOrBlank()) "思考中…" else "第 $n 步"
                scheduleReload(immediate = true)
            }
            "session.step.ended" -> {
                sending = true
                clearStreamGap()
                scheduleReload(immediate = true)
            }
            "session.step.streamed" -> {
                sending = true
                scheduleReload()
            }
            // 2.5 起 session.idle 已废弃，运行状态走 session.status（idle/busy/retry）。
            "session.status" -> {
                when (data.obj("status")?.str("type")) {
                    "idle" -> {
                        sending = false
                        liveReasoningActive = false
                        noteActiveEvent(sid, false)
                        clearStreamGap()
                        statusLine = ""
                        updateNetworkState(null)
                        clearTurnErrors()
                        scheduleReload(terminal = true)
                        refreshSessions()
                    }
                    "busy" -> {
                        sending = true
                        noteActiveEvent(sid, true)
                    }
                    "retry" -> scheduleReload(immediate = true)
                }
            }
            "session.tool.input.started" -> {
                statusLine = "准备工具 ${data.str("name") ?: ""}"
                scheduleReload(immediate = true)
            }
            "session.tool.input.ended", "session.tool.called", "session.tool.progress" -> {
                statusLine = "执行工具 ${data.str("name") ?: ""}"
                scheduleReload(immediate = true)
            }
            "session.tool.success", "session.tool.failed" -> {
                scheduleReload()
            }
            "session.execution.failed" -> {
                sending = false
                liveReasoningActive = false
                noteActiveEvent(sid, false)
                clearStreamGap()
                statusLine = ""
                val msg = errorDetail(data.obj("error"))
                    .ifBlank { data.str("message") ?: "" }
                    .ifBlank { "服务器错误（无详情）" }
                appendErrorMessage(sid, msg)
                scheduleReload(terminal = true)
                refreshSessions()
                maybePauseEvents()
            }
            "session.retry.scheduled" -> scheduleReload(immediate = true)
            "session.step.failed" -> {
                clearStreamGap()
                appendErrorMessage(
                    sid,
                    errorDetail(data.obj("error")).ifBlank { "步骤失败" },
                )
                scheduleReload(immediate = true)
            }
            "session.compaction.failed" -> scheduleReload(immediate = true)
            // 压缩事件不占用「思考中」状态行，避免跨会话残留；结果由消息里的压缩产物卡片展示。
            "session.compaction.started" -> Unit
            "session.compaction.ended" -> scheduleReload(immediate = true)
            "session.execution.succeeded",
            "session.execution.interrupted", "session.idle" -> {
                sending = false
                liveReasoningActive = false
                noteActiveEvent(sid, false)
                clearStreamGap()
                statusLine = ""
                // 本轮结束：临时的重试/网络状态一起收起
                updateNetworkState(null)
                if (type == "session.execution.succeeded" ||
                    (type == "session.idle" && data.str("outcome") != "failed")) {
                    clearTurnErrors()
                }
                scheduleReload(terminal = true)
                refreshSessions()
                // 服务端有时先发 idle、后落盘：稍后再补拉一次，最后一条消息不会丢
                val idleClient = client
                viewModelScope.launch {
                    delay(800)
                    if (client === idleClient && current?.id == sid) scheduleReload(immediate = true)
                }
            }
            "session.error" -> {
                sending = false
                liveReasoningActive = false
                noteActiveEvent(sid, false)
                clearStreamGap()
                val msg = listOf(
                    data.str("message"),
                    data.obj("error")?.str("message"),
                    data.obj("error")?.str("type"),
                    data.obj("info")?.obj("error")?.str("message"),
                    data.obj("info")?.obj("error")?.str("type"),
                ).firstOrNull { !it.isNullOrBlank() } ?: "服务器错误（无详情）"
                appendErrorMessage(sid, msg)
                scheduleReload(terminal = true)
            }
            "session.message.content.updated", "session.message" -> scheduleReload()
            "session.usage.recorded", "session.usage.updated" -> {
                scheduleReload()
                if (cacheTarget?.id == sid) invalidateContextUsage(sid)
            }
            else -> {
                // 兼容本地 runtime 的其它 session.* 事件名：宁可多拉一次最新一页，
                // 也不要因为不认识事件名而一直停在第一条消息。
                if (type.startsWith("session.")) scheduleReload()
            }
        }
    }

    /** 元数据（模型/Agent/命令）刷新节流：一连串 config 事件只拉一次。 */
    private var metaReloadJob: Job? = null

    private fun scheduleMetaReload() {
        if (metaReloadJob?.isActive == true) return
        metaReloadJob = viewModelScope.launch {
            delay(300)
            loadMeta(current?.directory)
        }
    }

    /** 文件页的目录刷新：防抖，且只在用户还停在同一个目录时执行。 */
    private var fsReloadJob: Job? = null

    private fun scheduleFsReload() {
        val dir = fsDir
        if (dir.isBlank()) return
        fsReloadJob?.cancel()
        fsReloadJob = viewModelScope.launch {
            delay(300)
            if (fsDir == dir) loadDir(dir)
        }
    }

    private fun scheduleReload(immediate: Boolean = false, terminal: Boolean = false) {
        val now = android.os.SystemClock.uptimeMillis()
        val due = reload.schedule(now, immediate, terminal) ?: return
        reloadJob?.cancel()
        reloadJob = viewModelScope.launch {
            delay(due - android.os.SystemClock.uptimeMillis())
            if (reload.onDeadline(messageJob?.isActive == true)) loadMessages(silent = true)
        }
    }

    // =========================================================================
    // 权限 / 表单
    // =========================================================================

    fun loadPermissions() {
        val c = client ?: return
        viewModelScope.launch {
            try {
                permissions = withContext(Dispatchers.IO) { c.permissions() }
            } catch (_: Exception) {
            }
        }
    }

    fun replyPermission(req: PermissionReq, decision: String) {
        val c = client ?: return
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { c.replyPermission(req.sessionID, req.id, decision) }
                permissions = permissions.filterNot { it.id == req.id }
            } catch (e: Exception) {
                lastError = friendlyError(e.message)
            }
        }
    }

    fun loadForms(sessionID: String) {
        val c = client ?: return
        viewModelScope.launch {
            try {
                val list = withContext(Dispatchers.IO) { c.forms(sessionID) }
                forms = forms.filterNot { it.sessionID == sessionID } + list
            } catch (_: Exception) {
            }
        }
    }

    fun replyForm(form: FormInfo, answer: kotlinx.serialization.json.JsonElement) {
        val c = client ?: return
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { c.replyForm(form.sessionID, form.id, answer) }
                forms = forms.filterNot { it.id == form.id }
            } catch (e: Exception) {
                lastError = friendlyError(e.message)
            }
        }
    }

    fun dismissForm(formID: String) {
        forms = forms.filterNot { it.id == formID }
    }

    /** 表单取消：通知服务端取消并带上原因（官方 session.form.cancel）。 */
    fun cancelForm(form: FormInfo, message: String? = null) {
        val c = client ?: return
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { c.cancelForm(form.sessionID, form.id, message) }
                forms = forms.filterNot { it.id == form.id }
            } catch (e: Exception) {
                lastError = friendlyError(e.message)
            }
        }
    }

    // =========================================================================
    // 会话资产 / 服务端管理
    // =========================================================================

    fun openSessionAssets(sessionID: String) {
        val sameSwitch = sessionAssetsFor != sessionID
        sessionAssetsFor = sessionID
        sessionAssetsFilter = "all"
        sessionAssetsCursors.clear()
        sessionAssetsCanNewer = false
        if (sameSwitch) {
            sessionAssets = emptyList()
            sessionAssetsCounts = emptyMap()
            sessionAssetsNext = null
            sessionAssetsError = null
        }
        loadSessionAssetsPage(sessionID, cursor = null, force = true, clear = true)
    }

    /** 事件刷新 / 重试：保留当前分类，回到第一页（与官方 reset 一致）。 */
    fun loadSessionAssets(sessionID: String, force: Boolean = false) {
        sessionAssetsCursors.clear()
        sessionAssetsCanNewer = false
        loadSessionAssetsPage(sessionID, cursor = null, force = force, clear = true)
    }

    fun setSessionAssetsFilter(sessionID: String, filter: String) {
        if (sessionAssetsFor == sessionID && sessionAssetsFilter == filter) return
        sessionAssetsFor = sessionID
        sessionAssetsFilter = filter
        sessionAssetsCursors.clear()
        sessionAssetsCanNewer = false
        loadSessionAssetsPage(sessionID, cursor = null, force = true, clear = true)
    }

    fun nextSessionAssetsPage(sessionID: String) {
        val next = sessionAssetsNext ?: return
        if (sessionAssetsCursors.size >= 64) sessionAssetsCursors.removeFirst()
        sessionAssetsCursors.addLast(next)
        sessionAssetsCanNewer = sessionAssetsCursors.isNotEmpty()
        loadSessionAssetsPage(sessionID, cursor = next, force = true, clear = true)
    }

    fun prevSessionAssetsPage(sessionID: String) {
        if (sessionAssetsCursors.isEmpty()) return
        sessionAssetsCursors.removeLast()
        sessionAssetsCanNewer = sessionAssetsCursors.isNotEmpty()
        loadSessionAssetsPage(sessionID, cursor = sessionAssetsCursors.lastOrNull(), force = true, clear = true)
    }

    fun retrySessionAssets(sessionID: String) {
        loadSessionAssetsPage(sessionID, cursor = sessionAssetsCursor, force = true, clear = true)
    }

    private fun loadSessionAssetsPage(sessionID: String, cursor: String?, force: Boolean, clear: Boolean) {
        val c = client ?: return
        var reset = clear
        if (sessionAssetsFor != sessionID) {
            sessionAssetsFor = sessionID
            sessionAssetsFilter = "all"
            sessionAssetsCursors.clear()
            sessionAssetsCanNewer = false
            sessionAssetsCounts = emptyMap()
            sessionAssetsNext = null
            reset = true
        }
        if (!force && sessionAssetsCursor == cursor && !sessionAssetsLoading &&
            sessionAssetsError == null && sessionAssets.isNotEmpty()
        ) return
        sessionAssetsCursor = cursor
        val filter = sessionAssetsFilter
        val gen = ++sessionAssetsGen
        sessionAssetsJob?.cancel()
        sessionAssetsLoading = true
        sessionAssetsError = null
        if (reset) sessionAssets = emptyList()
        sessionAssetsJob = viewModelScope.launch {
            try {
                val page = withContext(Dispatchers.IO) {
                    c.sessionAssets(
                        sessionID,
                        types = if (filter == "all") emptyList() else listOf(filter),
                        order = "desc",
                        counts = true,
                        distinct = true,
                        limit = 24,
                        cursor = cursor,
                    )
                }
                if (sessionAssetsGen == gen) {
                    sessionAssets = page.assets
                    sessionAssetsCounts = page.counts
                    sessionAssetsNext = page.next
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (sessionAssetsGen == gen) {
                    sessionAssets = emptyList()
                    sessionAssetsNext = null
                    sessionAssetsError = sessionAssetsErrorText(e)
                }
            } finally {
                if (sessionAssetsGen == gen) sessionAssetsLoading = false
            }
        }
    }

    private fun sessionAssetsErrorText(e: Throwable): String {
        val raw = e.message.orEmpty()
        if ((e as? ApiException)?.code == 503 || raw.contains("HTTP 503")) {
            return if (raw.contains("Session assets are off", ignoreCase = true)) {
                "服务端未开启会话媒体（session_asset）"
            } else {
                "会话媒体暂不可用（503）"
            }
        }
        return friendlyError(raw)
    }

    /** 会话资产路径解析：file://、~、绝对路径，以及相对会话目录的路径。 */
    private fun resolveAssetPath(raw: String?, baseDir: String): String? {
        val path = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val resolved = when {
            path.startsWith("file://", ignoreCase = true) -> {
                val decoded = runCatching {
                    java.net.URLDecoder.decode(path.substring(7), "UTF-8")
                }.getOrDefault(path.substring(7))
                normPath(decoded)
            }
            path.startsWith("~") -> expandUserPath(path)
            isAbsolutePath(path) -> normPath(path)
            baseDir.isNotBlank() -> joinPath(baseDir, path)
            else -> resolvePath(path)
        }
        return resolved?.let(::collapseFsPath)
    }

    /** 读会话资产字节：blob → 路径 → 旧消息内联 data: URI，任一步成功即返回。 */
    suspend fun sessionAssetBytes(
        asset: SessionAsset,
        baseDir: String = "",
        sessionID: String = "",
    ): ByteArray? {
        val c = client ?: return null
        if (!asset.blobID.isNullOrBlank()) {
            withContext(Dispatchers.IO) {
                runCatching { c.blobContent(asset.blobID).bytes }.getOrNull()
            }?.let { return it }
        }
        val resolved = resolveAssetPath(asset.path, baseDir)
        if (resolved != null) {
            withContext(Dispatchers.IO) {
                runCatching { c.readFileRaw(resolved).bytes }.getOrNull()
            }?.let { return it }
        }
        if (sessionID.isNotBlank() && asset.messageID.isNotBlank()) {
            return withContext(Dispatchers.IO) {
                try {
                    inlineAssetBytes(c, sessionID, asset.messageID, asset.key, asset.name, asset.mime)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
            }
        }
        return null
    }

    private data class InlineFileCandidate(val uri: String, val name: String, val mime: String)

    /**
     * 旧消息（media_blob 开启前写入）的资产索引只有 key/messageID，没有 blobID/path。
     * 取单条消息原文，从其中的 data: URI 按 sha256 key（其次文件名+MIME）匹配出字节。
     */
    private suspend fun inlineAssetBytes(
        c: OcClient,
        sessionID: String,
        messageID: String,
        assetKey: String,
        assetName: String,
        mime: String,
    ): ByteArray? {
        val msg = withContext(Dispatchers.IO) { c.sessionMessageJson(sessionID, messageID) } ?: return null
        val candidates = mutableListOf<InlineFileCandidate>()
        fun collect(node: JsonElement?) {
            when (node) {
                is JsonObject -> {
                    val type = node.str("type")
                    val uri = node.str("uri")
                    if (type == "file" && uri != null && uri.startsWith("data:")) {
                        candidates += InlineFileCandidate(
                            uri = uri,
                            name = node.str("name").orEmpty(),
                            mime = node.str("mime").orEmpty(),
                        )
                    }
                    node.values.forEach(::collect)
                }
                is JsonArray -> node.forEach(::collect)
                else -> Unit
            }
        }
        collect(msg)
        if (candidates.isEmpty()) return null
        val wantedName = assetName.substringAfterLast('/').substringAfterLast('\\')
        val preferred = candidates.filter { f ->
            val base = f.name.substringAfterLast('/').substringAfterLast('\\')
            (wantedName.isNotBlank() && base == wantedName) ||
                (mime.isNotBlank() && f.mime == mime)
        }.ifEmpty { candidates }
        val expectedHash = assetKey.removePrefix("sha256:").lowercase()
            .takeIf { assetKey.startsWith("sha256:") && it.length == 64 }
        return withContext(Dispatchers.Default) {
            var fallback: ByteArray? = null
            var single: ByteArray? = null
            for (f in preferred) {
                val bytes = decodeBase64DataUri(f.uri) ?: continue
                if (preferred.size == 1) single = bytes
                if (expectedHash != null && sha256Hex(bytes) == expectedHash) {
                    return@withContext bytes
                }
                if (fallback == null) {
                    val base = f.name.substringAfterLast('/').substringAfterLast('\\')
                    if (wantedName.isNotBlank() && base == wantedName &&
                        (mime.isBlank() || f.mime == mime || f.mime.isBlank())) {
                        fallback = bytes
                    }
                }
            }
            fallback ?: single
        }
    }

    private fun decodeBase64DataUri(uri: String): ByteArray? {
        if (!uri.startsWith("data:")) return null
        val comma = uri.indexOf(',')
        if (comma < 0) return null
        val meta = uri.substring(5, comma)
        if (!meta.contains(";base64", ignoreCase = true)) return null
        return runCatching {
            android.util.Base64.decode(uri.substring(comma + 1), android.util.Base64.DEFAULT)
        }.getOrNull()
    }

    private fun sha256Hex(bytes: ByteArray): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(bytes)
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            val v = b.toInt() and 0xff
            sb.append("0123456789abcdef"[v ushr 4])
            sb.append("0123456789abcdef"[v and 0x0f])
        }
        return sb.toString()
    }

    fun loadMcpServers() {
        val c = client ?: return
        mcpLoading = true
        mcpError = null
        viewModelScope.launch {
            try {
                mcpServers = withContext(Dispatchers.IO) { c.mcpServers(current?.directory) }
            } catch (e: Exception) {
                mcpError = friendlyError(e.message)
            } finally {
                mcpLoading = false
            }
        }
    }

    fun mcpAction(name: String, action: String, onDone: () -> Unit = {}) {
        val c = client ?: return
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    when (action) {
                        "connect" -> c.mcpConnect(name, current?.directory)
                        "disconnect" -> c.mcpDisconnect(name, current?.directory)
                        "remove" -> c.mcpRemove(name, current?.directory)
                    }
                }
                loadMcpServers()
                onDone()
            } catch (e: Exception) {
                mcpError = friendlyError(e.message)
            }
        }
    }

    fun addMcpServer(name: String, configJson: String, onDone: () -> Unit = {}) {
        val c = client ?: return
        viewModelScope.launch {
            try {
                val config = kotlinx.serialization.json.Json.parseToJsonElement(configJson.trim()) as? JsonObject
                    ?: throw IllegalArgumentException("配置必须是 JSON 对象")
                withContext(Dispatchers.IO) { c.mcpAdd(name.trim(), config, current?.directory) }
                loadMcpServers()
                onDone()
            } catch (e: Exception) {
                mcpError = friendlyError(e.message)
            }
        }
    }

    fun loadPlugins() {
        val c = client ?: return
        pluginsLoading = true
        pluginsMessage = null
        viewModelScope.launch {
            try {
                plugins = withContext(Dispatchers.IO) { c.plugins(current?.directory) }
            } catch (e: Exception) {
                pluginsMessage = friendlyError(e.message)
            } finally {
                pluginsLoading = false
            }
        }
    }

    fun checkPlugins() {
        val c = client ?: return
        pluginsLoading = true
        pluginsMessage = "正在检查更新…"
        viewModelScope.launch {
            try {
                plugins = withContext(Dispatchers.IO) { c.pluginCheck(current?.directory) }
                pluginsMessage = "检查完成"
            } catch (e: Exception) {
                pluginsMessage = friendlyError(e.message)
            } finally {
                pluginsLoading = false
            }
        }
    }

    fun updatePlugins(targets: List<String>) {
        val c = client ?: return
        if (targets.isEmpty()) return
        pluginsLoading = true
        pluginsMessage = "正在更新…"
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { c.pluginUpdate(targets, current?.directory) }
                plugins = withContext(Dispatchers.IO) { c.plugins(current?.directory) }
                pluginsMessage = "更新完成"
            } catch (e: Exception) {
                pluginsMessage = friendlyError(e.message)
            } finally {
                pluginsLoading = false
            }
        }
    }

    fun loadSkills() {
        val c = client ?: return
        skillsLoading = true
        viewModelScope.launch {
            try {
                skills = withContext(Dispatchers.IO) { c.skills(current?.directory) }
            } catch (e: Exception) {
                lastError = friendlyError(e.message)
            } finally {
                skillsLoading = false
            }
        }
    }

    suspend fun loadSkillFile(skillID: String, path: String): String? {
        val c = client ?: return null
        return withContext(Dispatchers.IO) {
            runCatching { decodeText(c.skillFile(skillID, path, current?.directory).bytes) }.getOrNull()
        }
    }

    fun loadSavedPermissions() {
        val c = client ?: return
        savedPermissionsLoading = true
        savedPermissionsError = null
        viewModelScope.launch {
            try {
                savedPermissions = withContext(Dispatchers.IO) {
                    c.savedPermissions(directory = current?.directory)
                }
            } catch (e: Exception) {
                savedPermissionsError = friendlyError(e.message)
            } finally {
                savedPermissionsLoading = false
            }
        }
    }

    fun removeSavedPermission(id: String) {
        val c = client ?: return
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { c.removeSavedPermission(id) }
                savedPermissions = savedPermissions.filterNot { it.str("id") == id }
            } catch (e: Exception) {
                savedPermissionsError = friendlyError(e.message)
            }
        }
    }

    fun updateSavedPermission(id: String, action: String, resource: String) {
        val c = client ?: return
        viewModelScope.launch {
            try {
                val fresh = withContext(Dispatchers.IO) {
                    c.updateSavedPermission(id, action.takeIf { it.isNotBlank() }, resource.takeIf { it.isNotBlank() })
                }
                if (fresh != null) {
                    savedPermissions = savedPermissions.map { if (it.str("id") == id) fresh else it }
                } else {
                    loadSavedPermissions()
                }
            } catch (e: Exception) {
                savedPermissionsError = friendlyError(e.message)
            }
        }
    }

    // =========================================================================
    // 后台任务 / 自动化
    // =========================================================================

    fun loadJobs(sessionID: String? = current?.id) {
        val c = client ?: return
        jobsSessionID = sessionID
        val gen = ++jobsRequestGen
        jobsLoading = true
        jobsError = null
        viewModelScope.launch {
            try {
                val fresh = withContext(Dispatchers.IO) { c.jobs(sessionID = sessionID) }
                if (gen == jobsRequestGen) {
                    jobs = fresh
                    jobsLoaded = true
                }
            } catch (e: Exception) {
                if (gen == jobsRequestGen) jobsError = friendlyError(e.message)
            } finally {
                if (gen == jobsRequestGen) jobsLoading = false
            }
        }
    }

    fun cancelJob(id: String) {
        val c = client ?: return
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { c.cancelJob(id) }
                // 本地先标记，事件/轮询随后再补最终状态
                jobs = jobs.map { job ->
                    if (job.str("id") == id) {
                        JsonObject(job + ("status" to JsonPrimitive("cancelled")))
                    } else job
                }
            } catch (e: Exception) {
                jobsError = friendlyError(e.message)
            }
        }
    }

    private fun mergeJob(info: JsonObject) {
        val id = info.str("id") ?: return
        val index = jobs.indexOfFirst { it.str("id") == id }
        jobs = if (index >= 0) {
            jobs.toMutableList().also { it[index] = info }
        } else {
            jobs + info
        }
    }

    fun loadAutomations(directory: String? = current?.directory) {
        val c = client ?: return
        automationsLoading = true
        automationsError = null
        viewModelScope.launch {
            try {
                automations = withContext(Dispatchers.IO) {
                    c.automations(directory = directory)
                }
            } catch (e: Exception) {
                automationsError = friendlyError(e.message)
            } finally {
                automationsLoading = false
            }
        }
    }

    fun clearAutomationsError() {
        automationsError = null
    }

    fun createAutomation(
        name: String,
        trigger: JsonObject,
        action: JsonObject,
        expires: String? = null,
        timeout: String? = null,
        onDone: () -> Unit = {},
    ) {
        val c = client ?: return
        val sessionID = current?.id
        val directory = current?.directory?.takeIf { it.isNotBlank() }
        automationsLoading = true
        automationsError = null
        viewModelScope.launch {
            try {
                val payload = buildJsonObject {
                    put("name", JsonPrimitive(name.trim()))
                    put("trigger", trigger)
                    put("action", action)
                    if (!sessionID.isNullOrBlank()) put("sessionID", JsonPrimitive(sessionID))
                    if (!directory.isNullOrBlank()) put("directory", JsonPrimitive(directory))
                    if (!expires.isNullOrBlank()) put("expires", JsonPrimitive(expires.trim()))
                    if (!timeout.isNullOrBlank()) put("timeout", JsonPrimitive(timeout.trim()))
                }
                withContext(Dispatchers.IO) {
                    c.createAutomation(payload)
                    c.automations(directory = directory)
                }.let { fresh -> automations = fresh }
                onDone()
            } catch (e: Exception) {
                automationsError = friendlyError(e.message)
            } finally {
                automationsLoading = false
            }
        }
    }

    fun automationAction(id: String, action: String) {
        val c = client ?: return
        automationsLoading = true
        automationsError = null
        val directory = current?.directory
        viewModelScope.launch {
            try {
                automations = withContext(Dispatchers.IO) {
                    when (action) {
                        "pause" -> c.pauseAutomation(id)
                        "resume" -> c.resumeAutomation(id)
                        "run" -> c.runAutomation(id)
                        "delete" -> c.deleteAutomation(id)
                        "get" -> c.automation(id)
                    }
                    c.automations(directory = directory)
                }
            } catch (e: Exception) {
                automationsError = friendlyError(e.message)
            } finally {
                automationsLoading = false
            }
        }
    }

    // =========================================================================
    // 模型 / Agent
    // =========================================================================

    fun loadMeta(directory: String? = null) {
        val c = client ?: return
        // 和 Web 版同一口径：模型/Agent/命令都按当前工作目录解析（项目级配置会多出模型）
        val dir = directory ?: current?.directory
        viewModelScope.launch {
            try {
                val a = withContext(Dispatchers.IO) { c.agents(dir) }
                agents = a.filter { it.str("mode") != "subagent" && !it.bool("hidden") }
            } catch (e: Exception) {
                Log.w("AppModel", "loadMeta agents failed", e)
            }
            try {
                val m = withContext(Dispatchers.IO) { c.models(dir) }
                contextLimits = m.mapNotNull { item ->
                    val id = item.str("id") ?: return@mapNotNull null
                    val limit = item.obj("limit")?.long("context") ?: 0L
                    if (limit > 0) id to limit else null
                }.toMap()
                modelGroupById = m.mapNotNull { item ->
                    val id = item.str("id") ?: return@mapNotNull null
                    val provider = item.str("providerID") ?: ""
                    val cost = (item["cost"] as? kotlinx.serialization.json.JsonArray)
                        ?.firstOrNull() as? kotlinx.serialization.json.JsonObject
                    val free = (cost?.dbl("input") ?: 0.0) == 0.0 &&
                        (cost?.dbl("output") ?: 0.0) == 0.0
                    val group = when {
                        provider == "opencode-go" -> 1
                        provider == "opencode" && free -> 0
                        provider == "opencode" -> 2
                        else -> 3
                    }
                    "$provider/$id" to group
                }.toMap()
                models = m.filter {
                    val enabled = (it["enabled"] as? JsonPrimitive)?.booleanOrNull
                    val status = it.str("status")
                    // 和 Web 版一致：beta/alpha 也显示（只是标记），只排除被禁用或已下架的
                    (enabled != false) && status != "deprecated"
                }
            } catch (e: Exception) {
                Log.w("AppModel", "loadMeta models failed", e)
                if (models.isEmpty()) Toast.makeText(getApplication(), "读取模型失败：${e.message ?: e.javaClass.simpleName}", Toast.LENGTH_SHORT).show()
            }
            try {
                serverDefaultModel = withContext(Dispatchers.IO) { c.defaultModel(dir) }
            } catch (e: Exception) {
                Log.w("AppModel", "loadMeta defaultModel failed", e)
            }
            try {
                val cmds = withContext(Dispatchers.IO) {
                    val local = if (dir.isNullOrBlank()) emptyList() else {
                        runCatching { c.commands(dir) }.getOrDefault(emptyList())
                    }
                    val global = runCatching { c.commands() }.getOrDefault(emptyList())
                    (local + global).distinctBy { it.name }
                }
                commands = cmds
            } catch (e: Exception) {
                Log.w("AppModel", "loadMeta commands failed", e)
            }
        }
    }

    fun compactSession() {
        val c = client ?: return
        val s = current ?: return
        val sid = s.id
        viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.IO) { c.compact(sid) }
                if (current?.id != sid) return@launch
                // 压缩进度/完成不再弹顶部状态卡，结果由消息里的压缩产物卡片展示。
                loadMessages(silent = true)
                if (result.status == "failed") {
                    showNotice("压缩失败：${result.error ?: "未知错误"}", autoClearMs = 0)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (current?.id != sid) return@launch
                lastError = friendlyError(e.message)
                showNotice("压缩失败：${e.message ?: "未知错误"}", autoClearMs = 0)
            }
        }
    }

    private var lastBackgroundAt = 0L

    /** 当前助手消息里是否还有正在运行的 shell（等价原版 Ctrl+B 的阻塞工作）。 */
    fun hasRunningShell(): Boolean =
        messages.lastOrNull { it.isAssistant }?.parts?.any {
            it is Part.Tool && it.name.lowercase() in setOf("shell", "bash", "sh") && it.status == "running"
        } == true

    /** 原版 Ctrl+B：把当前阻塞的 shell 移到后台观察。 */
    fun backgroundCurrent() {
        val c = client ?: return
        val s = current ?: return
        lastBackgroundAt = System.currentTimeMillis()
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { c.background(s.id) }
                refreshShells()
                scheduleReload(immediate = true)
            } catch (e: Exception) {
                lastError = friendlyError(e.message)
            }
        }
    }

    /** 有 Pending 等待时，自动把正在跑的 shell 移到后台，让队列能继续。 */
    fun autoBackgroundIfPending() {
        if (queue.isEmpty() || !hasRunningShell()) return
        if (System.currentTimeMillis() - lastBackgroundAt < 2500) return
        backgroundCurrent()
    }

    fun reloadConfig() {
        val c = client ?: return
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { c.reloadConfig() }
                loadMeta(current?.directory)
                refreshSessions()
            } catch (e: Exception) {
                lastError = friendlyError(e.message)
            }
        }
    }

    // =========================================================================
    // 缓存看板
    // =========================================================================

    fun refreshCache() {
        val c = client ?: return
        if (cacheLoading) return
        cacheLoading = true
        cacheError = null
        viewModelScope.launch {
            try {
                val list = withContext(Dispatchers.IO) { c.sessionList() }
                    .sortedByDescending { it.updated }
                    .take(20)
                val out = mutableListOf<SessionCache>()
                // 并发 4 个，避免把服务端和手机网络打死
                for (chunk in list.chunked(4)) {
                    val rows = chunk.map { s ->
                        async(Dispatchers.IO) {
                            try {
                                SessionCache(s, stepsOf(c.messages(s.id)), s.tokens)
                            } catch (_: Exception) {
                                null
                            }
                        }
                    }.awaitAll().filterNotNull()
                    out += rows
                }
                caches = out.sortedByDescending { it.session.updated }
                cacheFetchedAt = System.currentTimeMillis()
            } catch (e: Exception) {
                cacheError = e.message
            } finally {
                cacheLoading = false
            }
        }
    }

    fun cacheFor(sessionID: String): SessionCache? = caches.firstOrNull { it.session.id == sessionID }

    fun isActive(sessionID: String): Boolean = sessionID in activeIds

    // =========================================================================
    // 文件
    // =========================================================================

    fun overrideFsRoot(path: String?) {
        // 胶囊里是相对名字（home、androc…）时补到服务端 HOME，不能当成绝对根。
        val raw = normPath(path.orEmpty()).trimEnd('/')
        val base = homeDir.trimEnd('/').takeIf { it.isNotBlank() }
        val resolved = if (raw.isBlank() || isAbsolutePath(raw) || base.isNullOrBlank()) raw
        else joinPath(base, raw)
        val next = resolved.trimEnd('/').takeIf { it.isNotBlank() }
        if (next != fsRootOverride) {
            fsRootOverride = next
            fsRoot = fsBase()
            // La raiz cambio (p. ej. una version anterior usaba rootfs):
            // invalida el listado para que FilesScreen vuelva a cargar.
            fsDir = ""
            fsEntries = emptyList()
            fsError = null
        }
    }

    /**
     * HOME del servidor opencode (el "~" real), sin barra final.
     * Sale de GET /api/location al conectar.
     */
    fun homePath(): String = homeDir.trimEnd('/')

    /** Raiz canonica de proyectos dentro del HOME: "<home>/workspace". */
    fun sessionRoot(): String {
        val h = homePath()
        return if (h.isNotBlank()) "$h/workspace" else ""
    }

    /**
     * Expande las dos rutas especiales del selector de sesiones:
     * - "~" / "~/..." -> HOME del servidor;
     * - "/" -> HOME/workspace (un proyecto en la raiz Android es lo que hacia
     *   que el selector quedara inservible).
     */
    fun expandSessionDir(raw: String?): String? {
        val s = raw?.trim().orEmpty()
        if (s.isBlank()) return null
        val home = homePath()
        if (home.isBlank()) return normPath(s)
        return normPath(
            when {
                s == "~" || s == "~/" -> home
                s.startsWith("~/") -> home + s.drop(1)
                s == "/" -> sessionRoot().ifBlank { home }
                else -> s
            },
        )
    }

    /** Solo expande "~"; deja "/" y las rutas absolutas tal cual. */
    fun expandUserPath(raw: String?): String? {
        val s = raw?.trim().orEmpty()
        if (s.isBlank()) return null
        val home = homePath()
        if (home.isBlank()) return normPath(s)
        return normPath(
            when {
                s == "~" || s == "~/" -> home
                s.startsWith("~/") -> home + s.drop(1)
                else -> s
            },
        )
    }

    /**
     * 把任意路径变成服务端能直接用的绝对路径。
     *
     * 工具/正文里经常是 `src/main.kt` 这种**不以斜杠开头**的相对路径；
     * 直接交给 `/api/fs/read` 会被服务端按它自己的工作目录解析，轻则 404，
     * 重则打开错文件。这里统一补：当前会话目录 → HOME → 文件页根。
     */
    fun resolvePath(raw: String?): String? {
        val s = raw?.trim().orEmpty()
        if (s.isBlank()) return null
        val expanded = expandUserPath(s) ?: return null
        if (isAbsolutePath(expanded)) return expanded
        val base = current?.directory?.takeIf { it.isNotBlank() }
            ?: homeDir.takeIf { it.isNotBlank() }
            ?: fsRootOverride
        return if (base.isNullOrBlank()) expanded else joinPath(base, expanded)
    }

    /** "/" del explorador de archivos: override del host o la raiz real. */
    fun fsBase(): String =
        fsRootOverride?.trimEnd('/')?.takeIf { it.isNotBlank() }
            ?: homeDir.trimEnd('/').takeIf { it.isNotBlank() }
            ?: "/"

    /** "~" del explorador: HOME real del servidor. */
    fun fsHome(): String = homePath()

    private fun absoluteFsPath(raw: String?): String? {
        val p = expandUserPath(raw)?.let(::normPath) ?: return null
        return if (isAbsolutePath(p)) p else joinPath(fsBase(), p)
    }

    /**
     * 解析 Home 胶囊使用的目录：
     * - 本机 Android：就是 App 的 home；
     * - 远程 Linux：$HOME；
     * - 远程 Windows：%USERPROFILE%，并转成 C:/Users/...。
     * 用一次临时 shell 探测写到项目里的探针文件，再经 /api/fs/read 读回。
     */
    fun ensureFilesHome() {
        if (filesHome.isNotBlank() || filesHomeTried) return
        filesHomeTried = true
        if (homeDir.startsWith("/data/data/")) {
            filesHome = homeDir
            return
        }
        val c = client ?: return
        val cwd = homeDir.ifBlank { null }
        val probe = ".androc-home-probe"
        val probePath = if (cwd.isNullOrBlank()) probe else cwd.trimEnd('/') + "/" + probe
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    c.runShell(
                        "echo %USERPROFILE% > $probe\n" +
                            "printf '%s' \"\${HOME:-\$USERPROFILE}\" > $probe",
                        cwd,
                    )
                }
                delay(900)
                val raw = withContext(Dispatchers.IO) { c.readFileRaw(probePath) }
                val text = raw.bytes.toString(Charsets.UTF_8)
                    .lineSequence().lastOrNull { it.isNotBlank() }?.trim().orEmpty()
                withContext(Dispatchers.IO) { c.runShell("rm -f $probe", cwd) }
                val home = normalizeServerHome(
                    if (text.isBlank() || text.startsWith("%")) homeDir else text,
                )
                filesHome = home
            } catch (e: Exception) {
                filesHome = normalizeServerHome(homeDir)
            }
        }
    }

    private fun normalizeServerHome(raw: String): String {
        var p = raw.trim().trim('"')
        if (p.isBlank()) return ""
        Regex("^/mnt/([A-Za-z])/").find(p)?.let { m ->
            p = m.groupValues[1].uppercase() + ":/" + p.removePrefix(m.value)
        }
        Regex("^/([A-Za-z])/").find(p)?.let { m ->
            p = m.groupValues[1].uppercase() + ":/" + p.removePrefix(m.value)
        }
        return p.replace('\\', '/').trimEnd('/')
    }

    fun ensureDrives() {
        if (fsDrives.isNotEmpty()) return
        val c = client ?: return
        val home = homeDir
        if (!Regex("^[A-Za-z]:").containsMatchIn(home)) return
        viewModelScope.launch {
            // 并发探测，单个盘 1.2s 超时；慢盘不会拖住整个列表。
            val found = withContext(Dispatchers.IO) {
                kotlinx.coroutines.coroutineScope {
                    ('C'..'Z').map { letter ->
                        async {
                            val root = "$letter:/"
                            withTimeoutOrNull(1200) {
                                runCatching { c.listDir(root); root }.getOrNull()
                            }
                        }
                    }.awaitAll().filterNotNull().sorted()
                }
            }
            if (found.isNotEmpty()) fsDrives = found
        }
    }

    fun loadDir(path: String?) {
        fsStatJob?.cancel()
        // 虚拟「此电脑」：不请求服务端，直接把探测到的盘符当目录列表。
        if (path == DRIVES_PATH) {
            fsDir = DRIVES_PATH
            fsError = null
            fsLoading = false
            val drives = fsDrives.ifEmpty {
                buildSet {
                    Regex("^[A-Za-z]:").find(homeDir)?.value?.let { add("$it/") }
                    sessions.forEach { s ->
                        Regex("^[A-Za-z]:").find(s.directory)?.value?.let { add("$it/") }
                    }
                }.sorted()
            }
            fsEntries = drives.map { FsEntry(it, "directory") }
            return
        }
        val c = client ?: return
        // 远程服务器上，本机 App 的私有路径/根一律无效。
        if (!isLocalServer()) {
            if (fsRootOverride?.startsWith("/data/data/") == true) fsRootOverride = null
            if (homeDir.startsWith("/data/data/")) homeDir = ""
        }
        var requested = absoluteFsPath(path)
        // 用服务端 HOME 判断路径风格，HOME 未知时不拦截。
        val home = homeDir
        if (requested != null && home.isNotBlank()) {
            val homeWin = Regex("^[A-Za-z]:").containsMatchIn(home)
            val pathWin = Regex("^[A-Za-z]:").containsMatchIn(requested)
            if (homeWin != pathWin) requested = null
        }
        // 本地 App 的私有路径不能发给远程服务端。
        if (!isLocalServer() && requested != null && requested.startsWith("/data/data/")) {
            requested = null
        }
        var target = requested ?: fsRootOverride?.let(::normPath)
        val cacheKey = target?.takeIf { it.isNotBlank() }?.let(::fsCacheKey)
        val cached = cacheKey?.let { fsListCache[it] }
            ?.takeIf { System.currentTimeMillis() - it.at in 0..30_000L }
        if (cached != null) {
            fsRoot = fsBase()
            fsDir = cached.dir
            current?.let { fsDirBySession[it.id] = fsDir }
            fsEntries = cached.entries
            fsError = null
        }
        val seq = ++fsLoadSeq
        fsLoading = true
        if (cached == null) fsError = null
        viewModelScope.launch {
            try {
                val (dir, entries) = withContext(Dispatchers.IO) { c.listDir(target) }
                if (seq != fsLoadSeq) return@launch
                fsRoot = fsBase()
                val resolvedDir = normPath(dir.ifBlank { target.orEmpty() }).trimEnd('/').ifBlank { "/" }
                fsDir = resolvedDir
                current?.let { fsDirBySession[it.id] = fsDir }
                val listed = entries.sortedWith(compareByDescending<FsEntry> { it.isDir }.thenBy { it.name.lowercase() })
                fsEntries = listed
                val dirKey = fsCacheKey(resolvedDir)
                fsListCache[dirKey] = FsListCache(resolvedDir, listed, System.currentTimeMillis())
                // 元数据在列表显示后再补，避免每个文件一次 HEAD 把目录打开拖慢
                fsStatJob = launch {
                    val enriched = fillFsStats(listed, resolvedDir)
                    if (seq == fsLoadSeq) {
                        fsEntries = enriched
                        fsListCache[dirKey] = FsListCache(resolvedDir, enriched, System.currentTimeMillis())
                    }
                }
            } catch (e: Exception) {
                if (seq == fsLoadSeq) {
                    // 跨系统/失效路径：404 时回到服务端根目录，用户不用先点胶囊。
                    if (e.message?.contains("404") == true) {
                        // 失效的 root/HOME：清掉再按服务端根目录重试一次。
                        if (target != null) {
                            fsRootOverride = null
                            homeDir = ""
                            loadDir(null)
                            return@launch
                        }
                    }
                    if (cached == null) {
                        fsError = e.message
                        fsEntries = emptyList()
                    }
                }
            } finally {
                if (seq == fsLoadSeq) fsLoading = false
            }
        }
    }

    /** 文件页 / 聊天文件引用 / Markdown 文件链接统一走这里。 */
    fun openFile(path: String) {
        val filePath = resolvePath(path)
        if (filePath.isNullOrBlank()) {
            // 没解析出路径也必须进入加载/错误态，不能留下“未选择要预览的内容”的空白页。
            openPreview(
                PreviewTarget(
                    title = path.substringAfterLast('/').ifBlank { path.ifBlank { "文件" } },
                    subtitle = path,
                    path = path,
                    baseDir = "",
                ),
            )
            return
        }
        openPreview(
            PreviewTarget(
                title = filePath.substringAfterLast('/').ifBlank { filePath },
                subtitle = filePath.substringBeforeLast('/', ""),
                path = filePath,
                baseDir = filePath.substringBeforeLast('/', ""),
            ),
        )
    }

    /** 打开已下载的本地文件：直接预览本地副本（APK 读本地清单，图片/文本等直接读本地字节）。 */
    fun openLocalFile(path: String) {
        val file = java.io.File(path)
        openPreview(
            PreviewTarget(
                title = file.name.ifBlank { "文件" },
                subtitle = "本地下载",
                localPath = file.absolutePath,
            ),
        )
    }

    /**
     * 会话媒体面板点击任意资产：blobID 优先读 /api/experimental/blob/:id/content，
     * 失败或无 blob 时回退服务端路径，路径也没有但带文本的资产直接展示文本。
     * 与 openFile 共用同一套加载与预览状态。
     */
    fun openSessionAsset(session: SessionInfo, asset: SessionAsset) {
        val resolvedPath = resolveAssetPath(asset.path, session.directory)
        val textSummary = asset.text
            ?.lineSequence()
            ?.map { it.trim() }
            ?.firstOrNull { it.isNotEmpty() }
            ?.take(60)
        val fallbackTitle = listOfNotNull(
            textSummary,
            asset.name.takeIf { it.isNotBlank() },
            asset.mime.takeIf { it.isNotBlank() },
            asset.type.takeIf { it.isNotBlank() },
        ).firstOrNull() ?: "会话媒体"
        val title = asset.name.ifBlank { fallbackTitle }
        val subtitle = listOfNotNull(
            session.shortTitle,
            asset.source.takeIf { it.isNotBlank() }?.let { "来源 $it" },
            asset.type.takeIf { it.isNotBlank() },
        ).joinToString(" · ")
        openPreview(
            PreviewTarget(
                title = title,
                subtitle = subtitle,
                path = resolvedPath,
                blobID = asset.blobID,
                mimeHint = asset.mime,
                sizeHint = asset.bytes ?: 0L,
                kindHint = asset.type,
                textHint = asset.text,
                sessionID = session.id,
                messageID = asset.messageID,
                assetKey = asset.key,
                assetName = asset.name,
                baseDir = session.directory,
            ),
        )
    }

    fun retryOpenPreview() {
        openPreviewTarget?.let(::openPreview)
    }

    private fun openPreview(target: PreviewTarget) {
        val c = client
        val seq = ++previewSeq
        previewJob?.cancel()
        openPreviewTarget = target
        openFileTitle = target.title
        openFileSubtitle = target.subtitle
        openFileError = null
        openFileText = ""
        openFileImage = null
        openFileBinary = false
        openFileMarkdown = false
        openFileMime = target.mimeHint
        openFileMediaUri = null
        openFileMediaKind = null
        openFileKind = ""
        openFileBytesSize = target.sizeHint
        openFileSpecial = null
        openFileLoading = true
        previewJob = viewModelScope.launch {
            try {
                val localFile = target.localPath?.takeIf { it.isNotBlank() }?.let { java.io.File(it) }
                if (c == null && localFile == null) throw IllegalStateException("尚未连接服务器")
                // APK 不走整文件读取：只按 Range 读 ZIP 尾部和 AndroidManifest.xml 显示信息页，
                // 只有用户点下载时才真正下载完整 APK。
                val earlyExt = previewExt(target, target.mimeHint)
                if (earlyExt == "apk" && (localFile != null || !target.blobID.isNullOrBlank() || !target.path.isNullOrBlank())) {
                    val info = withContext(Dispatchers.IO) {
                        if (localFile != null) RemoteApkInspector.inspectLocal(localFile)
                        else loadApkInfoOnly(c!!, target)
                    }
                    if (seq != previewSeq) return@launch
                    openFileMime = "application/vnd.android.package-archive"
                    openFileBytesSize = info.sizeBytes
                    openFileSpecial = SpecialPreview.Apk(info)
                    openFileKind = "apk"
                    return@launch
                }
                var mime = target.mimeHint.trim()
                var bytes: ByteArray? = null
                var blobError: String? = null
                var pathError: String? = null
                var inlineError: String? = null
                if (localFile != null) {
                    try {
                        bytes = withContext(Dispatchers.IO) { localFile.readBytes() }
                        if (mime.isBlank()) mime = mimeOfExt(previewExt(target, ""))
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        pathError = friendlyError(e.message)
                    }
                }
                if (bytes == null && !target.blobID.isNullOrBlank()) {
                    try {
                        val oc = c ?: throw IllegalStateException("尚未连接服务器")
                        val f = withContext(Dispatchers.IO) { oc.blobContent(target.blobID) }
                        bytes = f.bytes
                        if (mime.isBlank()) mime = f.mime
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        blobError = friendlyError(e.message)
                    }
                }
                if (bytes == null && !target.path.isNullOrBlank()) {
                    try {
                        val oc = c ?: throw IllegalStateException("尚未连接服务器")
                        val f = withContext(Dispatchers.IO) { oc.readFileRaw(target.path) }
                        bytes = f.bytes
                        if (mime.isBlank()) mime = f.mime
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        pathError = friendlyError(e.message)
                    }
                }
                // 旧消息（media_blob 开启前写入）资产索引只有 key/messageID：从消息原文的 data: URI 提取。
                if (bytes == null && !target.sessionID.isNullOrBlank() && !target.messageID.isNullOrBlank()) {
                    try {
                        val oc = c ?: throw IllegalStateException("尚未连接服务器")
                        val inline = inlineAssetBytes(
                            c = oc,
                            sessionID = target.sessionID,
                            messageID = target.messageID,
                            assetKey = target.assetKey,
                            assetName = target.assetName,
                            mime = target.mimeHint,
                        )
                        if (inline != null) bytes = inline
                        else inlineError = "消息原文中未找到对应内联内容"
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        inlineError = friendlyError(e.message)
                    }
                }
                if (bytes == null) {
                    val hint = target.textHint
                    if (!hint.isNullOrBlank()) {
                        bytes = hint.toByteArray(Charsets.UTF_8)
                        if (mime.isBlank()) mime = "text/plain"
                    }
                }
                val data = bytes ?: run {
                    val detail = listOfNotNull(
                        blobError?.let { "blob：$it" },
                        pathError?.let { "路径：$it" },
                        inlineError?.takeIf { !target.blobID.isNullOrBlank() || !target.path.isNullOrBlank() || target.messageID != null }
                            ?.let { "消息：$it" },
                    ).distinct().joinToString("；")
                    throw IllegalStateException(detail.ifBlank { "该资产没有可读取的内容" })
                }
                if (seq != previewSeq) return@launch
                val lower = previewExt(target, mime)
                val effectiveMime = mime.ifBlank { mimeOfExt(lower) }
                openFileMime = effectiveMime
                openFileBytesSize = data.size.toLong()
                val mediaKind = when {
                    target.kindHint.equals("video", ignoreCase = true) ||
                        effectiveMime.startsWith("video/") || lower in VIDEO_EXTS -> "video"
                    target.kindHint.equals("audio", ignoreCase = true) ||
                        effectiveMime.startsWith("audio/") || lower in AUDIO_EXTS -> "audio"
                    else -> null
                }
                val sourceKey = target.path ?: target.title
                when {
                    mediaKind != null -> {
                        val uri = withContext(Dispatchers.IO) {
                            writeMediaCache(sourceKey, data, lower.ifBlank { "bin" })
                        }
                        if (uri != null) {
                            openFileMediaKind = mediaKind
                            openFileMediaUri = uri
                            openFileKind = mediaKind
                        } else {
                            openFileBinary = true
                            openFileKind = "binary"
                            openFileText = "无法准备${if (mediaKind == "video") "视频" else "音频"}预览（${data.size / 1024} KB）"
                        }
                    }
                    lower == "svg" || effectiveMime == "image/svg+xml" -> {
                        openFileSpecial = SpecialPreview.Html(
                            withContext(Dispatchers.Default) { decodeText(data) },
                            svg = true,
                        )
                        openFileKind = "image"
                    }
                    lower == "pdf" || effectiveMime == "application/pdf" -> {
                        val f = withContext(Dispatchers.IO) { writeMediaCache(sourceKey, data, "pdf") }
                        if (f != null) {
                            openFileSpecial = SpecialPreview.Pdf(java.io.File(f.path))
                            openFileKind = "pdf"
                        } else {
                            openFileBinary = true
                            openFileKind = "binary"
                            openFileText = "PDF 预览准备失败（${data.size / 1024} KB）"
                        }
                    }
                    lower in APK_EXTS -> {
                        throw IllegalStateException("APK 应通过分段读取获取元信息")
                    }
                    lower in ARCHIVE_EXTS -> {
                        openFileSpecial = withContext(Dispatchers.Default) {
                            buildArchivePreview(lower, data)
                        }
                        openFileKind = "archive"
                    }
                    lower in FONT_EXTS -> {
                        val f = withContext(Dispatchers.IO) { writeMediaCache(sourceKey, data, lower) }
                        if (f != null) {
                            openFileSpecial = SpecialPreview.Font(java.io.File(f.path))
                            openFileKind = "font"
                        }
                    }
                    lower in HTML_EXTS || effectiveMime == "text/html" -> {
                        openFileSpecial = SpecialPreview.Html(
                            withContext(Dispatchers.Default) { decodeText(data).take(300_000) },
                            svg = false,
                        )
                        openFileKind = "html"
                    }
                    lower == "json" -> {
                        val raw = withContext(Dispatchers.Default) { decodeText(data) }
                        val pretty = withContext(Dispatchers.Default) {
                            runCatching {
                                val el = kotlinx.serialization.json.Json
                                    .parseToJsonElement(raw)
                                kotlinx.serialization.json.Json { prettyPrint = true }
                                    .encodeToString(kotlinx.serialization.json.JsonElement.serializer(), el)
                            }.getOrNull()
                        }
                        if (pretty != null) {
                            openFileText = pretty.take(400_000)
                        } else {
                            openFileText = raw.take(400_000)
                        }
                        openFileKind = "text"
                    }
                    effectiveMime.startsWith("image/") || lower in IMAGE_EXTS ||
                        target.kindHint.equals("image", ignoreCase = true) -> {
                        val bmp = withContext(Dispatchers.Default) { decodeBitmapCapped(data, 4096) }
                        if (bmp != null) {
                            openFileImage = bmp
                            openFileKind = "image"
                        } else {
                            openFileBinary = true
                            openFileKind = "binary"
                            openFileText = "图片无法解码（${data.size / 1024} KB）"
                        }
                    }
                    looksBinary(data) -> {
                        openFileSpecial = SpecialPreview.Hex(hexDump(data))
                        openFileKind = "binary"
                    }
                    else -> {
                        val text = withContext(Dispatchers.Default) { decodeText(data) }
                        openFileMarkdown = lower in setOf("md", "markdown", "mdx") ||
                            effectiveMime == "text/markdown" || effectiveMime == "text/x-markdown"
                        openFileKind = if (openFileMarkdown) "markdown" else "text"
                        openFileText = if (text.length > 400_000) {
                            text.take(400_000) + "\n\n…（文件过大，已截断）"
                        } else {
                            text
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (seq == previewSeq) {
                    openFileError = friendlyError(e.message)
                }
            } finally {
                if (seq == previewSeq) openFileLoading = false
            }
        }
    }

    /** 预览扩展名：先看路径/标题后缀，再用 MIME 推断（无路径的会话 blob 只能靠 MIME）。 */
    private fun previewExt(target: PreviewTarget, mime: String): String {
        fun fromName(name: String): String? {
            val base = name.substringAfterLast('/').substringAfterLast('\\')
            val dot = base.lastIndexOf('.')
            if (dot <= 0 || dot == base.lastIndex) return null
            val ext = base.substring(dot + 1).lowercase()
            return ext.takeIf { it.length in 1..8 && it.all(Char::isLetterOrDigit) }
        }
        fromName(target.path.orEmpty())?.let { return it }
        fromName(target.assetName)?.let { return it }
        fromName(target.title)?.let { return it }
        val m = mime.substringBefore(';').trim().lowercase()
        return when {
            m == "image/jpeg" -> "jpg"
            m == "image/svg+xml" -> "svg"
            m == "image/png" -> "png"
            m == "image/gif" -> "gif"
            m == "image/webp" -> "webp"
            m == "image/bmp" -> "bmp"
            m == "image/heic" || m == "image/heif" -> "heic"
            m == "video/mp4" -> "mp4"
            m == "video/webm" -> "webm"
            m == "video/quicktime" -> "mov"
            m == "video/x-matroska" -> "mkv"
            m == "audio/mpeg" -> "mp3"
            m == "audio/wav" || m == "audio/x-wav" -> "wav"
            m == "audio/mp4" || m == "audio/m4a" -> "m4a"
            m == "audio/aac" -> "aac"
            m == "audio/ogg" -> "ogg"
            m == "audio/flac" -> "flac"
            m == "application/pdf" -> "pdf"
            m == "text/markdown" || m == "text/x-markdown" -> "md"
            m == "text/html" -> "html"
            m == "application/json" -> "json"
            m == "application/zip" -> "zip"
            m == "application/vnd.android.package-archive" -> "apk"
            else -> ""
        }
    }

    private fun mimeOfExt(ext: String): String = when (ext) {
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "gif" -> "image/gif"
        "webp" -> "image/webp"
        "bmp" -> "image/bmp"
        "heic", "heif" -> "image/heic"
        "svg" -> "image/svg+xml"
        "mp4", "m4v" -> "video/mp4"
        "webm" -> "video/webm"
        "mov" -> "video/quicktime"
        "mkv" -> "video/x-matroska"
        "mp3" -> "audio/mpeg"
        "wav" -> "audio/wav"
        "m4a" -> "audio/mp4"
        "aac" -> "audio/aac"
        "ogg", "oga" -> "audio/ogg"
        "flac" -> "audio/flac"
        "opus" -> "audio/opus"
        "pdf" -> "application/pdf"
        "md", "markdown", "mdx" -> "text/markdown"
        "html", "htm" -> "text/html"
        "json" -> "application/json"
        "apk" -> "application/vnd.android.package-archive"
        "zip", "jar", "aab" -> "application/zip"
        else -> ""
    }

    fun closeFile() {
        previewSeq++
        previewJob?.cancel()
        previewJob = null
        openPreviewTarget = null
        openFileTitle = ""
        openFileSubtitle = ""
        openFileError = null
        openFileText = ""
        openFileImage = null
        openFileBinary = false
        openFileMarkdown = false
        openFileMime = ""
        openFileMediaUri = null
        openFileMediaKind = null
        openFileKind = ""
        openFileBytesSize = 0L
        openFileSpecial = null
        openFileLoading = false
    }

    private suspend fun loadApkInfoOnly(c: OcClient, target: PreviewTarget): ApkInfo {
        var last: Exception? = null
        val blobID = target.blobID
        if (!blobID.isNullOrBlank()) {
            try {
                return RemoteApkInspector.inspectBlob(c, blobID)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                last = e
            }
        }
        val path = target.path
        if (!path.isNullOrBlank()) {
            try {
                return RemoteApkInspector.inspectPath(c, path)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                last = e
            }
        }
        throw last ?: IllegalStateException("没有可读取的 APK 文件")
    }

    private fun previewTargetName(target: PreviewTarget): String {
        val raw = target.path?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
            ?: target.assetName.takeIf { it.isNotBlank() }
            ?: target.title.takeIf { it.isNotBlank() }
            ?: "file"
        return sanitizeDownloadName(raw)
    }

    /** 当前 APK 预览对应的下载项（离开再回来仍能看到同一个下载任务/进度）。 */
    fun previewDownloadItem(): DownloadItem? {
        val target = openPreviewTarget ?: return null
        val path = target.path.orEmpty()
        val blob = target.blobID.orEmpty()
        val local = target.localPath.orEmpty()
        val name = previewTargetName(target).let {
            if (it.endsWith(".apk", ignoreCase = true)) it else "$it.apk"
        }
        val matches = downloads.filter { item ->
            (path.isNotBlank() && item.sourcePath == path) ||
                (blob.isNotBlank() && item.blobID == blob) ||
                (local.isNotBlank() && item.localPath == local) ||
                (item.sourcePath.isBlank() && item.blobID.isBlank() && item.name == name)
        }
        return matches.firstOrNull { it.status == DownloadStatus.Downloading }
            ?: matches.firstOrNull { it.status == DownloadStatus.Done }
            ?: matches.firstOrNull { it.status == DownloadStatus.Failed }
    }

    /** 用户在 APK 信息页点「下载」后才真正拉取完整文件（走统一下载管理器，可后台续跑/续传）。 */
    fun downloadPreviewApk() {
        val target = openPreviewTarget ?: return
        val existing = previewDownloadItem()
        if (existing != null) {
            when (existing.status) {
                DownloadStatus.Downloading -> return
                DownloadStatus.Done -> {
                    val local = existing.localPath.takeIf { it.isNotBlank() }?.let { java.io.File(it) }
                    if (local != null && local.isFile) return
                    // 本地文件已被删除：清掉旧记录后允许重新下载。
                    removeDownload(existing.id, deleteFile = true)
                }
                DownloadStatus.Failed -> {
                    retryDownload(existing.id)
                    return
                }
            }
        }
        val raw = previewTargetName(target)
        val name = if (raw.endsWith(".apk", ignoreCase = true)) raw else "$raw.apk"
        startDownload(
            path = target.path.orEmpty(),
            name = name,
            blobID = target.blobID,
            replace = false,
        )
    }

    fun installDownload(id: String) {
        val item = downloads.firstOrNull { it.id == id } ?: return
        val file = item.localPath.takeIf { it.isNotBlank() }?.let { java.io.File(it) } ?: return
        if (!file.isFile) {
            downloads = downloads.map {
                if (it.id == id) it.copy(
                    status = DownloadStatus.Failed,
                    error = "本地文件已失效，请重新下载",
                ) else it
            }
            return
        }
        installApk(file)
    }

    private fun downloadDir(): java.io.File {
        val app = getApplication<Application>()
        return java.io.File(app.filesDir, "downloads").apply { mkdirs() }
    }

    private fun loadDownloadHistory(): List<DownloadItem> {
        return downloadDir().listFiles()
            ?.filter { it.isFile && !it.name.endsWith(".part") }
            ?.sortedByDescending { it.lastModified() }
            ?.take(30)
            ?.map { f ->
                DownloadItem(
                    id = "history-${f.lastModified()}-${f.name}",
                    name = f.name,
                    localPath = f.absolutePath,
                    downloadedBytes = f.length(),
                    totalBytes = f.length(),
                    progress = 1f,
                    status = DownloadStatus.Done,
                    createdAt = f.lastModified(),
                )
            }
            .orEmpty()
    }

    private fun sanitizeDownloadName(raw: String): String {
        val clean = raw.trim().replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001F]"), "_")
            .take(120)
            .ifBlank { "download" }
        return clean
    }

    private fun uniqueDownloadFile(name: String): java.io.File {
        val dir = downloadDir()
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var candidate = java.io.File(dir, name)
        var index = 1
        while (candidate.exists()) {
            candidate = java.io.File(dir, "$base ($index)$ext")
            index++
        }
        return candidate
    }

    private fun downloadTempFile(dest: java.io.File): java.io.File =
        java.io.File(dest.parentFile, dest.name + ".part")

    private fun updateDownload(id: String, transform: (DownloadItem) -> DownloadItem) {
        downloads = downloads.map { if (it.id == id) transform(it) else it }
    }

    /** 统一下载入口：文件列表 / 三个点菜单 / APK 页 / 分享；完成后出现在最近下载列表里。 */
    fun startDownload(
        path: String,
        name: String? = null,
        blobID: String? = null,
        replace: Boolean = false,
    ): DownloadStartResult? {
        val c = client ?: return null
        if (path.isBlank() && blobID.isNullOrBlank()) return null
        val rawName = name?.takeIf { it.isNotBlank() }
            ?: path.substringAfterLast('/').ifBlank { "download" }
        val safeBaseName = sanitizeDownloadName(rawName)
        fun sameSource(item: DownloadItem): Boolean =
            (path.isNotBlank() && item.sourcePath == path) ||
                (item.sourcePath.isBlank() && item.name == safeBaseName)

        downloads.firstOrNull { it.status == DownloadStatus.Downloading && sameSource(it) && it.blobID == blobID.orEmpty() }
            ?.let { return DownloadStartResult.AlreadyDownloading(it.id) }

        val existing = downloads.firstOrNull {
            it.status == DownloadStatus.Done && sameSource(it) &&
                it.localPath.isNotBlank() && java.io.File(it.localPath).isFile
        }
        if (existing != null && !replace) {
            return DownloadStartResult.NeedsOverwrite(existing.id)
        }

        val dest = if (existing != null) {
            java.io.File(existing.localPath)
        } else {
            uniqueDownloadFile(safeBaseName)
        }
        val id = existing?.id
            ?: "dl-${System.currentTimeMillis()}-${java.util.UUID.randomUUID().toString().take(8)}"
        if (replace) {
            downloadValidators.remove(id)
            downloadTempFile(dest).delete()
        }
        val item = DownloadItem(
            id = id,
            name = dest.name,
            sourcePath = path,
            blobID = blobID.orEmpty(),
            localPath = dest.absolutePath,
            status = DownloadStatus.Downloading,
            createdAt = System.currentTimeMillis(),
        )
        downloads = (listOf(item) + downloads.filterNot { it.id == id }).take(30)
        launchDownloadJob(item, dest, resume = false)
        return DownloadStartResult.Started(id)
    }

    private fun launchDownloadJob(item: DownloadItem, dest: java.io.File, resume: Boolean) {
        val c = client ?: return
        val path = item.sourcePath
        val blobID = item.blobID
        val id = item.id
        if (downloadJobs[id]?.isActive == true) return
        val tmp = downloadTempFile(dest)
        val job = viewModelScope.launch {
            try {
                val validator = downloadValidators[id]?.takeIf { it.isNotBlank() }
                val resumeFrom = if (resume && validator != null && tmp.isFile) {
                    tmp.length().coerceAtLeast(0L)
                } else {
                    0L
                }
                if (resumeFrom == 0L) {
                    downloadValidators.remove(id)
                    if (tmp.exists()) tmp.delete()
                } else {
                    updateDownload(id) { current ->
                        val total = current.totalBytes
                        current.copy(
                            status = DownloadStatus.Downloading,
                            error = "",
                            downloadedBytes = resumeFrom,
                            progress = if (total > 0) {
                                (resumeFrom.toFloat() / total).coerceIn(0f, 1f)
                            } else {
                                0f
                            },
                        )
                    }
                }
                val onMeta: (String) -> Unit = { meta ->
                    if (meta.isNotBlank()) downloadValidators[id] = meta
                }
                val onProgress: (Long, Long) -> Unit = { done, total ->
                    mainHandler.post {
                        downloads = downloads.map { current ->
                            if (current.id == id && current.status == DownloadStatus.Downloading) {
                                val totalBytes = if (total > 0) total else current.totalBytes
                                val p = if (totalBytes > 0) {
                                    (done.toFloat() / totalBytes).coerceIn(0f, 1f)
                                } else {
                                    0f
                                }
                                current.copy(
                                    downloadedBytes = done,
                                    totalBytes = totalBytes,
                                    progress = p,
                                )
                            } else {
                                current
                            }
                        }
                    }
                }
                withContext(Dispatchers.IO) {
                    if (!blobID.isNullOrBlank()) {
                        try {
                            c.downloadBlobTo(blobID, tmp, resumeFrom, validator, onMeta, onProgress)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            if (path.isNotBlank()) {
                                if (tmp.exists()) tmp.delete()
                                downloadValidators.remove(id)
                                c.downloadFileTo(path, tmp, 0L, null, onMeta, onProgress)
                            } else {
                                throw e
                            }
                        }
                    } else {
                        if (path.isBlank()) throw IllegalStateException("没有可下载的路径")
                        c.downloadFileTo(path, tmp, resumeFrom, validator, onMeta, onProgress)
                    }
                }
                if (dest.exists()) dest.delete()
                if (!tmp.renameTo(dest)) {
                    tmp.copyTo(dest, overwrite = true)
                    tmp.delete()
                }
                val now = System.currentTimeMillis()
                dest.setLastModified(now)
                downloadValidators.remove(id)
                updateDownload(id) { current ->
                    current.copy(
                        status = DownloadStatus.Done,
                        downloadedBytes = dest.length(),
                        totalBytes = dest.length(),
                        progress = 1f,
                        localPath = dest.absolutePath,
                        error = "",
                        createdAt = now,
                    )
                }
            } catch (e: CancellationException) {
                val partial = if (tmp.isFile) tmp.length() else null
                updateDownload(id) { current ->
                    if (current.status == DownloadStatus.Downloading) {
                        current.copy(
                            status = DownloadStatus.Failed,
                            error = "已取消",
                            downloadedBytes = partial ?: current.downloadedBytes,
                        )
                    } else {
                        current
                    }
                }
                throw e
            } catch (e: Exception) {
                val partial = if (tmp.isFile) tmp.length() else null
                updateDownload(id) { current ->
                    current.copy(
                        status = DownloadStatus.Failed,
                        error = friendlyError(e.message),
                        downloadedBytes = partial ?: current.downloadedBytes,
                    )
                }
            } finally {
                downloadJobs.remove(id)
            }
        }
        downloadJobs[id] = job
    }

    fun cancelDownload(id: String) {
        downloadJobs[id]?.cancel()
        downloadJobs.remove(id)
        updateDownload(id) { item ->
            if (item.status == DownloadStatus.Downloading) {
                item.copy(status = DownloadStatus.Failed, error = "已取消")
            } else {
                item
            }
        }
    }

    fun retryDownload(id: String) {
        val item = downloads.firstOrNull { it.id == id } ?: return
        if (item.status == DownloadStatus.Downloading) return
        if (item.sourcePath.isBlank() && item.blobID.isBlank()) return
        val dest = item.localPath.takeIf { it.isNotBlank() }?.let { path -> java.io.File(path) } ?: return
        val tmp = downloadTempFile(dest)
        val canResume = downloadValidators[id]?.isNotBlank() == true &&
            item.status == DownloadStatus.Failed &&
            tmp.isFile && tmp.length() > 0L
        if (!canResume && tmp.exists()) tmp.delete()
        val updated = item.copy(
            status = DownloadStatus.Downloading,
            error = "",
            downloadedBytes = if (canResume) tmp.length() else 0L,
            progress = if (canResume && item.totalBytes > 0) {
                (tmp.length().toFloat() / item.totalBytes).coerceIn(0f, 1f)
            } else {
                0f
            },
            createdAt = System.currentTimeMillis(),
        )
        downloads = listOf(updated) + downloads.filterNot { it.id == id }
        launchDownloadJob(updated, dest, resume = canResume)
    }

    fun removeDownload(id: String, deleteFile: Boolean = true) {
        val item = downloads.firstOrNull { it.id == id }
        downloadJobs[id]?.cancel()
        downloadJobs.remove(id)
        downloadValidators.remove(id)
        downloads = downloads.filterNot { it.id == id }
        if (item != null) {
            val local = item.localPath.takeIf { it.isNotBlank() }?.let { path -> java.io.File(path) }
            if (local != null) {
                downloadTempFile(local).delete()
                if (deleteFile && local.isFile) local.delete()
            }
        }
    }

    /** 下载到 cache/share 后交给系统分享（网络文件也能真正把文件发出去）。 */
    suspend fun downloadFileForShare(
        path: String,
        name: String? = null,
        blobID: String? = null,
    ): java.io.File? {
        val c = client ?: return null
        if (path.isBlank() && blobID.isNullOrBlank()) return null
        val rawName = name?.takeIf { it.isNotBlank() }
            ?: path.substringAfterLast('/').takeIf { it.isNotBlank() }
            ?: "file"
        val safe = sanitizeDownloadName(rawName)
        val dir = java.io.File(getApplication<Application>().cacheDir, "share").apply { mkdirs() }
        val dest = java.io.File(dir, safe)
        val tmp = java.io.File(dir, "$safe.part")
        return try {
            withContext(Dispatchers.IO) {
                val noProgress: (Long, Long) -> Unit = { _, _ -> }
                if (!blobID.isNullOrBlank()) {
                    try {
                        c.downloadBlobTo(blobID, tmp, onProgress = noProgress)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        if (path.isNotBlank()) {
                            if (tmp.exists()) tmp.delete()
                            c.downloadFileTo(path, tmp, onProgress = noProgress)
                        } else {
                            throw e
                        }
                    }
                } else {
                    c.downloadFileTo(path, tmp, onProgress = noProgress)
                }
            }
            if (dest.exists()) dest.delete()
            if (!tmp.renameTo(dest)) {
                tmp.copyTo(dest, overwrite = true)
                tmp.delete()
            }
            dest
        } catch (e: CancellationException) {
            tmp.delete()
            throw e
        } catch (e: Exception) {
            tmp.delete()
            null
        }
    }

    /** 预览页分享按钮用：把当前网络文件下载到 cache/share（或复用已下载的文件）后再分享。 */
    suspend fun downloadPreviewOriginalFile(): java.io.File? {
        previewDownloadItem()
            ?.takeIf { it.status == DownloadStatus.Done }
            ?.localPath
            ?.takeIf { it.isNotBlank() }
            ?.let { java.io.File(it) }
            ?.takeIf { it.isFile }
            ?.let { return it }
        val target = openPreviewTarget ?: return null
        val local = target.localPath
            ?.takeIf { it.isNotBlank() }
            ?.let { java.io.File(it) }
            ?.takeIf { it.isFile }
        if (local != null) return local
        val rawName = target.path?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
            ?: target.assetName.takeIf { it.isNotBlank() }
            ?: target.title.takeIf { it.isNotBlank() }
            ?: "file"
        return downloadFileForShare(target.path.orEmpty(), rawName, target.blobID)
    }

    /** 按 max 边长采样解码，避免 4K 图片直接把内存打爆。 */
    private fun decodeBitmapCapped(bytes: ByteArray, max: Int): android.graphics.Bitmap? {
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (bounds.outWidth / sample > max || bounds.outHeight / sample > max) sample *= 2
        val opts = android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }
        return android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    }

    private fun buildArchivePreview(ext: String, bytes: ByteArray): SpecialPreview {
        val entries = mutableListOf<ZipItem>()
        val text = StringBuilder()
        runCatching {
            java.util.zip.ZipInputStream(java.io.ByteArrayInputStream(bytes)).use { zin ->
                var e = zin.nextEntry
                while (e != null && entries.size < 600) {
                    entries += ZipItem(e.name, e.size, e.isDirectory)
                    if (!e.isDirectory && shouldExtractText(ext, e.name) && text.length < 180_000) {
                        val buf = ByteArray(256 * 1024)
                        var n = 0
                        while (n < buf.size) {
                            val r = zin.read(buf, n, buf.size - n)
                            if (r <= 0) break
                            n += r
                        }
                        text.append(stripXml(String(buf, 0, n, Charsets.UTF_8))).append('\n')
                    }
                    e = zin.nextEntry
                }
            }
        }
        return SpecialPreview.Archive(entries, text.toString().trim())
    }

    private fun shouldExtractText(ext: String, name: String): Boolean = when (ext) {
        "docx" -> name == "word/document.xml"
        "xlsx" -> name == "xl/sharedStrings.xml"
        "pptx" -> name.startsWith("ppt/slides/slide") && name.endsWith(".xml")
        "odt", "ods", "odp" -> name == "content.xml"
        "epub" -> name.endsWith(".xhtml") || name.endsWith(".html") || name.endsWith(".htm")
        else -> false
    }

    private fun stripXml(raw: String): String = raw
        .replace(Regex("(?is)<script.*?</script>"), " ")
        .replace(Regex("(?is)<style.*?</style>"), " ")
        .replace(Regex("(?s)<[^>]+>"), " ")
        .replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
        .replace("&quot;", "\"").replace("&#39;", "'").replace("&nbsp;", " ")
        .replace(Regex("[ \t]+"), " ")
        .replace(Regex("\n{3,}"), "\n\n")
        .trim()

    private fun hexDump(bytes: ByteArray): String {
        val n = minOf(bytes.size, 64 * 1024)
        val sb = StringBuilder(n / 16 * 80 + 64)
        var i = 0
        while (i < n) {
            sb.append(String.format("%08x  ", i))
            val end = minOf(i + 16, n)
            for (j in i until i + 16) {
                if (j < end) sb.append(String.format("%02x ", bytes[j])) else sb.append("   ")
                if (j == i + 7) sb.append(' ')
            }
            sb.append(" |")
            for (j in i until end) {
                val c = bytes[j].toInt() and 0xff
                sb.append(if (c in 32..126) c.toChar() else '.')
            }
            sb.append("|\n")
            i += 16
        }
        if (bytes.size > n) sb.append("\n…（只显示前 64 KB，共 ${bytes.size / 1024} KB）")
        return sb.toString()
    }

    private fun writeMediaCache(path: String, bytes: ByteArray, ext: String): android.net.Uri? {
        return runCatching {
            val dir = java.io.File(getApplication<Application>().cacheDir, "media-preview")
            if (!dir.exists()) dir.mkdirs()
            // 清理旧预览，避免缓存膨胀
            dir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(6)?.forEach { it.delete() }
            val safeExt = ext.ifBlank { "bin" }.take(10).filter { it.isLetterOrDigit() }
            val name = "preview_${path.hashCode()}_${System.currentTimeMillis()}.$safeExt"
            val f = java.io.File(dir, name)
            f.writeBytes(bytes)
            android.net.Uri.fromFile(f)
        }.getOrNull()
    }

    companion object {
        /** 会话结束后仍算「活跃」的宽限期（列表分组/排序用）：一天。 */
        private const val ACTIVE_GRACE_MS = 24 * 60 * 60 * 1000L
        private const val SHELL_TAIL_BYTES = 256 * 1024
        private const val SHELL_TAIL_CHARS = 24_000
        const val DRIVES_PATH = "drives:/"
        val APK_EXTS = setOf("apk")
        val ARCHIVE_EXTS = setOf("zip", "jar", "docx", "xlsx", "pptx", "odt", "ods", "odp", "epub", "cbz", "aab")
        val FONT_EXTS = setOf("ttf", "otf", "ttc")
        val HTML_EXTS = setOf("html", "htm")
        val VIDEO_EXTS = setOf("mp4", "mkv", "webm", "mov", "avi", "m4v", "3gp", "ts")
        val AUDIO_EXTS = setOf("mp3", "wav", "m4a", "aac", "ogg", "flac", "opus", "oga", "wma")
        val IMAGE_EXTS = setOf("png", "jpg", "jpeg", "gif", "webp", "bmp", "heic", "heif", "svg")
    }

    // =========================================================================
    // 终端 PTY
    // =========================================================================

    /** 官方持久终端按会话隔离；选中项按服务器 + 会话记忆（与官方 TUI 一致）。 */
    private fun ptySelectionKey(sessionID: String): String {
        val raw = serverUrl.ifBlank { "global" } + "\n" + sessionID
        val encoded = android.util.Base64.encodeToString(
            raw.toByteArray(),
            android.util.Base64.NO_WRAP or android.util.Base64.URL_SAFE,
        )
        return "pty_selection_$encoded"
    }

    private fun ptyRemembered(sessionID: String): String? =
        prefs.getString(ptySelectionKey(sessionID), null)?.takeIf { it.isNotBlank() }

    private fun rememberedPtyId(sessionID: String) = ptyRemembered(sessionID)

    private fun ptyLastSelectionKey(): String {
        val raw = serverUrl.ifBlank { "global" }
        val encoded = android.util.Base64.encodeToString(
            raw.toByteArray(),
            android.util.Base64.NO_WRAP or android.util.Base64.URL_SAFE,
        )
        return "pty_last_$encoded"
    }

    private fun rememberLastPty(sessionID: String, ptyID: String) {
        prefs.edit()
            .putString(ptyLastSelectionKey(), "$sessionID\n$ptyID")
            .apply()
    }

    private fun rememberedLastPty(): Pair<String, String>? {
        val raw = prefs.getString(ptyLastSelectionKey(), null)?.takeIf { it.isNotBlank() } ?: return null
        val idx = raw.indexOf('\n')
        if (idx <= 0) return null
        val sid = raw.substring(0, idx)
        val pty = raw.substring(idx + 1)
        if (sid.isBlank() || pty.isBlank()) return null
        return sid to pty
    }

    private fun clearLastPtyIf(sessionID: String, ptyID: String) {
        val last = rememberedLastPty() ?: return
        if (last.first == sessionID && last.second == ptyID) {
            prefs.edit().remove(ptyLastSelectionKey()).apply()
        }
    }

    private fun rememberPtyId(sessionID: String, ptyID: String?) {
        val key = ptySelectionKey(sessionID)
        val edit = prefs.edit()
        if (ptyID.isNullOrBlank()) edit.remove(key) else edit.putString(key, ptyID)
        edit.apply()
    }

    private fun sessionProjectName(session: SessionInfo): String =
        session.directory.trimEnd('/').substringAfterLast('/')
            .ifBlank { session.title.ifBlank { session.directory.ifBlank { "未命名" } } }

    /** 外部终端页要聚合的会话：当前页会话 + 打开会话，顶层会话且按最近顺序。 */
    private fun ptyOverviewSessions(): List<SessionInfo> {
        val seen = LinkedHashMap<String, SessionInfo>()
        fun add(session: SessionInfo?) {
            if (session == null) return
            if (session.id.isBlank() || session.parentID.isNotBlank()) return
            seen.putIfAbsent(session.id, session)
        }
        sessions.forEach(::add)
        allSessions.forEach(::add)
        openSessions.forEach(::add)
        add(current)
        return seen.values.toList()
    }

    /** 聚合所有会话的持久终端；外部入口查看时会逐个会话拉列表。 */
    fun loadAllPtys(restoreSelection: Boolean = false) {
        val c = client ?: return
        if (!hasPersistentPty) {
            ptys = emptyList()
            ptyOverview = emptyList()
            ptyPersistent = false
            ptyUsingRecentSession = false
            ptyError = "当前服务端不支持持久终端（需要 OpenCode 2.6+）"
            return
        }
        val owners = ptyOverviewSessions()
        if (owners.isEmpty()) {
            ptys = emptyList()
            ptyOverview = emptyList()
            ptyPersistent = true
            ptyUsingRecentSession = false
            ptyError = "还没有可用会话，请先打开或新建一个会话"
            return
        }
        val gen = ++ptyLoadGen
        ptyLoading = true
        viewModelScope.launch {
            try {
                val loaded = withContext(Dispatchers.IO) {
                    val out = mutableListOf<PtyOverviewEntry>()
                    var firstError: String? = null
                    owners.chunked(8).forEach { chunk ->
                        val lists = chunk.map { session ->
                            async {
                                session to runCatching {
                                    c.persistentPtys(session.id).map(::parsePersistentPty)
                                }
                            }
                        }.awaitAll()
                        lists.forEach { (session, result) ->
                            if (result.isFailure && firstError == null) {
                                firstError = result.exceptionOrNull()?.let(::gitErrText)
                            }
                            val list = result.getOrElse { emptyList() }
                            val project = sessionProjectName(session)
                            list.forEach { pty ->
                                out += PtyOverviewEntry(
                                    pty = pty,
                                    sessionID = session.id,
                                    projectName = project,
                                    sessionTitle = session.shortTitle,
                                    sessionDirectory = session.directory,
                                )
                            }
                        }
                    }
                    out to firstError
                }
                if (gen != ptyLoadGen) return@launch
                val (entries, firstError) = loaded
                ptyOverview = entries
                ptyPersistent = true
                ptyUsingRecentSession = current?.id.isNullOrBlank()
                ptyError = if (entries.isEmpty() && firstError != null) "读取终端失败：$firstError" else null
                val active = ptyActive
                if (active != null && active.sessionID.isNotBlank() &&
                    entries.none { it.pty.id == active.id && it.sessionID == active.sessionID }
                ) {
                    detachPty()
                }
                if (restoreSelection && ptyActive == null) {
                    val last = rememberedLastPty()
                    val selected = last?.let { (sid, pid) ->
                        entries.firstOrNull { it.sessionID == sid && it.pty.id == pid }
                    } ?: entries.firstOrNull { it.pty.id == rememberedPtyId(it.sessionID) }
                    if (selected != null) attachPty(selected.pty)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (gen == ptyLoadGen) ptyError = "读取终端失败：${gitErrText(e)}"
            } finally {
                if (gen == ptyLoadGen) ptyLoading = false
            }
        }
    }

    fun loadPtys(restoreSelection: Boolean = false) {
        val c = client ?: return
        if (!hasPersistentPty) {
            ptys = emptyList()
            ptyPersistent = false
            ptyUsingRecentSession = false
            ptyError = "当前服务端不支持持久终端（需要 OpenCode 2.6+）"
            return
        }
        val owner = ptyOwnerSession()
        val sessionID = owner?.id?.takeIf { it.isNotBlank() }
        val gen = ++ptyLoadGen
        ptyLoading = true
        viewModelScope.launch {
            try {
                if (sessionID == null) {
                    if (gen != ptyLoadGen) return@launch
                    ptys = emptyList()
                    ptyPersistent = true
                    ptyUsingRecentSession = false
                    ptyError = "还没有可用会话，请先打开或新建一个会话"
                    return@launch
                }
                val list = withContext(Dispatchers.IO) {
                    c.persistentPtys(sessionID).map(::parsePersistentPty)
                }
                if (gen != ptyLoadGen) return@launch
                ptys = list
                ptyPersistent = true
                ptyUsingRecentSession = current?.id.isNullOrBlank()
                ptyError = null
                val saved = rememberedPtyId(sessionID)
                val selected = saved?.let { id -> list.firstOrNull { it.id == id } }
                if (saved != null && selected == null) rememberPtyId(sessionID, null)
                val active = ptyActive
                if (active != null && active.sessionID == sessionID && list.none { it.id == active.id }) {
                    detachPty()
                }
                if (restoreSelection && ptyActive == null && selected != null) {
                    attachPty(selected)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (gen == ptyLoadGen) ptyError = "读取终端失败：${gitErrText(e)}"
            } finally {
                if (gen == ptyLoadGen) ptyLoading = false
            }
        }
    }

    // ---- 本机 Termux 终端 -----------------------------------------------
    /**
     * Abre la vista del terminal local. El proceso y el emulator viven en el
     * ViewModel: rotar la pantalla o cambiar de pestaña no los destruye.
     */
    fun openLocalTerminal() {
        localTerminalOpen = true
        ensureLocalTerminal()
    }

    fun closeLocalTerminalView() {
        localTerminalOpen = false
    }

    fun ensureLocalTerminal() {
        localTerminalError = null
        if (localTerminalEmulator != null && localTerminalProcess?.isAlive == true) return
        if (localTerminalStarting) return
        val spawner = com.a2heng.androc.ui.LocalShellHost.spawner
        if (spawner == null) {
            localTerminalError = "本机终端不可用"
            return
        }
        localTerminalStarting = true
        viewModelScope.launch {
            val p = withContext(Dispatchers.IO) {
                runCatching { spawner.spawn() }.getOrNull()
            }
            if (p == null) {
                localTerminalStarting = false
                localTerminalError = "无法启动本机 shell（toolbox 可能还在安装）"
                return@launch
            }
            runCatching { localTerminalProcess?.destroy() }
            localTerminalProcess = p
            val emu = TerminalEmulatorFactory.create(
                looper = Looper.getMainLooper(),
                initialRows = 40,
                initialCols = 100,
                defaultForeground = Color(0xFFE6EDF3),
                defaultBackground = Color(0xFF0E1116),
                onKeyboardInput = { bytes -> writeLocalTerminal(bytes) },
                onResize = { },
            )
            localTerminalEmulator = emu
            localTerminalStarting = false
            localTerminalReader?.cancel()
            localTerminalReader = viewModelScope.launch(Dispatchers.IO) {
                val buf = ByteArray(8192)
                try {
                    while (true) {
                        val n = p.inputStream.read(buf)
                        if (n <= 0) break
                        val chunk = buf.copyOf(n)
                        withContext(Dispatchers.Main) { emu.writeInput(chunk) }
                    }
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun writeLocalTerminal(bytes: ByteArray) {
        runCatching {
            localTerminalProcess?.outputStream?.write(bytes)
            localTerminalProcess?.outputStream?.flush()
        }
    }

    fun sendLocalTerminal(text: String) = writeLocalTerminal(text.toByteArray())

    fun endLocalTerminal() {
        localTerminalReader?.cancel()
        localTerminalReader = null
        runCatching { localTerminalProcess?.destroy() }
        localTerminalProcess = null
        localTerminalEmulator = null
        localTerminalStarting = false
        localTerminalOpen = false
    }

    fun createPty() {
        val c = client ?: return
        if (ptyCreating) return
        if (!hasPersistentPty) {
            ptyError = "当前服务端不支持持久终端（需要 OpenCode 2.6+）"
            return
        }
        val owner = ptyOwnerSession()
        val sessionID = owner?.id?.takeIf { it.isNotBlank() }
        if (sessionID == null) {
            ptyError = "还没有可用会话，请先打开或新建一个会话"
            return
        }
        ptyCreating = true
        ptyError = null
        viewModelScope.launch {
            try {
                val cwd = expandSessionDir(current?.directory) ?: expandSessionDir(owner?.directory)
                val rows = ptyViewRows.takeIf { it > 0 } ?: ptyRows
                val cols = ptyViewCols.takeIf { it > 0 } ?: ptyCols
                val p = withContext(Dispatchers.IO) {
                    c.createPersistentPty(
                        sessionID,
                        title = "终端",
                        cwd = cwd,
                        rows = rows,
                        cols = cols,
                    )?.let(::parsePersistentPty)
                }
                if (p == null) {
                    ptyError = "创建终端失败：服务端没有返回终端"
                    return@launch
                }
                ptyPersistent = true
                ptyUsingRecentSession = current?.id.isNullOrBlank()
                ptys = ptys.filterNot { it.id == p.id } + p
                attachPty(p)
                if (ptyOverviewActive) loadAllPtys()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ptyError = "创建终端失败：${gitErrText(e)}"
            } finally {
                ptyCreating = false
            }
        }
    }

    fun attachPty(pty: PtyInfo) {
        val c = client ?: return
        if (!hasPersistentPty || !pty.persistent) {
            ptyError = if (!hasPersistentPty) "当前服务端不支持持久终端（需要 OpenCode 2.6+）" else "不是持久终端，无法连接"
            ptyConnecting = false
            return
        }
        val ownerSessionID = pty.sessionID.takeIf { it.isNotBlank() }
            ?: ptyOwnerSession()?.id?.takeIf { it.isNotBlank() }
        if (ownerSessionID != null) {
            rememberPtyId(ownerSessionID, pty.id)
            rememberLastPty(ownerSessionID, pty.id)
        }
        detachPty()
        ptyActive = pty
        ptyOutput = ""
        ptyError = null
        ptyConnecting = true
        ptyReplayComplete = false
        ptyFramedInput = true
        ptyIsController = true
        ptyAttachmentID = ""
        ptyPendingInput.clear()
        ptyPendingBytes = 0
        ptyCols = pty.cols.takeIf { it > 0 } ?: ptyViewCols.takeIf { it > 0 } ?: 100
        ptyRows = pty.rows.takeIf { it > 0 } ?: ptyViewRows.takeIf { it > 0 } ?: 40
        // 新 emulator 的布局尺寸要等 Compose 首次测量后再确定；不要把上一次的尺寸当成当前视图。
        ptyViewCols = 0
        ptyViewRows = 0
        ptyApplyingServerSize = false
        val emu = TerminalEmulatorFactory.create(
            looper = Looper.getMainLooper(),
            initialRows = ptyRows,
            initialCols = ptyCols,
            defaultForeground = Color(0xFFE6EDF3),
            defaultBackground = Color(0xFF0E1116),
            onKeyboardInput = { bytes: ByteArray -> sendPtyBytes(bytes) },
            onResize = { dims: TerminalDimensions ->
                if (!ptyApplyingServerSize) {
                    // 只有 Compose 布局驱动的 resize 才是客户端的期望尺寸；服务端回包应用给
                    // emulator 的 resize 不能反过来再发给服务端，否则会和布局尺寸互相回声。
                    ptyViewCols = dims.columns.coerceAtLeast(1)
                    ptyViewRows = dims.rows.coerceAtLeast(1)
                    // 回放结束前不发 resize：等 replay_complete 后统一发送控制帧。
                    if (ptyReplayComplete) sendPersistentControl()
                }
            },
        )
        ptyEmulator = emu
        attachPersistentPty(c, pty)
    }

    /** 当前持久终端断线后手动/回前台重连：重新取 snapshot 并恢复屏幕。 */
    fun reattachPty() {
        val active = ptyActive ?: return
        if (ptyConnecting) return
        if (active.status != "running") return
        if (active.persistent && hasPersistentPty) attachPty(active)
    }

    /** 回前台：持久终端的 socket 若已断开，自动按 snapshot 恢复。 */
    private fun resumePtyIfNeeded() {
        val active = ptyActive ?: return
        if (!active.persistent || !hasPersistentPty) return
        if (active.status != "running") return
        if (ptyConnected || ptyConnecting) return
        attachPty(active)
    }

    private fun attachPersistentPty(c: OcClient, pty: PtyInfo) {
        viewModelScope.launch {
            try {
                val snapshot = withContext(Dispatchers.IO) { c.persistentPtySnapshot(pty.id) }
                if (snapshot == null) {
                    ptyError = "读取终端快照失败"
                    ptyConnecting = false
                    return@launch
                }
                val infoObj = snapshot.obj("info") ?: snapshot
                val info = parsePersistentPty(infoObj)
                ptyActive = info
                info.cols.takeIf { it > 0 }?.let {
                    ptyCols = it
                    ptyEmulator?.resize(info.rows.takeIf { r -> r > 0 } ?: ptyRows, it)
                }
                info.rows.takeIf { it > 0 }?.let { ptyRows = it }
                val head = infoObj.obj("output")?.long("head") ?: 0L
                val tail = infoObj.obj("output")?.long("tail") ?: 0L
                val cursor: Int
                if (head == 0L) {
                    // 服务端还保留着全部输出：从 0 回放，不喂 checkpoint，保留完整 scrollback。
                    cursor = 0
                } else {
                    val checkpoint = snapshot.str("checkpoint")
                    if (!checkpoint.isNullOrBlank()) {
                        val bytes = runCatching { android.util.Base64.decode(checkpoint, android.util.Base64.DEFAULT) }.getOrNull()
                        if (bytes != null && bytes.isNotEmpty()) {
                            writePtyOutput("\u001bc".toByteArray())
                            writePtyOutput(bytes)
                        }
                    }
                    cursor = tail.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
                }
                val ticket = withContext(Dispatchers.IO) { c.persistentPtyTicket(pty.id) }
                if (ticket == null) {
                    ptyError = "服务端没有返回持久终端票据"
                    ptyConnecting = false
                    return@launch
                }
                ptyAttachmentID = "android-" + java.util.UUID.randomUUID().toString().take(12)
                val socket = c.persistentPtySocket(
                    ptyID = pty.id,
                    ticket = ticket,
                    listener = object : WebSocketListener() {
                        override fun onOpen(webSocket: WebSocket, response: Response) {
                            mainHandler.post {
                                if (ptySocket !== webSocket) return@post
                                ptyConnected = true
                                ptyConnecting = false
                            }
                        }

                        override fun onMessage(webSocket: WebSocket, text: String) {
                            if (ptySocket !== webSocket) return
                            mainHandler.post {
                                if (ptySocket !== webSocket) return@post
                                handlePersistentPtyMessage(pty.id, text)
                            }
                        }

                        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                            if (ptySocket !== webSocket) return
                            writePtyOutput(bytes.toByteArray())
                        }

                        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                            mainHandler.post {
                                if (ptySocket !== webSocket) return@post
                                ptyConnected = false
                                ptyConnecting = false
                                ptyReplayComplete = false
                                ptyPendingInput.clear()
                                ptyPendingBytes = 0
                                ptyError = t.message ?: "终端连接失败"
                            }
                        }

                        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                            mainHandler.post {
                                if (ptySocket !== webSocket) return@post
                                ptyConnected = false
                                ptyConnecting = false
                                ptyReplayComplete = false
                                ptyPendingInput.clear()
                                ptyPendingBytes = 0
                                if (ptyActive?.status == "running") {
                                    ptyError = if (code == 4404) "终端已退出" else "终端连接已断开"
                                    if (code == 4404) {
                                        ptyActive = ptyActive?.copy(status = "exited")
                                        ptys = ptys.map { if (it.id == pty.id) it.copy(status = "exited") else it }
                                    }
                                }
                            }
                        }
                    },
                    attachmentID = ptyAttachmentID,
                    cursor = cursor,
                    role = "controller",
                    takeover = true,
                    inputProtocol = true,
                )
                ptySocket = socket
            } catch (e: Exception) {
                ptyConnecting = false
                ptyError = e.message
            }
        }
    }

    /** 处理持久终端文本控制消息；在主线程调用，保证和二进制输出写入顺序一致。 */
    private fun handlePersistentPtyMessage(ptyID: String, text: String) {
        val msg = runCatching { kotlinx.serialization.json.Json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return
        when (msg.str("type")) {
            "attached" -> {
                ptyAttachmentID = msg.str("attachmentID")?.takeIf { it.isNotBlank() } ?: ptyAttachmentID
                val protocol = (msg["inputProtocol"] as? JsonPrimitive)?.content?.toIntOrNull()
                ptyFramedInput = protocol == null || protocol == 1
                msg.str("role")?.let { ptyIsController = it == "controller" }
                msg.obj("info")?.let { rawInfo ->
                    val fresh = parsePersistentPty(rawInfo)
                    ptyActive = fresh
                    fresh.cols.takeIf { it > 0 }?.let { cols ->
                        ptyCols = cols
                        val rows = fresh.rows.takeIf { it > 0 } ?: ptyRows
                        ptyRows = rows
                        // 控制器以 Compose 布局尺寸为准；布局还没测出时先用服务端尺寸，
                        // 观察者则始终跟随服务端的规范尺寸。
                        if (!ptyIsController || ptyViewCols <= 0 || ptyViewRows <= 0) {
                            applyPtyServerSize(rows, cols)
                        }
                    }
                    fresh.title.takeIf { it.isNotBlank() }?.let { title ->
                        ptys = ptys.map { if (it.id == ptyID) it.copy(title = title) else it }
                    }
                }
            }
            "replay_complete" -> {
                ptyReplayComplete = true
                sendPersistentControl()
                flushPendingPersistentInput()
            }
            "resized" -> {
                val cols = msg.long("cols").toInt()
                val rows = msg.long("rows").toInt()
                var acceptCheckpoint = true
                if (cols > 0 && rows > 0) {
                    ptyCols = cols
                    ptyRows = rows
                    val layoutKnown = ptyViewCols > 0 && ptyViewRows > 0
                    val matchesLayout = layoutKnown && rows == ptyViewRows && cols == ptyViewCols
                    if (ptyIsController && layoutKnown) {
                        // 布局尺寸已经发给服务端：与期望一致的 resized 不需要再改
                        // emulator；不一致的多半是旧控制帧的滞后广播，等下一封确认。
                        if (!matchesLayout) acceptCheckpoint = false
                    } else {
                        applyPtyServerSize(rows, cols)
                    }
                }
                val cp = msg.str("checkpoint")
                if (acceptCheckpoint && !cp.isNullOrBlank()) {
                    val bytes = runCatching { android.util.Base64.decode(cp, android.util.Base64.DEFAULT) }.getOrNull()
                    if (bytes != null && bytes.isNotEmpty()) {
                        ptyEmulator?.writeInput("\u001bc".toByteArray())
                        ptyEmulator?.writeInput(bytes)
                    }
                }
            }
            "controller_changed" -> {
                val owner = msg.str("attachmentID") ?: msg.str("attachment_id")
                val wasController = ptyIsController
                ptyIsController = owner == null || owner == ptyAttachmentID
                if (!wasController && ptyIsController && ptyReplayComplete) {
                    sendPersistentControl()
                }
            }
            "title_changed" -> {
                val title = msg.str("title") ?: return
                ptyActive = ptyActive?.copy(title = title)
                ptys = ptys.map { if (it.id == ptyID) it.copy(title = title) else it }
            }
            "foreground_process_changed" -> {
                val process = msg.str("process")
                ptyActive = ptyActive?.copy(foregroundProcess = process)
                ptys = ptys.map { if (it.id == ptyID) it.copy(foregroundProcess = process) else it }
            }
            "exited" -> {
                ptyConnected = false
                ptyConnecting = false
                ptyReplayComplete = false
                ptyPendingInput.clear()
                ptyPendingBytes = 0
                val code = msg["exitCode"]?.let {
                    (it as? JsonPrimitive)?.takeIf { p -> p !is kotlinx.serialization.json.JsonNull }?.content
                }
                ptyActive = ptyActive?.copy(status = "exited")
                ptys = ptys.map { if (it.id == ptyID) it.copy(status = "exited") else it }
                ptyError = if (code != null) "终端已退出（$code）" else "终端已退出"
            }
        }
    }

    /** 把服务端规范尺寸应用到本地 emulator，但不触发 onResize 回控制帧。 */
    private fun applyPtyServerSize(rows: Int, cols: Int) {
        val emu = ptyEmulator ?: return
        ptyApplyingServerSize = true
        try {
            emu.resize(rows, cols)
        } finally {
            ptyApplyingServerSize = false
        }
    }

    private fun desiredPtyCols(): Int =
        (ptyViewCols.takeIf { it > 0 } ?: ptyCols).coerceIn(1, 65535)

    private fun desiredPtyRows(): Int =
        (ptyViewRows.takeIf { it > 0 } ?: ptyRows).coerceIn(1, 65535)

    private fun persistentFrame(data: ByteArray?): ByteArray {
        val cols = desiredPtyCols()
        val rows = desiredPtyRows()
        val out = ByteArray(5 + (data?.size ?: 0))
        out[0] = if (data != null) 1 else 0
        out[1] = ((cols shr 8) and 0xFF).toByte()
        out[2] = (cols and 0xFF).toByte()
        out[3] = ((rows shr 8) and 0xFF).toByte()
        out[4] = (rows and 0xFF).toByte()
        if (data != null) System.arraycopy(data, 0, out, 5, data.size)
        return out
    }

    private fun sendPersistentControl() {
        val socket = ptySocket ?: return
        if (!ptyIsController) return
        if (ptyFramedInput) {
            socket.send(ByteString.of(*persistentFrame(null)))
        }
    }

    private fun sendPersistentData(bytes: ByteArray) {
        if (bytes.isEmpty()) return
        val socket = ptySocket ?: return
        if (ptyFramedInput) {
            socket.send(ByteString.of(*persistentFrame(bytes)))
        } else {
            socket.send(ByteString.of(*bytes))
        }
    }

    private fun queuePersistentInput(bytes: ByteArray) {
        if (bytes.isEmpty()) return
        if (ptyPendingBytes + bytes.size > 64 * 1024) return
        if (ptyPendingInput.size >= 256) return
        ptyPendingInput.addLast(bytes.copyOf())
        ptyPendingBytes += bytes.size
    }

    private fun flushPendingPersistentInput() {
        if (ptyPendingInput.isEmpty()) return
        if (ptyIsController) sendPersistentControl()
        while (ptyPendingInput.isNotEmpty()) {
            sendPersistentData(ptyPendingInput.removeFirst())
        }
        ptyPendingBytes = 0
    }

    fun sendPtyBytes(bytes: ByteArray) {
        if (bytes.isEmpty() || !hasPersistentPty) return
        if (!ptyReplayComplete) {
            queuePersistentInput(bytes)
            return
        }
        sendPersistentData(bytes)
    }

    fun sendPty(text: String) {
        sendPtyBytes(text.toByteArray())
    }

    /**
     * 服务端输出在 OkHttp 线程到达；libvterm 的 emulator 是主线程 looper，
     * 统一 post 到主线程再写入，避免偶发花屏 / 崩溃。
     */
    private fun writePtyOutput(bytes: ByteArray) {
        if (bytes.isEmpty()) return
        mainHandler.post { ptyEmulator?.writeInput(bytes) }
    }

    fun updatePtyFontSize(size: Float) {
        val next = size.coerceIn(5f, 26f)
        ptyFontSize = next
        prefs.edit().putFloat("pty_font_size", next).apply()
    }

    fun detachPty() {
        try {
            ptySocket?.close(1000, "leave")
        } catch (_: Exception) {
        }
        ptySocket = null
        ptyAttachmentID = ""
        ptyReplayComplete = false
        ptyFramedInput = true
        ptyIsController = true
        ptyPendingInput.clear()
        ptyPendingBytes = 0
        ptyApplyingServerSize = false
        ptyEmulator?.close()
        ptyEmulator = null
        ptyActive = null
        ptyConnected = false
        ptyConnecting = false
        ptyOutput = ""
    }

    fun removePty(id: String) {
        val c = client ?: return
        val sessionID = ptys.firstOrNull { it.id == id }?.sessionID?.takeIf { it.isNotBlank() }
            ?: ptyOverview.firstOrNull { it.pty.id == id }?.sessionID?.takeIf { it.isNotBlank() }
            ?: ptyActive?.takeIf { it.id == id }?.sessionID?.takeIf { it.isNotBlank() }
            ?: ptyOwnerSession()?.id?.takeIf { it.isNotBlank() }
        if (ptyActive?.id == id) detachPty()
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { c.removePersistentPty(id) }
                if (sessionID != null && rememberedPtyId(sessionID) == id) {
                    rememberPtyId(sessionID, null)
                }
                if (sessionID != null) clearLastPtyIf(sessionID, id)
                if (ptyOverviewActive) loadAllPtys() else loadPtys()
            } catch (e: Exception) {
                ptyError = e.message
            }
        }
    }

    override fun onCleared() {
        componentListener?.let { LocalRuntimeHost.components?.removeListener(it) }
        componentListener = null
        localTerminalReader?.cancel()
        localTerminalReader = null
        runCatching { localTerminalProcess?.destroy() }
        localTerminalProcess = null
    }
}
