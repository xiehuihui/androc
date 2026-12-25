package com.a2heng.androc.ui.ui

import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.symbol.Symbol
import top.yukonga.miuix.kmp.icon.symbol.Close1
import top.yukonga.miuix.kmp.icon.symbol.TakePhoto

import top.yukonga.miuix.kmp.basic.Text

import top.yukonga.miuix.kmp.theme.MiuixTheme

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 扫码登录：只解 QR，内容和手填的配对链接完全一样。
 * 相机打不开 / 没权限时保留粘贴路径，不阻塞登录页。
 */
@Composable
fun QrScanDialog(
    onDismiss: () -> Unit,
    onResult: (String) -> Unit,
    title: String = "扫描配对二维码",
    subtitle: String = "对准电脑上 opencode pair 的二维码",
    footnote: String = "二维码只在设备上解析；兑换成功后只保存地址和会话令牌。",
    permissionError: String = "没有相机权限，可以改用「粘贴链接」",
) {
    val context = LocalContext.current
    var granted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    var error by remember { mutableStateOf<String?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        granted = it
        if (!it) error = permissionError
    }
    LaunchedEffect(Unit) {
        if (!granted) launcher.launch(Manifest.permission.CAMERA)
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(20.dp)
                .clip(RoundedCornerShape(26.dp))
                .background(MiuixTheme.colorScheme.surface)
                .padding(18.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(title, style = MiuixTheme.textStyles.title3)
                    Text(
                        subtitle,
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceSecondary,
                    )
                }
                top.yukonga.miuix.kmp.basic.IconButton(
                    onClick = onDismiss,
                    backgroundColor = MiuixTheme.colorScheme.primary.copy(alpha = 0.10f),
                    cornerRadius = 10.dp,
                    minHeight = 36.dp,
                    minWidth = 36.dp,
                ) {
                    top.yukonga.miuix.kmp.symbol.Symbol(
                        MiuixIcons.Symbol.Close1,
                        contentDescription = "关闭",
                        modifier = Modifier.size(18.dp),
                        tint = MiuixTheme.colorScheme.primary,
                    )
                }
            }
            Spacer(Modifier.height(14.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .clip(RoundedCornerShape(20.dp))
                    .background(MiuixTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center,
            ) {
                if (granted) {
                    CameraPreview(
                        onFound = { value -> onResult(value) },
                        onError = { message -> error = message },
                    )
                    // 取景框
                    val accent = MiuixTheme.colorScheme.primary
                    Box(
                        Modifier
                            .fillMaxWidth(0.62f)
                            .aspectRatio(1f)
                            .clip(RoundedCornerShape(18.dp)),
                    ) {
                        androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().aspectRatio(1f)) {
                            val stroke = 3.dp.toPx()
                            val arm = size.minDimension * 0.18f
                            val c = accent
                            val l = stroke
                            val r = size.width - stroke
                            val t = stroke
                            val b = size.height - stroke
                            for (corner in listOf(
                                floatArrayOf(l, t, 1f, 1f), floatArrayOf(r, t, -1f, 1f),
                                floatArrayOf(l, b, 1f, -1f), floatArrayOf(r, b, -1f, -1f),
                            )) {
                                val x = corner[0]
                                val y = corner[1]
                                val dx = corner[2]
                                val dy = corner[3]
                                drawLine(
                                    c,
                                    androidx.compose.ui.geometry.Offset(x, y),
                                    androidx.compose.ui.geometry.Offset(x + arm * dx, y),
                                    stroke,
                                    androidx.compose.ui.graphics.StrokeCap.Round,
                                )
                                drawLine(
                                    c,
                                    androidx.compose.ui.geometry.Offset(x, y),
                                    androidx.compose.ui.geometry.Offset(x, y + arm * dy),
                                    stroke,
                                    androidx.compose.ui.graphics.StrokeCap.Round,
                                )
                            }
                        }
                    }
                } else {
                    Column(
                        Modifier.padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        top.yukonga.miuix.kmp.symbol.Symbol(
                            MiuixIcons.Symbol.TakePhoto,
                            contentDescription = null,
                            modifier = Modifier.size(34.dp),
                            tint = MiuixTheme.colorScheme.onSurfaceSecondary,
                        )
                        Text(
                            "需要相机权限才能扫码",
                            style = MiuixTheme.textStyles.footnote1,
                            color = MiuixTheme.colorScheme.onSurfaceSecondary,
                        )
                        top.yukonga.miuix.kmp.basic.TextButton(
                            text = "授权相机",
                            onClick = {
                            launcher.launch(Manifest.permission.CAMERA)
                            },
                            modifier = Modifier,
                            textStyle = top.yukonga.miuix.kmp.theme.MiuixTheme.textStyles.button,
                        )
                    }
                }
            }
            if (error != null) {
                Spacer(Modifier.height(10.dp))
                Text(error ?: "", style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.error)
            }
            Spacer(Modifier.height(8.dp))
            Text(
                footnote,
                style = MiuixTheme.textStyles.footnote2,
                color = MiuixTheme.colorScheme.onSurfaceSecondary,
            )
        }
    }
}

@Composable
private fun CameraPreview(
    onFound: (String) -> Unit,
    onError: (String) -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val previewView = remember {
        PreviewView(context).apply { scaleType = PreviewView.ScaleType.FILL_CENTER }
    }
    val executor = remember { Executors.newSingleThreadExecutor() }
    val handled = remember { AtomicBoolean(false) }
    val reader = remember {
        MultiFormatReader().apply {
            setHints(
                mapOf(
                    DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
                    DecodeHintType.TRY_HARDER to true,
                ),
            )
        }
    }

    DisposableEffect(Unit) {
        var provider: ProcessCameraProvider? = null
        val future = ProcessCameraProvider.getInstance(context)
        val main = ContextCompat.getMainExecutor(context)
        future.addListener({
            try {
                provider = future.get()
                val preview = Preview.Builder().build().also {
                    it.surfaceProvider = previewView.surfaceProvider
                }
                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                analysis.setAnalyzer(executor) { proxy ->
                    try {
                        if (!handled.get()) {
                            decodeQr(proxy, reader)?.let { text ->
                                if (handled.compareAndSet(false, true)) {
                                    main.execute { onFound(text) }
                                }
                            }
                        }
                    } finally {
                        proxy.close()
                    }
                }
                provider?.unbindAll()
                provider?.bindToLifecycle(
                    lifecycleOwner,
                    CameraSelector.DEFAULT_BACK_CAMERA,
                    preview,
                    analysis,
                )
            } catch (e: Exception) {
                onError("相机不可用：${e.message ?: e.javaClass.simpleName}")
            }
        }, main)

        onDispose {
            runCatching { provider?.unbindAll() }
            executor.shutdown()
        }
    }

    AndroidView(
        factory = { previewView },
        modifier = Modifier.fillMaxWidth().aspectRatio(1f),
    )
}

private fun decodeQr(proxy: ImageProxy, reader: MultiFormatReader): String? {
    val plane = proxy.planes.firstOrNull() ?: return null
    val buffer = plane.buffer
    val width = proxy.width
    val height = proxy.height
    val rowStride = plane.rowStride
    val pixelStride = plane.pixelStride
    if (width <= 0 || height <= 0 || rowStride <= 0) return null

    val data = ByteArray(width * height)
    val row = ByteArray(rowStride)
    buffer.rewind()
    var out = 0
    for (y in 0 until height) {
        val toRead = minOf(rowStride, buffer.remaining())
        if (toRead <= 0) break
        buffer.get(row, 0, toRead)
        var x = 0
        while (x < width && x * pixelStride < toRead) {
            data[out++] = row[x * pixelStride]
            x++
        }
    }
    if (out < width * height) return null

    val source = PlanarYUVLuminanceSource(data, width, height, 0, 0, width, height, false)
    val bitmap = BinaryBitmap(HybridBinarizer(source))
    return runCatching { reader.decodeWithState(bitmap).text }
        .recoverCatching {
            reader.reset()
            reader.decodeWithState(BinaryBitmap(HybridBinarizer(source.invert())))
                .text
        }
        .getOrNull()
}
