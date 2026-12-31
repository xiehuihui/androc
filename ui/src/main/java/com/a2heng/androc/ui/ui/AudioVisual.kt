package com.a2heng.androc.ui.ui

import android.content.Context
import android.graphics.Bitmap
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.Surface
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** 解码/分析后的音频可视化：顶部波形 + 底部 Mel 频谱合并进一张 Bitmap，播放时只叠加移动竖线。 */
data class AudioVisualData(val bitmap: Bitmap)

// 分析尽量用源采样率（最高 48kHz）直接做 1024/512，时间与频率分辨率都比先降到 16k 高。
private const val ANALYSIS_SAMPLE_RATE_CAP = 48_000

/** mel bin 跟随 FFT 规模分档（对应 Sub 选项 40/80/160/320）：256/512/1024/2048/4096 → 40/80/160/320/320。 */
private fun melBinsFor(fftN: Int): Int = when {
    fftN >= 2048 -> 320
    fftN >= 1024 -> 160
    fftN >= 512 -> 80
    else -> 40
}

/**
 * 按源采样率选择 NFFT / HOP（全部保持 2 的幂，radix-2 FFT）：
 *  · 32k-48k：2048 / 256（高采样率下时间帧密度更密）
 *  · 16k-31.999k：1024 / 256
 *  · 8k-15.999k：512 / 128
 */
private fun fftConfigFor(sampleRate: Int): Pair<Int, Int> = when {
    sampleRate >= 32_000 -> 2048 to 256
    sampleRate >= 16_000 -> 1024 to 256
    else -> 512 to 128
}
private const val VIS_WIDTH = 2048
private const val VIS_HEIGHT = 512
private const val WAVE_HEIGHT = 96
private const val WAVE_GAP = 12
private const val SPEC_HEIGHT = VIS_HEIGHT - WAVE_HEIGHT - WAVE_GAP

private data class AnalysisParams(
    val fftN: Int,
    val hop: Int,
    val melBins: Int,
    val linear: Boolean = false,
)

private data class AudioSubOverride(
    val fftN: Int? = null,
    val hopDivisor: Int? = null,
    val melBins: Int? = null,
    val linear: Boolean? = null,
)

private fun defaultParamsFor(sampleRate: Int): AnalysisParams {
    val (fftN, hop) = fftConfigFor(sampleRate)
    return AnalysisParams(fftN, hop, melBinsFor(fftN), linear = false)
}

private fun defaultHopDivisor(sampleRate: Int): Int {
    val (fftN, hop) = fftConfigFor(sampleRate)
    return (fftN / hop.coerceAtLeast(1)).coerceAtLeast(1)
}

private fun resolveParams(sampleRate: Int, override: AudioSubOverride): AnalysisParams {
    val defaults = defaultParamsFor(sampleRate)
    val fftN = override.fftN ?: defaults.fftN
    val divisor = override.hopDivisor ?: defaultHopDivisor(sampleRate)
    return AnalysisParams(
        fftN = fftN,
        hop = (fftN / divisor).coerceAtLeast(1),
        melBins = override.melBins ?: melBinsFor(fftN),
        linear = override.linear ?: false,
    )
}

private fun loadAudioSubOverride(context: Context, sampleRate: Int): AudioSubOverride {
    val prefs = context.getSharedPreferences("opencode-mobile", Context.MODE_PRIVATE)
    fun read(key: String): Int? = prefs.getInt(key, 0).takeIf { it > 0 }
    val linearRaw = prefs.getInt("audio_sub_linear_$sampleRate", -1)
    return AudioSubOverride(
        fftN = read("audio_sub_fft_$sampleRate"),
        hopDivisor = read("audio_sub_hop_div_$sampleRate"),
        melBins = read("audio_sub_bins_$sampleRate"),
        linear = if (linearRaw >= 0) linearRaw != 0 else null,
    )
}

private fun saveAudioSubOverride(context: Context, sampleRate: Int, override: AudioSubOverride) {
    val editor = context.getSharedPreferences("opencode-mobile", Context.MODE_PRIVATE).edit()
    editor.remove("audio_sub_hop_$sampleRate")
    val values = listOf(
        "audio_sub_fft_$sampleRate" to override.fftN,
        "audio_sub_hop_div_$sampleRate" to override.hopDivisor,
        "audio_sub_bins_$sampleRate" to override.melBins,
        "audio_sub_linear_$sampleRate" to override.linear?.let { if (it) 1 else 0 },
    )
    for ((key, value) in values) {
        if (value != null) editor.putInt(key, value) else editor.remove(key)
    }
    editor.apply()
}

/** 正在后台解码并计算波形/频谱，调用方在离开页面时取消。 */
suspend fun analyzeAudioVisual(context: Context, uri: Uri): AudioVisualData? {
    val decoded = withContext(Dispatchers.IO) { decodeMonoPcm(context.applicationContext, uri) } ?: return null
    val params = defaultParamsFor(decoded.sampleRate)
    val bitmap = withContext(Dispatchers.Default) {
        buildVisualBitmap(decoded.samples, decoded.sampleRate, params)
    }
    return bitmap?.let(::AudioVisualData)
}

@Composable
fun AudioVisualizer(
    uri: Uri,
    playing: Boolean,
    positionProvider: () -> Long,
    durationMs: Long,
    landscape: Boolean,
    onScrubStart: () -> Unit,
    onScrubFraction: (Float) -> Unit,
    onScrubEnd: () -> Unit,
    lineRevision: Int = 0,
    sideHeader: @Composable () -> Unit = {},
    sidePlayback: @Composable () -> Unit = {},
    sideFooter: @Composable () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val visualHeight = 220.dp
    var visual by remember(uri) { mutableStateOf<AudioVisualData?>(null) }
    var decodedAudio by remember(uri) { mutableStateOf<DecodedAudio?>(null) }
    var subOverride by remember(uri) { mutableStateOf(AudioSubOverride()) }
    var loading by remember(uri) { mutableStateOf(true) }
    var failed by remember(uri) { mutableStateOf(false) }
    // 0f = 全部；否则是窗口秒数。实际窗口取 min(选项秒数, 全曲时长)。
    var windowSec by remember(uri) { mutableStateOf(0f) }
    var scroll by remember(uri) { mutableFloatStateOf(0f) }
    // 播放竖线单独逐帧更新，只触发自身 Draw 重绘，不带动整张卡片重组。
    var linePosMs by remember(uri) {
        mutableFloatStateOf(positionProvider().coerceAtLeast(0L).toFloat())
    }
    var dragging by remember(uri) { mutableStateOf(false) }
    var dragPos by remember(uri) { mutableLongStateOf(0L) }

    LaunchedEffect(uri) {
        loading = true
        failed = false
        visual = null
        decodedAudio = null
        subOverride = AudioSubOverride()
        windowSec = 0f
        scroll = 0f
        val decoded = try {
            withContext(Dispatchers.IO) { decodeMonoPcm(context.applicationContext, uri) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        if (decoded == null) {
            failed = true
            loading = false
            return@LaunchedEffect
        }
        // 只读取当前源采样率自己的记忆参数，不会影响其它采样率。
        subOverride = loadAudioSubOverride(context, decoded.sampleRate)
        decodedAudio = decoded
    }

    LaunchedEffect(decodedAudio, subOverride) {
        val decoded = decodedAudio ?: return@LaunchedEffect
        val params = resolveParams(decoded.sampleRate, subOverride)
        if (visual == null) loading = true
        failed = false
        val result = try {
            withContext(Dispatchers.Default) {
                buildVisualBitmap(decoded.samples, decoded.sampleRate, params)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        if (result != null) {
            visual = AudioVisualData(result)
            failed = false
            loading = false
        } else if (visual == null) {
            failed = true
            loading = false
        }
    }

    LaunchedEffect(uri, playing, lineRevision) {
        if (!playing) {
            linePosMs = positionProvider().coerceAtLeast(0L).toFloat()
            return@LaunchedEffect
        }
        // 竖线不再跟随 currentPosition（播放器位置有粒度/会抖动）：
        // 纯帧间隔单调匀速推进；只在开始/暂停/seek/长帧中断时才读取播放器位置。
        var lastFrameNs = 0L
        var smoothMs = positionProvider().coerceAtLeast(0L).toFloat()
        while (true) {
            withFrameNanos { frameNs ->
                if (dragging) {
                    lastFrameNs = 0L
                    return@withFrameNanos
                }
                if (lastFrameNs == 0L) {
                    lastFrameNs = frameNs
                    smoothMs = positionProvider().coerceAtLeast(0L).toFloat()
                } else {
                    val deltaMs = (frameNs - lastFrameNs) / 1_000_000f
                    lastFrameNs = frameNs
                    if (deltaMs > 500f) {
                        smoothMs = positionProvider().coerceAtLeast(0L).toFloat()
                    } else {
                        smoothMs += deltaMs
                    }
                }
                linePosMs = smoothMs.coerceAtLeast(0f)
            }
        }
    }

    val dur = durationMs.coerceAtLeast(1L)
    val visible = if (windowSec <= 0f || durationMs <= 0L) {
        1f
    } else {
        (windowSec * 1000f / durationMs.toFloat()).coerceIn(0f, 1f)
    }
    val canScroll = visible < 0.995f && !loading && !failed
    val maxStart = (1f - visible).coerceAtLeast(0f)
    val startFraction = if (canScroll) scroll.coerceIn(0f, 1f) * maxStart else 0f
    val windowOptions = listOf(
        0f to "全部",
        20f to "20秒",
        10f to "10秒",
        5f to "5秒",
        2f to "2秒",
    )
    val decodedSampleRate = decodedAudio?.sampleRate
    val defaultParams = decodedSampleRate?.let(::defaultParamsFor)
    val effectiveFftN = subOverride.fftN ?: defaultParams?.fftN
    val effectiveHopDivisor = subOverride.hopDivisor
        ?: decodedSampleRate?.let(::defaultHopDivisor)
    val effectiveMelBins = subOverride.melBins ?: effectiveFftN?.let(::melBinsFor) ?: defaultParams?.melBins
    val effectiveLinear = subOverride.linear ?: false
    val updateSubOverride: (AudioSubOverride) -> Unit = { next ->
        if (decodedSampleRate != null) {
            subOverride = next
            saveAudioSubOverride(context, decodedSampleRate, next)
        }
    }
    val selectWindow: (Float) -> Unit = { sec ->
        windowSec = sec
        if (sec <= 0f || durationMs <= 0L) {
            scroll = 0f
        } else {
            val newVisible = (sec * 1000f / durationMs.toFloat()).coerceIn(0f, 1f)
            val newMaxStart = (1f - newVisible).coerceAtLeast(0f)
            if (newMaxStart <= 0f) {
                scroll = 0f
            } else {
                val playFraction = (
                    positionProvider().coerceIn(0L, dur).toFloat() / dur.toFloat()
                    ).coerceIn(0f, 1f)
                val start = (playFraction - newVisible / 2f).coerceIn(0f, newMaxStart)
                scroll = (start / newMaxStart).coerceIn(0f, 1f)
            }
        }
    }

    val visualizer: @Composable (Modifier) -> Unit = { boxModifier ->
        Box(
            boxModifier
                .clip(RoundedCornerShape(12.dp))
                .background(Color(0xFF0D1117)),
            contentAlignment = Alignment.Center,
        ) {
            val data = visual
            when {
                loading -> Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AppSpinner()
                    Text(
                        "正在分析波形与频谱…",
                        style = MiuixTheme.textStyles.footnote2,
                        color = Color.White.copy(alpha = 0.72f),
                    )
                }

                failed || data == null -> Text(
                    "无法生成波形与频谱",
                    style = MiuixTheme.textStyles.footnote2,
                    color = Color.White.copy(alpha = 0.72f),
                    textAlign = TextAlign.Center,
                )

                else -> {
                    val imageBitmap = remember(data) { data.bitmap.asImageBitmap() }
                    // 静态位图单独一层：只随窗口/横向滚动或分析结果重绘，并缓存成独立图层，
                    // 播放时竖线图层逐帧失效不会带动位图重新缩放绘制。
                    Canvas(Modifier.fillMaxSize().graphicsLayer()) {
                        val bmp = data.bitmap
                        val srcW = (bmp.width * visible).roundToInt().coerceIn(1, bmp.width)
                        val srcX = (bmp.width * startFraction).roundToInt().coerceIn(0, bmp.width - srcW)
                        drawImage(
                            image = imageBitmap,
                            srcOffset = IntOffset(srcX, 0),
                            srcSize = IntSize(srcW, bmp.height),
                            dstOffset = IntOffset.Zero,
                            dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
                            filterQuality = FilterQuality.Medium,
                        )
                    }
                    Canvas(
                        Modifier
                            .fillMaxSize()
                            .graphicsLayer()
                            .pointerInput(durationMs, visible, startFraction) {
                                if (durationMs <= 0L) return@pointerInput
                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = false)
                                    dragging = true
                                    onScrubStart()
                                    try {
                                        val width = size.width.toFloat().coerceAtLeast(1f)
                                        val fraction = (startFraction + (down.position.x / width) * visible)
                                            .coerceIn(0f, 1f)
                                        dragPos = (fraction * durationMs).toLong().coerceIn(0L, durationMs)
                                        onScrubFraction(fraction)
                                        down.consume()
                                        while (true) {
                                            val event = awaitPointerEvent()
                                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                            if (!change.pressed) {
                                                change.consume()
                                                break
                                            }
                                            val f = (startFraction + (change.position.x / width) * visible)
                                                .coerceIn(0f, 1f)
                                            dragPos = (f * durationMs).toLong().coerceIn(0L, durationMs)
                                            onScrubFraction(f)
                                            change.consume()
                                        }
                                    } finally {
                                        dragging = false
                                        onScrubEnd()
                                        linePosMs = positionProvider().coerceAtLeast(0L).toFloat()
                                    }
                                }
                            },
                    ) {
                        val durValue = durationMs.coerceAtLeast(1L)
                        val pos = if (dragging) dragPos.toFloat() else linePosMs
                        val playFraction = (pos.coerceIn(0f, durValue.toFloat()) / durValue.toFloat())
                            .coerceIn(0f, 1f)
                        val relative = if (visible > 0f) (playFraction - startFraction) / visible else -1f
                        if (relative in 0f..1f) {
                            val x = size.width * relative
                            // 只有一条干净的竖线，去掉圆坨和多余装饰。
                            drawLine(
                                color = Color.Black.copy(alpha = 0.45f),
                                start = Offset(x, 0f),
                                end = Offset(x, size.height),
                                strokeWidth = 3.dp.toPx(),
                            )
                            drawLine(
                                color = Color.White,
                                start = Offset(x, 0f),
                                end = Offset(x, size.height),
                                strokeWidth = 1.5.dp.toPx(),
                            )
                        }
                    }
                }
            }
        }
    }
    val controls: @Composable (Modifier) -> Unit = { cardModifier ->
        Surface(
            color = MiuixTheme.colorScheme.surfaceContainerHigh,
            contentColor = MiuixTheme.colorScheme.onSurface,
            shape = RoundedCornerShape(12.dp),
            modifier = cardModifier,
        ) {
            Column(
                Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                SubSelector(
                    labels = windowOptions.map { it.second },
                    selectedIndex = windowOptions.indexOfFirst {
                        kotlin.math.abs(windowSec - it.first) < 0.01f
                    },
                    fontSize = 10.sp,
                    onClick = { index -> selectWindow(windowOptions[index].first) },
                )
                WindowScrollSlider(
                    value = if (canScroll) scroll.coerceIn(0f, 1f) else 0f,
                    visibleFraction = visible,
                    enabled = canScroll,
                    onChange = { if (canScroll) scroll = it.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
    val subCard: @Composable (Modifier) -> Unit = { cardModifier ->
        Surface(
            color = MiuixTheme.colorScheme.surfaceContainerHigh,
            contentColor = MiuixTheme.colorScheme.onSurface,
            shape = RoundedCornerShape(12.dp),
            modifier = cardModifier,
        ) {
            Column(
                Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                SubParamRow(
                    label = "NFFT",
                    values = listOf(256, 512, 1024, 2048, 4096),
                    selected = effectiveFftN,
                    enabled = decodedSampleRate != null,
                    fontSize = 9.sp,
                ) { value -> updateSubOverride(subOverride.copy(fftN = value)) }
                SubParamRow(
                    label = "HOP",
                    values = listOf(2, 4, 8, 16),
                    labels = listOf("50%", "75%", "87.5%", "93.75%"),
                    selected = effectiveHopDivisor,
                    enabled = decodedSampleRate != null,
                    fontSize = 9.sp,
                ) { value -> updateSubOverride(subOverride.copy(hopDivisor = value)) }
                SubParamRow(
                    label = "Bin",
                    values = listOf(40, 80, 160, 320),
                    selected = effectiveMelBins,
                    enabled = decodedSampleRate != null,
                    dimmed = effectiveLinear,
                    fontSize = 10.sp,
                ) { value -> updateSubOverride(subOverride.copy(melBins = value)) }
                SubParamRow(
                    label = "模式",
                    values = listOf(0, 1),
                    labels = listOf("Mel", "线性"),
                    selected = if (effectiveLinear) 1 else 0,
                    enabled = decodedSampleRate != null,
                    fontSize = 10.sp,
                ) { value ->
                    updateSubOverride(subOverride.copy(linear = value == 1))
                }
                val subEnabled = decodedSampleRate != null
                Surface(
                    color = MiuixTheme.colorScheme.secondaryContainer,
                    contentColor = MiuixTheme.colorScheme.onSurface,
                    shape = RoundedCornerShape(7.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(22.dp)
                        .alpha(if (subEnabled) 1f else 0.45f)
                        .then(
                            if (subEnabled) Modifier.clickableNoRipple {
                                updateSubOverride(AudioSubOverride())
                            } else Modifier,
                        ),
                ) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            "恢复默认",
                            style = MiuixTheme.textStyles.footnote2,
                            fontSize = 11.sp,
                        )
                    }
                }
            }
        }
    }
    if (landscape) {
        // 横屏：左侧只有频谱/波形并吃满可用高度，右侧紧凑竖排，超高时仍可滚动兜底。
        Row(
            modifier.fillMaxSize(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            visualizer(Modifier.weight(1f).fillMaxHeight())
            Column(
                Modifier
                    .width(168.dp)
                    .fillMaxHeight()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                sideHeader()
                sidePlayback()
                controls(Modifier.fillMaxWidth())
                subCard(Modifier.fillMaxWidth())
                sideFooter()
            }
        }
    } else {
        Column(
            modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            visualizer(Modifier.fillMaxWidth().height(visualHeight))
            controls(Modifier.fillMaxWidth())
            subCard(Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun SubParamRow(
    label: String,
    values: List<Int>,
    labels: List<String> = values.map { it.toString() },
    selected: Int?,
    enabled: Boolean,
    dimmed: Boolean = false,
    fontSize: TextUnit = 10.sp,
    onSelect: (Int) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().height(22.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            label,
            style = MiuixTheme.textStyles.footnote2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(
                alpha = if (enabled && !dimmed) 1f else 0.45f,
            ),
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.width(30.dp),
        )
        SubSelector(
            labels = labels,
            selectedIndex = if (selected == null) -1 else values.indexOf(selected),
            enabled = enabled,
            dimmed = dimmed,
            fontSize = fontSize,
            modifier = Modifier.weight(1f),
            onClick = { index -> onSelect(values[index]) },
        )
    }
}

/** Miuix 风格分段选择（Sub）：多个按钮选一个，选中块像滑块一样平移。 */
@Composable
private fun SubSelector(
    labels: List<String>,
    selectedIndex: Int,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    dimmed: Boolean = false,
    fontSize: TextUnit = 10.sp,
    onClick: (Int) -> Unit,
) {
    if (labels.isEmpty()) return
    val height = 22.dp
    val active = enabled && !dimmed
    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .height(height)
            .clip(RoundedCornerShape(7.dp))
            .background(MiuixTheme.colorScheme.secondaryContainer)
            .alpha(if (active) 1f else 0.45f),
    ) {
        val segmentWidth = maxWidth / labels.size
        val indicatorX by animateDpAsState(
            targetValue = segmentWidth * selectedIndex.coerceIn(0, labels.lastIndex),
            animationSpec = tween(180),
            label = "subIndicator",
        )
        if (enabled && selectedIndex in labels.indices) {
            Box(
                Modifier
                    .offset(x = indicatorX)
                    .width(segmentWidth)
                    .fillMaxHeight()
                    .padding(1.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(MiuixTheme.colorScheme.primary),
            )
        }
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            labels.forEachIndexed { index, label ->
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .then(
                            if (active) Modifier.clickableNoRipple { onClick(index) }
                            else Modifier,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        label,
                        style = MiuixTheme.textStyles.footnote2,
                        fontSize = fontSize,
                        color = if (enabled && index == selectedIndex) MiuixTheme.colorScheme.onPrimary
                        else MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
    }
}

/**
 * 时间窗滚动条：轨道全长代表整段音频，滑块长度 = 当前时间窗占全长的比例。
 * 例如 10s 音频选 2s → 滑块占 1/5；选 10s 或「全部」→ 滑块占满且置灰（无需滚动）。
 */
@Composable
private fun WindowScrollSlider(
    value: Float,
    visibleFraction: Float,
    enabled: Boolean,
    onChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val fraction = visibleFraction.coerceIn(0f, 1f)
    val density = LocalDensity.current
    val minThumbPx = with(density) { 10.dp.toPx() }
    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .height(18.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(MiuixTheme.colorScheme.secondaryContainer)
            .then(
                if (enabled) Modifier.pointerInput(enabled, fraction) {
                    awaitEachGesture {
                        fun update(x: Float) {
                            val w = size.width.toFloat().coerceAtLeast(1f)
                            val thumbW = max(minThumbPx, w * fraction)
                            val usable = (w - thumbW).coerceAtLeast(1f)
                            onChange(((x - thumbW / 2f) / usable).coerceIn(0f, 1f))
                        }
                        val down = awaitFirstDown()
                        update(down.position.x)
                        down.consume()
                        while (true) {
                            val ev = awaitPointerEvent()
                            val ch = ev.changes.firstOrNull() ?: break
                            if (!ch.pressed) break
                            update(ch.position.x)
                            ch.consume()
                        }
                    }
                } else Modifier,
            ),
    ) {
        val thumbW = maxOf(with(density) { 10.dp }, maxWidth * fraction)
        val usable = (maxWidth - thumbW).coerceAtLeast(0.dp)
        val thumbX = usable * value.coerceIn(0f, 1f)
        Box(
            Modifier
                .offset(x = thumbX)
                .width(thumbW)
                .fillMaxHeight()
                .padding(1.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(
                    if (enabled) MiuixTheme.colorScheme.primary
                    else MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.35f),
                ),
        )
    }
}

private class FloatList(initialCapacity: Int = 4096) {
    private var data = FloatArray(initialCapacity.coerceAtLeast(16))
    var size = 0
        private set

    fun add(value: Float) {
        if (size == data.size) data = data.copyOf(data.size * 2)
        data[size++] = value
    }

    fun toArray(): FloatArray = data.copyOf(size)
}

/** 线性插值流式重采样到 targetRate（只降不升，保持足够分析精度又降低 FFT 次数）。 */
private class MonoResampler(val sourceRate: Int, val targetRate: Int) {
    private val out = FloatList(maxOf(4096, targetRate * 8))
    private val step = sourceRate.toDouble() / targetRate.toDouble()
    private val passthrough = sourceRate == targetRate
    private var started = false
    private var previous = 0f
    private var previousIndex = 0L
    private var t = 0.0

    fun add(sample: Float) {
        if (passthrough) {
            out.add(sample)
            return
        }
        if (!started) {
            started = true
            previous = sample
            previousIndex = 0L
            out.add(sample)
            t = step
            return
        }
        val currentIndex = previousIndex + 1
        while (t <= currentIndex.toDouble()) {
            val frac = (t - previousIndex.toDouble()).toFloat().coerceIn(0f, 1f)
            out.add(previous + (sample - previous) * frac)
            t += step
        }
        previous = sample
        previousIndex = currentIndex
    }

    fun finish(): FloatArray = out.toArray()
}

private data class DecodedAudio(val samples: FloatArray, val sampleRate: Int)

private fun decodeMonoPcm(context: Context, uri: Uri): DecodedAudio? {
    val extractor = MediaExtractor()
    var codec: MediaCodec? = null
    try {
        extractor.setDataSource(context, uri, null)
        var trackIndex = -1
        var format: MediaFormat? = null
        for (i in 0 until extractor.trackCount) {
            val f = extractor.getTrackFormat(i)
            val mime = f.getString(MediaFormat.KEY_MIME).orEmpty()
            if (mime.startsWith("audio/")) {
                trackIndex = i
                format = f
                break
            }
        }
        if (trackIndex < 0 || format == null) return null
        extractor.selectTrack(trackIndex)
        val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
        val inputRate = format.getIntegerOrDefault(MediaFormat.KEY_SAMPLE_RATE, 44_100).coerceAtLeast(8_000)
        val inputChannels = format.getIntegerOrDefault(MediaFormat.KEY_CHANNEL_COUNT, 1).coerceAtLeast(1)
        val targetRate = min(ANALYSIS_SAMPLE_RATE_CAP, inputRate)

        // WAV/PCM 轨道可能直接给 audio/raw，不需要编解码器；直接按采样格式转单声道并重采样。
        if (mime == "audio/raw") {
            val encoding = format.getIntegerOrDefault(
                MediaFormat.KEY_PCM_ENCODING,
                AudioFormat.ENCODING_PCM_16BIT,
            )
            val resampler = MonoResampler(inputRate, targetRate)
            val buffer = ByteBuffer.allocateDirect(256 * 1024)
            while (true) {
                buffer.clear()
                val size = extractor.readSampleData(buffer, 0)
                if (size < 0) break
                buffer.position(0)
                buffer.limit(size)
                appendPcm(buffer, inputChannels, encoding, resampler)
                extractor.advance()
            }
            return DecodedAudio(resampler.finish(), targetRate)
        }

        val decoder = MediaCodec.createDecoderByType(mime)
        codec = decoder
        decoder.configure(format, null, null, 0)
        decoder.start()

        var sourceRate = inputRate
        var channels = inputChannels
        var encoding = AudioFormat.ENCODING_PCM_16BIT
        var resampler = MonoResampler(sourceRate, min(ANALYSIS_SAMPLE_RATE_CAP, sourceRate))
        val info = MediaCodec.BufferInfo()
        var inputDone = false
        var outputDone = false

        while (!outputDone) {
            if (!inputDone) {
                val inIndex = decoder.dequeueInputBuffer(10_000)
                if (inIndex >= 0) {
                    val input = decoder.getInputBuffer(inIndex)
                    val sampleSize = if (input != null) extractor.readSampleData(input, 0) else -1
                    if (sampleSize < 0) {
                        decoder.queueInputBuffer(
                            inIndex,
                            0,
                            0,
                            0,
                            MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                        )
                        inputDone = true
                    } else {
                        decoder.queueInputBuffer(inIndex, 0, sampleSize, extractor.sampleTime, 0)
                        extractor.advance()
                    }
                }
            }
            val outIndex = decoder.dequeueOutputBuffer(info, 10_000)
            when {
                outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    val outFormat = decoder.outputFormat
                    val rate = outFormat.getIntegerOrDefault(MediaFormat.KEY_SAMPLE_RATE, sourceRate)
                    if (rate > 0 && rate != sourceRate) {
                        sourceRate = rate
                        resampler = MonoResampler(sourceRate, min(ANALYSIS_SAMPLE_RATE_CAP, sourceRate))
                    }
                    channels = outFormat.getIntegerOrDefault(MediaFormat.KEY_CHANNEL_COUNT, channels)
                        .coerceAtLeast(1)
                    encoding = outFormat.getIntegerOrDefault(
                        MediaFormat.KEY_PCM_ENCODING,
                        AudioFormat.ENCODING_PCM_16BIT,
                    )
                }

                outIndex >= 0 -> {
                    if (info.size > 0) {
                        val output = decoder.getOutputBuffer(outIndex)
                        if (output != null) {
                            output.position(info.offset)
                            output.limit(info.offset + info.size)
                            appendPcm(output, channels, encoding, resampler)
                        }
                    }
                    decoder.releaseOutputBuffer(outIndex, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                }
            }
        }
        return DecodedAudio(resampler.finish(), resampler.targetRate)
    } catch (_: Exception) {
        return null
    } finally {
        runCatching { codec?.stop() }
        runCatching { codec?.release() }
        runCatching { extractor.release() }
    }
}

private fun MediaFormat.getIntegerOrDefault(key: String, fallback: Int): Int =
    if (containsKey(key)) runCatching { getInteger(key) }.getOrDefault(fallback) else fallback

private fun appendPcm(
    buffer: ByteBuffer,
    channels: Int,
    encoding: Int,
    resampler: MonoResampler,
) {
    buffer.order(ByteOrder.LITTLE_ENDIAN)
    val bytesPerSample = when (encoding) {
        AudioFormat.ENCODING_PCM_FLOAT -> 4
        AudioFormat.ENCODING_PCM_8BIT -> 1
        else -> 2
    }
    val frameBytes = bytesPerSample * channels
    if (frameBytes <= 0 || buffer.remaining() < frameBytes) return
    val frames = buffer.remaining() / frameBytes
    for (frame in 0 until frames) {
        var sum = 0f
        for (ch in 0 until channels) {
            val sample = when (encoding) {
                AudioFormat.ENCODING_PCM_FLOAT -> buffer.float
                AudioFormat.ENCODING_PCM_8BIT -> ((buffer.get().toInt() and 0xFF) - 128) / 128f
                else -> buffer.short / 32768f
            }
            sum += sample
        }
        resampler.add(sum / channels)
    }
}

private suspend fun buildVisualBitmap(samples: FloatArray, sampleRate: Int, params: AnalysisParams): Bitmap? {
    if (samples.isEmpty()) return null
    val bitmap = Bitmap.createBitmap(VIS_WIDTH, VIS_HEIGHT, Bitmap.Config.ARGB_8888)
    val pixels = IntArray(VIS_WIDTH * VIS_HEIGHT) { 0xFF0D1117.toInt() }
    drawWaveform(samples, pixels)
    drawSpectrogram(samples, sampleRate, params, pixels)
    bitmap.setPixels(pixels, 0, VIS_WIDTH, 0, 0, VIS_WIDTH, VIS_HEIGHT)
    return bitmap
}

private fun drawWaveform(samples: FloatArray, pixels: IntArray) {
    val center = WAVE_HEIGHT / 2
    val maxHalf = WAVE_HEIGHT / 2 - 1
    val color = 0xFF7DCFFF.toInt()
    for (col in 0 until VIS_WIDTH) {
        val start = (col.toLong() * samples.size / VIS_WIDTH).toInt().coerceIn(0, samples.size - 1)
        val end = (((col + 1).toLong() * samples.size) / VIS_WIDTH).toInt()
            .coerceAtLeast(start + 1)
            .coerceAtMost(samples.size)
        var peak = 0f
        for (i in start until end) {
            val a = abs(samples[i])
            if (a > peak) peak = a
        }
        val amp = sqrt(peak.coerceIn(0f, 1f))
        val half = (amp * maxHalf).toInt()
        if (half <= 0 && peak > 0.0005f) {
            pixels[col + center * VIS_WIDTH] = color
        } else if (half > 0) {
            for (y in (center - half)..(center + half)) {
                if (y in 0 until WAVE_HEIGHT) pixels[col + y * VIS_WIDTH] = color
            }
        }
    }
}

private class MelFilter(val start: Int, val weights: FloatArray)

private suspend fun drawSpectrogram(samples: FloatArray, sampleRate: Int, params: AnalysisParams, pixels: IntArray) {
    val (fftN, fftHop, melBins) = params
    val window = FloatArray(fftN) { i ->
        (0.5 - 0.5 * cos(2.0 * Math.PI * i / (fftN - 1))).toFloat()
    }
    val bits = Integer.numberOfTrailingZeros(fftN)
    val bitRev = IntArray(fftN) { i -> Integer.reverse(i) ushr (32 - bits) }
    val cosTable = FloatArray(fftN / 2) { i -> cos(2.0 * Math.PI * i / fftN).toFloat() }
    val sinTable = FloatArray(fftN / 2) { i -> -sin(2.0 * Math.PI * i / fftN).toFloat() }
    if (params.linear) {
        drawLinearSpectrogram(samples, fftN, fftHop, window, bitRev, cosTable, sinTable, pixels)
        return
    }
    val filters = buildSpectrogramFilters(sampleRate, fftN, melBins, params.linear)
    val frames = ((samples.size + fftHop - 1) / fftHop).coerceAtLeast(1)
    val energies = FloatArray(frames * melBins)

    // 使用当前生效的 NFFT/HOP/mel bins；帧之间并行分摊到多核。
    val threads = Runtime.getRuntime().availableProcessors().coerceIn(1, 4)
    val chunk = ((frames + threads - 1) / threads).coerceAtLeast(1)
    coroutineScope {
        (0 until frames step chunk).map { startFrame ->
            async(Dispatchers.Default) {
                val endFrame = min(frames, startFrame + chunk)
                val re = FloatArray(fftN)
                val im = FloatArray(fftN)
                for (frame in startFrame until endFrame) {
                    if ((frame and 31) == 0) currentCoroutineContext().ensureActive()
                    val base = frame * fftHop
                    for (i in 0 until fftN) {
                        val idx = base + i
                        re[i] = (if (idx < samples.size) samples[idx] else 0f) * window[i]
                        im[i] = 0f
                    }
                    fftRadix2(re, im, bitRev, cosTable, sinTable)
                    val offset = frame * melBins
                    for (m in 0 until melBins) {
                        val filter = filters[m]
                        var power = 0f
                        val weights = filter.weights
                        for (j in weights.indices) {
                            val bin = filter.start + j
                            power += (re[bin] * re[bin] + im[bin] * im[bin]) * weights[j]
                        }
                        energies[offset + m] = 10f * log10(power + 1e-12f)
                    }
                }
            }
        }.awaitAll()
    }

    var maxDb = -120f
    for (v in energies) if (v > maxDb) maxDb = v
    val floorDb = maxDb - 68f
    val span = (maxDb - floorDb).coerceAtLeast(1f)
    val palette = melPalette()
    val specTop = WAVE_HEIGHT + WAVE_GAP
    for (col in 0 until VIS_WIDTH) {
        val f0 = ((col.toLong() * frames) / VIS_WIDTH).toInt().coerceIn(0, frames - 1)
        val f1 = (((col + 1).toLong() * frames) / VIS_WIDTH).toInt()
            .coerceAtLeast(f0 + 1)
            .coerceAtMost(frames)
        for (y in 0 until SPEC_HEIGHT) {
            // 纵向在相邻 mel bin 间线性插值，避免 256 band 映射到 400+px 时的阶梯/分档感。
            val pos = (SPEC_HEIGHT - 1 - y).toFloat() * (melBins - 1) /
                (SPEC_HEIGHT - 1).coerceAtLeast(1)
            val b0 = pos.toInt().coerceIn(0, melBins - 1)
            val b1 = (b0 + 1).coerceAtMost(melBins - 1)
            val frac = pos - b0
            var v0 = -120f
            var v1 = -120f
            for (f in f0 until f1) {
                val offset = f * melBins
                val a = energies[offset + b0]
                if (a > v0) v0 = a
                val b = energies[offset + b1]
                if (b > v1) v1 = b
            }
            val value = v0 + (v1 - v0) * frac
            val norm = ((value - floorDb) / span).coerceIn(0f, 1f)
            pixels[col + (specTop + y) * VIS_WIDTH] = palette[(norm * 255f).toInt().coerceIn(0, 255)]
        }
    }
}

/** 线性频率轴：直接用 FFT 原生 bin，0..Nyquist 铺满整个频谱高度，纵向双线性插值到目标像素高度。 */
private suspend fun drawLinearSpectrogram(
    samples: FloatArray,
    fftN: Int,
    fftHop: Int,
    window: FloatArray,
    bitRev: IntArray,
    cosTable: FloatArray,
    sinTable: FloatArray,
    pixels: IntArray,
) {
    val frames = ((samples.size + fftHop - 1) / fftHop).coerceAtLeast(1)
    val maxBin = fftN / 2
    val rowDenom = (SPEC_HEIGHT - 1).coerceAtLeast(1)
    val colEnergies = FloatArray(VIS_WIDTH * SPEC_HEIGHT) { -120f }
    val threads = Runtime.getRuntime().availableProcessors().coerceIn(1, 4)

    fun runFft(frame: Int, re: FloatArray, im: FloatArray) {
        val base = frame * fftHop
        for (i in 0 until fftN) {
            val idx = base + i
            re[i] = (if (idx < samples.size) samples[idx] else 0f) * window[i]
            im[i] = 0f
        }
        fftRadix2(re, im, bitRev, cosTable, sinTable)
    }

    // 自适应频率上限：先抽样少量帧看有效带宽，避免带限音频在线性轴下只占底部一小块、
    // 上方大片黑；线性轴仍保持 0..cutoff 均匀分布并铺满整个频谱高度。
    val sampleBins = FloatArray(maxBin + 1) { -120f }
    var sampleMaxDb = -120f
    val sampleFrames = min(frames, 32)
    val sampleRe = FloatArray(fftN)
    val sampleIm = FloatArray(fftN)
    for (s in 0 until sampleFrames) {
        val frame = if (sampleFrames <= 1) 0
        else ((s.toLong() * (frames - 1)) / (sampleFrames - 1)).toInt()
        runFft(frame, sampleRe, sampleIm)
        for (k in 0..maxBin) {
            val db = 10f * log10(sampleRe[k] * sampleRe[k] + sampleIm[k] * sampleIm[k] + 1e-12f)
            if (db > sampleBins[k]) sampleBins[k] = db
            if (db > sampleMaxDb) sampleMaxDb = db
        }
    }
    var cutoffBin = maxBin.toFloat()
    if (sampleMaxDb > -119f) {
        val threshold = sampleMaxDb - 60f
        var highest = 0
        for (k in maxBin downTo 0) {
            if (sampleBins[k] > threshold) {
                highest = k
                break
            }
        }
        cutoffBin = ((highest + 1).toFloat() * 1.02f)
            .coerceAtMost(maxBin.toFloat())
            .coerceAtLeast(maxBin * 0.1f)
    }

    fun linearRowDb(re: FloatArray, im: FloatArray, y: Int): Float {
        val frac = (SPEC_HEIGHT - 1 - y).toFloat() / rowDenom
        val x = frac * cutoffBin
        val k0 = floor(x).toInt().coerceIn(0, maxBin)
        val k1 = (k0 + 1).coerceAtMost(maxBin)
        val t = x - k0
        val p0 = re[k0] * re[k0] + im[k0] * im[k0]
        val p1 = re[k1] * re[k1] + im[k1] * im[k1]
        return 10f * log10(p0 + (p1 - p0) * t + 1e-12f)
    }

    if (frames <= VIS_WIDTH) {
        // 短音频帧数少于位图列数：先算每帧再映射列，避免同一帧被重复 FFT。
        val frameRows = FloatArray(frames * SPEC_HEIGHT)
        val chunk = ((frames + threads - 1) / threads).coerceAtLeast(1)
        coroutineScope {
            (0 until frames step chunk).map { startFrame ->
                async(Dispatchers.Default) {
                    val endFrame = min(frames, startFrame + chunk)
                    val re = FloatArray(fftN)
                    val im = FloatArray(fftN)
                    for (frame in startFrame until endFrame) {
                        if ((frame and 31) == 0) currentCoroutineContext().ensureActive()
                        runFft(frame, re, im)
                        val offset = frame * SPEC_HEIGHT
                        for (y in 0 until SPEC_HEIGHT) {
                            frameRows[offset + y] = linearRowDb(re, im, y)
                        }
                    }
                }
            }.awaitAll()
        }
        for (col in 0 until VIS_WIDTH) {
            val f0 = ((col.toLong() * frames) / VIS_WIDTH).toInt().coerceIn(0, frames - 1)
            val f1 = (((col + 1).toLong() * frames) / VIS_WIDTH).toInt()
                .coerceAtLeast(f0 + 1)
                .coerceAtMost(frames)
            val outOffset = col * SPEC_HEIGHT
            val firstOffset = f0 * SPEC_HEIGHT
            frameRows.copyInto(colEnergies, outOffset, firstOffset, firstOffset + SPEC_HEIGHT)
            for (frame in f0 + 1 until f1) {
                val offset = frame * SPEC_HEIGHT
                for (y in 0 until SPEC_HEIGHT) {
                    val v = frameRows[offset + y]
                    if (v > colEnergies[outOffset + y]) colEnergies[outOffset + y] = v
                }
            }
        }
    } else {
        // 长音频帧数多于列数：按列并行，直接计算该列覆盖帧的线性频谱并取最大值。
        val colChunk = ((VIS_WIDTH + threads - 1) / threads).coerceAtLeast(1)
        coroutineScope {
            (0 until VIS_WIDTH step colChunk).map { startCol ->
                async(Dispatchers.Default) {
                    val endCol = min(VIS_WIDTH, startCol + colChunk)
                    val re = FloatArray(fftN)
                    val im = FloatArray(fftN)
                    val temp = FloatArray(SPEC_HEIGHT)
                    for (col in startCol until endCol) {
                        if ((col and 63) == 0) currentCoroutineContext().ensureActive()
                        val f0 = ((col.toLong() * frames) / VIS_WIDTH).toInt().coerceIn(0, frames - 1)
                        val f1 = (((col + 1).toLong() * frames) / VIS_WIDTH).toInt()
                            .coerceAtLeast(f0 + 1)
                            .coerceAtMost(frames)
                        temp.fill(-120f)
                        for (frame in f0 until f1) {
                            runFft(frame, re, im)
                            for (y in 0 until SPEC_HEIGHT) {
                                val v = linearRowDb(re, im, y)
                                if (v > temp[y]) temp[y] = v
                            }
                        }
                        temp.copyInto(colEnergies, col * SPEC_HEIGHT)
                    }
                }
            }.awaitAll()
        }
    }

    var maxDb = -120f
    for (v in colEnergies) if (v > maxDb) maxDb = v
    val floorDb = maxDb - 68f
    val span = (maxDb - floorDb).coerceAtLeast(1f)
    val palette = melPalette()
    val specTop = WAVE_HEIGHT + WAVE_GAP
    for (col in 0 until VIS_WIDTH) {
        val offset = col * SPEC_HEIGHT
        for (y in 0 until SPEC_HEIGHT) {
            val norm = ((colEnergies[offset + y] - floorDb) / span).coerceIn(0f, 1f)
            pixels[col + (specTop + y) * VIS_WIDTH] = palette[(norm * 255f).toInt().coerceIn(0, 255)]
        }
    }
}

private fun buildSpectrogramFilters(
    sampleRate: Int,
    fftN: Int,
    melBins: Int,
    linear: Boolean,
): Array<MelFilter> {
    val fftBins = fftN / 2 + 1
    val hzPoints: FloatArray
    if (linear) {
        // 线性频率轴：0..Nyquist 均匀分成 melBins 个 band。
        val nyquist = sampleRate / 2f
        hzPoints = FloatArray(melBins + 2) { i -> nyquist * i / (melBins + 1) }
    } else {
        val fmin = 40f
        val fmax = min(sampleRate / 2f, 16_000f).coerceAtLeast(fmin + 100f)
        fun hzToMel(hz: Float): Float = 2595f * log10(1f + hz / 700f)
        fun melToHz(mel: Float): Float = 700f * (10f.pow(mel / 2595f) - 1f)
        val melMin = hzToMel(fmin)
        val melMax = hzToMel(fmax)
        hzPoints = FloatArray(melBins + 2) { i ->
            melToHz(melMin + (melMax - melMin) * i / (melBins + 1))
        }
    }
    return Array(melBins) { m ->
        // 在 FFT bin 坐标上对三角滤波器做积分采样，并在线性插值后的功率谱上取权重。
        // 这样窄带（低采样率/低频 mel band 比一个 FFT bin 还窄）不会退化成全 0 权重黑线，
        // 权重归一化后各 band 也不会出现亮度忽高忽低的分档条纹。
        val left = hzPoints[m] * fftN / sampleRate
        val center = hzPoints[m + 1] * fftN / sampleRate
        val right = hzPoints[m + 2] * fftN / sampleRate
        val width = (right - left).coerceAtLeast(1e-4f)
        val startBin = floor(left).toInt().coerceIn(0, fftBins - 1)
        val endBin = ceil(right).toInt().coerceIn(startBin, fftBins - 1)
        val acc = FloatArray(endBin - startBin + 1)
        val samples = max(8, ceil(width * 4f).toInt().coerceAtMost(256))
        for (t in 1 until samples) {
            val x = left + width * t / samples
            val tri = if (x <= center) {
                (x - left) / (center - left).coerceAtLeast(1e-4f)
            } else {
                (right - x) / (right - center).coerceAtLeast(1e-4f)
            }
            if (tri <= 0f) continue
            val k0 = floor(x).toInt()
            val frac = (x - k0).toFloat()
            if (k0 in startBin..endBin) acc[k0 - startBin] += tri * (1f - frac)
            if (k0 + 1 in startBin..endBin) acc[k0 + 1 - startBin] += tri * frac
        }
        var sum = 0f
        for (v in acc) sum += v
        if (sum <= 0f) {
            val nearest = center.roundToInt().coerceIn(startBin, endBin)
            acc.fill(0f)
            acc[nearest - startBin] = 1f
            sum = 1f
        }
        for (i in acc.indices) acc[i] /= sum
        MelFilter(startBin, acc)
    }
}

private fun fftRadix2(
    re: FloatArray,
    im: FloatArray,
    bitRev: IntArray,
    cosTable: FloatArray,
    sinTable: FloatArray,
) {
    val n = re.size
    for (i in 0 until n) {
        val j = bitRev[i]
        if (j > i) {
            val tr = re[i]; re[i] = re[j]; re[j] = tr
            val ti = im[i]; im[i] = im[j]; im[j] = ti
        }
    }
    var len = 2
    while (len <= n) {
        val half = len ushr 1
        val step = n / len
        var i = 0
        while (i < n) {
            var k = 0
            var tw = 0
            while (k < half) {
                val wr = cosTable[tw]
                val wi = sinTable[tw]
                val a = i + k
                val b = a + half
                val vr = re[b] * wr - im[b] * wi
                val vi = re[b] * wi + im[b] * wr
                val ur = re[a]
                val ui = im[a]
                re[a] = ur + vr
                im[a] = ui + vi
                re[b] = ur - vr
                im[b] = ui - vi
                k++
                tw += step
            }
            i += len
        }
        len = len shl 1
    }
}

private fun melPalette(): IntArray {
    val stops = arrayOf(
        0.00f to intArrayOf(13, 17, 23),
        0.16f to intArrayOf(35, 32, 92),
        0.34f to intArrayOf(106, 23, 110),
        0.54f to intArrayOf(181, 54, 110),
        0.74f to intArrayOf(232, 115, 42),
        0.90f to intArrayOf(249, 201, 50),
        1.00f to intArrayOf(252, 255, 230),
    )
    return IntArray(256) { i ->
        val t = i / 255f
        var k = 0
        while (k < stops.size - 2 && t > stops[k + 1].first) k++
        val (t0, c0) = stops[k]
        val (t1, c1) = stops[k + 1]
        val f = ((t - t0) / (t1 - t0).coerceAtLeast(1e-4f)).coerceIn(0f, 1f)
        val r = (c0[0] + (c1[0] - c0[0]) * f).toInt().coerceIn(0, 255)
        val g = (c0[1] + (c1[1] - c0[1]) * f).toInt().coerceIn(0, 255)
        val b = (c0[2] + (c1[2] - c0[2]) * f).toInt().coerceIn(0, 255)
        (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }
}
