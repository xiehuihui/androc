package com.a2heng.androc.ui.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import android.widget.Toast
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.AccountsSync
import top.yukonga.miuix.kmp.icon.symbol.Info
import top.yukonga.miuix.kmp.icon.symbol.Add
import top.yukonga.miuix.kmp.icon.symbol.ArrowDown
import top.yukonga.miuix.kmp.icon.symbol.Back
import top.yukonga.miuix.kmp.icon.symbol.Close1
import top.yukonga.miuix.kmp.icon.symbol.ExpandList
import top.yukonga.miuix.kmp.icon.symbol.Install
import top.yukonga.miuix.kmp.icon.symbol.Edit
import top.yukonga.miuix.kmp.icon.symbol.File
import top.yukonga.miuix.kmp.icon.symbol.Folder
import top.yukonga.miuix.kmp.icon.symbol.Merge
import top.yukonga.miuix.kmp.icon.symbol.Image
import top.yukonga.miuix.kmp.icon.symbol.Pause
import top.yukonga.miuix.kmp.icon.symbol.Send
import top.yukonga.miuix.kmp.symbol.Symbol
import top.yukonga.miuix.kmp.squircle.squircleSurface
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Surface
import top.yukonga.miuix.kmp.basic.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.navigationevent.compose.rememberNavigationEventState
import androidx.navigationevent.compose.NavigationEventHandler
import androidx.navigationevent.NavigationEventTransitionState
import androidx.navigationevent.NavigationEventInfo
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.unit.sp
import com.a2heng.androc.ui.data.AppModel
import com.a2heng.androc.ui.data.Attachment
import com.a2heng.androc.ui.data.CommandInfo
import com.a2heng.androc.ui.data.ContextUsage
import com.a2heng.androc.ui.data.FormField
import com.a2heng.androc.ui.data.FormInfo
import com.a2heng.androc.ui.data.Msg
import com.a2heng.androc.ui.data.Part
import com.a2heng.androc.ui.data.SessionInfo
import com.a2heng.androc.ui.data.Tokens
import com.a2heng.androc.ui.data.formatCost
import com.a2heng.androc.ui.data.formatTokens
import com.a2heng.androc.ui.data.rateLabel
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.math.roundToInt


/** 聊天页四角圆形按钮统一尺寸：左上返回、右上媒体、左下加号、右下发送/停止。 */
private val CornerButtonSize = 40.dp
private val CornerButtonRadius = 20.dp

@Composable
fun ChatScreen(
    model: AppModel,
    session: SessionInfo,
    wide: Boolean = false,
    standalone: Boolean = false,
    onClose: () -> Unit = {},
) {
    var input by remember(session.id) { mutableStateOf(model.draft(session.id)) }
    var pickModel by remember { mutableStateOf(false) }
    var pickAgent by remember { mutableStateOf(false) }
    var revertTarget by remember { mutableStateOf<Msg?>(null) }
    var selectedDetail by remember(session.id) { mutableStateOf<DetailCardRef?>(null) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    // 离开输入场景时同时清焦点再收键盘：只 hide 不清焦点的话，返回页面/关闭弹层时
    // 系统会因为输入框仍有焦点而把键盘重新弹出来，造成上下跳动。
    val dismissKeyboard: () -> Unit = {
        focusManager.clearFocus()
        keyboard?.hide()
    }
    // 详情卡按当前会话顺序收集；左右滑动直接在这条序列里切换上一张/下一张。
    // 不把 liveReasoning 作为 key，避免流式输出每个 token 都让整个聊天页重组。
    val detailCards = remember(model.messages, model.statusNotice) {
        buildDetailCards(model.messages, model.statusNotice) { model.displayMessage(it, "") }
    }
    val openNote: (String, String, Boolean) -> Unit = { title, body, markdown ->
        dismissKeyboard()
        selectedDetail = detailCards.lastOrNull {
            it is DetailCardRef.Note && it.title == title && it.body == body
        } ?: DetailCardRef.Note("note:adhoc:${title}:${body.hashCode()}", title, body, markdown)
    }
    val openReasoning: (String) -> Unit = { text ->
        dismissKeyboard()
        selectedDetail = detailCards.lastOrNull { ref ->
            ref is DetailCardRef.Reasoning &&
                resolveReasoning(model.messages, ref) { model.displayMessage(it) }?.second?.text == text
        } ?: DetailCardRef.Note("note:reasoning:${text.hashCode()}", "思考", text, markdown = true)
    }
    val openTool: (Part.Tool) -> Unit = { tool ->
        dismissKeyboard()
        selectedDetail = DetailCardRef.Tool(tool.toolID)
    }
    // 文本里的路径/媒体链接：文件夹 → 文件页对应目录；文件 → 统一预览 Activity。
    // 支持 file://、~/、绝对路径，以及相对当前会话目录的路径。
    val openPath: (String) -> Unit = { raw ->
        dismissKeyboard()
        scope.launch {
            openLocalPath(context, model, raw, session.directory, model.homeDir, session.id)
        }
    }

    var showCommands by remember { mutableStateOf(false) }
    var showUsage by remember { mutableStateOf(false) }
    var showFilePicker by remember { mutableStateOf(false) }
    var backProgress by remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    var backEdge by remember { androidx.compose.runtime.mutableIntStateOf(androidx.activity.BackEventCompat.EDGE_LEFT) }
    // Nav3 的 NavDisplay 会把真实的返回栈放进 backInfo；这里没有栈，
    // 至少告诉系统“退回列表”是一个有效的返回目标。
    val navBackState = rememberNavigationEventState(
        currentInfo = NavigationEventInfo.None,
        backInfo = listOf(NavigationEventInfo.None),
    )
    var shellsExpanded by remember { mutableStateOf(false) }
    var goalExpanded by remember { mutableStateOf(false) }
    val runningShells = model.shells.filter { it.sessionID == session.id }
    val goal = model.goal
    var confirmStop by remember { mutableStateOf(false) }
    LaunchedEffect(runningShells.isEmpty()) {
        if (runningShells.isEmpty()) shellsExpanded = false
    }
    LaunchedEffect(goal?.id) {
        if (goal == null) goalExpanded = false
    }
    val deviceCorner = rememberDeviceCornerRadius()
    val listState = rememberLazyListState()
    // 调试：拖动调整聊天内容宽度（dp），0 表示自适应屏幕；用于验证不同宽度下的分列
    var simWidth by rememberSaveable { mutableStateOf(0f) }

    // 键盘只跟随「用户手势」：列表一离开底部就收起；只有在底部再往下拉才弹出。
    // 内容流式增长、程序滚动都不触发，避免正文/工具输出把键盘顶来顶去。
    // Android 的 IME 高度由系统控制，只能 show()/hide()，不能逐像素跟手。
    // 输入法先于页面返回：键盘开着时返回只收键盘，不退出会话。
    val dismissImeNow by androidx.compose.runtime.rememberUpdatedState(dismissKeyboard)
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_PAUSE) {
        // 进别的 Activity / 回桌面时顺手清掉焦点，回来时键盘不会自己再弹出来。
        dismissImeNow()
    }
    val density = LocalDensity.current
    val imeVisible = WindowInsets.ime.getBottom(density) > 0
    val imeVisibleState by androidx.compose.runtime.rememberUpdatedState(imeVisible)
    val composerFocus = remember { FocusRequester() }
    val atBottom by remember { derivedStateOf { !listState.canScrollBackward } }

    // 不在底部时冻结 live 内容：否则新的文字会不断改变底部 item 的高度，
    // 把用户正在看的那一行顶下去。回到/滑到底部后自动解冻。
    var frozenLive by remember(session.id) { mutableStateOf<FrozenLive?>(null) }
    // 流式内容每个 token 都会变；列表只需要知道「有没有」，布尔不变时整页不重组。
    val hasLive by remember(session.id, model) {
        derivedStateOf {
            frozenLive != null || model.sending ||
                model.liveText.isNotBlank() || model.liveReasoning.isNotBlank()
        }
    }
    LaunchedEffect(session.id, atBottom, model.sending) {
        when {
            !atBottom && frozenLive == null &&
                (model.sending || model.liveText.isNotBlank() || model.liveReasoning.isNotBlank()) ->
                frozenLive = FrozenLive(model.liveAssistantId, model.liveText, model.liveReasoning)
            atBottom || !model.sending -> frozenLive = null
        }
    }
    val attachments = remember { mutableStateListOf<Attachment>() }
    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        if (uris.isNotEmpty()) {
            scope.launch {
                uris.take((6 - attachments.size).coerceAtLeast(0)).forEach { uri ->
                    val att = withContext(Dispatchers.IO) { loadImageAttachment(context, uri) }
                    if (att != null) attachments.add(att)
                }
            }
        }
    }

    // 其它 App 分享进来的文本 / 图片
    LaunchedEffect(model.pendingDraft, model.pendingAttachment) {
        if (model.pendingDraft != null || model.pendingAttachment != null) {
            val (text, image) = model.consumeDraft()
            if (!text.isNullOrBlank()) input = text
            if (image != null) attachments.add(image)
        }
    }

    LaunchedEffect(session.id) { model.loadMeta(session.directory) }
    // 回合进行中每 5 秒和服务端对账一次：SSE 漏掉「本轮结束」时自动收尾，不用退出会话再进
    LaunchedEffect(session.id, model.sending) {
        while (model.sending) {
            kotlinx.coroutines.delay(5000)
            if (model.sending && model.inForeground) model.reconcileActiveState()
        }
    }
    LaunchedEffect(input, session.id) { model.saveDraft(session.id, input) }

    LaunchedEffect(session.id) {
        while (true) {
            model.refreshShells()
            kotlinx.coroutines.delay(3000)
        }
    }

    // 发出 pending / 新消息后回到最底部（reverseLayout 的 0 就是底部）
    // 只在队列变多时滚到底，队列被取走/撤回时不要来回跳
    var lastQueueSize by remember(session.id) { mutableStateOf(0) }
    LaunchedEffect(model.queue.size) {
        // 只有本来就在底部才跟随队列；正在看历史时不要被新的 pending 拽回去。
        if (model.queue.size > lastQueueSize && model.queue.isNotEmpty() && !listState.canScrollBackward) {
            listState.animateScrollToItem(0)
        }
        lastQueueSize = model.queue.size
    }

    // 滚动到最上面（reverseLayout 的末尾）时，继续往更早翻一页
    LaunchedEffect(listState) {
        snapshotFlow {
            val info = listState.layoutInfo
            (info.visibleItemsInfo.lastOrNull()?.index ?: 0) to info.totalItemsCount
        }.collect { (last, total) ->
            if (total > 0 && last >= total - 4) model.loadOlderMessages()
        }
    }

    val pendingPermissions = model.permissions.filter { it.sessionID == session.id }
    val pendingForms = model.forms.filter { it.sessionID == session.id }
    // 通过 API 新建的会话在服务端没有 model 字段，从最后一条 assistant 消息里补
    val messages = model.messages
    val effectiveModel = session.model ?: remember(messages) { messages.lastOrNull { it.model != null }?.model }
    val isGoModel = effectiveModel?.providerID == "opencode-go"
    val goMonthly = if (isGoModel) model.goLimits?.go?.monthly else null
    LaunchedEffect(isGoModel, session.id) {
        if (isGoModel) model.loadGoUsage(session.directory)
    }
    val lastTokens = remember(messages) { messages.lastOrNull { it.isAssistant && it.tokens != null }?.tokens }
    // 命中率直接取服务端会话级汇总（与会话列表同源）；不再用本页消息临时拼一个数，
    // 否则列表里已经是新值、底栏还停在旧口径。
    val aggregateTokens = session.tokens
    val contextLimit = effectiveModel?.let { model.contextLimits[it.id] } ?: 0L
    val contextUsed = (lastTokens?.input ?: 0L) + (lastTokens?.cacheRead ?: 0L) + (lastTokens?.cacheWrite ?: 0L)
    val contextPct = if (contextLimit > 0 && contextUsed > 0) {
        (contextUsed * 100.0 / contextLimit).coerceIn(0.0, 100.0)
    } else {
        null
    }
    val contextColor = contextPct?.let {
        contextUsageColor(it, MiuixTheme.colorScheme.background.luminanceIsDark())
    } ?: MiuixTheme.colorScheme.onSurfaceVariantSummary
    if (!standalone) {
    // 新版 NavigationEvent 管线（Navigation 3 / Material3 同款），
    // 不再用已废弃的 PredictiveBackHandler。
    LaunchedEffect(navBackState) {
        snapshotFlow { navBackState.transitionState }.collect { ts ->
            if (ts is NavigationEventTransitionState.InProgress) {
                val ev = ts.latestEvent
                backProgress = ev.progress
                backEdge = if (ev.swipeEdge == 1) {
                    androidx.activity.BackEventCompat.EDGE_RIGHT
                } else {
                    androidx.activity.BackEventCompat.EDGE_LEFT
                }
            } else {
                backProgress = 0f
            }
        }
    }
    NavigationEventHandler(
        state = navBackState,
        isBackEnabled = !imeVisibleState,
        onBackCancelled = {
            backProgress = 0f
        },
        onBackCompleted = {
            val startP = backProgress.coerceIn(0f, 1f)
            scope.launch {
                androidx.compose.animation.core.animate(
                    startP,
                    1f,
                    animationSpec = tween(160, easing = androidx.compose.animation.core.FastOutSlowInEasing),
                ) { value, _ -> backProgress = value }
                model.closeSession()
                model.refreshSessions()
            }
        },
    )
    }

    Scaffold(
        modifier = Modifier.graphicsLayer {
            val p = backProgress.coerceIn(0f, 1f)
            if (p > 0f) {
                val direction = if (backEdge == androidx.activity.BackEventCompat.EDGE_RIGHT) -1f else 1f
                translationX = size.width * p * direction
                val scale = 1f - 0.18f * p
                scaleX = scale
                scaleY = scale
                shape = RoundedCornerShape(deviceCorner * p)
                clip = true
            }
        },
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            Surface(
                // 和会话列表顶栏同一档
                color = MiuixTheme.colorScheme.surfaceContainerHighest,
            ) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .then(
                            if (wide) Modifier
                            else Modifier.windowInsetsPadding(WindowInsets.statusBars),
                        )
                        // 和列表顶栏同高，底下那条线才能对齐
                        .heightIn(min = 56.dp)
                        .padding(start = 6.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    top.yukonga.miuix.kmp.basic.IconButton(
                        onClick = {
                            if (standalone) {
                                onClose()
                            } else {
                                model.closeSession()
                                model.refreshSessions()
                            }
                        },
                        modifier = Modifier.size(CornerButtonSize),
                        backgroundColor = MiuixTheme.colorScheme.surfaceContainerHigh,
                        cornerRadius = CornerButtonRadius,
                        minHeight = CornerButtonSize,
                        minWidth = CornerButtonSize,
                    ) {
                        Symbol(
                            MiuixIcons.Symbol.Back,
                            contentDescription = "返回",
                            tint = MiuixTheme.colorScheme.onSurface,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    // 标题带上项目名，避免在同名会话之间走错。
                    val projectName = session.directory.trimEnd('/')
                        .substringAfterLast('/')
                        .ifBlank { session.directory }
                    val titleText = if (projectName.isBlank()) session.shortTitle
                    else "$projectName · ${session.shortTitle}"
                    if (wide) {
                        // 宽屏：标题 + 模型/模式压成一行，顶栏高度和左侧按钮条对齐
                        Text(
                            titleText,
                            style = MiuixTheme.textStyles.title4,
                            fontWeight = FontWeight.Bold,
                            color = MiuixTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(8.dp))
                        Row(
                            Modifier.widthIn(max = 320.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ModelControlCard(
                                model = model,
                                session = session,
                                onClick = {
                                    model.loadMeta(session.directory)
                                    pickModel = true
                                },
                                modifier = Modifier.weight(1f),
                                compact = true,
                            )
                            AgentMenu(
                                model = model,
                                expanded = pickAgent,
                                onDismiss = { pickAgent = false },
                            ) {
                                AgentControlCard(
                                    model = model,
                                    session = session,
                                    fill = false,
                                    compact = true,
                                    onClick = {
                                        model.loadMeta(session.directory)
                                        pickAgent = true
                                    },
                                )
                            }
                        }
                    } else {
                        Column(
                            Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                titleText,
                                style = MiuixTheme.textStyles.title4,
                                fontWeight = FontWeight.Bold,
                                color = MiuixTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                ModelControlCard(
                                    model = model,
                                    session = session,
                                    onClick = {
                                        model.loadMeta(session.directory)
                                        pickModel = true
                                    },
                                    modifier = Modifier.weight(1f),
                                    compact = true,
                                )
                                AgentMenu(
                                    model = model,
                                    expanded = pickAgent,
                                    onDismiss = { pickAgent = false },
                                ) {
                                    AgentControlCard(
                                        model = model,
                                        session = session,
                                        fill = false,
                                        compact = true,
                                        onClick = {
                                            model.loadMeta(session.directory)
                                            pickAgent = true
                                        },
                                    )
                                }
                            }
                        }
                    }
                    top.yukonga.miuix.kmp.basic.IconButton(
                        onClick = {
                            model.closeFile()
                            com.a2heng.androc.ui.MediaActivity.start(context, session)
                        },
                        modifier = Modifier.size(CornerButtonSize),
                        backgroundColor = MiuixTheme.colorScheme.surfaceContainerHigh,
                        cornerRadius = CornerButtonRadius,
                        minHeight = CornerButtonSize,
                        minWidth = CornerButtonSize,
                    ) {
                        Symbol(
                            MiuixIcons.Symbol.Image,
                            contentDescription = "会话媒体",
                            modifier = Modifier.size(20.dp),
                            tint = MiuixTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
            // 和列表顶栏一样，底下有一条分界线
            top.yukonga.miuix.kmp.basic.HorizontalDivider(color = MiuixTheme.colorScheme.outline)
        },
        bottomBar = {
            Column {
            if (model.current?.revertMessageID?.isNotBlank() == true) {
                RevertNoticeBar(onUndo = { model.clearRevert() })
            }
            ChatComposer(
                model = model,
                busy = model.sending,
                value = input,
                onChange = { input = it },
                attachments = attachments,
                onPickImage = { imagePicker.launch("image/*") },
                onPickFile = { showFilePicker = true },
                onPickCommand = { showCommands = true; model.loadMeta(session.directory) },
                onRemoveAttachment = { attachments.removeAt(it) },
                onStop = { confirmStop = true },
                focusRequester = composerFocus,
                showInput = true,
                onSend = {
                    val text = input.trim()
                    if (text.isNotEmpty() || attachments.isNotEmpty()) {
                        input = ""
                        // 用「服务端命令 + 客户端内建命令」合并后的列表判断：
                        // compact 这类命令不在 /api/command 里，只看 model.commands 会被当成普通文本发出去。
                        // 命令必须带斜杠：裸写的 compact / interrupt 等一律当普通文本发出去，避免误触发。
                        val cmd = allCommands(model).firstOrNull {
                            text == "/" + it.name || text.startsWith("/" + it.name + " ")
                        }
                        if (cmd != null) {
                            when (cmd.name) {
                                "compact" -> model.compactSession()
                                "interrupt" -> model.interrupt()
                                "model" -> pickModel = true
                                "agent" -> pickAgent = true
                                "reload" -> model.reloadConfig()
                                "usage" -> {
                                    if (resolvedModel(model, session)?.providerID == "opencode-go") {
                                        model.loadGoUsage(session.directory, force = true)
                                        showUsage = true
                                    } else {
                                        Toast.makeText(
                                            context,
                                            "当前模型不是 OpenCode Go，没有 Go 额度",
                                            Toast.LENGTH_SHORT,
                                        ).show()
                                    }
                                }
                                else -> model.runCommand(
                                    cmd.name,
                                    text.removePrefix("/" + cmd.name).trim(),
                                    attachments.toList(),
                                )
                            }
                        } else {
                            model.sendPrompt(text, attachments.toList())
                        }
                        attachments.clear()
                        scope.launch { listState.animateScrollToItem(0) }
                    }
                },
            ) {
                ChatStatusBar(
                    model = model,
                    tokens = aggregateTokens,
                    hitLabel = aggregateTokens?.let { rateLabel(it.hitRate) } ?: "—",
                    hitColor = aggregateTokens?.let {
                        rateColor(it.hitRate, MiuixTheme.colorScheme.background.luminanceIsDark())
                    } ?: MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    costLabel = session.cost.takeIf { it > 0 }?.let { formatCost(it) },
                    goLabel = goMonthly?.let { goQuotaPercent(it.percent) },
                    goColor = goMonthly?.let {
                        goQuotaColor(it.percent, MiuixTheme.colorScheme.background.luminanceIsDark())
                    } ?: MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    onUsage = { showUsage = true },
                    contextPct = contextPct,
                    contextColor = contextColor,
                    onContext = {
                        com.a2heng.androc.ui.CacheActivity.start(context, session)
                    },
                    onGit = {
                        model.closeGit()
                        com.a2heng.androc.ui.GitActivity.start(context, session.directory)
                    },
                    onCache = {
                        com.a2heng.androc.ui.CacheActivity.start(context, session)
                    },
                    onFiles = {
                        model.closeGit()
                        com.a2heng.androc.ui.FilesActivity.start(context, session.directory, session.id)
                    },
                    onTerminal = {
                        model.closeGit()
                        com.a2heng.androc.ui.TerminalActivity.start(context)
                    },
                )
            }
            }
        },
        containerColor = MiuixTheme.colorScheme.background,
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {

            if (pendingPermissions.isNotEmpty()) {
                // 权限请求用弹窗，避免被长对话挤到屏幕外
                val req = pendingPermissions.first()
                AppDialog(
                    onDismissRequest = { },
                    title = { Text("需要你的确认") },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(req.action, fontWeight = FontWeight.SemiBold)
                            if (req.resources.isNotEmpty()) {
                                Text(
                                    req.resources.joinToString("\n").take(1200),
                                    style = MiuixTheme.textStyles.footnote1,
                                    fontFamily = FontFamily.Monospace,
                                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                )
                            }
                            if (req.message.isNotBlank()) {
                                Text(req.message, style = MiuixTheme.textStyles.footnote1)
                            }
                        }
                    },
                    confirmButton = {
                        top.yukonga.miuix.kmp.basic.Button(
                            onClick = {
                            model.replyPermission(req, "once")
                            },
                            modifier = Modifier,
                            enabled = true,
                            colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.buttonColors(),
                        ) {
                            top.yukonga.miuix.kmp.basic.Text(
                                text = "允许一次",
                                style = top.yukonga.miuix.kmp.theme.MiuixTheme.textStyles.button,
                            )
                        }
                    },
                    dismissButton = {
                        Row {
                            top.yukonga.miuix.kmp.basic.Button(
                                onClick = {

                                model.replyPermission(req, "reject")
                                },
                                modifier = Modifier,
                                enabled = true,
                                colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.buttonColors(contentColor = top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme.error),
                            ) {
                                top.yukonga.miuix.kmp.basic.Text(
                                    text = "拒绝",
                                    style = top.yukonga.miuix.kmp.theme.MiuixTheme.textStyles.button,
                                )
                            }
                            top.yukonga.miuix.kmp.basic.Button(
                                onClick = {
                                model.replyPermission(req, "always")
                                },
                                modifier = Modifier,
                                enabled = true,
                                colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.buttonColors(),
                            ) {
                                top.yukonga.miuix.kmp.basic.Text(
                                    text = "总是允许",
                                    style = top.yukonga.miuix.kmp.theme.MiuixTheme.textStyles.button,
                                )
                            }
                        }
                    },
                )
            }

            if (model.messagesLoading && model.messages.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    AppSpinner()
                }
            } else {
                // 瀑布流和 Pending 分开：Pending 固定在输入框上方，不参与消息列表滚动
                Column(Modifier.fillMaxSize()) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .pointerInput(Unit) {
                                // 只观察、不消费：Initial pass 读手指轨迹，列表滚动仍然由 LazyColumn 自己处理。
                                val threshold = 28.dp.toPx()
                                awaitEachGesture {
                                    val down = awaitFirstDown(
                                        requireUnconsumed = false,
                                        pass = PointerEventPass.Initial,
                                    )
                                    var lastY = down.position.y
                                    var totalY = 0f
                                    var hidden = false
                                    while (true) {
                                        val event = awaitPointerEvent(PointerEventPass.Initial)
                                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                        totalY += change.position.y - lastY
                                        lastY = change.position.y
                                        // 只处理往下滚：收起键盘并清掉焦点，避免回来时又自己弹起。往上滚不做任何事。
                                        if (!hidden && totalY > threshold) {
                                            hidden = true
                                            dismissImeNow()
                                        }
                                        if (change.changedToUpIgnoreConsumed() || !change.pressed) break
                                    }
                                }
                            },
                    ) {
                        BoxWithConstraints(Modifier.fillMaxSize()) {
                        val detail = model.detailLevel
                        val columns = capsuleColumns(detail, if (simWidth > 0f) simWidth.dp else maxWidth)
                        val liveId = model.liveAssistantId
                        val sending = model.sending
                        val split = remember(messages, liveId, sending) { historyEnd(messages, liveId, sending) }
                        val prefix = remember(messages, split) { messages.subList(0, split) }
                        val history = remember(session.id, prefix, columns, detail) {
                            ChatHistory(prefix, columns, detail)
                        }
                        val rows = remember(history, messages, liveId, sending) {
                            history.withRecent(messages.subList(split, messages.size), liveId, sending)
                        }
                        val showLive = hasLive
                        val statusNotice = model.statusNotice
                        val newestKey = when {
                            showLive -> "live"
                            statusNotice != null -> "status-notice"
                            else -> rows.firstOrNull()?.key
                        }
                        // 反向列表补入新行时默认锚定旧 key。仅原先停在底部才跟随，保留阅读历史的位置。
                        SideEffect {
                            // 首次测量前尚不知道是否正在恢复历史滚动位置。
                            val previousKey = listState.layoutInfo.visibleItemsInfo.firstOrNull()?.key ?: return@SideEffect
                            if (newestKey == null || previousKey == newestKey) return@SideEffect
                            if (!listState.canScrollBackward && !listState.isScrollInProgress) listState.requestScrollToItem(0)
                        }
                        LazyColumn(
                            state = listState,
                            modifier = (if (simWidth > 0f) Modifier.width(simWidth.dp).fillMaxHeight()
                            else Modifier.fillMaxSize()).align(Alignment.TopCenter),
                            reverseLayout = true,
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp),
                            verticalArrangement = Arrangement.spacedBy(0.dp),
                        ) {
                            if (showLive) {
                                item(key = "live") {
                                    // 在 item 内部读流式文本：只有这一项会随 token 重组
                                    LiveBubble(
                                        model,
                                        text = frozenLive?.text ?: model.liveText,
                                        sending = frozenLive == null && model.sending,
                                        onOpenPath = openPath,
                                    )
                                }
                            }
                            statusNotice?.let { notice ->
                                item(key = "status-notice") {
                                    SelectionContainer {
                                    ConversationCard(
                                        title = if (notice.contains("重试")) "重试中" else "状态",
                                        body = notice,
                                        icon = MiuixIcons.Symbol.AccountsSync,
                                        emphasis = true,
                                        onClose = { model.clearNotice() },
                                        onOpen = { openNote("状态", notice, false) },
                                    )
                                    }
                                }
                            }
                            items(
                                items = rows,
                                key = { row -> row.key },
                                contentType = { row -> row.type },
                            ) { row ->
                                // 卡片出现/消失统一用 CardMotion（淡入淡出，不位移）。
                                // 精简模式行更密，关掉逐项淡入，避免快速滑动时像卡顿/闪烁。
                                Box(
                                    Modifier
                                        .then(
                                            if (model.detailLevel == "compact" || model.detailLevel == "mini") Modifier
                                            else Modifier.animateItem(
                                                fadeInSpec = CardMotion.FadeIn,
                                                placementSpec = null,
                                                fadeOutSpec = CardMotion.FadeOut,
                                            ),
                                        )
                                        .clipToBounds(),
                                ) {
                                    ChatRowContent(
                                        row = row,
                                        model = model,
                                        detail = model.detailLevel,
                                        baseDir = session.directory,
                                        onBackground = { model.backgroundCurrent() },
                                        frozenReasoning = frozenLive?.let { if (it.id == liveId) it.reasoning else "" },
                                        onOpenReasoning = openReasoning,
                                        onOpenTool = openTool,
                                        onOpenPath = openPath,
                                        onOpenCard = openNote,
                                        onOpenSubagent = { tool ->
                                            openSubagent(tool, model, session, context) {
                                                openTool(tool)
                                            }
                                        },
                                        onLongPressUser = { revertTarget = it },
                                    )
                                }
                            }
                            if (model.loadingOlderMessages) {
                                item(key = "older-loading") {
                                    Box(
                                        Modifier.fillMaxWidth().padding(vertical = 8.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        AppSpinner()
                                    }
                                }
                            }
                        }
                        }
                        // 调试滑块：DEBUG_WIDTH_SLIDER 打开时显示，拖动调整内容宽度（dp）
                        if (DEBUG_WIDTH_SLIDER) {
                            Surface(
                                color = MiuixTheme.colorScheme.secondaryContainer,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.align(Alignment.TopStart).padding(6.dp),
                            ) {
                                Column(Modifier.padding(horizontal = 10.dp, vertical = 4.dp)) {
                                    Text(
                                        if (simWidth > 0f) "宽度 ${simWidth.toInt()}dp" else "宽度 自适应",
                                        style = MiuixTheme.textStyles.footnote2,
                                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                    )
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        top.yukonga.miuix.kmp.basic.Slider(
                                            value = if (simWidth > 0f) simWidth else 340f,
                                            onValueChange = { simWidth = it },
                                            valueRange = 180f..800f,
                                            modifier = Modifier.width(150.dp),
                                        )
                                        top.yukonga.miuix.kmp.basic.TextButton(
                                            text = "自适应",
                                            onClick = { simWidth = 0f },
                                            textStyle = MiuixTheme.textStyles.footnote2,
                                        )
                                    }
                                }
                            }
                        }
                        if (!atBottom) {
                            SmallScrollToBottom(
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .padding(bottom = 12.dp),
                            ) {
                                scope.launch { listState.animateScrollToItem(0) }
                            }
                        }
                        if (model.shells.any { it.sessionID == session.id }) {
                            // 悬浮球放到整屏层（Scaffold 外面），展开的卡片才能和
                            // 工具/思考/文件详情一样居中、背景渐暗。
                        }
                    }
                }
            }
        }

        // 气泡栈：位置可在设置里选右下角或右上角。
        // 从边缘往里的顺序固定是 Pending → 后台 Shell → 目标，目标优先级最高。
        if (runningShells.isNotEmpty() || model.queue.isNotEmpty() || goal != null) {
            val atTop = model.bubblePosition == "top"
            Column(
                Modifier
                    .align(if (atTop) Alignment.TopCenter else Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(top = if (atTop) 2.dp else 0.dp, bottom = if (atTop) 0.dp else 2.dp),
                horizontalAlignment = Alignment.End,
            ) {
                if (atTop) {
                    if (model.queue.isNotEmpty()) {
                        PendingRows(model) { restored -> input = restored }
                    }
                    if (runningShells.isNotEmpty()) {
                        if (model.queue.isNotEmpty()) Spacer(Modifier.height(2.dp))
                        Box(Modifier.padding(end = 8.dp)) {
                            ShellsPill(runningShells) { shellsExpanded = true }
                        }
                    }
                    if (goal != null) {
                        if (model.queue.isNotEmpty() || runningShells.isNotEmpty()) Spacer(Modifier.height(2.dp))
                        Box(Modifier.padding(end = 8.dp)) {
                            GoalPill(goal) { goalExpanded = true }
                        }
                    }
                } else {
                    if (goal != null) {
                        Box(Modifier.padding(end = 8.dp)) {
                            GoalPill(goal) { goalExpanded = true }
                        }
                        if (model.queue.isNotEmpty() || runningShells.isNotEmpty()) Spacer(Modifier.height(2.dp))
                    }
                    if (runningShells.isNotEmpty()) {
                        // 与 Pending 胶囊的右边缘对齐（PendingRows 的 horizontal = 8dp）
                        Box(Modifier.padding(end = 8.dp)) {
                            ShellsPill(runningShells) { shellsExpanded = true }
                        }
                        if (model.queue.isNotEmpty()) Spacer(Modifier.height(2.dp))
                    }
                    if (model.queue.isNotEmpty()) {
                        PendingRows(model) { restored -> input = restored }
                    }
                }
            }
        }

        }
    }



    // 后台 shell 悬浮球 + 展开卡片：放在 Scaffold 外面，和详情卡共用 DetailOverlay。
    if (runningShells.isNotEmpty()) {
        FloatingShells(
            model = model,
            sessionID = session.id,
            expanded = shellsExpanded,
            onExpandedChange = { shellsExpanded = it },
        )
    }

    FloatingGoal(
        goal = goal,
        expanded = goalExpanded,
        onExpandedChange = { goalExpanded = it },
        onCommand = { action -> model.goalControl(action) },
    )

    if (pickModel) {
        ModelPickerSheet(
            model = model,
            title = "选择模型",
            selected = resolvedModel(model, session),
            onPick = { ref -> if (ref != null) model.chooseModel(ref) },
            onDismiss = { pickModel = false },
        )
    }

    if (showUsage) {
        GoUsageSheet(model = model, onDismiss = { showUsage = false })
    }

    pendingForms.firstOrNull()?.let { form ->
        FormDialog(
            form = form,
            onCancel = { reason -> model.cancelForm(form, reason) },
            onSubmit = { answer -> model.replyForm(form, answer) },
        )
    }

    revertTarget?.let { msg ->
        AppDialog(
            onDismissRequest = { revertTarget = null },
            title = { Text("回退到这条消息？") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    RevertOptionRow(
                        title = "回退对话",
                        desc = "隐藏这条消息及之后的对话，保留文件改动。" +
                            "发送新消息后才会永久生效，之前可以撤销回退。",
                        onClick = {
                            model.revertTo(msg.id, files = false, text = msg.text)
                            revertTarget = null
                        },
                    )
                    RevertOptionRow(
                        title = "回退并还原文件",
                        desc = "隐藏消息的同时，把这段对话修改过的文件还原到回退点。" +
                            "撤销回退时文件也会一起恢复。",
                        danger = true,
                        onClick = {
                            model.revertTo(msg.id, files = true, text = msg.text)
                            revertTarget = null
                        },
                    )
                    RevertOptionRow(
                        title = "复制这条消息",
                        desc = "只把文字复制到剪贴板，不改变对话。",
                        enabled = msg.text.isNotBlank(),
                        onClick = {
                            if (msg.text.isNotBlank()) {
                                copyToClipboard(context, msg.text)
                                revertTarget = null
                            }
                        },
                    )
                }
            },
            dismissButton = {
                top.yukonga.miuix.kmp.basic.Button(
                    onClick = {
                    revertTarget = null
                    },
                    modifier = Modifier,
                    enabled = true,
                    colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.buttonColors(),
                ) {
                    top.yukonga.miuix.kmp.basic.Text(
                        text = "取消",
                        style = top.yukonga.miuix.kmp.theme.MiuixTheme.textStyles.button,
                    )
                }
            },
        )
    }

    if (confirmStop) {
        AppDialog(
            onDismissRequest = { confirmStop = false },
            title = { Text("停止当前任务？") },
            text = {
                Text(
                    if (model.queue.isNotEmpty()) {
                        "会结束当前这一轮回答，并把 Pending 里的内容继续发上去。"
                    } else {
                        "会中断这个会话正在进行的回答（等同于把运行中的任务停下来）。"
                    },
                    style = MiuixTheme.textStyles.footnote1,
                )
            },
            confirmButton = {
                top.yukonga.miuix.kmp.basic.Button(
                    onClick = {

                    confirmStop = false
                    model.interrupt()
                    },
                    modifier = Modifier,
                    enabled = true,
                    colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.buttonColors(contentColor = top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme.error),
                ) {
                    top.yukonga.miuix.kmp.basic.Text(
                        text = "停止",
                        style = top.yukonga.miuix.kmp.theme.MiuixTheme.textStyles.button,
                    )
                }
            },
            dismissButton = {
                top.yukonga.miuix.kmp.basic.Button(
                    onClick = {
                    confirmStop = false
                    },
                    modifier = Modifier,
                    enabled = true,
                    colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.buttonColors(),
                ) {
                    top.yukonga.miuix.kmp.basic.Text(
                        text = "继续",
                        style = top.yukonga.miuix.kmp.theme.MiuixTheme.textStyles.button,
                    )
                }
            },
        )
    }

    val pathChecker: suspend (List<String>) -> Set<String> = remember(model, model.serverUrl, session.directory) {
        { paths -> model.existingPaths(paths, session.directory) }
    }
    CompositionLocalProvider(LocalMarkdownPathChecker provides pathChecker) {
        DetailCardDeck(
            cards = detailCards,
            selected = selectedDetail,
            onSelect = { selectedDetail = it },
            wide = wide,
            tile = { ref, selected, onClick ->
                when (ref) {
                    is DetailCardRef.Tool -> {
                        val tool = resolveTool(model.messages, ref.toolID) { model.displayMessage(it) }?.second
                        DeckMosaicTile(
                            icon = tool?.let { toolIcon(it.name) } ?: MiuixIcons.Symbol.Info,
                            tint = when (tool?.status) {
                                "error", "failed" -> MiuixTheme.colorScheme.error
                                "running" -> MiuixTheme.colorScheme.primary
                                else -> MiuixTheme.colorScheme.onSurfaceVariantSummary
                            },
                            selected = selected,
                            onClick = onClick,
                        )
                    }
                    is DetailCardRef.Reasoning -> DeckMosaicTile(
                        icon = cardIcon("思考"),
                        tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        selected = selected,
                        onClick = onClick,
                    )
                    is DetailCardRef.Note -> DeckMosaicTile(
                        icon = cardIcon(ref.title),
                        tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        selected = selected,
                        onClick = onClick,
                    )
                }
            },
        ) { ref, close ->
            when (ref) {
                is DetailCardRef.Tool -> {
                    val resolved = resolveTool(model.messages, ref.toolID) { model.displayMessage(it) }
                    if (resolved != null) {
                        val (msg, tool) = resolved
                        ToolDetailCard(
                            tool,
                            session.directory,
                            close,
                            openPath,
                            rate = msg.tokens?.hitRate,
                            model = model,
                        )
                    }
                }
                is DetailCardRef.Reasoning -> {
                    val resolved = resolveReasoning(model.messages, ref) { model.displayMessage(it) }
                    if (resolved != null) {
                        val (msg, part) = resolved
                        val live = msg.id == model.liveAssistantId && model.liveReasoning.isNotBlank()
                        val text = if (live) model.liveReasoning else part.text
                        ReasoningDetailCard(text, live, close, detail = model.detailLevel, rate = msg.tokens?.hitRate)
                    }
                }
                is DetailCardRef.Note -> ReasoningDetailCard(
                    ref.body, false, close, ref.title, cardIcon(ref.title), model.detailLevel,
                    markdown = ref.markdown,
                )
            }
        }
    }

    PickerPageHost(visible = showFilePicker, onBack = { showFilePicker = false }) {
        FileMentionPage(
            model = model,
            startDir = session.directory.ifBlank { model.homeDir },
            onDismiss = { showFilePicker = false },
        ) { absolute ->
            val base = session.directory.ifBlank { model.homeDir }
            val rel = if (base.isNotBlank() && absolute.startsWith("$base/")) {
                absolute.removePrefix("$base/")
            } else {
                absolute
            }
            input = (input.trimEnd() + " @" + rel + " ").trimStart()
        }
    }

    PickerPageHost(visible = showCommands, onBack = { showCommands = false }) {
        PickerPage(title = "命令", onBack = { showCommands = false }) {
            val commandList = allCommands(model)
            if (commandList.isEmpty()) {
                EmptyState("没有可用命令")
            } else {
                LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
                    items(commandList, key = { it.name }) { cmd ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickableNoRipple {
                                    showCommands = false
                                    input = "/" + cmd.name + " " + input.trim()
                                }
                                .padding(vertical = 10.dp),
                        ) {
                            Column {
                                Text("/${cmd.name}", style = MiuixTheme.textStyles.main)
                                if (cmd.description.isNotBlank()) {
                                    Text(
                                        cmd.description,
                                        style = MiuixTheme.textStyles.footnote2,
                                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

}

@Composable
private fun ChatComposer(
    model: AppModel,
    busy: Boolean,
    value: String,
    onChange: (String) -> Unit,
    attachments: List<Attachment>,
    onPickImage: () -> Unit,
    onPickFile: () -> Unit,
    onPickCommand: () -> Unit,
    onRemoveAttachment: (Int) -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
    focusRequester: FocusRequester,
    showInput: Boolean = true,
    footer: @Composable () -> Unit = {},
) {
    var actionsOpen by rememberSaveable { mutableStateOf(false) }
    var confirmClear by rememberSaveable { mutableStateOf(false) }
    var attachmentPreview by remember { mutableStateOf<Int?>(null) }
    val rotation by animateFloatAsState(if (actionsOpen) 45f else 0f, label = "plus-rotate")
    val slashQuery = if (value.startsWith("/") && !value.contains(' ')) value.substring(1) else null
    val suggestions = if (slashQuery == null) {
        emptyList()
    } else {
        allCommands(model)
            .filter { it.name.contains(slashQuery, ignoreCase = true) }
            .take(6)
    }
    // 外层（输入栏）对比更强，里面嵌套的控件弱一档
    Surface(color = MiuixTheme.colorScheme.surfaceContainerHighest) {
        Column(
            Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime)),
        ) {
            // 和正文之间留一条明确的分界
            top.yukonga.miuix.kmp.basic.HorizontalDivider(color = MiuixTheme.colorScheme.outline)
            if (showInput) {
            if (suggestions.isNotEmpty()) {
                Surface(
                    color = MiuixTheme.colorScheme.secondaryContainer,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                ) {
                    Column {
                        suggestions.forEach { cmd ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clickableNoRipple { onChange("/" + cmd.name + " ") }
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    "/" + cmd.name,
                                    style = MiuixTheme.textStyles.body2,
                                    color = MiuixTheme.colorScheme.primary,
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    cmd.description,
                                    style = MiuixTheme.textStyles.footnote2,
                                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
            if (attachments.isNotEmpty()) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    attachments.forEachIndexed { index, att ->
                        Box {
                            val dataUri = remember(att.base64, att.mime) {
                                "data:${att.mime};base64,${att.base64}"
                            }
                            val bmp = rememberImageBitmapState(dataUri, 240).bitmap
                            if (bmp != null) {
                                Box(
                                    Modifier
                                        .size(58.dp)
                                        .background(MiuixTheme.colorScheme.secondaryContainer, RoundedCornerShape(8.dp))
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickableNoRipple { attachmentPreview = index },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Image(
                                        bitmap = bmp.asImageBitmap(),
                                        contentDescription = "查看附件",
                                        contentScale = ContentScale.Fit,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                }
                            }
                            Box(
                                Modifier
                                    .align(Alignment.TopEnd)
                                    .size(18.dp)
                                    .background(MiuixTheme.colorScheme.error, CircleShape)
                                    .clickableNoRipple { onRemoveAttachment(index) },
                                contentAlignment = Alignment.Center,
                            ) {
                                Symbol(
                                    MiuixIcons.Symbol.Close1,
                                    contentDescription = "移除",
                                    tint = Color.White,
                                    modifier = Modifier.size(12.dp),
                                )
                            }
                        }
                    }
                }
                attachmentPreview?.let { index ->
                    ZoomableImagePagerDialog(
                        attachments.map { "data:${it.mime};base64,${it.base64}" },
                        index,
                        "附件图片",
                    ) { attachmentPreview = null }
                }
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                top.yukonga.miuix.kmp.basic.IconButton(
                    onClick = { actionsOpen = !actionsOpen },
                    modifier = Modifier.size(CornerButtonSize),
                    backgroundColor = MiuixTheme.colorScheme.surfaceContainerHigh,
                    cornerRadius = CornerButtonRadius,
                    minHeight = CornerButtonSize,
                    minWidth = CornerButtonSize,
                ) {
                    Symbol(
                        MiuixIcons.Symbol.Add,
                        contentDescription = if (actionsOpen) "收起" else "添加",
                        tint = MiuixTheme.colorScheme.onSurface,
                        modifier = Modifier.size(20.dp).rotate(rotation),
                    )
                }
                AnimatedVisibility(
                    visible = actionsOpen,
                    // 宽度跟着动画展开/收起：只做淡入淡出的话，图标的位置会瞬间出现/消失，
                    // 输入框宽度也跟着瞬移，看起来就是「突然」和高度跳动。
                    enter = androidx.compose.animation.fadeIn(
                        animationSpec = tween(durationMillis = 140),
                    ) + androidx.compose.animation.expandHorizontally(
                        expandFrom = Alignment.Start,
                        animationSpec = tween(
                            durationMillis = 200,
                            easing = androidx.compose.animation.core.FastOutSlowInEasing,
                        ),
                    ),
                    exit = androidx.compose.animation.fadeOut(
                        animationSpec = tween(durationMillis = 110),
                    ) + androidx.compose.animation.shrinkHorizontally(
                        shrinkTowards = Alignment.Start,
                        animationSpec = tween(
                            durationMillis = 170,
                            easing = androidx.compose.animation.core.FastOutSlowInEasing,
                        ),
                    ),
                ) {
                    Row(
                        Modifier.padding(start = 2.dp).clipToBounds(),
                        horizontalArrangement = Arrangement.spacedBy(0.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        // 只有图标、没有可见的框：按钮外框尽量小，压缩的只是四周的 pad
                        ComposerAction(MiuixIcons.Symbol.Image, "图片", 26, MiuixTheme.colorScheme.primary, onPickImage)
                        ComposerAction(MiuixIcons.Symbol.File, "文件", 24, MiuixTheme.colorScheme.primary, onPickFile)
                        ComposerAction(MiuixIcons.Symbol.Install, "命令", 23, MiuixTheme.colorScheme.primary, onPickCommand)
                    }
                }
                Spacer(Modifier.width(6.dp))
                val hint = when {
                    !busy -> "发消息给 opencode…"
                    model.sendMode == "steer" -> "运行中 · 引导当前回答"
                    model.sendMode == "interrupt" -> "运行中 · 中断后发送"
                    else -> "运行中 · 结束后再发"
                }
                // 自绘输入框：比 OutlinedTextField 的默认内边距紧凑，清空按钮能贴右上角
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 42.dp)
                        .squircleSurface(
                            color = MiuixTheme.colorScheme.surfaceContainerHigh,
                            cornerRadius = 16.dp,
                        ),
                ) {
                    Box(
                        Modifier.padding(start = 10.dp, end = 2.dp, top = 4.dp, bottom = 6.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        BasicTextField(
                            value = value,
                            onValueChange = onChange,
                            textStyle = MiuixTheme.textStyles.body1.copy(
                                color = MiuixTheme.colorScheme.onSurface,
                            ),
                            cursorBrush = SolidColor(MiuixTheme.colorScheme.primary),
                            maxLines = 5,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Default),
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRequester(focusRequester)
                                .padding(end = if (value.isEmpty()) 0.dp else 24.dp),
                            decorationBox = { inner ->
                                Box {
                                    if (value.isEmpty() && !actionsOpen) {
                                        Text(
                                            hint,
                                            style = MiuixTheme.textStyles.body1,
                                            color = MiuixTheme.colorScheme.onSurfaceSecondary.copy(alpha = 0.65f),
                                            maxLines = 1,
                                        )
                                    }
                                    inner()
                                }
                            },
                        )
                        // 清空按钮贴在输入框右上角；点了先弹确认，避免误删刚打的字
                        if (value.isNotEmpty()) {
                            Box(
                                Modifier
                                    .align(Alignment.TopEnd)
                                    .size(24.dp)
                                    .clip(CircleShape)
                                    .clickableNoRipple { confirmClear = true },
                                contentAlignment = Alignment.Center,
                            ) {
                                Symbol(
                                    MiuixIcons.Symbol.Close1,
                                    contentDescription = "清空输入",
                                    modifier = Modifier.size(14.dp),
                                    tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.width(6.dp))
                val hasContent = value.isNotBlank() || attachments.isNotEmpty()
                val stopMode = !hasContent && busy
                top.yukonga.miuix.kmp.basic.IconButton(
                    onClick = {
                        when {
                            hasContent -> onSend()
                            stopMode -> onStop()
                        }
                    },
                    modifier = Modifier
                        .size(CornerButtonSize)
                        .alpha(if (hasContent || stopMode) 1f else 0.45f),
                    enabled = hasContent || stopMode,
                    backgroundColor = when {
                        hasContent -> MiuixTheme.colorScheme.primary
                        stopMode -> MiuixTheme.colorScheme.error
                        else -> MiuixTheme.colorScheme.surfaceContainer
                    },
                    cornerRadius = CornerButtonRadius,
                    minHeight = CornerButtonSize,
                    minWidth = CornerButtonSize,
                ) {
                    Symbol(
                        if (stopMode) MiuixIcons.Symbol.Pause else MiuixIcons.Symbol.Send,
                        contentDescription = if (stopMode) "停止" else "发送",
                        tint = when {
                            hasContent -> MiuixTheme.colorScheme.onPrimary
                            stopMode -> MiuixTheme.colorScheme.onError
                            else -> MiuixTheme.colorScheme.onSurfaceSecondary
                        },
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            }
            footer()
        }
    }

    if (confirmClear) {
        AppDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("清空输入？") },
            text = {
                Text(
                    "只会清空输入框里还没发出去的文字，已附加的图片/文件不受影响。",
                    style = MiuixTheme.textStyles.footnote1,
                )
            },
            confirmButton = {
                top.yukonga.miuix.kmp.basic.Button(
                    onClick = {

                    confirmClear = false
                    onChange("")
                    },
                    modifier = Modifier,
                    enabled = true,
                    colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.buttonColors(contentColor = top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme.error),
                ) {
                    top.yukonga.miuix.kmp.basic.Text(
                        text = "清空",
                        style = top.yukonga.miuix.kmp.theme.MiuixTheme.textStyles.button,
                    )
                }
            },
            dismissButton = {
                top.yukonga.miuix.kmp.basic.Button(
                    onClick = {
                    confirmClear = false
                    },
                    modifier = Modifier,
                    enabled = true,
                    colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.buttonColors(),
                ) {
                    top.yukonga.miuix.kmp.basic.Text(
                        text = "取消",
                        style = top.yukonga.miuix.kmp.theme.MiuixTheme.textStyles.button,
                    )
                }
            },
        )
    }
}

@Composable
internal fun DialogBackButton(onClick: () -> Unit) {
    top.yukonga.miuix.kmp.basic.IconButton(
        onClick = onClick,
        modifier = Modifier.size(32.dp),
        backgroundColor = MiuixTheme.colorScheme.surfaceContainerHigh,
        cornerRadius = 16.dp,
        minHeight = 32.dp,
        minWidth = 32.dp,
    ) {
        top.yukonga.miuix.kmp.symbol.Symbol(
            MiuixIcons.Symbol.Back,
            contentDescription = "返回",
            modifier = Modifier.size(18.dp),
            tint = MiuixTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun InfoChip(
    label: String,
    value: String,
    valueColor: androidx.compose.ui.graphics.Color = MiuixTheme.colorScheme.onSurface,
    onClick: (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .heightIn(min = 34.dp)
            // 底栏胶囊要比正文背景亮一档，不用描边
            .squircleSurface(
                color = MiuixTheme.colorScheme.surfaceContainerHigh,
                cornerRadius = 16.dp,
            )
            .then(if (onClick != null) Modifier.clickableNoRipple(onClick) else Modifier)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(label, style = MiuixTheme.textStyles.footnote2, color = MiuixTheme.colorScheme.onSurfaceSecondary)
        Text(
            value,
            style = MiuixTheme.textStyles.footnote2,
            color = valueColor,
            maxLines = 1,
        )
    }
}

/**
 * 输入区下方的一排状态底栏：ctx / 命中 / 颗粒度 / Git / ↑↓ / 花费。
 * 不横向滚动；其余信息（上下文、tokens、显示细节、Git、打开的会话）在顶栏「⋮」里。
 */

@Composable
private fun ChatStatusBar(
    model: AppModel,
    tokens: Tokens?,
    hitLabel: String,
    hitColor: Color,
    costLabel: String?,
    goLabel: String? = null,
    goColor: Color = Color.Unspecified,
    onUsage: () -> Unit = {},
    contextPct: Double?,
    contextColor: Color,
    onContext: () -> Unit = {},
    onGit: () -> Unit,
    onCache: () -> Unit,
    onFiles: () -> Unit = {},
    onTerminal: () -> Unit = {},
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 1.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 使用率 + 命中合成一个框：左边圆圈里直接显示上下文占用百分比，
        // 右边上面写「命中」、下面显示命中率；两半分别可点，页面已经合并为同一张 Context 页。
        ContextHitChip(
            contextPct = contextPct,
            contextColor = contextColor,
            hitLabel = hitLabel,
            hitColor = hitColor,
            onContext = onContext,
            onCache = onCache,
        )
        DetailLevelChip(model)
        StatusIcon(MiuixIcons.Symbol.Merge, "Git", onGit)
        StatusIcon(MiuixIcons.Symbol.Folder, "文件", onFiles)
        StatusIcon(MiuixIcons.Symbol.Install, "终端", onTerminal)
        // 花费和 Go 是同一个位置：有花费就显示花费，否则 Go 模型显示额度。
        // 宽度固定：位数变化不挤动整排；0 花费显示 $0，不显示横杠。
        val goModel = resolvedModel(model)?.providerID == "opencode-go"
        if (costLabel != null) {
            StatusChip2("花费", costLabel, valueWidth = 42.dp)
        } else if (goModel) {
            StatusChip2("Go", goLabel ?: "0.0%", goColor, onClick = onUsage, valueWidth = 30.dp)
        } else {
            StatusChip2("花费", formatCost(0.0), valueWidth = 42.dp)
        }
    }

}

/**
 * 底栏合并框：左边大圆圈里直接显示上下文占用百分比（进度环），
 * 右边上方「命中」、下方命中率（按 rateColor 着色）。同一个外框，左右各自可点。
 */
@Composable
private fun ContextHitChip(
    contextPct: Double?,
    contextColor: Color,
    hitLabel: String,
    hitColor: Color,
    onContext: () -> Unit,
    onCache: () -> Unit,
) {
    val outline = MiuixTheme.colorScheme.outline
    Row(
        Modifier
            .heightIn(min = 34.dp)
            .squircleSurface(
                color = MiuixTheme.colorScheme.surfaceContainerHigh,
                cornerRadius = 16.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier
                .clickableNoRipple(onContext)
                .padding(start = 4.dp, end = 7.dp, top = 3.dp, bottom = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) {
                Canvas(Modifier.fillMaxSize()) {
                    val stroke = 2.5.dp.toPx()
                    val inset = stroke / 2f
                    drawArc(
                        color = outline.copy(alpha = 0.35f),
                        startAngle = -90f,
                        sweepAngle = 360f,
                        useCenter = false,
                        topLeft = Offset(inset, inset),
                        size = Size(size.width - stroke, size.height - stroke),
                        style = Stroke(width = stroke, cap = StrokeCap.Round),
                    )
                    val sweep = ((contextPct ?: 0.0) / 100.0).coerceIn(0.0, 1.0).toFloat() * 360f
                    if (sweep > 0f) {
                        drawArc(
                            color = contextColor,
                            startAngle = -90f,
                            sweepAngle = sweep,
                            useCenter = false,
                            topLeft = Offset(inset, inset),
                            size = Size(size.width - stroke, size.height - stroke),
                            style = Stroke(width = stroke, cap = StrokeCap.Round),
                        )
                    }
                }
                Text(
                    contextPct?.let { "${it.roundToInt()}%" } ?: "—",
                    fontSize = 8.sp,
                    lineHeight = 9.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = contextColor,
                    maxLines = 1,
                    softWrap = false,
                    textAlign = TextAlign.Center,
                )
            }
        }
        Box(
            Modifier
                .width(1.dp)
                .height(18.dp)
                .background(outline.copy(alpha = 0.55f)),
        )
        Column(
            Modifier
                .clickableNoRipple(onCache)
                .padding(horizontal = 9.dp, vertical = 3.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                "命中",
                fontSize = 8.sp,
                lineHeight = 9.sp,
                color = MiuixTheme.colorScheme.onSurfaceSecondary,
                maxLines = 1,
                softWrap = false,
            )
            Text(
                hitLabel,
                fontSize = 9.sp,
                lineHeight = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = hitColor,
                maxLines = 1,
                softWrap = false,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.BarSlot(
    weight: Float,
    content: @Composable () -> Unit,
) {
    Box(Modifier.weight(weight), contentAlignment = Alignment.Center) { content() }
}

@Composable
private fun BarText(
    label: String,
    value: String,
    color: Color = MiuixTheme.colorScheme.onSurface,
    onClick: (() -> Unit)? = null,
) {
    Row(
        Modifier
            .then(if (onClick != null) Modifier.clickableNoRipple(onClick) else Modifier)
            .padding(horizontal = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (label.isNotBlank()) {
            Text(
                label,
                fontSize = 9.sp,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                maxLines = 1,
                softWrap = false,
            )
            if (value.isNotBlank()) Spacer(Modifier.width(2.dp))
        }
        if (value.isNotBlank()) Text(
            value,
            fontSize = 9.sp,
            color = color,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun BarText2(
    title: String,
    value: String,
    valueColor: Color = MiuixTheme.colorScheme.onSurface,
    onClick: (() -> Unit)? = null,
) {
    Column(
        Modifier
            .then(if (onClick != null) Modifier.clickableNoRipple(onClick) else Modifier)
            .padding(horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            title,
            fontSize = 8.sp,
            lineHeight = 9.sp,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            maxLines = 1,
            softWrap = false,
        )
        Text(
            value,
            fontSize = 9.sp,
            lineHeight = 10.sp,
            color = valueColor,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun BarDivider() {
    Box(
        Modifier
            .width(1.dp)
            .height(12.dp)
            .background(MiuixTheme.colorScheme.outline.copy(alpha = 0.22f)),
    )
}

@Composable
private fun TokenInline(tokens: Tokens?, onClick: (() -> Unit)? = null) {
    Text(
        "↑ ${tokens?.let { formatTokens(it.input) } ?: "—"}  ↓ ${tokens?.let { formatTokens(it.output) } ?: "—"}",
        fontSize = 9.sp,
        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        maxLines = 1,
        softWrap = false,
        modifier = Modifier
            .then(if (onClick != null) Modifier.clickableNoRipple(onClick) else Modifier)
            .padding(horizontal = 5.dp),
    )
}

@Composable
private fun StatusChip2(
    title: String,
    value: String,
    valueColor: Color = MiuixTheme.colorScheme.onSurface,
    onClick: (() -> Unit)? = null,
    valueWidth: androidx.compose.ui.unit.Dp? = null,
) {
    Column(
        Modifier
            .heightIn(min = 32.dp)
            .squircleSurface(
                color = MiuixTheme.colorScheme.surfaceContainerHigh,
                cornerRadius = 16.dp,
            )
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 8.dp, vertical = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            title,
            fontSize = 8.sp,
            lineHeight = 9.sp,
            color = MiuixTheme.colorScheme.onSurfaceSecondary,
            maxLines = 1,
            softWrap = false,
        )
        Text(
            value,
            fontSize = 9.sp,
            lineHeight = 11.sp,
            color = valueColor,
            maxLines = 1,
            softWrap = false,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            modifier = if (valueWidth != null) Modifier.width(valueWidth) else Modifier,
        )
    }
}

@Composable
private fun StatusIcon(
    icon: top.yukonga.miuix.kmp.symbol.VariableSymbol,
    label: String,
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .size(32.dp)
            .squircleSurface(
                color = MiuixTheme.colorScheme.surfaceContainerHigh,
                cornerRadius = 16.dp,
            )
            .clickableNoRipple(onClick),
        contentAlignment = Alignment.Center,
    ) {
        Symbol(
            icon,
            contentDescription = label,
            modifier = Modifier.size(18.dp),
            tint = MiuixTheme.colorScheme.onSurfaceSecondary,
        )
    }
}

@Composable
private fun StatusChip(
    label: String,
    value: String,
    valueColor: Color = MiuixTheme.colorScheme.onSurface,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    emphasized: Boolean = false,
) {
    // 全部胶囊共用同一个中强调底；强调项只把文字换成深主题色。
    val bg = MiuixTheme.colorScheme.secondaryContainer
    val fg = if (emphasized) MiuixTheme.colorScheme.primary else valueColor
    Row(
        modifier
            .heightIn(min = 24.dp)
            .squircleSurface(color = bg, cornerRadius = 16.dp)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (label.isNotBlank()) {
            Text(
                label,
                fontSize = 9.sp,
                lineHeight = 10.sp,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                maxLines = 1,
            )
        }
        if (value.isNotBlank()) Text(
            value,
            fontSize = 10.sp,
            lineHeight = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 顶栏右侧：tokens 上下两行（上是输入、下是输出），单位自动 k / M。 */

@Composable
private fun TokenStack(tokens: Tokens?, onClick: (() -> Unit)? = null) {
    // 和左边胶囊同一套中强调底，左对齐，上下两行
    Column(
        Modifier
            .squircleSurface(
                color = MiuixTheme.colorScheme.secondaryContainer,
                cornerRadius = 16.dp,
            )
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 9.dp, vertical = 3.dp),
        horizontalAlignment = Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(1.dp),
    ) {
        Text(
            tokens?.let { "↑ ${formatTokens(it.input)}" } ?: "↑ —",
            fontSize = 9.sp,
            lineHeight = 10.sp,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            maxLines = 1,
        )
        Text(
            tokens?.let { "↓ ${formatTokens(it.output)}" } ?: "↓ —",
            fontSize = 9.sp,
            lineHeight = 10.sp,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            maxLines = 1,
        )
    }
}

@Composable
private fun MetaText(
    text: String,
    color: Color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
    onClick: (() -> Unit)? = null,
) {
    Text(
        text,
        fontSize = 9.5.sp,
        lineHeight = 11.sp,
        color = color,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = if (onClick != null) Modifier.clickableNoRipple(onClick) else Modifier,
    )
}

@Composable
private fun MetaDot() {
    Text(
        "·",
        fontSize = 9.5.sp,
        lineHeight = 11.sp,
        color = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.55f),
        modifier = Modifier.padding(horizontal = 3.dp),
    )
}

/** 调试开关：为 true 时显示宽度滑块，用来验证不同宽度下的分列；正式使用保持 false。 */

private const val DEBUG_WIDTH_SLIDER = false

/** 胶囊列数：按尺寸给目标宽度，列数随可用宽度自动增加（手机约 3/2/1，横屏更多）。 */

@Composable
private fun ComposerAction(
    icon: top.yukonga.miuix.kmp.symbol.VariableSymbol,
    label: String,
    size: Int,
    tint: Color,
    onClick: () -> Unit,
) {
    // 34dp：比输入框的 42dp 矮，展开时不会把整行挤高（高度跳动就是这么来的）；
    // 图标已经是 23~26dp，剩下的只是很小的 pad。
    IconButton(
        onClick = onClick,
        modifier = Modifier.size(34.dp),
        backgroundColor = MiuixTheme.colorScheme.surfaceContainerHigh,
    ) {
        Symbol(icon, contentDescription = label, tint = tint, modifier = Modifier.size(size.dp))
    }
}

private data class FrozenLive(val id: String, val text: String, val reasoning: String)

@Composable
private fun RevertOptionRow(
    title: String,
    desc: String,
    danger: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Surface(
        color = MiuixTheme.colorScheme.secondaryContainer,
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clickableNoRipple { onClick() },
    ) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
            Text(
                title,
                style = MiuixTheme.textStyles.body2,
                fontWeight = FontWeight.SemiBold,
                color = when {
                    !enabled -> MiuixTheme.colorScheme.onSurfaceVariantSummary
                    danger -> MiuixTheme.colorScheme.error
                    else -> MiuixTheme.colorScheme.onSurface
                },
            )
            Spacer(Modifier.height(2.dp))
            Text(
                desc,
                style = MiuixTheme.textStyles.footnote2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
    }
}

/** 暂存回退期间输入框上方的提示条：发送消息即确认，之前可以撤销。 */

@Composable
private fun RevertNoticeBar(onUndo: () -> Unit) {
    Surface(
        color = MiuixTheme.colorScheme.secondaryContainer,
        contentColor = MiuixTheme.colorScheme.onSurface,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.padding(start = 12.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "已回退，发送新消息后生效",
                style = MiuixTheme.textStyles.footnote2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                modifier = Modifier.weight(1f),
            )
            top.yukonga.miuix.kmp.basic.TextButton(
                text = "撤销回退",
                onClick = onUndo,
                modifier = Modifier.heightIn(min = 30.dp),
                minHeight = 30.dp,
                textStyle = MiuixTheme.textStyles.footnote2,
            )
        }
    }
}

@Composable
private fun PendingRows(model: AppModel, onWithdraw: (String) -> Unit) {
    LazyColumn(
        Modifier
            .fillMaxWidth()
            .heightIn(max = 150.dp)
            .animateContentSize(tween(durationMillis = 100))
            .padding(horizontal = 8.dp, vertical = 2.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        items(model.queue, key = { it.id }) { item ->
            // 胶囊行：比整张卡片更紧凑，多条时也不会把输入栏顶得很高
            Surface(
                // 排队气泡同样：主题色描边、正常底色、正常文字色
                color = MiuixTheme.colorScheme.surface,
                contentColor = MiuixTheme.colorScheme.onSurface,
                shape = RoundedCornerShape(50),
                border = BorderStroke(1.dp, MiuixTheme.colorScheme.primary),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 26.dp)
                        .padding(horizontal = 3.dp, vertical = 1.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(
                        onClick = { model.withdrawQueued(item.id) { restored -> onWithdraw(restored) } },
                        modifier = Modifier.size(24.dp),
                    ) {
                        top.yukonga.miuix.kmp.basic.Icon(
                            androidx.compose.ui.res.painterResource(com.a2heng.androc.ui.R.drawable.ic_return_horizontal),
                            contentDescription = "撤回编辑",
                            tint = MiuixTheme.colorScheme.primary,
                            modifier = Modifier.size(13.dp),
                        )
                    }
                    Text(
                        item.text,
                        style = MiuixTheme.textStyles.footnote2,
                        color = MiuixTheme.colorScheme.onSurface,
                        maxLines = 1,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(
                        onClick = { model.cancelQueued(item.id) },
                        modifier = Modifier.size(24.dp),
                    ) {
                        Symbol(
                            MiuixIcons.Symbol.Close1,
                            contentDescription = "移除",
                            tint = MiuixTheme.colorScheme.error,
                            modifier = Modifier.size(13.dp),
                        )
                    }
                }
            }
        }
    }
}

/** 对话里的显示档位：点开是下拉列表，和模式选择一致，不再循环切换。 */
@Composable
private fun DetailLevelChip(model: AppModel) {
    var open by remember { mutableStateOf(false) }
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    Box {
        StatusChip2("显示", detailLevelLabel(model.detailLevel), onClick = {
            // 输入法开着时菜单会落到输入法区域里：清焦点再收键盘，关闭菜单后不会又弹回来
            focusManager.clearFocus()
            keyboard?.hide()
            open = true
        })
        top.yukonga.miuix.kmp.overlay.OverlayListPopup(
            show = open,
            // 贴着底栏，从下往上展开
            alignment = top.yukonga.miuix.kmp.basic.PopupPositionProvider.Align.BottomEnd,
            onDismissRequest = { open = false },
            maxHeight = 320.dp,
        ) {
            top.yukonga.miuix.kmp.basic.ListPopupColumn {
                listOf(
                    "none" to "只显示数量汇总",
                    "mini" to "马赛克方块图标",
                    "compact" to "紧凑两行",
                    "full" to "标准四行",
                    "expanded" to "完整六行",
                ).forEach { (level, caption) ->
                    CompactMenuRow(
                        label = detailLevelLabel(level),
                        summary = caption,
                        selected = model.detailLevel == level,
                        onClick = {
                            open = false
                            model.updateDetailLevel(level)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun SmallScrollToBottom(modifier: Modifier = Modifier, onClick: () -> Unit) {
    top.yukonga.miuix.kmp.basic.IconButton(
        onClick = onClick,
        modifier = modifier.size(40.dp),
        // 实心强调色：原来的 surfaceVariant 在暗色下和正文背景几乎同色，箭头看不见
        backgroundColor = MiuixTheme.colorScheme.primary,
        cornerRadius = 20.dp,
        minHeight = 40.dp,
        minWidth = 40.dp,
    ) {
        top.yukonga.miuix.kmp.symbol.Symbol(
            // 先试 Miuix 的 ExpandList；不满意再换 ExpandSetCircleBottom
            MiuixIcons.Symbol.ExpandList,
            contentDescription = "回到底部",
            modifier = Modifier.size(22.dp),
            tint = MiuixTheme.colorScheme.onPrimary,
        )
    }
}

/** 上下文占用的分桶名（服务端 id → 中文）。 */
private fun contextBucketLabel(id: String): String = when (id) {
    "codemode" -> "代码模式"
    "files" -> "文件"
    "shell" -> "终端"
    "agents" -> "代理"
    "agents_global" -> "全局代理"
    "agents_local" -> "项目代理"
    "media" -> "媒体"
    "compaction" -> "压缩"
    "notices" -> "提示"
    "skills" -> "技能"
    "mcp" -> "MCP"
    "cm_catalog" -> "命令目录"
    "baseline" -> "基础"
    "reasoning" -> "思考"
    "chat" -> "对话"
    else -> id
}

@Composable
private fun ContextUsageDialog(
    usage: ContextUsage,
    raw: com.a2heng.androc.ui.data.ContextRaw?,
    rawLoading: Boolean,
    onLoadRaw: () -> Unit,
    onDismiss: () -> Unit,
) {
    // 打开明细时顺带取一次原文，和分桶数据一起展示
    LaunchedEffect(Unit) { onLoadRaw() }
    AppDialog(
        onDismissRequest = onDismiss,
        title = { Text("上下文用量", style = MiuixTheme.textStyles.title3) },
        text = {
            Column(Modifier.fillMaxWidth()) {
                Text(
                    "${formatTokens(usage.estimatedTotal)} / ${formatTokens(usage.limit)}" +
                        // ROOT：组合函数里不能非可观察地读系统 locale
                        " · " + String.format(java.util.Locale.ROOT, "%.1f%%", usage.percent),
                    style = MiuixTheme.textStyles.body1,
                    color = MiuixTheme.colorScheme.onSurface,
                )
                if (usage.model.isNotBlank()) {
                    Text(
                        usage.model,
                        style = MiuixTheme.textStyles.footnote2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
                Spacer(Modifier.height(10.dp))
                usage.buckets.forEach { bucket ->
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            contextBucketLabel(bucket.id),
                            style = MiuixTheme.textStyles.footnote1,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            formatTokens(bucket.tokens),
                            style = MiuixTheme.textStyles.footnote2,
                            color = MiuixTheme.colorScheme.onSurfaceSecondary,
                        )
                        Text(
                            "${bucket.count} 项",
                            style = MiuixTheme.textStyles.footnote2,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            textAlign = TextAlign.End,
                            modifier = Modifier.width(52.dp),
                        )
                    }
                }
                if (usage.compactionCount > 0) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "已压缩 ${usage.compactionCount} 次",
                        style = MiuixTheme.textStyles.footnote2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    "缓存读 ${formatTokens(usage.cacheRead)} · 输入 ${formatTokens(usage.cacheInput)}",
                    style = MiuixTheme.textStyles.footnote2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
                Spacer(Modifier.height(10.dp))
                top.yukonga.miuix.kmp.basic.HorizontalDivider()
                Spacer(Modifier.height(8.dp))
                Text(
                    "原文 · ${formatTokens(raw?.measuredPrompt ?: 0)} tokens",
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurface,
                )
                if (raw == null) {
                    if (rawLoading) {
                        Text(
                            "正在读取…",
                            style = MiuixTheme.textStyles.footnote2,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                    }
                } else {
                    raw.parts.forEach { p ->
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "${p.slot} · ${p.role}",
                                style = MiuixTheme.textStyles.footnote2,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.width(96.dp),
                            )
                            Text(
                                p.title,
                                style = MiuixTheme.textStyles.footnote2,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                formatTokens(p.tokens),
                                style = MiuixTheme.textStyles.footnote2,
                                color = MiuixTheme.colorScheme.onSurfaceSecondary,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            top.yukonga.miuix.kmp.basic.Button(
                onClick = onDismiss,
                colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.buttonColors(),
            ) {
                Text("关闭", style = MiuixTheme.textStyles.button)
            }
        },
        contentHeight = 360.dp,
    )
}

/** 选一张图 -> 最长边压到 1600px -> JPEG 85 -> inline base64（opencode 的 files[].uri）。 */

fun loadImageAttachment(context: Context, uri: Uri): Attachment? = runCatching {
    val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
        ?: return@runCatching null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
    var sample = 1
    while (bounds.outWidth / sample > 1600 || bounds.outHeight / sample > 1600) sample *= 2
    val bitmap = BitmapFactory.decodeByteArray(
        bytes, 0, bytes.size,
        BitmapFactory.Options().apply { inSampleSize = sample },
    ) ?: return@runCatching null
    val out = ByteArrayOutputStream()
    bitmap.compress(Bitmap.CompressFormat.JPEG, 85, out)
    Attachment(
        name = "image_${System.currentTimeMillis()}.jpg",
        mime = "image/jpeg",
        base64 = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP),
    )
}.getOrNull()

/** opencode 原生命令 + 本 App 的客户端命令（去重）。 */

private fun builtinClientCommands(): List<CommandInfo> = listOf(
    CommandInfo("compact", "压缩当前会话的上下文"),
    CommandInfo("interrupt", "中断当前回答"),
    CommandInfo("model", "切换模型"),
    CommandInfo("agent", "切换 Agent"),
    CommandInfo("usage", "查看 OpenCode Go 额度"),
    CommandInfo("reload", "重新加载服务端配置"),
)

private fun allCommands(model: AppModel): List<CommandInfo> =
    model.commands + builtinClientCommands().filter { extra ->
        model.commands.none { it.name == extra.name }
    }


// ---------------------------------------------------------------------------
// 表单（opencode 的 question / 结构化输入）
// ---------------------------------------------------------------------------

private data class FormFieldValue(val value: JsonElement? = null, val error: String? = null)

private data class FormEvaluation(
    val answer: Map<String, JsonElement>,
    val visible: List<FormField>,
    val error: String? = null,
)

private fun formDefaultValue(field: FormField): JsonElement? = when (field.type) {
    "boolean" -> field.defaultBool?.let { JsonPrimitive(it) }
    "multiselect" -> field.defaultList.takeIf { it.isNotEmpty() }
        ?.let { list -> JsonArray(list.map { JsonPrimitive(it) }) }
    "number" -> field.defaultText?.trim()?.toDoubleOrNull()?.let { JsonPrimitive(it) }
    "integer" -> field.defaultText?.trim()?.toLongOrNull()?.let { JsonPrimitive(it) }
    "external" -> null
    else -> field.defaultText?.takeIf { it.isNotBlank() }?.let { JsonPrimitive(it) }
}

private fun computeFormFieldValue(
    field: FormField,
    values: Map<String, String>,
    bools: Map<String, Boolean>,
    multis: Map<String, Set<String>>,
    validate: Boolean,
): FormFieldValue {
    val title = field.title.ifBlank { field.key }
    return when (field.type) {
        "boolean" -> FormFieldValue(JsonPrimitive(bools[field.key] ?: field.defaultBool ?: false))
        "multiselect" -> {
            val selected = multis[field.key] ?: field.defaultList.toSet()
            when {
                selected.isEmpty() && field.required && validate ->
                    FormFieldValue(error = "请选择：$title")
                selected.isEmpty() -> FormFieldValue()
                else -> FormFieldValue(JsonArray(selected.map { JsonPrimitive(it) }))
            }
        }
        "external" -> FormFieldValue(JsonPrimitive(true))
        "number", "integer" -> {
            val raw = (values[field.key] ?: field.defaultText.orEmpty()).trim()
            if (raw.isEmpty()) {
                if (field.required && validate) FormFieldValue(error = "请填写：$title")
                else FormFieldValue()
            } else {
                val numeric: JsonElement? = if (field.type == "integer") {
                    raw.toLongOrNull()?.let { JsonPrimitive(it) }
                } else {
                    raw.toDoubleOrNull()?.takeIf { it.isFinite() }?.let { JsonPrimitive(it) }
                }
                if (numeric == null) {
                    if (validate) FormFieldValue(error = "请输入有效数字：$title") else FormFieldValue()
                } else {
                    FormFieldValue(numeric)
                }
            }
        }
        else -> {
            val chosen = multis[field.key]?.firstOrNull()
            val raw = (chosen ?: values[field.key] ?: field.defaultText.orEmpty()).trim()
            when {
                raw.isEmpty() && field.required && validate -> FormFieldValue(error = "请填写：$title")
                raw.isEmpty() -> FormFieldValue()
                else -> FormFieldValue(JsonPrimitive(raw))
            }
        }
    }
}

/** 比较 when 条件：多选是“包含”，数字按数值比较，布尔/字符串按文本比较。 */
private fun formValueMatches(actual: JsonElement, expected: String): Boolean = when (actual) {
    is JsonArray -> actual.any { formValueMatches(it, expected) }
    is JsonPrimitive -> {
        if (actual.isString) {
            actual.content == expected
        } else {
            val a = actual.content.toDoubleOrNull()
            val e = expected.toDoubleOrNull()
            if (a != null && e != null) a == e else actual.content == expected
        }
    }
    else -> false
}

/** 按官方 Form 语义顺序求值：when 条件只看前面已求值的字段；hidden 用默认值但不展示。 */
private fun evaluateForm(
    form: FormInfo,
    values: Map<String, String>,
    bools: Map<String, Boolean>,
    multis: Map<String, Set<String>>,
    externalOpened: Map<String, Boolean>,
    validate: Boolean,
): FormEvaluation {
    val answer = linkedMapOf<String, JsonElement>()
    val visible = mutableListOf<FormField>()
    var firstError: String? = null
    for (field in form.fields) {
        if (field.type != "external" && field.whenConditions.isNotEmpty()) {
            val active = field.whenConditions.all { cond ->
                val actual = answer[cond.key] ?: return@all false
                val hit = formValueMatches(actual, cond.value)
                if (cond.op == "neq") !hit else hit
            }
            if (!active) continue
        }
        if (field.type == "external") {
            if (field.hidden) continue
            visible += field
            answer[field.key] = JsonPrimitive(true)
            if (validate && externalOpened[field.key] != true) {
                firstError = firstError ?: "请先打开并确认链接：${field.title.ifBlank { field.key }}"
            }
            continue
        }
        if (field.hidden) {
            formDefaultValue(field)?.let { answer[field.key] = it }
            continue
        }
        visible += field
        val computed = computeFormFieldValue(field, values, bools, multis, validate)
        if (computed.error != null && firstError == null) firstError = computed.error
        if (computed.value != null) answer[field.key] = computed.value
    }
    return FormEvaluation(answer, visible, firstError)
}

@Composable
private fun FormDialog(
    form: FormInfo,
    onCancel: (String?) -> Unit,
    onSubmit: (JsonObject) -> Unit,
) {
    val values = remember(form.id) { mutableStateMapOf<String, String>() }
    val bools = remember(form.id) { mutableStateMapOf<String, Boolean>() }
    val multis = remember(form.id) { mutableStateMapOf<String, Set<String>>() }
    val externalOpened = remember(form.id) { mutableStateMapOf<String, Boolean>() }
    var confirmCancel by remember(form.id) { mutableStateOf(false) }
    var cancelReason by remember(form.id) { mutableStateOf("") }
    var formError by remember(form.id) { mutableStateOf<String?>(null) }
    val context = LocalContext.current

    if (confirmCancel) {
        AppDialog(
            onDismissRequest = { confirmCancel = false },
            title = { Text("取消这个表单？") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "可以填写原因告诉调用方（可选）。取消后这个表单不会再回来。",
                        style = MiuixTheme.textStyles.footnote2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(MiuixTheme.colorScheme.surface)
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                    ) {
                        if (cancelReason.isEmpty()) {
                            Text(
                                "取消原因（可选）",
                                style = MiuixTheme.textStyles.footnote1,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.6f),
                            )
                        }
                        BasicTextField(
                            value = cancelReason,
                            onValueChange = { cancelReason = it },
                            textStyle = MiuixTheme.textStyles.footnote1.copy(
                                color = MiuixTheme.colorScheme.onSurface,
                            ),
                            cursorBrush = SolidColor(MiuixTheme.colorScheme.primary),
                            maxLines = 3,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            },
            confirmButton = {
                top.yukonga.miuix.kmp.basic.Button(
                    onClick = {
                        confirmCancel = false
                        onCancel(cancelReason.trim().takeIf { it.isNotBlank() })
                    },
                    colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.buttonColorsPrimary(),
                ) { Text("确认取消", style = MiuixTheme.textStyles.button) }
            },
            dismissButton = {
                top.yukonga.miuix.kmp.basic.Button(
                    onClick = { confirmCancel = false },
                    colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.buttonColors(),
                ) { Text("返回表单", style = MiuixTheme.textStyles.button) }
            },
        )
        return
    }

    val evaluation = evaluateForm(form, values, bools, multis, externalOpened, validate = false)
    AppDialog(
        onDismissRequest = { confirmCancel = true },
        title = { Text(form.title) },
        text = {
            // AppDialog 的内容区本身已经 verticalScroll；再套一层会拿到无限高度约束并闪退。
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                evaluation.visible.forEach { field ->
                    FieldEditor(
                        field = field,
                        values = values,
                        bools = bools,
                        multis = multis,
                        externalOpened = externalOpened[field.key] == true,
                        onOpenExternal = {
                            externalOpened[field.key] = true
                            if (field.externalUrl.isNotBlank()) {
                                try {
                                    context.startActivity(
                                        android.content.Intent(
                                            android.content.Intent.ACTION_VIEW,
                                            Uri.parse(field.externalUrl),
                                        ),
                                    )
                                } catch (_: Exception) {
                                }
                            }
                        },
                    )
                }
                formError?.let {
                    Text(
                        it,
                        style = MiuixTheme.textStyles.footnote2,
                        color = MiuixTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            top.yukonga.miuix.kmp.basic.Button(
                onClick = {
                    val checked = evaluateForm(form, values, bools, multis, externalOpened, validate = true)
                    if (checked.error != null) {
                        formError = checked.error
                        return@Button
                    }
                    formError = null
                    onSubmit(buildJsonObject {
                        checked.answer.forEach { (k, v) -> put(k, v) }
                    })
                },
                colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.buttonColorsPrimary(),
            ) { Text("提交") }
        },
        dismissButton = {
            top.yukonga.miuix.kmp.basic.Button(
                onClick = { confirmCancel = true },
                colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.buttonColors(),
            ) {
                top.yukonga.miuix.kmp.basic.Text(
                    text = "取消",
                    style = top.yukonga.miuix.kmp.theme.MiuixTheme.textStyles.button,
                )
            }
        },
    )
}

@Composable
private fun FieldEditor(
    field: FormField,
    values: MutableMap<String, String>,
    bools: MutableMap<String, Boolean>,
    multis: MutableMap<String, Set<String>>,
    externalOpened: Boolean = false,
    onOpenExternal: () -> Unit = {},
) {
    Column {
        Text(
            field.title + if (field.required) " *" else "",
            style = MiuixTheme.textStyles.body2,
        )
        if (field.description.isNotBlank()) {
            Text(
                field.description,
                style = MiuixTheme.textStyles.footnote2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
        when (field.type) {
            "boolean" -> Row(verticalAlignment = Alignment.CenterVertically) {
                top.yukonga.miuix.kmp.basic.TextButton(
                    text = if (bools[field.key] ?: field.defaultBool ?: false) "是" else "否",
                    onClick = {
                        bools[field.key] = !(bools[field.key] ?: field.defaultBool ?: false)
                    },
                )
            }
            "string" -> {
                val focusManager = LocalFocusManager.current
                // 点击输入框就用 press 事件取消单选：光靠 onFocusChanged 时，输入框已经聚焦就不会再触发
                val interaction = remember(field.key) { MutableInteractionSource() }
                LaunchedEffect(interaction, field.key) {
                    interaction.interactions.collect { event ->
                        if (event is PressInteraction.Press && field.type != "multiselect") {
                            if (!multis[field.key].isNullOrEmpty()) multis[field.key] = emptySet()
                        }
                    }
                }
                // 选项在上面，自定义输入在最下面
                if (field.options.isNotEmpty()) {
                    OptionChips(field, multis, values) {
                        // 选选项 = 关掉自定义回答：清空文字并收起焦点，两块互相排斥
                        values[field.key] = ""
                        focusManager.clearFocus()
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "或自定义回答",
                        style = MiuixTheme.textStyles.footnote2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
                val singleChosen = field.options.isNotEmpty() &&
                    field.type != "multiselect" &&
                    !multis[field.key].isNullOrEmpty()
                val answerState = androidx.compose.foundation.text.input.rememberTextFieldState(
                    values[field.key] ?: field.defaultText ?: "",
                )
                val answerValue = values[field.key] ?: field.defaultText ?: ""
                var answerLast by remember { mutableStateOf(answerValue) }
                LaunchedEffect(answerValue) {
                    if (answerValue != answerLast && answerState.text.toString() != answerValue) {
                        answerState.setTextAndPlaceCursorAtEnd(answerValue)
                    }
                }
                LaunchedEffect(answerState) {
                    snapshotFlow { answerState.text.toString() }.collect { text ->
                        if (text != answerValue) {
                            answerLast = text
                            values[field.key] = text
                            // 自己输入时，上面的单选选项自动取消
                            if (field.type != "multiselect") multis[field.key] = emptySet()
                        }
                    }
                }
                top.yukonga.miuix.kmp.basic.TextField(
                    state = answerState,
                    label = field.placeholder.ifBlank {
                        when {
                            singleChosen -> "点这里输入自定义回答（会取消上面的选择）"
                            field.options.isNotEmpty() -> "或者直接输入…"
                            else -> ""
                        }
                    },
                    useLabelAsPlaceholder = true,
                    interactionSource = interaction,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = when (field.format) {
                            "email" -> androidx.compose.ui.text.input.KeyboardType.Email
                            "uri" -> androidx.compose.ui.text.input.KeyboardType.Uri
                            else -> androidx.compose.ui.text.input.KeyboardType.Text
                        },
                    ),
                    modifier = Modifier.fillMaxWidth(),
                    lineLimits = androidx.compose.foundation.text.input.TextFieldLineLimits.MultiLine(
                        maxHeightInLines = 4,
                    ),
                )
            }
            "multiselect" -> OptionChips(field, multis, values)
            "external" -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (field.externalUrl.isNotBlank()) {
                    Text(
                        field.externalUrl,
                        style = MiuixTheme.textStyles.footnote2,
                        fontFamily = FontFamily.Monospace,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                top.yukonga.miuix.kmp.basic.Button(
                    onClick = onOpenExternal,
                    colors = if (externalOpened) {
                        top.yukonga.miuix.kmp.basic.ButtonDefaults.buttonColors()
                    } else {
                        top.yukonga.miuix.kmp.basic.ButtonDefaults.buttonColorsPrimary()
                    },
                ) {
                    Text(if (externalOpened) "已打开链接" else "打开链接", style = MiuixTheme.textStyles.button)
                }
            }
            else -> {
                val numberValue = values[field.key] ?: field.defaultText ?: ""
                val numberState = androidx.compose.foundation.text.input.rememberTextFieldState(numberValue)
                var numberLast by remember { mutableStateOf(numberValue) }
                LaunchedEffect(numberValue) {
                    if (numberValue != numberLast && numberState.text.toString() != numberValue) {
                        numberState.setTextAndPlaceCursorAtEnd(numberValue)
                    }
                }
                LaunchedEffect(numberState) {
                    snapshotFlow { numberState.text.toString() }.collect { text ->
                        if (text != numberValue) {
                            numberLast = text
                            values[field.key] = text
                        }
                    }
                }
                top.yukonga.miuix.kmp.basic.TextField(
                    state = numberState,
                    keyboardOptions = KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                    lineLimits = androidx.compose.foundation.text.input.TextFieldLineLimits.SingleLine,
                )
            }
        }
    }
}

@Composable
private fun OptionChips(
    field: FormField,
    multis: MutableMap<String, Set<String>>,
    values: MutableMap<String, String>,
    onPicked: () -> Unit = {},
) {
    // 用不可变 Set 放在 state map 里：每次点击整体替换，避免 list 变异不触发重组 / 状态错乱
    val isMulti = field.type == "multiselect"
    val selected = multis[field.key] ?: when {
        isMulti -> field.defaultList.toSet()
        else -> field.options.firstOrNull { it.value == field.defaultText }?.let { setOf(it.value) }.orEmpty()
    }
    val primary = MiuixTheme.colorScheme.primary
    Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 4.dp)) {
        field.options.forEach { option ->
            val isSelected = option.value in selected
            Surface(
                color = if (isSelected) MiuixTheme.colorScheme.secondaryContainerVariant
                else MiuixTheme.colorScheme.secondaryContainer,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(
                    1.dp,
                    if (isSelected) primary else MiuixTheme.colorScheme.outline.copy(alpha = 0.35f),
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickableNoRipple {
                        // 与官方前端一致：单选再点同一项不会取消；多选是切换；
                        // 选选项 = 关掉自定义回答（清空文字并收键盘），两块互斥。
                        if (isMulti) {
                            multis[field.key] =
                                if (isSelected) selected - option.value else selected + option.value
                        } else {
                            multis[field.key] = setOf(option.value)
                            onPicked()
                        }
                    },
            ) {
                Row(
                    Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // 选中状态一定要看得出来：单选是圆点，多选是打勾方块
                    val markShape = if (isMulti) RoundedCornerShape(4.dp) else CircleShape
                    Box(
                        Modifier
                            .size(16.dp)
                            .border(1.5.dp, if (isSelected) primary else MiuixTheme.colorScheme.outline, markShape)
                            .background(if (isSelected) primary else Color.Transparent, markShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (isSelected) {
                            Box(
                                Modifier
                                    .size(6.dp)
                                    .background(MiuixTheme.colorScheme.onPrimary, CircleShape),
                            )
                        }
                    }
                    Spacer(Modifier.width(9.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            option.label,
                            style = MiuixTheme.textStyles.footnote1,
                            fontWeight = if (isSelected) FontWeight.Medium else FontWeight.Normal,
                            color = if (isSelected) MiuixTheme.colorScheme.onSecondaryContainer
                            else MiuixTheme.colorScheme.onSurface,
                        )
                        if (option.description.isNotBlank()) {
                            Text(
                                option.description,
                                style = MiuixTheme.textStyles.footnote2,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            )
                        }
                    }
                }
            }
        }
    }
}
