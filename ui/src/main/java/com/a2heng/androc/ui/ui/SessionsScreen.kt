package com.a2heng.androc.ui.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.input.TextFieldDecorator
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.basic.Surface
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.squircle.squircleSurface
import androidx.compose.runtime.Composable
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.a2heng.androc.ui.data.AppModel
import com.a2heng.androc.ui.data.SessionInfo
import com.a2heng.androc.ui.data.formatTokens
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.ChevronBackward
import top.yukonga.miuix.kmp.icon.symbol.ChevronForward
import top.yukonga.miuix.kmp.icon.symbol.Close1
import top.yukonga.miuix.kmp.icon.symbol.More
import top.yukonga.miuix.kmp.icon.symbol.WorldClock
import top.yukonga.miuix.kmp.symbol.Symbol
import top.yukonga.miuix.kmp.icon.symbol.Add
import top.yukonga.miuix.kmp.icon.symbol.ContactsCircle
import top.yukonga.miuix.kmp.icon.symbol.Link
import top.yukonga.miuix.kmp.icon.symbol.Data
import top.yukonga.miuix.kmp.icon.symbol.Waiting
import top.yukonga.miuix.kmp.icon.symbol.Install
import top.yukonga.miuix.kmp.icon.symbol.AddWindow
import top.yukonga.miuix.kmp.icon.symbol.Delete
import top.yukonga.miuix.kmp.icon.symbol.Edit
import top.yukonga.miuix.kmp.icon.symbol.Folder
import top.yukonga.miuix.kmp.icon.symbol.Ok
import top.yukonga.miuix.kmp.icon.symbol.File
import top.yukonga.miuix.kmp.icon.symbol.FrequentlyUsed
import top.yukonga.miuix.kmp.icon.symbol.Pin
import top.yukonga.miuix.kmp.icon.symbol.Search
import top.yukonga.miuix.kmp.icon.symbol.Share
import top.yukonga.miuix.kmp.icon.symbol.Settings
import top.yukonga.miuix.kmp.icon.symbol.Timer

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SessionsScreen(
    model: AppModel,
    onNewSession: () -> Unit,
    onOpenCache: (SessionInfo) -> Unit,
    onOpenSession: (SessionInfo) -> Unit,
    /** 平板分栏：顶栏第一个图标位变成「收起 / 展开分栏」。 */
    splitCollapsed: Boolean = false,
    onToggleSplit: (() -> Unit)? = null,
) {
    var query by rememberSaveable { mutableStateOf("") }
    val grouped = model.sessionsGroupByFolder
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var showMore by rememberSaveable { mutableStateOf(false) }
    var showArchived by rememberSaveable { mutableStateOf(false) }
    val context = androidx.compose.ui.platform.LocalContext.current
    val importScope = androidx.compose.runtime.rememberCoroutineScope()
    // 导入和导出的文件格式一致：选一个 JSON/文本文件读回来
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            importScope.launch {
                val text = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openInputStream(uri)
                            ?.bufferedReader()
                            ?.use { it.readText() }
                    }.getOrNull()
                }
                if (!text.isNullOrBlank()) model.importSession(text)
            }
        }
    }
    // 会话搜索/归档过滤走服务端（带 260ms 防抖），不再只过滤本地已加载的列表。
    LaunchedEffect(query, showArchived) {
        model.updateSessionFilter(query, showArchived)
    }
    val list = remember(model.sessions, showArchived) {
        if (showArchived) model.sessions else model.sessions.filterNot { it.archived }
    }

    // 「活跃」= 正在跑 + 刚结束还在宽限期内（每 15s 走一格，过期后自然落回普通列表）
    var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(15_000)
            nowMs = System.currentTimeMillis()
        }
    }
    val running = remember(list, model.activeIds, model.activeOrder, nowMs) {
        val order = model.activeOrder
        list.filter { model.isHot(it.id, nowMs) }
            // 严格按模型里的固定置顶顺序；不在顺序里的（异常情况）排最后，再按创建时间。
            .sortedWith(
                compareBy<SessionInfo> {
                    val index = order.indexOf(it.id)
                    if (index < 0) Int.MAX_VALUE else index
                }.thenByDescending { it.created },
            )
    }
    val rest = remember(list, model.activeIds, nowMs) { list.filterNot { model.isHot(it.id, nowMs) } }
    // 没有运行中的会话时，顶部用「最近」补位，避免一大片空白
    val recent = remember(rest, running) { if (running.isEmpty()) rest.take(3) else emptyList() }
    val groupedRest = remember(rest, recent) {
        if (recent.isEmpty()) rest else rest.drop(recent.size)
    }
    val groups = remember(groupedRest) {
        groupedRest.groupBy { it.directory.ifBlank { "（默认目录）" } }
            .entries
            .sortedByDescending { entry -> entry.value.maxOf { it.updated } }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        // 排序也当成普通按钮，和其余按钮一起右对齐、一起参与收纳。
        // 左右内边距 20dp，每个按钮 40dp、间隔 10dp：k 个按钮 + 「⋯」需要 60 + 50k；
        // 七个按钮全显示（无需「⋯」）需要 360dp。放不下时从左边整组往「⋯」里收。
        // 平板分栏开关占一个按钮位，收纳阈值要相应减掉它的宽度。
        val barWidth = maxWidth - if (onToggleSplit != null) 50.dp else 0.dp
        val totalActions = 6
        val visibleCount = when {
            barWidth >= 360.dp -> 6
            barWidth >= 310.dp -> 5
            barWidth >= 260.dp -> 4
            barWidth >= 210.dp -> 3
            barWidth >= 160.dp -> 2
            barWidth >= 110.dp -> 1
            else -> 0
        }
        // 「⋯」本身也占一个按钮位；归档 / 导入 / 统计永远只在「⋯」里，所以始终显示它。
        val firstVisible = totalActions - visibleCount
        // 手势导航条是透明浮层：底部内容要避开它，否则最后一行会被遮住一半
        Column(Modifier.fillMaxSize().navigationBarsPadding()) {
            // 顶部：搜索时整行变成搜索栏，最右侧是关闭叉；
            // 平时：所有按钮（含排序）统一右对齐，放不下时一起收进「⋯」。
            Row(
                Modifier
                    .fillMaxWidth()
                    // 顶栏是最外层表面：用最强的一档，和正文背景拉开
                    .background(MiuixTheme.colorScheme.surfaceContainerHighest)
                    .heightIn(min = 56.dp)
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (onToggleSplit != null) {
                    TopBarCircle(
                        if (splitCollapsed) MiuixIcons.Symbol.ChevronForward
                        else MiuixIcons.Symbol.ChevronBackward,
                        if (splitCollapsed) "展开分栏" else "收起分栏",
                        onClick = onToggleSplit,
                    )
                    Spacer(Modifier.width(10.dp))
                }
                if (searchOpen) {
                    Surface(
                        color = MiuixTheme.colorScheme.secondaryContainer,
                        shape = RoundedCornerShape(50),
                        modifier = Modifier.weight(1f),
                    ) {
                        Row(
                            Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Symbol(
                                MiuixIcons.Symbol.Search,
                                contentDescription = null,
                                modifier = Modifier.size(17.dp),
                                tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            )
                            Spacer(Modifier.width(8.dp))
                            val focus = remember { FocusRequester() }
                            LaunchedEffect(Unit) { focus.requestFocus() }
                            // 新版 BasicTextField 用 TextFieldState；query 仍是过滤用的状态，跟着它同步
                            val searchState = rememberTextFieldState(query)
                            LaunchedEffect(searchState) {
                                snapshotFlow { searchState.text.toString() }.collect { query = it }
                            }
                            androidx.compose.foundation.text.BasicTextField(
                                state = searchState,
                                lineLimits = TextFieldLineLimits.SingleLine,
                                textStyle = MiuixTheme.textStyles.footnote1.copy(
                                    color = MiuixTheme.colorScheme.onSurface,
                                ),
                                cursorBrush = SolidColor(MiuixTheme.colorScheme.primary),
                                modifier = Modifier
                                    .weight(1f)
                                    .focusRequester(focus),
                                decorator = TextFieldDecorator { inner ->
                                    Box {
                                        if (searchState.text.isEmpty()) {
                                            Text(
                                                "搜索会话",
                                                style = MiuixTheme.textStyles.footnote1,
                                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.6f),
                                            )
                                        }
                                        inner()
                                    }
                                },
                            )
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    TopBarCircle(MiuixIcons.Symbol.Close1, "关闭搜索") {
                        searchOpen = false
                        query = ""
                    }
                } else {
                    // 所有按钮一视同仁，统一右对齐；宽度不够时从左往右依次收进「⋯」。
                    Spacer(Modifier.weight(1f))
                    if (firstVisible <= 0) {
                        TopBarCircle(
                            if (grouped) MiuixIcons.Symbol.Folder else MiuixIcons.Symbol.Waiting,
                            if (grouped) "按文件夹排序" else "按时间排序",
                            onClick = { model.updateSessionsGroupByFolder(!grouped) },
                        )
                        Spacer(Modifier.width(10.dp))
                    }
                    if (firstVisible <= 1) {
                        TopBarCircle(MiuixIcons.Symbol.Search, "搜索") { searchOpen = true }
                        Spacer(Modifier.width(10.dp))
                    }
                    if (firstVisible <= 2) {
                        TopBarCircle(MiuixIcons.Symbol.AddWindow, "新建会话", accent = true, onClick = onNewSession)
                        Spacer(Modifier.width(10.dp))
                    }
                    if (firstVisible <= 3) {
                        TopBarCircle(MiuixIcons.Symbol.Folder, "文件") {
                            com.a2heng.androc.ui.FilesActivity.start(context)
                        }
                        Spacer(Modifier.width(10.dp))
                    }
                    if (firstVisible <= 4) {
                        TopBarCircle(MiuixIcons.Symbol.Install, "终端") {
                            com.a2heng.androc.ui.TerminalActivity.start(context, aggregate = true)
                        }
                        Spacer(Modifier.width(10.dp))
                    }
                    if (firstVisible <= 5) {
                        TopBarCircle(MiuixIcons.Symbol.Settings, "设置") {
                            com.a2heng.androc.ui.SettingsActivity.start(context)
                        }
                    }
                    Spacer(Modifier.width(10.dp))
                    val moreItems = buildList {
                            // 排序是一个按钮/一个开关，收进菜单时也只占一行
                            if (firstVisible > 0) {
                                if (grouped) add("time" to "按时间排序")
                                else add("folder" to "文件夹排序")
                            }
                            if (firstVisible > 1) add("search" to "搜索")
                            if (firstVisible > 2) add("new" to "新建会话")
                            if (firstVisible > 3) add("files" to "文件")
                            if (firstVisible > 4) add("terminal" to "终端")
                            if (firstVisible > 5) add("settings" to "设置")
                            add("archived" to if (showArchived) "隐藏已归档" else "显示已归档")
                            add("import" to "导入会话")
                            add("stats" to "会话统计")
                        }
                        val moreIcons = mapOf(
                            "time" to MiuixIcons.Symbol.Waiting,
                            "folder" to MiuixIcons.Symbol.Folder,
                            "search" to MiuixIcons.Symbol.Search,
                            "new" to MiuixIcons.Symbol.AddWindow,
                            "files" to MiuixIcons.Symbol.Folder,
                            "terminal" to MiuixIcons.Symbol.Install,
                            "settings" to MiuixIcons.Symbol.Settings,
                            "archived" to MiuixIcons.Symbol.File,
                            "import" to MiuixIcons.Symbol.File,
                            "stats" to MiuixIcons.Symbol.Data,
                        )
                        Box {
                            TopBarCircle(MiuixIcons.Symbol.More, "更多") { showMore = true }
                            top.yukonga.miuix.kmp.overlay.OverlayListPopup(
                                show = showMore,
                                alignment = top.yukonga.miuix.kmp.basic.PopupPositionProvider.Align.TopEnd,
                                onDismissRequest = { showMore = false },
                                // 菜单按内容自适应，但不能无限长：超过一屏的一半就在菜单内滚动
                                maxHeight = 320.dp,
                            ) {
                                top.yukonga.miuix.kmp.basic.ListPopupColumn {
                                    moreItems.forEachIndexed { index, (value, label) ->
                                        CompactMenuRow(
                                            label = label,
                                            icon = moreIcons[value],
                                            selected = (value == "folder" && grouped) || (value == "time" && !grouped),
                                            onClick = {
                                                showMore = false
                                                when (value) {
                                                    "time" -> model.updateSessionsGroupByFolder(false)
                                                    "folder" -> model.updateSessionsGroupByFolder(true)
                                                    "search" -> searchOpen = true
                                                    "new" -> onNewSession()
                                                    "files" -> com.a2heng.androc.ui.FilesActivity.start(context)
                                                    "terminal" -> com.a2heng.androc.ui.TerminalActivity.start(context, aggregate = true)
                                                    "settings" -> com.a2heng.androc.ui.SettingsActivity.start(context)
                                                    "archived" -> showArchived = !showArchived
                                                    "import" -> importLauncher.launch("*/*")
                                                    "stats" -> model.loadSessionStats()
                                                }
                                            },
                                        )
                                        // 排序是一个开关，和下面的搜索/服务器/新建等动作不是一类
                                        if (index == 1 && firstVisible > 0) {
                                            top.yukonga.miuix.kmp.basic.HorizontalDivider(
                                                Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                }
            }

            // 顶栏和列表之间有明确分界
            top.yukonga.miuix.kmp.basic.HorizontalDivider(color = MiuixTheme.colorScheme.outline)
            Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                model.sessionsLoading && model.sessions.isEmpty() -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        AppSpinner()
                    }
                }
                list.isEmpty() -> if (query.isNotBlank()) {
                    EmptyState("没有匹配的会话", "服务端搜索没有找到「$query」；换个关键词，或确认是否显示了已归档会话")
                } else {
                    EmptyState("还没有会话", "点右上角 + 新建一个，或在电脑上先跑起来")
                }
                else -> {
                    // 非活动：按最后活动时间，旧的上、新的下。
                    // 活动：严格按持久化的固定顺序（先进入置顶的在前），
                    // 不再用 activeSince，否则两个会话会随着先后启动互相抢位。
                    val ordered = remember(list, model.activeIds, model.activeOrder, model.activeSince, nowMs) {
                        val pinIndex = model.activeOrder.withIndex().associate { it.value to it.index }
                        list.sortedWith { a, b ->
                            val aActive = model.isHot(a.id, nowMs)
                            val bActive = model.isHot(b.id, nowMs)
                            when {
                                aActive != bActive -> if (aActive) 1 else -1
                                aActive -> {
                                    val ai = pinIndex[a.id] ?: Int.MAX_VALUE
                                    val bi = pinIndex[b.id] ?: Int.MAX_VALUE
                                    if (ai != bi) ai.compareTo(bi)
                                    else (model.activeSince[b.id] ?: 0L)
                                        .compareTo(model.activeSince[a.id] ?: 0L)
                                }
                                else -> a.updated.compareTo(b.updated)
                            }
                        }
                    }
                    val orderedGroups = remember(ordered) {
                        ordered.groupBy { it.directory.ifBlank { "（默认目录）" } }
                            .entries
                            .sortedBy { entry ->
                                ordered.indexOfFirst { it.id == entry.value.first().id }
                            }
                    }
                    // 把初始位置直接设在最后一条（最新）上，避免先画最旧的一条再跳到底部造成抖动。
                    val totalRows = if (grouped) {
                        orderedGroups.sumOf { it.value.size + 1 } // +1 folder header
                    } else {
                        ordered.size
                    }
                    val listState = rememberLazyListState(
                        initialFirstVisibleItemIndex = if (totalRows > 0) totalRows - 1 else 0,
                    )
                    // 列表按 updated 重排时，LazyColumn 会跟着「锚定的那一行」走：刚聊完的会话
                    // 移到最下面，整页就被往下带一点。只有在之前已经贴底时才重新贴底，
                    // 用户翻到中间看东西时不受影响。
                    val orderedIds = remember(ordered) { ordered.map { it.id } }
                    LaunchedEffect(orderedIds) {
                        // 等第一帧布局出来再判断（首次进入时 layoutInfo 还是空的）
                        val info = snapshotFlow { listState.layoutInfo }
                            .first { it.visibleItemsInfo.isNotEmpty() }
                        val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: return@LaunchedEffect
                        if (info.totalItemsCount > 0 && lastVisible >= info.totalItemsCount - 1) {
                            listState.scrollToItem((totalRows - 1).coerceAtLeast(0))
                        }
                    }
                    // 懒加载：滑到旧端（顶部）自动用 cursor 请求更早一页。不提供按钮，
                    // 没有下一页/正在加载时由 AppModel 自己吞掉，不产生额外 UI 高度。
                    LaunchedEffect(listState, model.hasMoreSessions) {
                        if (!model.hasMoreSessions) return@LaunchedEffect
                        snapshotFlow {
                            val info = listState.layoutInfo
                            (info.visibleItemsInfo.firstOrNull()?.index ?: Int.MAX_VALUE) to
                                info.visibleItemsInfo.size
                        }.collect { (firstIndex, visibleCount) ->
                            if (visibleCount > 0 && firstIndex <= 1 && model.hasMoreSessions && !model.loadingMoreSessions) {
                                model.loadMoreSessions()
                            }
                        }
                    }
                    LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                        if (grouped) {
                            orderedGroups.forEach { (dir, groupItems) ->
                                stickyHeader(key = "folder:$dir") {
                                    FolderHeader(dir, groupItems.size, model.homeDir)
                                }
                                items(groupItems, key = { it.id }) { session ->
                                    SessionRow(model, session, nowMs, onOpenCache) { onOpenSession(session) }
                                }
                            }
                        } else {
                            items(ordered, key = { it.id }) { session ->
                                SessionRow(model, session, nowMs, onOpenCache) { onOpenSession(session) }
                            }
                        }
                    }
                }
            }
            }
            ServerTabBar(model = model, onOpenLogin = { model.disconnect() })
        }
    }
}

/**
 * 底部的服务器切换：左边按可用宽度显示若干个服务器，
 * 右边固定一个服务器图标，点开是「放不下的服务器 + 登录页」。
 */
@Composable
private fun ServerTabBar(model: AppModel, onOpenLogin: () -> Unit) {
    val current = model.serverUrl
    val saved = model.savedConnectionsSorted()
    val all = (saved.filter { it.url == current } + saved.filter { it.url != current })
        .distinctBy { it.url }
    var menu by remember { mutableStateOf(false) }
    var editingUrl by remember { mutableStateOf<String?>(null) }
    val cfg = androidx.compose.ui.platform.LocalConfiguration.current
    val isTablet = model.tabletMode || cfg.smallestScreenWidthDp >= 600
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val isWide = maxWidth >= 600.dp || isTablet
        val gap = 6.dp
        val circleW = 40.dp
        val fullBase = 112.dp
        // 完整胶囊可以稍微变窄给后面的极简胶囊让位；只有被压到 72dp 以下才降级成极简胶囊。
        val fullShrinkMin = 72.dp
        val compactW = 36.dp
        val rowInner = (maxWidth - 32.dp).coerceAtLeast(0.dp)
        val pinned = model.pinnedServers
            .mapNotNull { url -> all.firstOrNull { it.url == url } }
        // 完整胶囊：手机最多 2 个、宽屏最多 3 个、平板最多 4 个，同时受实际宽度约束。
        val deviceFullCap = when {
            isTablet -> 4
            isWide -> 3
            else -> 2
        }
        val measurer = androidx.compose.ui.text.rememberTextMeasurer()
        val density = androidx.compose.ui.platform.LocalDensity.current
        val remarkStyle = MiuixTheme.textStyles.body2
        val remarkWidths = pinned.associate { conn ->
            val remark = model.serverRemark(conn.url)
            if (remark.isBlank()) {
                conn.url to 0.dp
            } else {
                val px = measurer.measure(
                    text = remark,
                    style = remarkStyle,
                    maxLines = 1,
                    softWrap = false,
                ).size.width
                conn.url to (with(density) { px.toDp() } + 24.dp)
            }
        }
        fun entryMinWidth(index: Int, full: Int): Dp {
            val conn = pinned[index]
            val remarkWidth = remarkWidths[conn.url] ?: 0.dp
            if (remarkWidth > 0.dp) return remarkWidth
            return if (index < full) fullShrinkMin else compactW
        }
        fun totalMinWidth(full: Int, count: Int): Dp {
            var total = 0.dp
            for (i in 0 until count) total += entryMinWidth(i, full)
            return total + gap * count
        }
        val maxFullByWidth = ((rowInner - circleW) / (fullBase + gap)).toInt().coerceAtLeast(0)
        var fullCount = minOf(pinned.size, deviceFullCap, maxFullByWidth)
        val budget = (rowInner - circleW - gap).coerceAtLeast(0.dp)
        while (fullCount > 0 && totalMinWidth(fullCount, pinned.size) > budget) fullCount--
        var visibleCount = pinned.size
        while (visibleCount > 0 && totalMinWidth(minOf(fullCount, visibleCount), visibleCount) > budget) {
            visibleCount--
        }
        val visiblePinned = pinned.take(visibleCount)
        val effectiveFull = minOf(fullCount, visiblePinned.size)
        val hasFlexibleFull = visiblePinned.withIndex().any { (index, conn) ->
            index < effectiveFull && model.serverRemark(conn.url).isBlank()
        }
        Row(
            Modifier
                .fillMaxWidth()
                .background(MiuixTheme.colorScheme.surfaceContainerHigh)
                // 手机底部有圆角：服务器胶囊/右下按钮左右各留出安全边距
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            visiblePinned.forEachIndexed { index, conn ->
                val selected = conn.url == current
                val remark = model.serverRemark(conn.url)
                if (remark.isNotBlank()) {
                    // 底部是拼上去的胶囊条：有备注时只显示备注胶囊，宽度跟随文字完整展示。
                    val width = remarkWidths[conn.url] ?: 0.dp
                    Box(
                        modifier = Modifier
                            .width(width)
                            .height(40.dp)
                            .squircleSurface(
                                color = if (selected) MiuixTheme.colorScheme.primary
                                else MiuixTheme.colorScheme.primary.copy(alpha = 0.16f),
                                cornerRadius = 20.dp,
                            )
                            .clickableNoRipple { if (!selected) model.switchTo(conn) }
                            .padding(horizontal = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            remark,
                            style = remarkStyle,
                            color = if (selected) MiuixTheme.colorScheme.onPrimary
                            else MiuixTheme.colorScheme.primary,
                            maxLines = 1,
                            softWrap = false,
                            textAlign = TextAlign.Center,
                        )
                    }
                } else if (index < effectiveFull) {
                    top.yukonga.miuix.kmp.basic.Surface(
                        color = if (selected) MiuixTheme.colorScheme.primary
                        else MiuixTheme.colorScheme.surfaceContainerHighest,
                        contentColor = if (selected) MiuixTheme.colorScheme.onPrimary
                        else MiuixTheme.colorScheme.onSurface,
                        shape = RoundedCornerShape(50),
                        border = if (selected) null
                        else BorderStroke(1.dp, MiuixTheme.colorScheme.outline),
                        modifier = Modifier
                            .weight(1f)
                            .clickableNoRipple { if (!selected) model.switchTo(conn) },
                    ) {
                        BoxWithConstraints(
                            Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 6.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            // 拥挤时先去掉左侧来源图标，把宽度让给服务器名显示更多字。
                            val hideIcon = maxWidth < 96.dp
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center,
                            ) {
                                if (!hideIcon) {
                                    Symbol(
                                        connectionIcon(conn.kind),
                                        contentDescription = null,
                                        modifier = Modifier.size(14.dp),
                                        tint = if (selected) MiuixTheme.colorScheme.onPrimary
                                        else MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                    )
                                    Spacer(Modifier.width(4.dp))
                                }
                                Text(
                                    hostLabel(conn.url),
                                    style = MiuixTheme.textStyles.footnote2,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                            }
                        }
                    }
                } else {
                    top.yukonga.miuix.kmp.basic.Surface(
                        color = if (selected) MiuixTheme.colorScheme.primary
                        else MiuixTheme.colorScheme.surfaceContainerHighest,
                        contentColor = if (selected) MiuixTheme.colorScheme.onPrimary
                        else MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        shape = RoundedCornerShape(50),
                        border = if (selected) null
                        else BorderStroke(1.dp, MiuixTheme.colorScheme.outline),
                        modifier = Modifier
                            .width(compactW)
                            .clickableNoRipple { if (!selected) model.switchTo(conn) },
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 3.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                        ) {
                            // 后面的短胶囊永远只显示主机尾数，不放图标。
                            Text(
                                compactServerTail(conn.url),
                                style = MiuixTheme.textStyles.footnote2,
                                fontSize = 10.sp,
                                maxLines = 1,
                                softWrap = false,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }
            }
            if (!hasFlexibleFull) Spacer(Modifier.weight(1f))
            Box {
                top.yukonga.miuix.kmp.basic.IconButton(
                    onClick = { menu = true },
                    modifier = Modifier.size(40.dp),
                    backgroundColor = MiuixTheme.colorScheme.surfaceContainerHighest,
                    cornerRadius = 20.dp,
                    minHeight = 40.dp,
                    minWidth = 40.dp,
                ) {
                    Symbol(
                        MiuixIcons.Symbol.Link,
                        contentDescription = "服务器",
                        modifier = Modifier.size(20.dp),
                        tint = MiuixTheme.colorScheme.onSurface,
                    )
                }
                top.yukonga.miuix.kmp.overlay.OverlayListPopup(
                    show = menu,
                    popupModifier = Modifier.imePadding(),
                    alignment = top.yukonga.miuix.kmp.basic.PopupPositionProvider.Align.TopEnd,
                    onDismissRequest = {
                        menu = false
                        editingUrl = null
                    },
                    maxHeight = 320.dp,
                ) {
                    top.yukonga.miuix.kmp.basic.ListPopupColumn {
                        all.forEach { conn ->
                            val pinned = conn.url in model.pinnedServers
                            val remark = model.serverRemark(conn.url)
                            if (editingUrl == conn.url) {
                                key(conn.url) {
                                    ServerRemarkEditorRow(
                                        initial = remark,
                                        onConfirm = { text ->
                                            model.updateServerRemark(conn.url, text)
                                            editingUrl = null
                                        },
                                        onCancel = { editingUrl = null },
                                    )
                                }
                            } else {
                                CompactMenuRow(
                                    label = hostLabel(conn.url),
                                    icon = connectionIcon(conn.kind),
                                    prefix = remark.takeIf { it.isNotBlank() }?.let { value ->
                                        { ServerRemarkCapsule(value) }
                                    },
                                    selected = conn.url == current,
                                    onClick = {
                                        menu = false
                                        editingUrl = null
                                        if (conn.url != current) model.switchTo(conn)
                                    },
                                    endAction = {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            top.yukonga.miuix.kmp.basic.IconButton(
                                                onClick = { editingUrl = conn.url },
                                                modifier = Modifier.size(32.dp),
                                                backgroundColor = if (remark.isNotBlank()) {
                                                    MiuixTheme.colorScheme.primary.copy(alpha = 0.16f)
                                                } else {
                                                    MiuixTheme.colorScheme.surfaceContainerHigh
                                                },
                                                cornerRadius = 16.dp,
                                                minHeight = 32.dp,
                                                minWidth = 32.dp,
                                            ) {
                                                Symbol(
                                                    MiuixIcons.Symbol.Edit,
                                                    contentDescription = "备注",
                                                    modifier = Modifier.size(16.dp),
                                                    tint = if (remark.isNotBlank()) MiuixTheme.colorScheme.primary
                                                    else MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                                )
                                            }
                                            Spacer(Modifier.width(3.dp))
                                            ServerPinButton(pinned) { model.togglePinnedServer(conn.url) }
                                        }
                                    },
                                )
                            }
                        }
                        if (all.isNotEmpty()) {
                            top.yukonga.miuix.kmp.basic.HorizontalDivider(
                                Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
                            )
                        }
                        CompactMenuRow(
                            label = "打开登录页",
                            icon = MiuixIcons.Symbol.ContactsCircle,
                            onClick = {
                                menu = false
                                onOpenLogin()
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ServerRemarkEditorRow(
    initial: String,
    onConfirm: (String) -> Unit,
    onCancel: () -> Unit,
) {
    val state = rememberTextFieldState(initial)
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        top.yukonga.miuix.kmp.basic.TextField(
            state = state,
            modifier = Modifier.weight(1f).focusRequester(focus),
            label = "备注",
            useLabelAsPlaceholder = true,
            lineLimits = TextFieldLineLimits.SingleLine,
            textStyle = MiuixTheme.textStyles.footnote1,
            insideMargin = androidx.compose.ui.unit.DpSize(width = 10.dp, height = 8.dp),
        )
        ServerCircleAction(
            icon = MiuixIcons.Symbol.Ok,
            description = "确定",
            accent = true,
            onClick = { onConfirm(state.text.toString()) },
        )
        Spacer(Modifier.width(3.dp))
        ServerCircleAction(
            icon = MiuixIcons.Symbol.Close1,
            description = "取消",
            accent = false,
            onClick = onCancel,
        )
    }
}

@Composable
private fun ServerCircleAction(
    icon: top.yukonga.miuix.kmp.symbol.VariableSymbol,
    description: String,
    accent: Boolean,
    onClick: () -> Unit,
) {
    top.yukonga.miuix.kmp.basic.IconButton(
        onClick = onClick,
        modifier = Modifier.size(32.dp),
        backgroundColor = if (accent) MiuixTheme.colorScheme.primary
        else MiuixTheme.colorScheme.surfaceContainerHigh,
        cornerRadius = 16.dp,
        minHeight = 32.dp,
        minWidth = 32.dp,
    ) {
        Symbol(
            icon,
            contentDescription = description,
            modifier = Modifier.size(16.dp),
            tint = if (accent) MiuixTheme.colorScheme.onPrimary
            else MiuixTheme.colorScheme.onSurfaceSecondary,
        )
    }
}

@Composable
private fun ServerPinButton(pinned: Boolean, onToggle: () -> Unit) {
    top.yukonga.miuix.kmp.basic.IconButton(
        onClick = onToggle,
        modifier = Modifier.size(32.dp),
        backgroundColor = if (pinned) MiuixTheme.colorScheme.primary.copy(alpha = 0.16f)
        else MiuixTheme.colorScheme.surfaceContainerHigh,
        cornerRadius = 16.dp,
        minHeight = 32.dp,
        minWidth = 32.dp,
    ) {
        Symbol(
            // 空心 Pin = 未置顶；FrequentlyUsed（实心 Pin）= 已置顶
            if (pinned) MiuixIcons.Symbol.FrequentlyUsed else MiuixIcons.Symbol.Pin,
            contentDescription = if (pinned) "取消置顶" else "置顶到底部",
            modifier = Modifier.size(16.dp),
            tint = if (pinned) MiuixTheme.colorScheme.primary
            else MiuixTheme.colorScheme.onSurfaceSecondary,
        )
    }
}

@Composable
private fun StatLine(label: String, value: String) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.onSurfaceSecondary,
            modifier = Modifier.weight(1f),
        )
        Text(value, style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurface)
    }
}

private fun compactServerTail(url: String): String {
    val host = url.removePrefix("https://").removePrefix("http://")
        .trimEnd('/').substringBefore('/').substringBefore(':')
    val digits = host.filter { it.isDigit() }
    return when {
        digits.length >= 2 -> digits.takeLast(3)
        digits.isNotEmpty() -> digits
        else -> host.takeLast(2).ifBlank { "…" }
    }
}

@Composable
private fun TopBarCircle(
    icon: top.yukonga.miuix.kmp.symbol.VariableSymbol,
    description: String,
    accent: Boolean = false,
    onClick: () -> Unit,
) {
    top.yukonga.miuix.kmp.basic.IconButton(
        onClick = onClick,
        modifier = Modifier.size(40.dp),
        backgroundColor = if (accent) {
            MiuixTheme.colorScheme.primary
        } else {
            MiuixTheme.colorScheme.surfaceContainerHigh
        },
        cornerRadius = 20.dp,
        minHeight = 40.dp,
        minWidth = 40.dp,
    ) {
        top.yukonga.miuix.kmp.symbol.Symbol(
            symbol = icon,
            contentDescription = description,
            tint = if (accent) MiuixTheme.colorScheme.onPrimary else MiuixTheme.colorScheme.onSurface,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun RunningHeader(count: Int) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(MiuixTheme.colorScheme.background)
            .padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(8.dp)
                .background(MiuixTheme.colorScheme.primary, RoundedCornerShape(4.dp)),
        )
        Spacer(Modifier.size(7.dp))
        Text(
            "活跃",
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.primary,
            modifier = Modifier.weight(1f),
        )
        Text(
            "$count",
            style = MiuixTheme.textStyles.footnote2,
            color = MiuixTheme.colorScheme.primary,
        )
    }
}

@Composable
private fun RecentHeader() {
    Row(
        Modifier
            .fillMaxWidth()
            .background(MiuixTheme.colorScheme.background)
            .padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Symbol(
            MiuixIcons.Symbol.WorldClock,
            contentDescription = null,
            modifier = Modifier.size(15.dp),
            tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
        Spacer(Modifier.size(6.dp))
        Text(
            "最近",
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            modifier = Modifier.weight(1f),
        )
        Text(
            "没有运行中的会话",
            style = MiuixTheme.textStyles.footnote2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.7f),
        )
    }
}

@Composable
private fun FolderHeader(dir: String, count: Int, home: String) {
    val homePrefix = home.trimEnd('/')
    val label = when {
        homePrefix.isNotEmpty() && dir.trimEnd('/') == homePrefix -> "~"
        homePrefix.isNotEmpty() && dir.startsWith("$homePrefix/") -> dir.removePrefix("$homePrefix/")
        else -> dir
    }
    Row(
        Modifier
            .fillMaxWidth()
            .background(MiuixTheme.colorScheme.background)
            .padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Symbol(
            MiuixIcons.Symbol.Folder,
            contentDescription = null,
            modifier = Modifier.size(15.dp),
            tint = MiuixTheme.colorScheme.secondary,
        )
        Spacer(Modifier.size(6.dp))
        Column(Modifier.weight(1f)) {
            Text(
                label,
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (label != dir) {
                Text(
                    dir,
                    style = MiuixTheme.textStyles.footnote2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.7f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Text(
            "$count",
            style = MiuixTheme.textStyles.footnote2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
    }
}

@Composable
private fun SessionRow(
    model: AppModel,
    session: SessionInfo,
    nowMs: Long,
    onOpenCache: (SessionInfo) -> Unit,
    onOpen: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var rename by remember { mutableStateOf(false) }
    var moving by remember { mutableStateOf(false) }
    var movePath by remember { mutableStateOf("") }
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    // 边框跟「活跃」一致：刚结束的会话在宽限期内仍然高亮，不会一停就没边框
    val active = model.isHot(session.id, nowMs)
    // 真正在跑的时候取消置顶没有意义（它仍然在跑），只有「已结束但还算活跃」时才提供
    val hotActive = active && !model.isActive(session.id)

    BoxWithConstraints(Modifier.fillMaxWidth()) {
    // 分栏极窄时（手机开平板模式）：按可用宽度丢掉次要元素，宽度用 dp 判断，与 DPI 无关。
    val narrow = maxWidth < 280.dp
    val hideRate = narrow
    Row(
        Modifier
            .fillMaxWidth()
            .padding(
                horizontal = if (narrow) 3.dp else 8.dp,
                vertical = if (narrow) 1.dp else 3.dp,
            )
            .squircleSurface(
                color = if (active) MiuixTheme.colorScheme.primary.copy(alpha = 0.22f)
                else AndrocColor.RowCard,
                cornerRadius = 16.dp,
            )
            .clickableNoRipple(onOpen)
            .padding(
                start = if (narrow) 5.dp else 8.dp,
                end = if (narrow) 1.dp else 2.dp,
                top = if (narrow) 4.dp else 7.dp,
                bottom = if (narrow) 4.dp else 7.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (!hideRate) {
            val rate = session.tokens?.hitRate ?: 0.0
            val dark = MiuixTheme.colorScheme.background.luminanceIsDark()
            val rateTint = if (rate <= 0.0) MiuixTheme.colorScheme.onSurfaceVariantSummary else rateColor(rate, dark)
            // 左：命中率按钮（整块可点，进入缓存页）
            Box(
                modifier = Modifier
                    .width(44.dp)
                    .squircleSurface(
                        color = rateTint.copy(alpha = 0.16f),
                        cornerRadius = 16.dp,
                    )
                    .clickableNoRipple { onOpenCache(session) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    rateLabelSafe(rate),
                    style = MiuixTheme.textStyles.body2,
                    fontWeight = FontWeight.SemiBold,
                    color = rateTint,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                )
            }
            Spacer(Modifier.width(10.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(
                session.shortTitle,
                style = if (narrow) MiuixTheme.textStyles.footnote1
                else MiuixTheme.textStyles.body1,
                fontWeight = FontWeight.Medium,
                fontSize = if (narrow) AndrocTextSize.Detail else 15.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                buildList {
                    add(session.directory.substringAfterLast('/').ifBlank { session.directory })
                    add(session.model?.let { modelDisplay(it, model.modelGroupById) }?.takeIf { it.isNotBlank() }
                        ?: session.agent.ifBlank { "—" })
                    session.tokens?.let { add(formatTokens(it.input + it.cacheRead) + " tok") }
                    add(formatRelative(session.updated))
                }.joinToString("  ·  "),
                style = MiuixTheme.textStyles.footnote2,
                fontSize = if (narrow) AndrocTextSize.Badge else 12.sp,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        // 右：三个点；极窄分栏时直接去掉，把宽度全给文字
        if (!narrow) {
            val rowItems = buildList {
                // 只有「活跃」（正在跑或刚结束还在宽限期内、且没被手动取消）时才提供取消置顶
                if (hotActive) add("unpin" to "取消置顶")
                add("rename" to "重命名")
                add("fork" to "分叉会话")
                add("export" to "导出会话")
                add("move" to "移动目录")
                add("diff" to "会话改动")
                add(if (session.archived) "unarchive" to "恢复会话" else "archive" to "归档")
                add("delete" to "删除")
            }
            val rowIcons = buildMap {
                if (hotActive) put("unpin", MiuixIcons.Symbol.Pin)
                put("rename", MiuixIcons.Symbol.Edit)
                put("fork", MiuixIcons.Symbol.Share)
                put("export", MiuixIcons.Symbol.File)
                put("move", MiuixIcons.Symbol.Folder)
                put("diff", MiuixIcons.Symbol.File)
                put("archive", MiuixIcons.Symbol.File)
                put("unarchive", MiuixIcons.Symbol.File)
                put("delete", MiuixIcons.Symbol.Delete)
            }
            Box {
                top.yukonga.miuix.kmp.basic.IconButton(
                    onClick = { menu = true },
                    modifier = Modifier.size(30.dp),
                    backgroundColor = Color.Transparent,
                    minHeight = 30.dp,
                    minWidth = 30.dp,
                ) {
                    Symbol(
                        MiuixIcons.Symbol.More,
                        contentDescription = "更多",
                        modifier = Modifier.size(17.dp),
                        tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
                top.yukonga.miuix.kmp.overlay.OverlayListPopup(
                    show = menu,
                    alignment = top.yukonga.miuix.kmp.basic.PopupPositionProvider.Align.TopEnd,
                    onDismissRequest = { menu = false },
                    // 菜单按内容自适应，但不能无限长：超过一屏的一半就在菜单内滚动
                    maxHeight = 320.dp,
                ) {
                    top.yukonga.miuix.kmp.basic.ListPopupColumn {
                        rowItems.forEach { (value, label) ->
                            CompactMenuRow(
                                label = label,
                                icon = rowIcons[value],
                                onClick = {
                                    menu = false
                                    when (value) {
                                        "unpin" -> model.cancelHot(session.id)
                                        "rename" -> rename = true
                                        "fork" -> model.forkSession(session.id)
                                        "export" -> scope.launch {
                                            model.exportSession(session.id)?.let {
                                                shareText(context, it, "session-${session.id}")
                                            }
                                        }
                                        "move" -> {
                                            movePath = session.directory
                                            moving = true
                                        }
                                        "diff" -> model.loadSessionDiff(session.id)
                                        "archive" -> model.archiveSession(session.id, true)
                                        "unarchive" -> model.archiveSession(session.id, false)
                                        "delete" -> confirmDelete = true
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }
    }

    model.sessionDiff?.let { files ->
        AppDialog(
            onDismissRequest = { model.clearSessionDiff() },
            title = { Text("会话改动", style = MiuixTheme.textStyles.title3) },
            text = {
                Column {
                    if (files.isEmpty()) {
                        Text(
                            "本轮没有文件改动",
                            style = MiuixTheme.textStyles.footnote1,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                    }
                    files.forEach { f ->
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                when (f.status) {
                                    "added" -> "A"
                                    "deleted" -> "D"
                                    else -> "M"
                                },
                                style = MiuixTheme.textStyles.footnote2,
                                color = MiuixTheme.colorScheme.primary,
                                modifier = Modifier.width(18.dp),
                            )
                            Text(
                                f.file,
                                style = MiuixTheme.textStyles.footnote1,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                "+${f.additions} −${f.deletions}",
                                style = MiuixTheme.textStyles.footnote2,
                                color = MiuixTheme.colorScheme.onSurfaceSecondary,
                            )
                        }
                    }
                }
            },
            confirmButton = {
                top.yukonga.miuix.kmp.basic.Button(
                    onClick = { model.clearSessionDiff() },
                    colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.buttonColors(),
                ) {
                    Text("关闭", style = MiuixTheme.textStyles.button)
                }
            },
        )
    }

    model.sessionStats?.let { stats ->
        AppDialog(
            onDismissRequest = { model.clearSessionStats() },
            title = { Text("会话统计", style = MiuixTheme.textStyles.title3) },
            text = {
                Column {
                    StatLine("会话", "${stats.sessions}")
                    StatLine("子代理", "${stats.subagents}")
                    StatLine("提问", "${stats.prompts}")
                    StatLine("步骤", "${stats.steps}")
                    StatLine(
                        "Token",
                        stats.tokens?.let {
                            formatTokens(it.input + it.output + it.cacheRead)
                        } ?: "—",
                    )
                    StatLine("花费", com.a2heng.androc.ui.data.formatCost(stats.cost))
                    StatLine("活跃天数", "${stats.activeDays}")
                    StatLine("连续天数", "${stats.streak}")
                }
            },
            confirmButton = {
                top.yukonga.miuix.kmp.basic.Button(
                    onClick = { model.clearSessionStats() },
                    colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.buttonColors(),
                ) {
                    Text("关闭", style = MiuixTheme.textStyles.button)
                }
            },
        )
    }

    if (moving) {
        val moveState = androidx.compose.foundation.text.input.rememberTextFieldState(movePath)
        LaunchedEffect(moveState) {
            snapshotFlow { moveState.text.toString() }.collect { movePath = it }
        }
        AppDialog(
            onDismissRequest = { moving = false },
            title = { Text("移动会话", style = MiuixTheme.textStyles.title3) },
            text = {
                Column {
                    Text(
                        "目标目录",
                        style = MiuixTheme.textStyles.footnote2,
                        color = MiuixTheme.colorScheme.onSurfaceSecondary,
                    )
                    Spacer(Modifier.height(6.dp))
                    top.yukonga.miuix.kmp.basic.TextField(
                        state = moveState,
                        modifier = Modifier.fillMaxWidth(),
                        textStyle = MiuixTheme.textStyles.footnote1,
                        insideMargin = androidx.compose.ui.unit.DpSize(12.dp, 10.dp),
                    )
                }
            },
            confirmButton = {
                top.yukonga.miuix.kmp.basic.Button(
                    onClick = {
                        model.moveSession(session.id, movePath)
                        moving = false
                    },
                    colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.buttonColors(),
                ) {
                    Text("移动", style = MiuixTheme.textStyles.button)
                }
            },
            dismissButton = {
                top.yukonga.miuix.kmp.basic.Button(
                    onClick = { moving = false },
                    colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.buttonColors(),
                ) {
                    Text("取消", style = MiuixTheme.textStyles.button)
                }
            },
        )
    }

    if (confirmDelete) {
        AppDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("删除会话？", style = MiuixTheme.textStyles.title3) },
            text = { Text(session.shortTitle, style = MiuixTheme.textStyles.body1, color = MiuixTheme.colorScheme.onSurfaceSecondary) },
            confirmButton = {
                top.yukonga.miuix.kmp.basic.Button(
                    onClick = {
                    confirmDelete = false
                    model.deleteSession(session.id)
                    },
                    modifier = Modifier,
                    enabled = true,
                    colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.buttonColors(contentColor = top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme.error),
                ) {
                    top.yukonga.miuix.kmp.basic.Text(
                        text = "删除",
                        style = top.yukonga.miuix.kmp.theme.MiuixTheme.textStyles.button,
                    )
                }
            },
            dismissButton = { top.yukonga.miuix.kmp.basic.Button(
                onClick = { confirmDelete = false },
                modifier = Modifier,
                enabled = true,
                colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.buttonColors(),
            ) {
                top.yukonga.miuix.kmp.basic.Text(
                    text = "取消",
                    style = top.yukonga.miuix.kmp.theme.MiuixTheme.textStyles.button,
                )
            } },
        )
    }

    if (rename) {
        var title by remember { mutableStateOf(session.shortTitle) }
        AppDialog(
            onDismissRequest = { rename = false },
            title = { Text("重命名会话", style = MiuixTheme.textStyles.title3) },
            text = {
                val titleState = androidx.compose.foundation.text.input.rememberTextFieldState(title)
                var titleLast by remember { mutableStateOf(title) }
                LaunchedEffect(title) {
                    if (title != titleLast && titleState.text.toString() != title) {
                        titleState.setTextAndPlaceCursorAtEnd(title)
                    }
                }
                LaunchedEffect(titleState) {
                    snapshotFlow { titleState.text.toString() }.collect { text ->
                        if (text != title) {
                            titleLast = text
                            title = text
                        }
                    }
                }
                top.yukonga.miuix.kmp.basic.TextField(
                    state = titleState,
                    modifier = Modifier.fillMaxWidth(),
                    lineLimits = androidx.compose.foundation.text.input.TextFieldLineLimits.SingleLine,
                )
            },
            confirmButton = {
                top.yukonga.miuix.kmp.basic.Button(
                    onClick = {
                    rename = false
                    if (title.isNotBlank()) model.renameSession(session.id, title)
                    },
                    modifier = Modifier,
                    enabled = title.isNotBlank(),
                    colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.buttonColorsPrimary(),
                ) {
                    top.yukonga.miuix.kmp.basic.Text(
                        text = "保存",
                        style = top.yukonga.miuix.kmp.theme.MiuixTheme.textStyles.button,
                    )
                }
            },
            dismissButton = { top.yukonga.miuix.kmp.basic.Button(
                onClick = { rename = false },
                modifier = Modifier,
                enabled = true,
                colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.buttonColors(),
            ) {
                top.yukonga.miuix.kmp.basic.Text(
                    text = "取消",
                    style = top.yukonga.miuix.kmp.theme.MiuixTheme.textStyles.button,
                )
            } },
        )
    }
}

private fun rateLabelSafe(rate: Double): String =
    if (rate <= 0.0) "—" else String.format(java.util.Locale.getDefault(), "%.0f%%", rate)
