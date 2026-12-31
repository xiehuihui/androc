package com.a2heng.androc.ui.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.a2heng.androc.ui.data.AppModel
import com.a2heng.androc.ui.data.ContextBucketItem
import com.a2heng.androc.ui.data.ContextDerived
import com.a2heng.androc.ui.data.ContextDerivedBucket
import com.a2heng.androc.ui.data.ContextRaw
import com.a2heng.androc.ui.data.ContextRawPart
import com.a2heng.androc.ui.data.ContextUsage
import com.a2heng.androc.ui.data.ReconcileKind
import com.a2heng.androc.ui.data.SESSION_BUCKET_IDS
import com.a2heng.androc.ui.data.SETUP_BUCKET_IDS
import com.a2heng.androc.ui.data.SMALL_BUCKET_KEY
import com.a2heng.androc.ui.data.SessionInfo
import com.a2heng.androc.ui.data.buildContextTreemap
import com.a2heng.androc.ui.data.contextBucketLabel
import com.a2heng.androc.ui.data.contextBucketShortLabel
import com.a2heng.androc.ui.data.deriveContext
import com.a2heng.androc.ui.data.formatCost
import com.a2heng.androc.ui.data.formatTokens
import com.a2heng.androc.ui.data.rateLabel
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Back
import top.yukonga.miuix.kmp.icon.symbol.Messages
import top.yukonga.miuix.kmp.symbol.Symbol
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 单个会话的上下文 / 缓存面板：对齐官方 v2.6.3 Context 面板：
 * 进度环 + 上下文比例条 + 比例图（treemap）+ 随时间新增 / 累计增长 / 缓存命中率
 * 三张图表卡片全展开（官方是三态切换，这里直接平铺）+ Session / Setup & rules 明细。
 */
@Composable
fun SessionCacheScreen(
    model: AppModel,
    session: SessionInfo,
    onBack: () -> Unit,
    standalone: Boolean = false,
) {
    var backProgress by remember { mutableFloatStateOf(0f) }
    var entered by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { entered = true }
    val enterProgress by animateFloatAsState(
        targetValue = if (entered) 0f else 1f,
        animationSpec = tween(durationMillis = 260, easing = androidx.compose.animation.core.FastOutSlowInEasing),
        label = "usage-enter",
    )
    val motion = if (standalone) 0f else maxOf(backProgress, enterProgress)
    val deviceCorner = rememberDeviceCornerRadius()
    if (!standalone) {
        val backOwner = androidx.activity.compose.LocalOnBackPressedDispatcherOwner.current
        if (backOwner != null) {
            PredictiveBackHandler { events ->
                try {
                    events.collect { event -> backProgress = event.progress }
                    onBack()
                } catch (cancel: kotlinx.coroutines.CancellationException) {
                    backProgress = 0f
                    throw cancel
                }
            }
        } else {
            BackHandler { onBack() }
        }
    }

    LaunchedEffect(session.id) {
        if (model.cacheTarget?.id != session.id) model.openCache(session)
    }

    val usage = model.contextUsage?.takeIf { model.contextUsageSessionID == session.id }
    val loading = model.contextUsageLoading && model.contextUsageSessionID == session.id
    val error = model.contextUsageError?.takeIf { model.contextUsageSessionID == session.id }
    val fallbackSteps = model.cacheDetail?.takeIf { it.session.id == session.id }?.steps.orEmpty()
    val derived = remember(usage, fallbackSteps) { usage?.let { deriveContext(it, fallbackSteps) } }
    val dark = MiuixTheme.colorScheme.background.luminanceIsDark()

    var selectedCat by remember(session.id) { mutableStateOf<String?>(null) }
    var showAllCats by remember(session.id) { mutableStateOf<Set<String>>(emptySet()) }
    var showRaw by remember(session.id) { mutableStateOf(false) }

    Scaffold(
        modifier = if (standalone) {
            Modifier
        } else {
            Modifier
                .clip(RoundedCornerShape(deviceCorner * motion))
                .graphicsLayer { alpha = 1f - motion }
        },
        contentWindowInsets = androidx.compose.foundation.layout.WindowInsets(0, 0, 0, 0),
        topBar = {
            top.yukonga.miuix.kmp.basic.TopAppBar(
                title = session.shortTitle,
                subtitle = "上下文用量",
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.size(40.dp),
                        minHeight = 40.dp,
                        minWidth = 40.dp,
                    ) {
                        Symbol(MiuixIcons.Symbol.Back, contentDescription = "返回")
                    }
                },
                actions = {
                    if (usage != null) {
                        top.yukonga.miuix.kmp.basic.TextButton(
                            text = "原文",
                            onClick = {
                                showRaw = true
                                model.loadContextRaw(session.id)
                            },
                            textStyle = MiuixTheme.textStyles.footnote1,
                        )
                    }
                    top.yukonga.miuix.kmp.basic.TextButton(
                        text = "刷新",
                        onClick = {
                            model.loadContextUsage(session.id, force = true)
                            model.loadContextRaw(session.id, force = true)
                        },
                        textStyle = MiuixTheme.textStyles.footnote1,
                    )
                },
                color = MiuixTheme.colorScheme.background,
            )
        },
        containerColor = MiuixTheme.colorScheme.background,
    ) { padding ->
        LazyColumn(
            modifier = Modifier.padding(padding).fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            if (usage == null && derived == null) {
                item(key = "status") {
                    if (loading) {
                        StatusCard("正在读取当前上下文…")
                    } else {
                        ErrorCard(error ?: "还没有这个会话的上下文数据") {
                            model.loadContextUsage(session.id, force = true)
                        }
                    }
                }
            } else if (usage != null && derived != null) {
                if (error != null) {
                    item(key = "refresh-error") {
                        RefreshErrorBanner(error) { model.loadContextUsage(session.id, force = true) }
                    }
                }
                item(key = "header") {
                    UsageHeader(usage = usage, derived = derived)
                }
                item(key = "rail") {
                    UsageRail(derived, usage, dark, selectedCat)
                }

                if (derived.reconcileKind == ReconcileKind.NoRequest && derived.estTotal <= 0L && derived.buckets.isEmpty()) {
                    item(key = "empty") {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(MiuixTheme.colorScheme.surface)
                                .border(0.5.dp, MiuixTheme.colorScheme.outline.copy(alpha = 0.25f), RoundedCornerShape(10.dp))
                                .padding(vertical = 28.dp, horizontal = 16.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text("暂无上下文", style = MiuixTheme.textStyles.body1, color = MiuixTheme.colorScheme.onSurface)
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "发送一条消息以查看窗口中的内容。",
                                style = MiuixTheme.textStyles.footnote2,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            )
                        }
                    }
                } else {
                    if (derived.reconcileKind == ReconcileKind.Mismatch) {
                        item(key = "warn-mismatch") {
                            WarningText("估算值超出模型总数 ${derived.reconcileOverPct}%。正在显示未缩放的计数。")
                        }
                    }
                    // 官方方块状饼图（treemap）。
                    if (derived.buckets.isNotEmpty() && derived.reconcileKind != ReconcileKind.Mismatch) {
                        item(key = "map") {
                            ContextMapSection(
                                derived = derived,
                                usage = usage,
                                dark = dark,
                                selectedCat = selectedCat,
                                onSelect = { cat ->
                                    selectedCat = if (selectedCat == cat) null else cat
                                },
                            )
                        }
                    }
                    if (derived.reconcileKind == ReconcileKind.Drift) {
                        item(key = "warn-drift") {
                            Text(
                                "明细已按比例缩小 ${derived.reconcileOverPct}% 以匹配提供商提示词总数（跨模型分词器偏差）。",
                                style = MiuixTheme.textStyles.footnote2,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            )
                        }
                    }
                    if (derived.steps.isNotEmpty()) {
                        item(key = "temporal") {
                            TemporalSection(
                                derived = derived,
                                usage = usage,
                                dark = dark,
                                selectedCat = selectedCat,
                            )
                        }
                    }
                    val includeFooterInSession = derived.setupBuckets.isEmpty()
                    if (derived.sessionBuckets.isNotEmpty()) {
                        item(key = "session-header") {
                            LedgerHeader("会话", if (derived.isEstimated) "~${formatTokens(derived.sessionSum)}" else formatTokens(derived.sessionSum))
                        }
                        item(key = "session-ledger") {
                            LedgerCard(
                                buckets = derived.sessionBuckets,
                                derived = derived,
                                usage = usage,
                                dark = dark,
                                includeFooterRows = includeFooterInSession,
                                selectedCat = selectedCat,
                                showAllCats = showAllCats,
                                onSelect = { id -> selectedCat = if (selectedCat == id) null else id },
                                onShowAll = { id -> showAllCats = showAllCats + id },
                                onOpenRaw = { showRaw = true; model.loadContextRaw(session.id) },
                            )
                        }
                    }
                    if (derived.setupBuckets.isNotEmpty()) {
                        item(key = "setup-header") {
                            LedgerHeader("配置与规则", if (derived.isEstimated) "~${formatTokens(derived.setupSum)}" else formatTokens(derived.setupSum))
                        }
                        item(key = "setup-ledger") {
                            LedgerCard(
                                buckets = derived.setupBuckets,
                                derived = derived,
                                usage = usage,
                                dark = dark,
                                includeFooterRows = true,
                                selectedCat = selectedCat,
                                showAllCats = showAllCats,
                                onSelect = { id -> selectedCat = if (selectedCat == id) null else id },
                                onShowAll = { id -> showAllCats = showAllCats + id },
                                onOpenRaw = { showRaw = true; model.loadContextRaw(session.id) },
                            )
                        }
                    }
                    if (derived.buckets.isEmpty() && derived.sessionBuckets.isEmpty() && derived.setupBuckets.isEmpty() && derived.unattributedTokens > 0) {
                        item(key = "only-unattributed") {
                            LedgerCard(
                                buckets = emptyList(),
                                derived = derived,
                                usage = usage,
                                dark = dark,
                                includeFooterRows = true,
                                selectedCat = selectedCat,
                                showAllCats = showAllCats,
                                onSelect = { id -> selectedCat = if (selectedCat == id) null else id },
                                onShowAll = { id -> showAllCats = showAllCats + id },
                                onOpenRaw = { showRaw = true; model.loadContextRaw(session.id) },
                            )
                        }
                    }
                    item(key = "footer") {
                        Text(
                            buildString {
                                session.model?.let { append(it.label) }
                                if (usage.compacted || usage.compactionCount > 0) {
                                    if (isNotEmpty()) append(" · ")
                                    append("已压缩 ${usage.compactionCount} 次")
                                }
                                if (usage.throughSeq > 0) {
                                    if (isNotEmpty()) append(" · ")
                                    append("seq ${usage.throughSeq}")
                                }
                            },
                            style = MiuixTheme.textStyles.footnote2,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                    }
                }
            }
        }
    }

    if (showRaw) {
        RawContextDialog(
            model = model,
            sessionID = session.id,
            raw = model.contextRaw?.takeIf { model.contextRawSessionID == session.id },
            loading = model.contextRawLoading,
            error = model.contextRawError,
            onRetry = { model.loadContextRaw(session.id, force = true) },
            onDismiss = { showRaw = false },
        )
    }
}

@Composable
private fun StatusCard(text: String) {
    Box(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(MiuixTheme.colorScheme.surface)
            .border(0.5.dp, MiuixTheme.colorScheme.outline.copy(alpha = 0.25f), RoundedCornerShape(10.dp))
            .padding(vertical = 32.dp, horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
    }
}

@Composable
private fun ErrorCard(message: String, onRetry: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(MiuixTheme.colorScheme.surface)
            .border(0.5.dp, MiuixTheme.colorScheme.error.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
            .padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("无法加载明细", style = MiuixTheme.textStyles.body1, color = MiuixTheme.colorScheme.onSurface)
        Text(
            message,
            style = MiuixTheme.textStyles.footnote2,
            color = MiuixTheme.colorScheme.error,
            textAlign = TextAlign.Center,
        )
        RetryChip(onRetry)
    }
}

@Composable
private fun RefreshErrorBanner(message: String, onRetry: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(MiuixTheme.colorScheme.surfaceContainerHigh)
            .border(0.5.dp, MiuixTheme.colorScheme.outline.copy(alpha = 0.25f), RoundedCornerShape(8.dp))
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            "刷新失败：$message",
            style = MiuixTheme.textStyles.footnote2,
            color = MiuixTheme.colorScheme.error,
            modifier = Modifier.weight(1f),
        )
        RetryChip(onRetry)
    }
}

@Composable
private fun RetryChip(onClick: () -> Unit) {
    Text(
        "重试",
        style = MiuixTheme.textStyles.footnote2,
        color = MiuixTheme.colorScheme.onSurface,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(MiuixTheme.colorScheme.secondaryContainer)
            .clickableNoRipple(onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
    )
}

@Composable
private fun WarningText(text: String) {
    Text(
        text,
        style = MiuixTheme.textStyles.footnote2,
        color = Color(0xFFE0AF68),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(MiuixTheme.colorScheme.surfaceContainerHigh)
            .padding(horizontal = 10.dp, vertical = 8.dp),
    )
}

// ---------------------------------------------------------------------------
// Header / rail
// ---------------------------------------------------------------------------

@Composable
private fun UsageHeader(
    usage: ContextUsage,
    derived: ContextDerived,
) {
    val pct = derived.usagePct ?: derived.estPct
    val pctColor = if (pct != null) contextUsageColor(pct.toDouble(), MiuixTheme.colorScheme.background.luminanceIsDark()) else MiuixTheme.colorScheme.onSurfaceVariantSummary
    val prefix = if (derived.isEstimated) "~" else ""
    // 官方 showCache 条件：有实测窗口数据、且至少两步或存在缓存读才显示命中率。
    val showCache = usage.measured > 0 && (derived.cacheStepCount > 1 || usage.cacheSession.cacheRead > 0)
    val cacheColor = rateColor(derived.sessCachePct.toDouble(), MiuixTheme.colorScheme.background.luminanceIsDark())
    val ringTrack = MiuixTheme.colorScheme.outline.copy(alpha = 0.35f)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MiuixTheme.colorScheme.surface)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
                Canvas(Modifier.fillMaxSize()) {
                    val stroke = 2.dp.toPx()
                    drawArc(
                        color = ringTrack,
                        startAngle = -90f,
                        sweepAngle = 360f,
                        useCenter = false,
                        topLeft = Offset(stroke / 2, stroke / 2),
                        size = Size(size.width - stroke, size.height - stroke),
                        style = Stroke(stroke, cap = StrokeCap.Round),
                    )
                    val sweep = ((pct ?: 0).toFloat() / 100f).coerceIn(0f, 1f) * 360f
                    if (sweep > 0f) {
                        drawArc(
                            color = pctColor,
                            startAngle = -90f,
                            sweepAngle = sweep,
                            useCenter = false,
                            topLeft = Offset(stroke / 2, stroke / 2),
                            size = Size(size.width - stroke, size.height - stroke),
                            style = Stroke(stroke, cap = StrokeCap.Round),
                        )
                    }
                }
            }
            Text(
                if (pct != null) "$prefix${pct}%" else "—",
                style = MiuixTheme.textStyles.title3,
                fontWeight = FontWeight.SemiBold,
                color = MiuixTheme.colorScheme.onSurface,
                maxLines = 1,
            )
            Column(Modifier.weight(1f)) {
                val tokensLabel = if (derived.limit > 0) {
                    "$prefix${formatTokens(derived.activeTotal)} / ${formatTokens(derived.limit)}"
                } else {
                    "$prefix${formatTokens(derived.activeTotal)}"
                }
                Text(
                    "上下文 · $tokensLabel",
                    style = MiuixTheme.textStyles.footnote2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (derived.overflow) {
                Text(
                    "超出限制",
                    style = MiuixTheme.textStyles.footnote2,
                    fontWeight = FontWeight.SemiBold,
                    color = MiuixTheme.colorScheme.error,
                )
            }
            // 命中率直接用文字颜色表征，不再套圆角底框。
            if (showCache) {
                Text(
                    "缓存命中 ${derived.sessCachePctText}",
                    style = MiuixTheme.textStyles.footnote1,
                    fontWeight = FontWeight.SemiBold,
                    color = cacheColor,
                    maxLines = 1,
                )
            }
        }
        if (usage.limit <= 0) {
            Text(
                "模型上下文上限未知",
                style = MiuixTheme.textStyles.footnote2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
    }
}

@Composable
private fun UsageRail(
    derived: ContextDerived,
    usage: ContextUsage,
    dark: Boolean,
    selectedCat: String?,
) {
    val safeD = maxOf(if (derived.limit > 0) derived.limit.toFloat() else 0f, derived.activeTotal.toFloat()).coerceAtLeast(1f)
    val segments = remember(derived, usage, dark) {
        val out = mutableListOf<Triple<String, Float, Boolean>>() // cat, value, isOther
        derived.buckets.forEach { b ->
            if (b.displayTokens > 0 && b.displayTokens / safeD >= 0.0025f) {
                out.add(Triple(b.bucket.id, b.displayTokens.toFloat(), false))
            }
        }
        if (derived.unattributedTokens > 0 && derived.unattributedTokens / safeD >= 0.0025f) {
            out.add(Triple("unattributed", derived.unattributedTokens.toFloat(), true))
        }
        out
    }
    val notch = derived.compactionTrigger?.takeIf { it > 0 && it < safeD }
    val railTrack = MiuixTheme.colorScheme.surfaceContainerHigh
    val railFaint = MiuixTheme.colorScheme.onSurfaceVariantSummary
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(8.dp),
    ) {
        val r = 1.5.dp.toPx()
        drawRoundRect(
            color = railTrack,
            cornerRadius = CornerRadius(r, r),
            topLeft = Offset(0f, 2.dp.toPx()),
            size = Size(size.width, 4.dp.toPx()),
        )
        val gap = 1.dp.toPx()
        var x = 0f
        val sum = segments.sumOf { it.second.toDouble() }.toFloat()
        // 若合计略大于 100%（估算偏差），按比例收进轨道内；空闲空间保留轨道底色。
        val scale = if (sum > safeD) safeD / sum else 1f
        segments.forEach { (cat, value, isOther) ->
            val w = size.width * (value * scale / safeD)
            val focused = selectedCat == null ||
                selectedCat == cat ||
                (selectedCat == SMALL_BUCKET_KEY && cat in derived.smallIds)
            val color = if (isOther) railFaint
            else contextCategoryDot(cat, dark)
            drawRoundRect(
                color = color.copy(alpha = if (focused) 0.92f else 0.28f),
                cornerRadius = CornerRadius(r, r),
                topLeft = Offset(x, 2.dp.toPx()),
                size = Size(max(1f, w - gap), 4.dp.toPx()),
            )
            x += w
        }
        if (notch != null) {
            val nx = (notch.toFloat() / safeD) * size.width
            drawLine(
                color = railFaint,
                start = Offset(nx, 0f),
                end = Offset(nx, size.height),
                strokeWidth = 1.5.dp.toPx(),
                cap = StrokeCap.Round,
            )
        }
    }
}

// ---------------------------------------------------------------------------
// Map (treemap)
// ---------------------------------------------------------------------------

@Composable
private fun ContextMapSection(
    derived: ContextDerived,
    usage: ContextUsage,
    dark: Boolean,
    selectedCat: String?,
    onSelect: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("已用上下文", style = MiuixTheme.textStyles.footnote2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        BoxWithConstraints(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(MiuixTheme.colorScheme.surface)
                .border(0.5.dp, MiuixTheme.colorScheme.outline.copy(alpha = 0.22f), RoundedCornerShape(8.dp))
                .padding(3.dp),
        ) {
            val mapW = maxWidth.value
            val mapH = 88f
            val rects = remember(derived, usage, mapW) { buildContextTreemap(derived, usage, mapW, mapH) }
            Box(Modifier.fillMaxWidth().height(mapH.dp)) {
                rects.forEach { r ->
                    val isFocused = selectedCat == null ||
                        selectedCat == r.cat ||
                        (r.isSmall && selectedCat == SMALL_BUCKET_KEY) ||
                        (selectedCat == SMALL_BUCKET_KEY && r.cat != "unattributed" && r.cat in derived.smallIds)
                    val isPinned = selectedCat == r.cat || (r.isSmall && selectedCat == SMALL_BUCKET_KEY)
                    val dot = if (r.isOther) MiuixTheme.colorScheme.onSurfaceVariantSummary else contextCategoryDot(r.cat, dark)
                    val base = MiuixTheme.colorScheme.surface
                    val fill = if (r.isOther) {
                        MiuixTheme.colorScheme.surfaceContainerHigh
                    } else {
                        blendColor(base, dot, if (dark) 0.18f else 0.10f)
                    }
                    val alpha = if (isFocused) 1f else 0.42f
                    val label = when (r.cat) {
                        SMALL_BUCKET_KEY -> if (derived.smallIds.isNotEmpty() && derived.smallIds.all { it in SETUP_BUCKET_IDS }) "配置" else "其他"
                        "unattributed" -> "未归类"
                        else -> contextBucketShortLabel(r.cat)
                    }
                    val pctText = formatShare(r.share)
                    val wDp = r.w.dp
                    val hDp = r.h.dp
                    Box(
                        Modifier
                            .offset(r.x.dp, r.y.dp)
                            .size(wDp, hDp)
                            .padding(1.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(fill.copy(alpha = if (r.isOther) 0.92f * alpha else 0.94f * alpha))
                            .then(
                                if (isPinned) Modifier.border(1.dp, dot.copy(alpha = 0.9f), RoundedCornerShape(4.dp))
                                else Modifier.border(0.5.dp, dot.copy(alpha = 0.24f * alpha), RoundedCornerShape(4.dp))
                            )
                            .clickableNoRipple { onSelect(r.cat) },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (r.w >= 34f && r.h >= 22f) {
                            Column(
                                Modifier
                                    .fillMaxSize()
                                    .padding(horizontal = 4.dp, vertical = if (r.h >= 46f) 4.dp else 2.dp),
                                verticalArrangement = Arrangement.Center,
                            ) {
                                if (r.w >= 58f && r.h >= 30f) {
                                    Text(
                                        label,
                                        fontSize = if (r.w >= 86f && r.h >= 56f) AndrocTextSize.DetailMeta else AndrocTextSize.Badge,
                                        lineHeight = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = MiuixTheme.colorScheme.onSurface.copy(alpha = alpha),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Row(
                                    verticalAlignment = Alignment.Bottom,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Text(
                                        pctText,
                                        fontSize = if (r.w >= 86f && r.h >= 56f) 15.sp else AndrocTextSize.DetailMeta,
                                        lineHeight = if (r.w >= 86f && r.h >= 56f) 16.sp else 13.sp,
                                        fontWeight = if (r.w >= 86f && r.h >= 56f) FontWeight.Medium else FontWeight.Normal,
                                        color = MiuixTheme.colorScheme.onSurface.copy(alpha = alpha),
                                        maxLines = 1,
                                    )
                                    if (r.w >= 86f && r.h >= 56f) {
                                        Text(
                                            formatTokens(r.value),
                                            fontSize = AndrocTextSize.Badge,
                                            lineHeight = 13.sp,
                                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = alpha),
                                            maxLines = 1,
                                        )
                                    }
                                }
                            }
                        } else if (r.w >= 20f && r.h >= 18f) {
                            Text(
                                pctText,
                                fontSize = AndrocTextSize.Badge,
                                color = MiuixTheme.colorScheme.onSurface.copy(alpha = alpha),
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Temporal strip
// ---------------------------------------------------------------------------

private data class AddedBin(
    val tot: Long,
    val cat: String,
    val catSet: Set<String>,
)

private fun addedBins(derived: ContextDerived, cols: Int): Pair<List<AddedBin>, Pair<Long, Int>> {
    val steps = derived.steps
    val n = steps.size
    if (n <= 0 || cols <= 0) return emptyList<AddedBin>() to (1L to 0)
    val bins = ArrayList<AddedBin>(cols)
    for (b in 0 until cols) {
        val s0 = (b.toDouble() / cols * n).toInt()
        val s1 = minOf(n, max(s0 + 1, ((b + 1).toDouble() / cols * n).toInt()))
        val catSum = mutableMapOf<String, Long>()
        val catSet = mutableSetOf<String>()
        var tot = 0L
        for (i in s0 until s1) {
            val st = steps[i]
            val isTrueStart = i == 0 && st.index == 1
            val add = max(0L, if (isTrueStart) st.prompt else st.delta)
            tot += add
            val cat = if (isTrueStart) "baseline" else st.primary.ifBlank { "codemode" }
            catSum[cat] = (catSum[cat] ?: 0L) + max(1L, add)
            catSet.add(cat)
        }
        var bestC = "codemode"
        var bestV = -1L
        catSum.forEach { (k, v) -> if (v > bestV) { bestV = v; bestC = k } }
        bins.add(AddedBin(tot, bestC, catSet))
    }
    var restPeak = 0L
    var restIdx = 0
    for (b in (if (cols >= 4) 1 else 0) until cols) {
        if (bins[b].tot > restPeak) { restPeak = bins[b].tot; restIdx = b }
    }
    val peak: Long
    val peakIdx: Int
    if (restPeak > 0) {
        peak = restPeak
        peakIdx = restIdx
    } else {
        peak = max(1L, bins.firstOrNull()?.tot ?: 0L)
        peakIdx = 0
    }
    return bins to (peak to peakIdx)
}

@Composable
private fun TemporalSection(
    derived: ContextDerived,
    usage: ContextUsage,
    dark: Boolean,
    selectedCat: String?,
) {
    if (derived.steps.isEmpty()) return
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        // 手机竖屏纵向三张卡片；平板/横屏宽度够时三列并排。
        if (maxWidth >= 560.dp) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AddedTemporalCard(derived, dark, selectedCat, Modifier.weight(1f))
                TotalTemporalCard(derived, dark, Modifier.weight(1f))
                CacheTemporalCard(derived, usage, dark, Modifier.weight(1f))
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                AddedTemporalCard(derived, dark, selectedCat)
                TotalTemporalCard(derived, dark)
                CacheTemporalCard(derived, usage, dark)
            }
        }
    }
}

@Composable
private fun TemporalCard(
    title: String,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(MiuixTheme.colorScheme.surface)
            .border(0.5.dp, MiuixTheme.colorScheme.outline.copy(alpha = 0.22f), RoundedCornerShape(8.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(title, style = MiuixTheme.textStyles.footnote2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        content()
    }
}

private fun chartCols(innerW: Float, stepCount: Int): Int =
    max(1, minOf(if (innerW >= 520f) 48 else if (innerW >= 380f) 36 else 26, stepCount))

@Composable
private fun AddedTemporalCard(
    derived: ContextDerived,
    dark: Boolean,
    selectedCat: String?,
    modifier: Modifier = Modifier,
) {
    val steps = derived.steps
    TemporalCard("随时间新增", modifier) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val cols = chartCols(maxWidth.value, steps.size)
            val (_, peakInfo) = remember(derived, cols) { addedBins(derived, cols) }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                AddedChart(derived, cols, dark, selectedCat)
                val left = steps.firstOrNull()?.let { "#${it.index} · ${formatTokens(it.prompt)}" } ?: ""
                val mid = if (steps.size > 1) "峰值 +${formatTokens(peakInfo.first)}" else ""
                val right = steps.lastOrNull()?.let { "#${it.index} · ${formatTokens(it.prompt)}" } ?: ""
                ChartAxis(left, mid, right)
            }
        }
    }
}

@Composable
private fun TotalTemporalCard(
    derived: ContextDerived,
    dark: Boolean,
    modifier: Modifier = Modifier,
) {
    val steps = derived.steps
    TemporalCard("累计增长", modifier) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val cols = chartCols(maxWidth.value, steps.size)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                TotalChart(derived, dark)
                val left = steps.firstOrNull()?.let { "#${it.index} · ${formatTokens(it.prompt)}" } ?: ""
                val mid = derived.compactionTrigger?.let { "压缩 ${formatTokens(it)}" } ?: ""
                val right = steps.lastOrNull()?.let { "#${it.index} · ${formatTokens(it.prompt)}" } ?: ""
                ChartAxis(left, mid, right)
            }
        }
    }
}

@Composable
private fun CacheTemporalCard(
    derived: ContextDerived,
    usage: ContextUsage,
    dark: Boolean,
    modifier: Modifier = Modifier,
) {
    val steps = derived.steps
    TemporalCard("缓存命中率", modifier) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val cols = chartCols(maxWidth.value, steps.size)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                CacheChart(derived, cols, dark)
                val left = "0–100%"
                val mid = if (derived.cacheMissCount > 0) {
                    "${derived.sessCachePctText} · ${derived.cacheMissCount} 次未命中"
                } else {
                    derived.sessCachePctText
                }
                val right = "上次 ${derived.cacheLastPct}%"
                ChartAxis(left, mid, right)
                val scope = if (usage.compacted) "自上次压缩起" else "整个会话"
                Text(
                    "${scope} · ${steps.size} 次请求 · 读取 ${formatTokens(usage.cacheSession.cacheRead)} · " +
                        "新增 ${formatTokens(usage.cacheSession.input)}" +
                        if (usage.cacheSession.cacheWrite > 0) " · 写入 ${formatTokens(usage.cacheSession.cacheWrite)}" else "",
                    style = MiuixTheme.textStyles.footnote2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun ChartAxis(left: String, middle: String, right: String) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(left, fontSize = AndrocTextSize.Badge, color = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.72f), maxLines = 1)
        Spacer(Modifier.weight(1f))
        Text(middle, fontSize = AndrocTextSize.Badge, color = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.72f), maxLines = 1)
        Spacer(Modifier.weight(1f))
        Text(right, fontSize = AndrocTextSize.Badge, color = MiuixTheme.colorScheme.onSurfaceVariantSummary, maxLines = 1)
    }
}

@Composable
private fun CacheChart(derived: ContextDerived, cols: Int, dark: Boolean) {
    val steps = derived.steps
    val zeroColor = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.30f)
    val warning = Color(0xFFE0AF68)
    val lowColor = rateColor(0.0, dark)
    Canvas(Modifier.fillMaxWidth().height(44.dp)) {
        val padT = 3.dp.toPx()
        val padB = 1.dp.toPx()
        val innerH = size.height - padT - padB
        val gap = 2.dp.toPx()
        val n = steps.size
        val cellW = ((size.width - gap * (cols - 1).coerceAtLeast(0)) / cols).coerceAtLeast(1f)
        for (b in 0 until cols) {
            val s0 = ((b.toDouble() / cols) * n).toInt()
            val s1 = minOf(n, max(s0 + 1, (((b + 1).toDouble() / cols) * n).toInt()))
            var sumRead = 0L
            var sumPrompt = 0L
            var hadMiss = false
            for (i in s0 until s1) {
                val st = steps[i]
                sumRead += st.cacheRead
                sumPrompt += st.prompt
                if (i > 0 && st.prompt > 0 && st.cacheRead.toDouble() / st.prompt < 0.5) hadMiss = true
            }
            val pct = if (sumPrompt > 0) (sumRead.toDouble() / sumPrompt).coerceIn(0.0, 1.0) else 0.0
            val x = b * (cellW + gap)
            val w = minOf(cellW, 28.dp.toPx())
            if (pct <= 0.01) {
                drawRoundRect(
                    color = if (b == 0) zeroColor else lowColor.copy(alpha = 0.72f),
                    topLeft = Offset(x, size.height - padB - 2.dp.toPx()),
                    size = Size(w, 2.dp.toPx()),
                    cornerRadius = CornerRadius(0.75.dp.toPx(), 0.75.dp.toPx()),
                )
            } else {
                val h = max(3.dp.toPx(), (pct * innerH).toFloat())
                val baseColor = rateColor(pct * 100.0, dark)
                val color = if (hadMiss && pct < 0.65) blendColor(baseColor, warning, 0.25f).copy(alpha = 0.88f)
                else baseColor.copy(alpha = if (pct >= 0.9) 0.92f else 0.78f)
                drawRoundRect(
                    color = color,
                    topLeft = Offset(x, size.height - padB - h),
                    size = Size(w, h),
                    cornerRadius = CornerRadius(1.dp.toPx(), 1.dp.toPx()),
                )
            }
        }
    }
}

@Composable
private fun TotalChart(derived: ContextDerived, dark: Boolean) {
    val steps = derived.steps
    val maxV = max(
        1L,
        maxOf(
            steps.maxOfOrNull { it.prompt } ?: 0L,
            derived.compactionTrigger ?: 0L,
        ),
    )
    val dotColor = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.12f)
    val warning = Color(0xFFE0AF68)
    val primary = MiuixTheme.colorScheme.primary
    val surfaceColor = MiuixTheme.colorScheme.surface
    Canvas(Modifier.fillMaxWidth().height(44.dp)) {
        val padT = 4.dp.toPx()
        val padB = 3.dp.toPx()
        val h = size.height - padT - padB
        val n = steps.size
        if (n == 0) return@Canvas
        val stepX = if (n > 1) size.width / (n - 1f) else 0f
        // 点阵背景
        val dotR = 0.6.dp.toPx()
        val cols = 30
        val rows = 6
        for (cx in 0..cols) for (cy in 0..rows) {
            drawCircle(dotColor, dotR, Offset(cx * size.width / cols, cy * size.height / rows))
        }
        derived.compactionTrigger?.let { trigger ->
            if (trigger > 0 && trigger <= maxV) {
                val y = padT + h * (1f - trigger.toFloat() / maxV)
                drawLine(
                    color = warning.copy(alpha = 0.65f),
                    start = Offset(0f, y),
                    end = Offset(size.width, y),
                    strokeWidth = 1.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx())),
                )
            }
        }
        val path = Path()
        var lastPt = Offset.Zero
        steps.forEachIndexed { i, st ->
            val x = if (n > 1) i * stepX else size.width / 2f
            val y = padT + h * (1f - (st.prompt.toFloat() / maxV).coerceIn(0f, 1f))
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            lastPt = Offset(x, y)
        }
        val fillPath = Path().apply {
            addPath(path)
            lineTo(lastPt.x, size.height - padB)
            lineTo(0f, size.height - padB)
            close()
        }
        drawPath(fillPath, primary.copy(alpha = 0.12f))
        drawPath(
            path,
            primary.copy(alpha = 0.85f),
            style = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round),
        )
        if (steps.size <= 48) {
            steps.forEachIndexed { i, st ->
                val x = if (n > 1) i * stepX else size.width / 2f
                val y = padT + h * (1f - (st.prompt.toFloat() / maxV).coerceIn(0f, 1f))
                drawCircle(surfaceColor, 1.8.dp.toPx(), Offset(x, y))
                drawCircle(primary, 1.1.dp.toPx(), Offset(x, y))
            }
        }
        // 末尾值标记
        if (steps.isNotEmpty()) {
            drawCircle(primary, 2.6.dp.toPx(), lastPt)
        }
    }
}

@Composable
private fun AddedChart(
    derived: ContextDerived,
    cols: Int,
    dark: Boolean,
    selectedCat: String?,
) {
    val steps = derived.steps
    val (bins, peakInfo) = remember(derived, cols) { addedBins(derived, cols) }
    val peakIdx = peakInfo.second
    val peak = peakInfo.first
    val smallInBins = selectedCat == SMALL_BUCKET_KEY
    val faintLine = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.18f)
    val inverse = MiuixTheme.colorScheme.onSurface
    Canvas(Modifier.fillMaxWidth().height(44.dp)) {
        val padT = 3.dp.toPx()
        val padB = 1.dp.toPx()
        val innerH = size.height - padT - padB
        val gap = 2.dp.toPx()
        val cellW = ((size.width - gap * (cols - 1).coerceAtLeast(0)) / cols).coerceAtLeast(1f)
        bins.forEachIndexed { b, bin ->
            val x = b * (cellW + gap)
            val w = minOf(cellW, 28.dp.toPx())
            if (bin.tot <= 0) {
                drawRoundRect(
                    color = faintLine,
                    topLeft = Offset(x, size.height - padB - 1.dp.toPx()),
                    size = Size(w, 1.dp.toPx()),
                )
                return@forEachIndexed
            }
            val h = max(3.dp.toPx(), min(innerH, (bin.tot.toFloat() / peak * innerH)))
            val hi = selectedCat != null && if (smallInBins) {
                bin.cat in derived.smallIds || bin.catSet.any { it in derived.smallIds }
            } else {
                selectedCat == bin.cat || selectedCat in bin.catSet
            }
            val dim = selectedCat != null && !hi
            val isPeak = selectedCat == null && b == peakIdx
            val color = if (hi) inverse
            else contextCategoryDot(bin.cat, dark)
            val alpha = when {
                dim -> 0.30f
                hi || isPeak -> 0.96f
                else -> 0.80f
            }
            drawRoundRect(
                color = color.copy(alpha = alpha),
                topLeft = Offset(x, size.height - padB - h),
                size = Size(w, h),
                cornerRadius = CornerRadius(1.dp.toPx(), 1.dp.toPx()),
            )
        }
    }
}

// ---------------------------------------------------------------------------
// Ledger
// ---------------------------------------------------------------------------

@Composable
private fun LedgerHeader(title: String, total: String) {
    Row(
        Modifier.fillMaxWidth().height(22.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = MiuixTheme.textStyles.footnote2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        Spacer(Modifier.weight(1f))
        Text(total, fontSize = AndrocTextSize.DetailMeta, color = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.72f))
    }
}

@Composable
private fun LedgerCard(
    buckets: List<ContextDerivedBucket>,
    derived: ContextDerived,
    usage: ContextUsage,
    dark: Boolean,
    includeFooterRows: Boolean,
    selectedCat: String?,
    showAllCats: Set<String>,
    onSelect: (String) -> Unit,
    onShowAll: (String) -> Unit,
    onOpenRaw: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(MiuixTheme.colorScheme.surface)
            .border(0.5.dp, MiuixTheme.colorScheme.outline.copy(alpha = 0.22f), RoundedCornerShape(10.dp))
            .padding(1.dp),
    ) {
        var first = true
        buckets.forEach { b ->
            if (!first) {
                HorizontalDivider(color = MiuixTheme.colorScheme.outline.copy(alpha = 0.16f))
            }
            first = false
            LedgerRow(
                bucket = b,
                derived = derived,
                usage = usage,
                dark = dark,
                selectedCat = selectedCat,
                onSelect = onSelect,
            )
            if (selectedCat == b.bucket.id && b.bucket.items.isNotEmpty()) {
                val showAll = b.bucket.id in showAllCats
                val visible = if (showAll) b.bucket.items else b.bucket.items.take(8)
                visible.forEachIndexed { idx, item ->
                    LedgerItemRow(
                        item = item,
                        cat = b.bucket.id,
                        dark = dark,
                        onClick = if (item.ref != null) onOpenRaw else null,
                    )
                    if (idx < visible.lastIndex) {
                        HorizontalDivider(
                            Modifier.padding(start = 32.dp),
                            color = MiuixTheme.colorScheme.outline.copy(alpha = 0.10f),
                        )
                    }
                }
                val extra = b.bucket.items.size - visible.size
                if (extra > 0) {
                    LedgerSubAction("再显示 $extra 项") { onShowAll(b.bucket.id) }
                }
                if (b.bucket.count > b.bucket.items.size && b.bucket.items.isNotEmpty()) {
                    LedgerSubAction("共 ${b.bucket.count} 项，显示最大的 ${b.bucket.items.size} 项 · 在原始视图中查看全部", onClick = onOpenRaw)
                }
            }
        }

        if (includeFooterRows && derived.unattributedTokens > 0 && derived.denom >= 400 && derived.unattributedTokens.toDouble() >= max(400.0, derived.denom * 0.015)) {
            if (!first) HorizontalDivider(color = MiuixTheme.colorScheme.outline.copy(alpha = 0.22f))
            first = false
            val share = derived.unattributedTokens.toDouble() / derived.denom
            val sel = selectedCat == "unattributed"
            val dim = selectedCat != null && !sel
            Column(
                Modifier
                    .fillMaxWidth()
                    .then(if (sel) Modifier.background(MiuixTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.5f)) else Modifier)
            ) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickableNoRipple { onSelect("unattributed") }
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        Modifier
                            .size(8.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = if (dim) 0.35f else 0.72f)),
                    )
                    Text(
                        "未归类",
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = if (dim) 0.55f else 1f),
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    LedgerMiniBar(ratio = share, color = MiuixTheme.colorScheme.onSurfaceVariantSummary, dark = dark, alpha = if (dim) 0.5f else 1f)
                    Text(
                        formatTokens(derived.unattributedTokens),
                        style = MiuixTheme.textStyles.footnote2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = if (dim) 0.55f else 1f),
                        textAlign = TextAlign.End,
                        maxLines = 1,
                        modifier = Modifier.widthIn(min = 42.dp),
                    )
                    Text(
                        formatShare(share),
                        fontSize = AndrocTextSize.DetailMeta,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = if (dim) 0.45f else 0.72f),
                        textAlign = TextAlign.End,
                        maxLines = 1,
                        modifier = Modifier.width(40.dp),
                    )
                }
                if (sel) {
                    Text(
                        "包含分词器差异、未持久化的请求时新增内容（工具架构或临时插件上下文钩子）以及任何未计量的媒体。",
                        style = MiuixTheme.textStyles.footnote2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        modifier = Modifier.padding(start = 32.dp, end = 12.dp, bottom = 8.dp, top = 2.dp),
                    )
                }
            }
        }

        if (includeFooterRows && derived.hasMediaRow) {
            if (!first) HorizontalDivider(color = MiuixTheme.colorScheme.outline.copy(alpha = 0.16f))
            first = false
            val dims = usage.media.dims.firstOrNull()?.let { "${it.width}x${it.height}" }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    Modifier
                        .size(8.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(contextCategoryDot("media", dark)),
                )
                Column(Modifier.weight(1f)) {
                    Text(
                        "${usage.media.count} 张图片",
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        maxLines = 1,
                    )
                    if (dims != null) {
                        Text(
                            "图片分块词元对客户端不可见（$dims）。",
                            style = MiuixTheme.textStyles.footnote2,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            maxLines = 2,
                        )
                    }
                }
                Text(
                    "${formatBytes(usage.media.bytes)}${usage.media.dims.firstOrNull()?.let { " · ${it.width}x${it.height}" } ?: ""}",
                    style = MiuixTheme.textStyles.footnote2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.72f),
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun LedgerRow(
    bucket: ContextDerivedBucket,
    derived: ContextDerived,
    usage: ContextUsage,
    dark: Boolean,
    selectedCat: String?,
    onSelect: (String) -> Unit,
) {
    val id = bucket.bucket.id
    val sel = selectedCat == id
    val groupSel = selectedCat == SMALL_BUCKET_KEY && id in derived.smallIds
    val focusMatch = selectedCat == null || sel || groupSel
    val dim = selectedCat != null && !focusMatch
    val dimAlpha = when {
        !dim -> 1f
        else -> 0.54f
    }
    val canOpen = bucket.bucket.items.isNotEmpty()
    val dot = contextCategoryDot(id, dark)
    val ratio = if (derived.reconcileKind == ReconcileKind.Mismatch) 0.0
    else (bucket.displayTokens.toDouble() / max(1L, derived.denom)).coerceIn(0.0, 1.0)
    val hint = when {
        id == "codemode" && ((bucket.bucket.inTok ?: 0L) + (bucket.bucket.outTok ?: 0L)) > 0 -> {
            val inTok = bucket.bucket.inTok ?: 0L
            val outTok = bucket.bucket.outTok ?: 0L
            "${((inTok * 100.0) / (inTok + outTok)).roundToInt()}% 输入"
        }
        id == "media" && usage.media.count > 0 -> buildString {
            append(usage.media.count)
            if (usage.media.bytes > 0) append(" · ${formatBytes(usage.media.bytes)}")
        }
        else -> null
    }
    Row(
        Modifier
            .fillMaxWidth()
            .then(
                if (sel || groupSel) Modifier.background(MiuixTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.5f))
                else Modifier,
            )
            .then(if (canOpen) Modifier.clickableNoRipple { onSelect(id) } else Modifier)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            Modifier
                .size(8.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(dot.copy(alpha = dimAlpha)),
        )
        Text(
            contextBucketLabel(id),
            style = if (sel || groupSel) MiuixTheme.textStyles.footnote1 else MiuixTheme.textStyles.footnote1,
            fontWeight = if (sel || groupSel) FontWeight.Medium else FontWeight.Normal,
            color = MiuixTheme.colorScheme.onSurface.copy(alpha = dimAlpha),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = hint == null),
        )
        if (hint != null) {
            Text(
                hint,
                fontSize = AndrocTextSize.DetailMeta,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.72f * dimAlpha),
                maxLines = 1,
                modifier = Modifier.weight(1f),
                textAlign = TextAlign.End,
            )
        }
        if (derived.reconcileKind != ReconcileKind.Mismatch) {
            LedgerMiniBar(ratio = ratio, color = dot, dark = dark, alpha = dimAlpha, focused = focusMatch && selectedCat != null)
        }
        Text(
            if (derived.reconcileKind == ReconcileKind.Mismatch) "—"
            else if (derived.measured > 0) formatTokens(bucket.displayTokens) else formatTokens(bucket.estTokens),
            style = MiuixTheme.textStyles.footnote2,
            color = MiuixTheme.colorScheme.onSurface.copy(alpha = dimAlpha),
            textAlign = TextAlign.End,
            maxLines = 1,
            modifier = Modifier.widthIn(min = 42.dp),
        )
        Text(
            if (derived.reconcileKind == ReconcileKind.Mismatch) "—" else formatShare(bucket.share),
            fontSize = AndrocTextSize.DetailMeta,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.72f * dimAlpha),
            textAlign = TextAlign.End,
            maxLines = 1,
            modifier = Modifier.width(40.dp),
        )
    }
}

@Composable
private fun LedgerMiniBar(
    ratio: Double,
    color: Color,
    dark: Boolean,
    alpha: Float,
    focused: Boolean = false,
) {
    val trackColor = MiuixTheme.colorScheme.surfaceContainerHigh
    val focusColor = MiuixTheme.colorScheme.onSurface.copy(alpha = alpha)
    Canvas(Modifier.width(58.dp).height(4.dp)) {
        val r = 2.dp.toPx()
        drawRoundRect(
            color = trackColor,
            cornerRadius = CornerRadius(r, r),
        )
        val w = (size.width * ratio.toFloat()).coerceIn(0f, size.width)
        if (w > 0f) {
            drawRoundRect(
                color = if (focused) focusColor else color.copy(alpha = alpha),
                topLeft = Offset(0f, 0f),
                size = Size(max(2.dp.toPx(), w), size.height),
                cornerRadius = CornerRadius(r, r),
            )
        }
    }
}

@Composable
private fun LedgerItemRow(
    item: ContextBucketItem,
    cat: String,
    dark: Boolean,
    onClick: (() -> Unit)?,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickableNoRipple(onClick) else Modifier)
            .padding(start = 32.dp, end = 10.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            contextItemLabel(item),
            style = MiuixTheme.textStyles.footnote2,
            color = MiuixTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (onClick != null) {
            Text("›", style = MiuixTheme.textStyles.footnote2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        }
        Text(
            formatTokens(item.tokens),
            fontSize = AndrocTextSize.DetailMeta,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            maxLines = 1,
            modifier = Modifier.widthIn(min = 40.dp),
            textAlign = TextAlign.End,
        )
    }
}

@Composable
private fun LedgerSubAction(text: String, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickableNoRipple(onClick)
            .padding(start = 32.dp, end = 10.dp, top = 7.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text,
            style = MiuixTheme.textStyles.footnote2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

// ---------------------------------------------------------------------------
// Raw dialog
// ---------------------------------------------------------------------------

@Composable
private fun RawContextDialog(
    model: AppModel,
    sessionID: String,
    raw: ContextRaw?,
    loading: Boolean,
    error: String?,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
) {
    var expandedPart by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(raw, sessionID) {
        // 切换 session / 关闭后重置展开状态，避免拿着旧会话的 ref 去懒加载
        expandedPart = null
    }
    AppDialog(
        onDismissRequest = onDismiss,
        title = { Text("原始上下文", style = MiuixTheme.textStyles.title3) },
        text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (raw != null) {
                    Text(
                        "${formatTokens(raw.measuredPrompt)} tokens" +
                            if (raw.model.isNotBlank()) " · ${raw.model}" else "",
                        style = MiuixTheme.textStyles.footnote2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
                if (raw == null) {
                    if (loading) {
                        Text("正在读取…", style = MiuixTheme.textStyles.footnote1)
                    } else {
                        Text(
                            error ?: "无法打开原始上下文",
                            style = MiuixTheme.textStyles.footnote1,
                            color = MiuixTheme.colorScheme.error,
                        )
                        if (error != null) RetryChip(onRetry)
                    }
                } else if (raw.parts.isEmpty()) {
                    Text("此分区没有片段。", style = MiuixTheme.textStyles.footnote1)
                } else {
                    raw.parts.take(120).forEach { part ->
                        RawPartRow(
                            model = model,
                            sessionID = sessionID,
                            part = part,
                            expanded = expandedPart == part.index,
                            onToggle = {
                                expandedPart = if (expandedPart == part.index) null else part.index
                            },
                        )
                    }
                    if (raw.parts.size > 120) {
                        Text(
                            "还有 ${raw.parts.size - 120} 个片段未显示",
                            style = MiuixTheme.textStyles.footnote2,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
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
    )
}

@Composable
private fun RawPartRow(
    model: AppModel,
    sessionID: String,
    part: ContextRawPart,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .background(MiuixTheme.colorScheme.surface.copy(alpha = 0.6f))
            .clickableNoRipple(onToggle)
            .padding(horizontal = 8.dp, vertical = 6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "${part.slot} · ${part.role}",
                style = MiuixTheme.textStyles.footnote2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                maxLines = 1,
                modifier = Modifier.width(96.dp),
                overflow = TextOverflow.Ellipsis,
            )
            Column(Modifier.weight(1f)) {
                Text(
                    rawPartLabel(part),
                    style = MiuixTheme.textStyles.footnote2,
                    color = MiuixTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (part.category.isNotBlank() || part.meta.isNotBlank()) {
                    Text(
                        listOf(contextBucketLabel(part.category), part.meta).filter { it.isNotBlank() }.joinToString(" · "),
                        style = MiuixTheme.textStyles.footnote2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Text(
                formatTokens(part.tokens),
                style = MiuixTheme.textStyles.footnote2,
                color = MiuixTheme.colorScheme.onSurfaceSecondary,
                maxLines = 1,
            )
        }
        if (expanded) {
            // 官方 context/raw 的消息项不带正文：展开时按 ref.messageID 懒加载原消息。
            val ref = part.ref
            val lazyEligible = part.text.isNullOrEmpty() && ref != null && ref.messageID.isNotBlank()
            val refKey = if (ref != null) model.contextRawRefKey(ref) else ""
            LaunchedEffect(expanded, lazyEligible, sessionID, refKey) {
                if (expanded && lazyEligible && ref != null) {
                    model.loadContextRawMessage(sessionID, ref)
                }
            }
            val lazyText = if (lazyEligible) model.contextRawMessageTexts[refKey] else null
            val lazyLoading = lazyEligible && refKey in model.contextRawMessageLoading
            val lazyError = if (lazyEligible) model.contextRawMessageErrors[refKey] else null
            val body = part.text?.takeIf { it.isNotEmpty() } ?: lazyText
            when {
                body != null -> {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        if (body.length > 6000) body.take(6000) + "\n…（已截断）" else body,
                        style = MiuixTheme.textStyles.footnote2,
                        color = MiuixTheme.colorScheme.onSurface,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(6.dp))
                            .background(MiuixTheme.colorScheme.surface)
                            .padding(8.dp),
                    )
                }
                lazyLoading -> {
                    Spacer(Modifier.height(6.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        AppSpinner()
                        Text(
                            "正在加载消息原文…",
                            style = MiuixTheme.textStyles.footnote2,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                    }
                }
                lazyError != null -> {
                    Spacer(Modifier.height(4.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            lazyError,
                            style = MiuixTheme.textStyles.footnote2,
                            color = MiuixTheme.colorScheme.error,
                        )
                        top.yukonga.miuix.kmp.basic.TextButton(
                            text = "重试",
                            onClick = {
                                if (ref != null) model.loadContextRawMessage(sessionID, ref, force = true)
                            },
                            textStyle = MiuixTheme.textStyles.footnote2,
                            minWidth = 0.dp,
                            insideMargin = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                }
                else -> {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        buildString {
                            append("${part.chars} 字符")
                            if (part.offsetTokens > 0) append(" · 偏移约 ${part.offsetTokens} tokens")
                            if (part.wire.isNotBlank()) append(" · ${part.wire}")
                            if (part.text == null && !lazyEligible) append(" · 服务端未返回原文")
                        },
                        style = MiuixTheme.textStyles.footnote2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Helpers
// ---------------------------------------------------------------------------

private fun formatShare(share: Double): String {
    val p = share * 100.0
    return when {
        p <= 0.0 -> "0%"
        p < 0.1 -> "<0.1%"
        p < 1.0 -> String.format(java.util.Locale.ROOT, "%.1f%%", p)
        else -> "${p.roundToInt()}%"
    }
}

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1024 * 1024 -> String.format(java.util.Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0))
    bytes >= 1024 -> "${bytes / 1024} KB"
    else -> "$bytes B"
}

private fun blendColor(a: Color, b: Color, t: Float): Color {
    val u = t.coerceIn(0f, 1f)
    return Color(
        red = a.red * (1f - u) + b.red * u,
        green = a.green * (1f - u) + b.green * u,
        blue = a.blue * (1f - u) + b.blue * u,
        alpha = 1f,
    )
}

private fun contextCategoryDot(id: String, dark: Boolean): Color = when (id) {
    "shell" -> if (dark) Color(0xFF4ADE80) else Color(0xFF17864A)
    "agents" -> if (dark) Color(0xFFBB9AF7) else Color(0xFF6E4BB8)
    "codemode" -> if (dark) Color(0xFF7AA2F7) else Color(0xFF2E5AAC)
    "files" -> if (dark) Color(0xFF7DCFFF) else Color(0xFF1B6E84)
    "skills" -> if (dark) Color(0xFFF7768E) else Color(0xFFB03060)
    "agents_global" -> if (dark) Color(0xFFE0AF68) else Color(0xFFA15C00)
    "agents_local" -> if (dark) Color(0xFFFACC15) else Color(0xFF9A6700)
    "mcp" -> if (dark) Color(0xFF73DACA) else Color(0xFF0F6F6B)
    "cm_catalog" -> if (dark) Color(0xFF8AB4F8) else Color(0xFF2E5AAC)
    "baseline" -> if (dark) Color(0xFF9CA3AF) else Color(0xFF5B6068)
    "chat" -> if (dark) Color(0xFFB8BDC8) else Color(0xFF4B5563)
    "reasoning" -> if (dark) Color(0xFFE0AF68) else Color(0xFF9A6700)
    "media" -> if (dark) Color(0xFFFB923C) else Color(0xFFC2410C)
    "compaction" -> if (dark) Color(0xFF73DACA) else Color(0xFF0F6F6B)
    "notices" -> if (dark) Color(0xFF8B93A1) else Color(0xFF6B7280)
    else -> if (dark) Color(0xFF8B93A1) else Color(0xFF6B7280)
}

private fun contextItemLabel(item: ContextBucketItem): String {
    val raw = item.label.ifBlank { item.ref?.name.orEmpty() }.ifBlank { item.id }
    val ref = item.ref
    return when {
        item.id == "srv-sys-base" -> "基础与模型系统提示词"
        item.id == "srv-tool-schemas" -> raw
        ref?.kind == "tools" -> raw
        ref?.kind == "system" && raw == "Base harness prompt" -> "基础框架提示词"
        ref?.kind == "system" && raw == "Model identity" -> "模型身份"
        ref?.kind == "system" && raw.startsWith("Model system prompt (") && raw.endsWith(")") ->
            "模型系统提示词（${raw.removePrefix("Model system prompt (").removeSuffix(")")}）"
        ref?.kind == "system" && raw.startsWith("Agent prompt: ") ->
            "代理提示词：${raw.removePrefix("Agent prompt: ")}"
        raw.startsWith("Tool definitions (") && raw.endsWith(")") ->
            "工具定义（${raw.removePrefix("Tool definitions (").removeSuffix(")")}）"
        else -> raw
    }
}

private fun rawPartLabel(part: ContextRawPart): String {
    val raw = part.title
    return when {
        raw == "Base harness prompt" -> "基础框架提示词"
        raw == "Model identity" -> "模型身份"
        raw == "Base & model system prompt" -> "基础与模型系统提示词"
        raw.startsWith("Model system prompt (") && raw.endsWith(")") ->
            "模型系统提示词（${raw.removePrefix("Model system prompt (").removeSuffix(")")}）"
        raw.startsWith("Agent prompt: ") -> "代理提示词：${raw.removePrefix("Agent prompt: ")}"
        raw.startsWith("Tool definitions (") && raw.endsWith(")") ->
            "工具定义（${raw.removePrefix("Tool definitions (").removeSuffix(")")}）"
        raw.startsWith("Native tool schemas (") && raw.endsWith(")") ->
            raw.replace("Native tool schemas", "原生工具架构")
        raw == "Native tool schemas (core)" -> "原生工具架构（核心）"
        else -> raw
    }
}
