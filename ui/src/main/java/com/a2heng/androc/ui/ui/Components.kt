package com.a2heng.androc.ui.ui

import android.os.Build
import android.view.RoundedCorner
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.symbol.Symbol
import top.yukonga.miuix.kmp.basic.Surface
import top.yukonga.miuix.kmp.basic.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Slider
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Ok
import top.yukonga.miuix.kmp.icon.symbol.Music1
import top.yukonga.miuix.kmp.icon.symbol.Pause
import top.yukonga.miuix.kmp.icon.symbol.Play
import top.yukonga.miuix.kmp.basic.Icon
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * 全局唯一的卡片动画。
 *
 * 所有卡片（会话/消息条目、工具卡、思考卡、详情面板/遮罩）都从这里取，不要在别处另写一份：
 * 只有淡入淡出 + 很小的缩放（0.985 → 1），没有任何位移，幅度小、干净利落，
 * 出现和消失都有。
 */
object CardMotion {
    const val SCALE_FROM = 0.985f
    val FadeIn: FiniteAnimationSpec<Float> =
        tween(durationMillis = 110, easing = FastOutSlowInEasing)
    val FadeOut: FiniteAnimationSpec<Float> =
        tween(durationMillis = 90, easing = FastOutSlowInEasing)
}

/**
 * 宽屏判定：宽度 ≥ 600dp（横屏手机 / 平板）时用「左侧 rail + 双栏」布局。
 * 竖屏手机保持底部导航 + 全屏子页。
 */
@Composable
fun rememberIsWideLayout(): Boolean = LocalConfiguration.current.screenWidthDp >= 600

@Composable
fun RateDot(rate: Double, modifier: Modifier = Modifier, size: Int = 9) {
    val dark = MiuixTheme.colorScheme.background.luminanceIsDark()
    Box(
        modifier
            .size(size.dp)
            .background(rateColor(rate, dark), CircleShape),
    )
}

fun Color.luminanceIsDark(): Boolean = (0.299 * red + 0.587 * green + 0.114 * blue) < 0.5

/**
 * 读取屏幕物理 R 角（px -> dp），用于让卡片/子页的圆角与手机屏幕一致。
 * Android 12+ 才有 Display.getRoundedCorner；没有圆角的设备回退到 24dp。
 */
@Composable
fun rememberDeviceCornerRadius(): Dp {
    val view = LocalView.current
    val density = LocalDensity.current
    return remember(view, density) {
        val px = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val display = view.display
            if (display == null) 0 else {
                listOf(RoundedCorner.POSITION_TOP_LEFT, RoundedCorner.POSITION_TOP_RIGHT)
                    .mapNotNull { display.getRoundedCorner(it)?.radius }
                    .maxOrNull() ?: 0
            }
        } else 0
        if (px > 0) with(density) { px.toDp() } else 24.dp
    }
}

/**
 * 展开卡片内容区的统一下限/上限：上限避开手机 R 角的横向区域，
 * 所有详情卡（工具/思考）共用这一组高度，避免有的太矮、有的顶出圆角。
 */
@Composable
fun rememberDialogContentHeight(): Pair<Dp, Dp> {
    val screen = LocalConfiguration.current.screenHeightDp.dp
    val corner = rememberDeviceCornerRadius()
    val maxHeight = (screen - corner * 2 - 120.dp).coerceAtLeast(300.dp)
    val minHeight = (maxHeight * 0.62f).coerceAtLeast(240.dp)
    return minHeight to maxHeight
}

/** 全应用统一加载转圈：固定 18dp、2dp 线宽、主题色，不再各处自己写大小/粗细。 */
@Composable
fun AppSpinner(
    modifier: Modifier = Modifier,
    size: Dp = 18.dp,
) {
    top.yukonga.miuix.kmp.basic.CircularProgressIndicator(
        progress = null,
        modifier = modifier.size(size),
        strokeWidth = 2.dp,
    )
}

/** 同一套圆环样式的确定进度（下载/更新进度等）。 */
@Composable
fun AppProgressRing(
    progress: Float,
    modifier: Modifier = Modifier,
    size: Dp = 18.dp,
) {
    top.yukonga.miuix.kmp.basic.CircularProgressIndicator(
        progress = progress.coerceIn(0f, 1f),
        modifier = modifier.size(size),
        strokeWidth = 2.dp,
    )
}

@Composable
fun StatCard(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    valueColor: Color = MiuixTheme.colorScheme.onSurface,
    hint: String? = null,
) {
    top.yukonga.miuix.kmp.basic.Card(
        modifier = modifier,
        cornerRadius = 12.dp,
        colors = top.yukonga.miuix.kmp.basic.CardDefaults.defaultColors(color = MiuixTheme.colorScheme.secondaryContainer),
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Text(
                label,
                style = MiuixTheme.textStyles.footnote2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                maxLines = 1,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                value,
                style = MiuixTheme.textStyles.title4,
                fontWeight = FontWeight.SemiBold,
                color = valueColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (hint != null) {
                Text(
                    hint,
                    style = MiuixTheme.textStyles.footnote2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
fun MonoText(
    text: String,
    modifier: Modifier = Modifier,
    size: Int = 12,
    color: Color = MiuixTheme.colorScheme.onSurface,
) {
    Text(
        text,
        modifier = modifier,
        fontFamily = FontFamily.Monospace,
        fontSize = size.sp,
        color = color,
    )
}

/**
 * 弹出菜单/选择列表的一行。
 * Miuix 的列表项最小高度是 56dp，DropdownImpl 又给首尾各加 20dp，
 * 用在短菜单里会显得上下各多一行；菜单场景统一用这个紧凑行。
 */
@Composable
fun CompactMenuRow(
    label: String,
    modifier: Modifier = Modifier,
    icon: top.yukonga.miuix.kmp.symbol.VariableSymbol? = null,
    prefix: (@Composable () -> Unit)? = null,
    summary: String? = null,
    selected: Boolean = false,
    endAction: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
) {
    Row(
        modifier
            .fillMaxWidth()
            .background(
                if (selected) MiuixTheme.colorScheme.primary.copy(alpha = 0.10f)
                else Color.Transparent,
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Symbol(
                icon,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = MiuixTheme.colorScheme.onSurfaceSecondary,
            )
            Spacer(Modifier.width(10.dp))
        }
        if (prefix != null) {
            prefix()
            Spacer(Modifier.width(6.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(
                label,
                style = MiuixTheme.textStyles.body1,
                color = if (selected) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!summary.isNullOrBlank()) {
                Text(
                    summary,
                    style = MiuixTheme.textStyles.footnote2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        endAction?.invoke()
    }
}

@Composable
fun EmptyState(title: String, hint: String? = null, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxWidth().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(title, style = MiuixTheme.textStyles.subtitle, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        if (hint != null) {
            Spacer(Modifier.height(6.dp))
            Text(
                hint,
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.75f),
            )
        }
    }
}

@Composable
fun LabelValue(label: String, value: String, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MiuixTheme.textStyles.footnote2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        Spacer(Modifier.width(8.dp))
        Text(
            value,
            style = MiuixTheme.textStyles.footnote2,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

fun formatTime(ms: Long): String {
    if (ms <= 0) return "—"
    // 不能把 Locale.getDefault() 存进静态 formatter：用户中途切语言时格式就错了
    val locale = Locale.getDefault()
    val timeFmt = SimpleDateFormat("HH:mm", locale)
    val dateFmt = SimpleDateFormat("MM-dd HH:mm", locale)
    val now = Calendar.getInstance()
    val then = Calendar.getInstance().apply { timeInMillis = ms }
    val sameDay = now.get(Calendar.YEAR) == then.get(Calendar.YEAR) &&
        now.get(Calendar.DAY_OF_YEAR) == then.get(Calendar.DAY_OF_YEAR)
    val yesterday = (now.get(Calendar.DAY_OF_YEAR) - then.get(Calendar.DAY_OF_YEAR)) == 1 &&
        now.get(Calendar.YEAR) == then.get(Calendar.YEAR)
    return when {
        sameDay -> timeFmt.format(Date(ms))
        yesterday -> "昨天 " + timeFmt.format(Date(ms))
        else -> dateFmt.format(Date(ms))
    }
}

fun formatRelative(ms: Long): String {
    if (ms <= 0) return "—"
    val diff = System.currentTimeMillis() - ms
    return when {
        diff < 60_000 -> "刚刚"
        diff < 3_600_000 -> "${diff / 60_000} 分钟前"
        diff < 86_400_000 -> "${diff / 3_600_000} 小时前"
        diff < 7 * 86_400_000L -> "${diff / 86_400_000} 天前"
        else -> SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(ms))
    }
}

@Composable
fun Modifier.clickableNoRipple(onClick: () -> Unit): Modifier {
    val source = remember { MutableInteractionSource() }
    return clickable(interactionSource = source, indication = null, onClick = onClick)
}

/**
 * 内嵌媒体预览（视频/音频），基于 Media3 ExoPlayer：
 * 视频带完整控制器（播放/暂停、拖动、缓冲转圈、错误回传）；音频用主题色卡片 + 进度条。
 * 文件由 AppModel 写入 cacheDir 并以 file:// Uri 传入。
 */
@Composable
fun MediaPreview(
    uri: Uri,
    kind: String, // "video" | "audio"
    title: String,
    landscape: Boolean = false,
    meta: String? = null,
    landscapeHeader: @Composable () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val isVideo = kind == "video"
    var error by remember(uri) { mutableStateOf<String?>(null) }
    var playing by remember(uri) { mutableStateOf(false) }
    var durationMs by remember(uri) { mutableStateOf(0L) }
    val positionState = remember(uri) { mutableLongStateOf(0L) }
    var playbackRevision by remember(uri) { mutableIntStateOf(0) }
    var scrubbing by remember(uri) { mutableStateOf(false) }
    val player = remember(uri) {
        ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.fromUri(uri))
            prepare()
            // 音频/视频一律不自动播放：进入预览、旋转或界面重组后都停在起点，只有点播放按钮才播。
            playWhenReady = false
        }
    }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                playing = isPlaying
            }
            override fun onPlaybackStateChanged(playbackState: Int) {
                when (playbackState) {
                    Player.STATE_READY -> {
                        error = null
                        durationMs = player.duration.coerceAtLeast(0L)
                    }
                    Player.STATE_ENDED -> {
                        // 播放完回到起点并停在暂停态，竖线/时间一起归零，再点播放可重新开始。
                        player.playWhenReady = false
                        player.seekTo(0L)
                        positionState.longValue = 0L
                        playbackRevision += 1
                    }
                }
            }
            override fun onPlayerError(playerError: PlaybackException) {
                error = "无法播放此${if (isVideo) "视频" else "音频"}（${playerError.errorCodeName}）"
            }
        }
        player.addListener(listener)
        if (player.isPlaying) playing = true
        onDispose {
            player.removeListener(listener)
            player.release()
        }
    }
    // 文字时间低频刷新；频谱竖线由 AudioVisualizer 自己逐帧重绘，不再带动整张卡片重组。
    LaunchedEffect(player, playing, scrubbing) {
        if (scrubbing) return@LaunchedEffect
        if (playing) {
            while (true) {
                val pos = player.currentPosition.coerceAtLeast(0L)
                // 时间文字只显示到秒，秒数变化时才写状态，避免每 200ms 触发重组。
                if (pos / 1000L != positionState.longValue / 1000L) {
                    positionState.longValue = pos
                }
                val d = player.duration
                if (d > 0L) durationMs = d
                delay(200)
            }
        } else {
            positionState.longValue = player.currentPosition.coerceAtLeast(0L)
            val d = player.duration
            if (d > 0L) durationMs = d
        }
    }
    val playbackControls: @Composable () -> Unit = {
        AudioPlaybackControls(
            position = positionState,
            durationMs = durationMs,
            playing = playing,
            onToggle = {
                if (player.isPlaying) {
                    player.pause()
                } else {
                    val atEnd = player.playbackState == Player.STATE_ENDED ||
                        (durationMs > 0L && player.currentPosition >= durationMs)
                    if (atEnd) {
                        player.seekTo(0L)
                        positionState.longValue = 0L
                        playbackRevision += 1
                    }
                    player.play()
                }
            },
        )
    }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (isVideo) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 180.dp, max = 440.dp)
                    .background(Color.Black, RoundedCornerShape(12.dp)),
            ) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        PlayerView(ctx).apply {
                            useController = true
                            setShowBuffering(PlayerView.SHOW_BUFFERING_ALWAYS)
                            this.player = player
                        }
                    },
                    update = { it.player = player },
                )
            }
        } else if (landscape) {
            // 横屏直接铺在页面背景上，去掉外层卡片，只保留左侧频谱和右侧上下两张独立卡片。
            AudioVisualizer(
                uri = uri,
                playing = playing,
                positionProvider = { player.currentPosition.coerceAtLeast(0L) },
                durationMs = durationMs,
                landscape = true,
                lineRevision = playbackRevision,
                onScrubStart = { scrubbing = true },
                onScrubFraction = { fraction ->
                    val dur = durationMs.coerceAtLeast(1L)
                    val target = (fraction * dur).toLong().coerceIn(0L, dur)
                    positionState.longValue = target
                    player.seekTo(target)
                },
                onScrubEnd = {
                    scrubbing = false
                    positionState.longValue = player.currentPosition.coerceAtLeast(0L)
                },
                sideHeader = { landscapeHeader() },
                sidePlayback = {
                    Surface(
                        color = MiuixTheme.colorScheme.surfaceContainerHigh,
                        contentColor = MiuixTheme.colorScheme.onSurface,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Box(Modifier.padding(horizontal = 6.dp, vertical = 4.dp)) {
                            playbackControls()
                        }
                    }
                },
                sideFooter = {
                    Column(
                        Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        if (title.isNotBlank()) {
                            Text(
                                title,
                                style = MiuixTheme.textStyles.body2,
                                fontWeight = FontWeight.Medium,
                                color = MiuixTheme.colorScheme.onSurface,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        if (!meta.isNullOrBlank()) {
                            Text(
                                meta,
                                style = MiuixTheme.textStyles.footnote2,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MiuixTheme.colorScheme.secondaryContainer, RoundedCornerShape(14.dp))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                AudioVisualizer(
                    uri = uri,
                    playing = playing,
                    positionProvider = { player.currentPosition.coerceAtLeast(0L) },
                    durationMs = durationMs,
                    landscape = false,
                    lineRevision = playbackRevision,
                    onScrubStart = { scrubbing = true },
                    onScrubFraction = { fraction ->
                        val dur = durationMs.coerceAtLeast(1L)
                        val target = (fraction * dur).toLong().coerceIn(0L, dur)
                        positionState.longValue = target
                        player.seekTo(target)
                    },
                    onScrubEnd = {
                        scrubbing = false
                        positionState.longValue = player.currentPosition.coerceAtLeast(0L)
                    },
                )
                playbackControls()
            }
        }
        if (error != null) {
            Text(
                error!!,
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.error,
            )
        }
    }
}

@Composable
private fun AudioPlaybackControls(
    position: State<Long>,
    durationMs: Long,
    playing: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // 左右时间各占一半、按钮固定在中线，时间文字宽度变化不会推动播放按钮。
    Row(
        modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            formatMediaTime(position.value),
            style = MiuixTheme.textStyles.footnote2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            textAlign = TextAlign.Start,
            modifier = Modifier.weight(1f),
        )
        top.yukonga.miuix.kmp.basic.Surface(
            color = MiuixTheme.colorScheme.primary,
            contentColor = MiuixTheme.colorScheme.onPrimary,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier
                .width(64.dp)
                .height(40.dp)
                .clickableNoRipple(onToggle),
        ) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Symbol(
                    if (playing) MiuixIcons.Symbol.Pause else MiuixIcons.Symbol.Play,
                    contentDescription = if (playing) "暂停" else "播放",
                    tint = MiuixTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(24.dp),
                )
            }
        }
        Text(
            formatMediaTime(durationMs),
            style = MiuixTheme.textStyles.footnote2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1f),
        )
    }
}

private fun formatMediaTime(ms: Long): String {
    val total = (ms.coerceAtLeast(0L) / 1000L)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) String.format(Locale.ROOT, "%d:%02d:%02d", h, m, s)
    else String.format(Locale.ROOT, "%02d:%02d", m, s)
}
