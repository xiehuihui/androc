package com.a2heng.androc.ui.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Typeface
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.util.Base64
import android.webkit.WebView
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.a2heng.androc.ui.data.ApkInfo
import com.a2heng.androc.ui.data.AppModel
import com.a2heng.androc.ui.data.DownloadStatus
import com.a2heng.androc.ui.data.SpecialPreview
import com.a2heng.androc.ui.data.ZipItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.saket.telephoto.zoomable.rememberZoomableState
import me.saket.telephoto.zoomable.zoomable
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Back
import top.yukonga.miuix.kmp.icon.symbol.Copy
import top.yukonga.miuix.kmp.icon.symbol.Download
import top.yukonga.miuix.kmp.icon.symbol.Error1
import top.yukonga.miuix.kmp.icon.symbol.RotateLeft
import top.yukonga.miuix.kmp.icon.symbol.Share
import top.yukonga.miuix.kmp.symbol.Symbol
import top.yukonga.miuix.kmp.squircle.squircleSurface
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.io.File

// ---------------------------------------------------------------------------
// 文件/会话资产预览的唯一实现：聊天里的文件卡片、文件页、会话媒体面板、
// Markdown 里的文件引用都走这里。
// 状态来自 AppModel.openPreviewTarget：
//   · openFile(path) / openSessionAsset(session, asset) → openPreview
//   · 再渲染 FilePreviewContent（文件页 / 媒体页的 PreviewPage、聊天文件卡片）。
// ---------------------------------------------------------------------------

/** 文件内容预览骨架：加载中 / 失败重试 / 媒体 / 图片 / 二进制 / Markdown / 纯文本。 */
@Composable
fun FilePreviewContent(
    model: AppModel,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    fullscreen: Boolean = false,
    landscape: Boolean = false,
    landscapeHeader: @Composable () -> Unit = {},
) {
    val target = model.openPreviewTarget
    val error = model.openFileError
    val mediaUri = model.openFileMediaUri
    val mediaKind = model.openFileMediaKind
    val special = model.openFileSpecial
    val title = model.openFileTitle.ifBlank { target?.title ?: "" }
    when {
        model.openFileLoading -> PreviewLoading(
            title = title,
            downloading = !target?.blobID.isNullOrBlank() && !targetLooksApk(target),
            modifier = modifier,
        )

        error != null -> PreviewErrorView(error, onRetry = { model.retryOpenPreview() }, modifier)

        target == null && special == null && mediaUri == null && model.openFileImage == null -> Box(
            modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                "未选择要预览的内容",
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }

        special is SpecialPreview.Pdf -> PdfPreview(special.file, modifier)

        special is SpecialPreview.Archive -> ArchivePreview(special.entries, special.text, modifier)

        special is SpecialPreview.Apk -> ApkPreview(special.info, model, modifier)

        special is SpecialPreview.Font -> FontPreview(special.file, modifier)

        special is SpecialPreview.Html -> HtmlPreview(special.content, special.svg, modifier)

        special is SpecialPreview.Hex -> HexPreview(special.dump, modifier)

        mediaUri != null && mediaKind != null -> {
            if (mediaKind == "audio" && landscape) {
                MediaPreview(
                    uri = mediaUri,
                    kind = mediaKind,
                    title = title,
                    landscape = true,
                    meta = previewMeta(model, mediaKind),
                    landscapeHeader = landscapeHeader,
                    modifier = modifier.fillMaxSize(),
                )
            } else {
                Column(
                    modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    MediaPreview(
                        uri = mediaUri,
                        kind = mediaKind,
                        title = title,
                        landscape = landscape,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    FileMeta(model, mediaKind, Modifier.padding(horizontal = 2.dp))
                }
            }
        }

        model.openFileImage != null -> {
            val bitmap = model.openFileImage!!
            if (fullscreen) {
                Box(
                    modifier.fillMaxSize().background(Color.Black),
                    contentAlignment = Alignment.Center,
                ) {
                    key(bitmap) {
                        val zoomState = rememberZoomableState()
                        Image(
                            bitmap = bitmap.asImageBitmap(),
                            contentDescription = title.ifBlank { "图片" },
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .fillMaxSize()
                                .zoomable(zoomState),
                        )
                    }
                    Text(
                        "双指缩放 · 双击放大 · 拖动查看",
                        style = MiuixTheme.textStyles.footnote2,
                        fontSize = AndrocTextSize.Badge,
                        color = Color.White.copy(alpha = 0.78f),
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 14.dp)
                            .background(Color.Black.copy(alpha = 0.42f), RoundedCornerShape(50))
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
            } else {
                ClickableBitmap(
                    bitmap = bitmap,
                    title = title,
                    modifier = modifier.fillMaxSize(),
                )
            }
        }

        model.openFileBinary -> Box(
            modifier.fillMaxSize().padding(24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                model.openFileText,
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                textAlign = TextAlign.Center,
            )
        }

        model.openFileMarkdown -> Box(
            modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),
        ) {
            val context = LocalContext.current
            val scope = rememberCoroutineScope()
            val baseDir = target?.baseDir?.takeIf { it.isNotBlank() }
                ?: target?.path?.substringBeforeLast('/', "")
                ?: ""
            val pathChecker: suspend (List<String>) -> Set<String> = remember(model, model.serverUrl, baseDir) {
                { paths -> model.existingPaths(paths, baseDir) }
            }
            CompositionLocalProvider(
                LocalMarkdownPathChecker provides pathChecker,
            ) {
                MarkdownText(
                    model.openFileText,
                    Modifier.fillMaxWidth(),
                    compact = compact,
                    onOpenPath = { ref ->
                        scope.launch {
                            openLocalPath(context, model, ref, baseDir, model.homeDir, target?.sessionID)
                        }
                    },
                )
            }
        }

        else -> PlainTextPreview(
            text = model.openFileText,
            meta = previewMeta(model, "text"),
            modifier = modifier.fillMaxSize(),
        )
    }
}

/** 独立页/子页统一查看器：顶部返回 + 标题/目录 + 操作，正文 FilePreviewContent。 */
@Composable
fun PreviewPage(
    model: AppModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val target = model.openPreviewTarget
    val isFullscreenImage = model.openFileImage != null &&
        !model.openFileLoading && model.openFileError == null
    val cfg = LocalConfiguration.current
    val actualLandscape = cfg.screenWidthDp > cfg.screenHeightDp
    // 旋转设置按预览内容类别分别记忆（音频一类、视频一类、图片一类、文本一类……），不是全局开关。
    // 只作用于竖屏：横屏物理方向下始终只显示横屏布局且不出现旋转按钮，但保留该类的旋转记忆。
    val previewKind = model.openFileKind
    val previewLandscape = model.isPreviewLandscape(previewKind)
    val rotateContent = previewLandscape && !actualLandscape
    val landscapeLayout = actualLandscape || previewLandscape
    val cornerRadius = rememberDeviceCornerRadius()
    // 返回按钮保持普通边距和标题栏对齐；只给右侧分享/导出按钮留出物理 R 角避让。
    val headerStartPadding = 6.dp
    val headerEndPadding = if (rotateContent) cornerRadius else 6.dp
    val audioLandscape = landscapeLayout &&
        model.openFileError == null && !model.openFileLoading &&
        model.openFileMediaUri != null && model.openFileMediaKind == "audio"
    val backButton: @Composable () -> Unit = {
        IconButton(
            onClick = onBack,
            modifier = Modifier.size(40.dp),
            backgroundColor = MiuixTheme.colorScheme.surfaceContainerHigh,
            cornerRadius = 20.dp,
            minHeight = 40.dp,
            minWidth = 40.dp,
        ) {
            Symbol(
                MiuixIcons.Symbol.Back,
                contentDescription = "返回",
                modifier = Modifier.size(20.dp),
                tint = MiuixTheme.colorScheme.onSurface,
            )
        }
    }
    val rotateButton: @Composable () -> Unit = {
        IconButton(
            onClick = { model.updatePreviewLandscape(previewKind, !previewLandscape) },
            enabled = previewKind.isNotBlank(),
            modifier = Modifier.size(40.dp),
            backgroundColor = if (previewLandscape) MiuixTheme.colorScheme.primary
            else MiuixTheme.colorScheme.surfaceContainerHigh,
            cornerRadius = 20.dp,
            minHeight = 40.dp,
            minWidth = 40.dp,
        ) {
            Symbol(
                MiuixIcons.Symbol.RotateLeft,
                contentDescription = if (previewLandscape) "退出临时横屏" else "临时横屏",
                modifier = Modifier.size(20.dp),
                tint = if (previewLandscape) MiuixTheme.colorScheme.onPrimary
                else MiuixTheme.colorScheme.onSurface,
            )
        }
    }
    val landscapeAudioHeader: @Composable () -> Unit = {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            backButton()
            if (!actualLandscape) rotateButton()
            PreviewHeaderActions(model, tint = MiuixTheme.colorScheme.onSurface)
        }
    }
    val noLandscapeHeader: @Composable () -> Unit = {}
    val page: @Composable () -> Unit = {
        Column(modifier.fillMaxSize()) {
            if (!audioLandscape) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(
                            start = headerStartPadding,
                            end = headerEndPadding,
                            top = 4.dp,
                            bottom = 4.dp,
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    backButton()
                    Spacer(Modifier.width(4.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            model.openFileTitle.ifBlank { target?.title ?: "预览" },
                            style = MiuixTheme.textStyles.body1,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val subtitle = model.openFileSubtitle
                        if (subtitle.isNotBlank()) {
                            Text(
                                subtitle,
                                style = MiuixTheme.textStyles.footnote2,
                                color = MiuixTheme.colorScheme.onSurfaceSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (!actualLandscape) {
                        rotateButton()
                        Spacer(Modifier.width(6.dp))
                    }
                    PreviewHeaderActions(model)
                }
            }
            Box(
                Modifier
                    .fillMaxSize()
                    .then(
                        if (isFullscreenImage) Modifier
                        else Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    ),
            ) {
                FilePreviewContent(
                    model,
                    Modifier.fillMaxSize(),
                    fullscreen = true,
                    landscape = landscapeLayout,
                    landscapeHeader = if (audioLandscape) landscapeAudioHeader else noLandscapeHeader,
                )
            }
        }
    }
    if (rotateContent) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val pageWidth = maxHeight
            val pageHeight = maxWidth
            Box(
                Modifier
                    .align(Alignment.Center)
                    .requiredSize(width = pageWidth, height = pageHeight)
                    .graphicsLayer { rotationZ = 90f },
            ) {
                page()
            }
        }
    } else {
        page()
    }
}

/** 文件页 / 卡片 / 全屏弹层共用的头部操作：复制文本、保存图片、分享。 */
@Composable
fun PreviewHeaderActions(
    model: AppModel,
    tint: Color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    if (model.openFileError == null && !model.openFileLoading) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
        val image = model.openFileImage
        if (image != null) {
            IconButton(
                onClick = {
                    val ok = saveImageToGallery(context, image, model.openFileTitle.ifBlank { "image" })
                    Toast.makeText(
                        context,
                        if (ok) "已保存到相册 Pictures/Androc" else "保存失败",
                        Toast.LENGTH_SHORT,
                    ).show()
                },
                modifier = Modifier.size(40.dp),
                backgroundColor = MiuixTheme.colorScheme.surfaceContainerHigh,
                cornerRadius = 20.dp,
                minHeight = 40.dp,
                minWidth = 40.dp,
            ) {
                Symbol(
                    MiuixIcons.Symbol.Download,
                    contentDescription = "保存图片",
                    tint = tint,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        if (model.openFileText.isNotBlank()) {
            IconButton(
                onClick = {
                    copyToClipboard(context, model.openFileText, model.openFileTitle.ifBlank { "预览内容" })
                },
                modifier = Modifier.size(40.dp),
                backgroundColor = MiuixTheme.colorScheme.surfaceContainerHigh,
                cornerRadius = 20.dp,
                minHeight = 40.dp,
                minWidth = 40.dp,
            ) {
                Symbol(
                    MiuixIcons.Symbol.Copy,
                    contentDescription = "复制文本",
                    tint = tint,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        if (previewShareable(model)) {
            IconButton(
                onClick = {
                    scope.launch {
                        val ok = sharePreview(context, model)
                        if (!ok) {
                            Toast.makeText(context, "分享失败：无法获取文件", Toast.LENGTH_SHORT).show()
                        }
                    }
                },
                modifier = Modifier.size(40.dp),
                backgroundColor = MiuixTheme.colorScheme.surfaceContainerHigh,
                cornerRadius = 20.dp,
                minHeight = 40.dp,
                minWidth = 40.dp,
            ) {
                Symbol(
                    MiuixIcons.Symbol.Share,
                    contentDescription = "分享",
                    tint = tint,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        }
    }
}

private fun previewShareable(model: AppModel): Boolean {
    val target = model.openPreviewTarget
    return model.openFileImage != null ||
        model.openFileMediaUri != null ||
        model.openFileText.isNotBlank() ||
        model.openFileSpecial != null ||
        !target?.textHint.isNullOrBlank() ||
        !target?.path.isNullOrBlank() ||
        !target?.blobID.isNullOrBlank()
}

private suspend fun sharePreview(context: Context, model: AppModel): Boolean {
    val target = model.openPreviewTarget
    val title = model.openFileTitle.ifBlank { target?.title.orEmpty() }.ifBlank { "preview" }
    val mime = model.openFileMime.ifBlank { target?.mimeHint.orEmpty() }.ifBlank { "application/octet-stream" }
    when {
        model.openFileImage != null -> {
            shareImage(context, model.openFileImage!!, title)
            return true
        }

        model.openFileMediaUri != null -> {
            val file = model.openFileMediaUri!!.path?.let(::File)
            if (file != null && file.isFile) {
                shareFile(context, file, mime, "分享")
                return true
            }
            val downloaded = model.downloadPreviewOriginalFile() ?: return false
            shareFile(context, downloaded, mime, "分享")
            return true
        }

        model.openFileSpecial is SpecialPreview.Pdf -> {
            val cached = (model.openFileSpecial as SpecialPreview.Pdf).file
            val file = if (cached.isFile) cached else model.downloadPreviewOriginalFile() ?: return false
            shareFile(context, file, "application/pdf", "分享 PDF")
            return true
        }

        model.openFileSpecial is SpecialPreview.Font -> {
            val cached = (model.openFileSpecial as SpecialPreview.Font).file
            val file = if (cached.isFile) cached else model.downloadPreviewOriginalFile() ?: return false
            shareFile(context, file, "font/ttf", "分享字体")
            return true
        }

        !target?.path.isNullOrBlank() ||
            !target?.blobID.isNullOrBlank() ||
            !target?.localPath.isNullOrBlank() -> {
            val file = model.downloadPreviewOriginalFile() ?: return false
            shareFile(
                context,
                file,
                if (model.openFileSpecial is SpecialPreview.Apk) "application/vnd.android.package-archive" else mime,
                "分享",
            )
            return true
        }

        model.openFileText.isNotBlank() -> {
            shareText(context, model.openFileText, title)
            return true
        }

        else -> return false
    }
}

private fun copyToClipboard(context: Context, text: String, label: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
    Toast.makeText(context, "已复制到剪贴板", Toast.LENGTH_SHORT).show()
}

private fun targetLooksApk(target: com.a2heng.androc.ui.data.PreviewTarget?): Boolean {
    if (target == null) return false
    val name = listOfNotNull(target.path, target.assetName, target.title).joinToString(" ")
    return name.contains(".apk", ignoreCase = true) ||
        target.mimeHint.equals("application/vnd.android.package-archive", ignoreCase = true)
}

@Composable
private fun PreviewLoading(title: String, downloading: Boolean = false, modifier: Modifier) {
    Column(
        modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        AppSpinner()
        Spacer(Modifier.height(10.dp))
        val label = title.ifBlank { "预览" }
        Text(
            when {
                downloading && title.isNotBlank() -> "正在下载 $label…"
                downloading -> "正在下载预览内容…"
                title.isNotBlank() -> "正在读取 $label…"
                else -> "正在读取…"
            },
            style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun PreviewErrorView(error: String, onRetry: () -> Unit, modifier: Modifier) {
    Column(
        modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Symbol(
            MiuixIcons.Symbol.Error1,
            contentDescription = null,
            tint = MiuixTheme.colorScheme.error,
            modifier = Modifier.size(30.dp),
        )
        Spacer(Modifier.height(10.dp))
        Text("无法打开预览", style = MiuixTheme.textStyles.subtitle)
        Spacer(Modifier.height(4.dp))
        Text(
            error,
            style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(14.dp))
        Button(
            onClick = onRetry,
            colors = ButtonDefaults.buttonColors(),
        ) {
            Text("重试", style = MiuixTheme.textStyles.button)
        }
    }
}

/** 纯文本 / 代码：等宽、行号、换行切换、可选中复制。 */
@Composable
private fun PlainTextPreview(
    text: String,
    meta: String?,
    modifier: Modifier = Modifier,
) {
    var wrap by remember { mutableStateOf(false) }
    var numbers by remember { mutableStateOf(true) }
    val display = remember(text, numbers) {
        if (numbers) withLineNumbers(text) else text
    }
    Column(modifier) {
        Row(
            Modifier.fillMaxWidth().padding(bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            ToggleChip("换行", wrap) { wrap = !wrap }
            ToggleChip("行号", numbers) { numbers = !numbers }
            if (!meta.isNullOrBlank()) {
                Text(
                    meta,
                    style = MiuixTheme.textStyles.footnote2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(start = 4.dp),
                )
            } else {
                Spacer(Modifier.weight(1f))
            }
        }
        Box(
            Modifier
                .fillMaxSize()
                .clip(RoundedCornerShape(10.dp))
                .background(MiuixTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f)),
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState()),
            ) {
                Box(
                    Modifier
                        .then(if (!wrap) Modifier.horizontalScroll(rememberScrollState()) else Modifier)
                        .padding(10.dp),
                ) {
                    SelectionContainer {
                        Text(
                            display,
                            fontFamily = FontFamily.Monospace,
                            fontSize = AndrocTextSize.Detail,
                            lineHeight = AndrocTextSize.DetailLineHeight,
                            softWrap = wrap,
                            color = MiuixTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }
    }
}

private fun withLineNumbers(text: String): String {
    if (text.isEmpty()) return ""
    val lines = text.split('\n')
    val width = lines.size.toString().length.coerceAtLeast(2)
    return lines.mapIndexed { index, line ->
        "${(index + 1).toString().padStart(width)}  $line"
    }.joinToString("\n")
}

@Composable
private fun ToggleChip(label: String, active: Boolean, onClick: () -> Unit) {
    Text(
        label,
        style = MiuixTheme.textStyles.footnote2,
        color = if (active) MiuixTheme.colorScheme.onPrimary
        else MiuixTheme.colorScheme.onSurface,
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(
                if (active) MiuixTheme.colorScheme.primary
                else MiuixTheme.colorScheme.secondaryContainer,
            )
            .clickableNoRipple(onClick)
            .padding(horizontal = 10.dp, vertical = 4.dp),
    )
}

/** 统一的一行元信息：MIME · 大小。 */
@Composable
private fun FileMeta(model: AppModel, fallbackKind: String, modifier: Modifier = Modifier) {
    val meta = previewMeta(model, fallbackKind) ?: return
    Text(
        meta,
        style = MiuixTheme.textStyles.footnote2,
        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        modifier = modifier.padding(vertical = 2.dp),
    )
}

private fun previewMeta(model: AppModel, fallbackKind: String): String? {
    val parts = listOfNotNull(
        model.openFileMime.ifBlank { fallbackKind }.takeIf { it.isNotBlank() },
        if (model.openFileBytesSize > 0L) formatSize(model.openFileBytesSize) else null,
    )
    return parts.joinToString(" · ").takeIf { it.isNotBlank() }
}

private fun formatSize(bytes: Long): String = when {
    bytes < 0 -> ""
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "${bytes / 1024} KB"
    else -> String.format(java.util.Locale.getDefault(), "%.1f MB", bytes / 1024.0 / 1024.0)
}

private data class PdfPageSize(val index: Int, val width: Int, val height: Int)

/**
 * 只先读每页尺寸，渲染按可见页惰性进行。
 * 旧实现一次把最多 30 页全解码成整宽位图（每页约 10 MB），打开大 PDF 会直接 OOM。
 */
@Composable
private fun PdfPreview(file: File, modifier: Modifier) {
    val pages by produceState<List<PdfPageSize>?>(initialValue = null, file) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                    PdfRenderer(pfd).use { renderer ->
                        (0 until minOf(renderer.pageCount, 30)).mapNotNull { index ->
                            runCatching {
                                renderer.openPage(index).use { page ->
                                    PdfPageSize(index, page.width.coerceAtLeast(1), page.height.coerceAtLeast(1))
                                }
                            }.getOrNull()
                        }
                    }
                }
            }.getOrDefault(emptyList())
        }
    }
    val loaded = pages
    if (loaded == null) {
        Box(modifier, contentAlignment = Alignment.Center) {
            AppSpinner()
        }
        return
    }
    if (loaded.isEmpty()) {
        Text("PDF 无法渲染", style = MiuixTheme.textStyles.footnote1, modifier = modifier)
        return
    }
    LazyColumn(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(loaded, key = { it.index }) { page ->
            PdfPage(file, page)
        }
    }
}

@Composable
private fun PdfPage(file: File, page: PdfPageSize) {
    val bitmap by produceState<Bitmap?>(initialValue = null, file, page.index) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                    PdfRenderer(pfd).use { renderer ->
                        renderer.openPage(page.index).use { p ->
                            val scale = 1400f / p.width.coerceAtLeast(1)
                            val w = (p.width * scale).toInt().coerceAtLeast(1)
                            val h = (p.height * scale).toInt().coerceAtLeast(1)
                            Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also {
                                it.eraseColor(android.graphics.Color.WHITE)
                                p.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            }
                        }
                    }
                }
            }.getOrNull()
        }
    }
    Box(
        Modifier
            .fillMaxWidth()
            .aspectRatio(page.width.toFloat() / page.height.toFloat()),
    ) {
        bitmap?.let {
            Image(
                it.asImageBitmap(),
                contentDescription = "PDF 页",
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun ArchivePreview(entries: List<ZipItem>, text: String, modifier: Modifier) {
    if (text.isNotBlank()) {
        Column(
            modifier.verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text("${entries.size} 个条目 · 已提取文本", style = MiuixTheme.textStyles.footnote2)
            Text(
                text,
                fontFamily = FontFamily.Monospace,
                fontSize = AndrocTextSize.Detail,
                lineHeight = AndrocTextSize.DetailLineHeight,
                color = MiuixTheme.colorScheme.onSurface,
            )
        }
        return
    }
    Column(modifier) {
        Text(
            "${entries.size} 个条目",
            style = MiuixTheme.textStyles.footnote2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            modifier = Modifier.padding(vertical = 4.dp),
        )
        LazyColumn(Modifier.fillMaxSize()) {
            items(entries) { item ->
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        item.name,
                        style = MiuixTheme.textStyles.footnote1,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!item.isDir) {
                        Text(
                            formatSize(item.size),
                            style = MiuixTheme.textStyles.footnote2,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ApkPreview(info: ApkInfo, model: AppModel, modifier: Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var confirmDelete by remember { mutableStateOf(false) }
    val target = model.openPreviewTarget
    val hasRemoteSource = !target?.path.isNullOrBlank() || !target?.blobID.isNullOrBlank()
    val download = model.previewDownloadItem()
    val downloaded = download
        ?.takeIf { it.status == DownloadStatus.Done }
        ?.localPath
        ?.takeIf { it.isNotBlank() }
        ?.let { File(it) }
        ?.takeIf { it.isFile }
    Column(
        modifier.verticalScroll(rememberScrollState()).padding(2.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .squircleSurface(
                    color = MiuixTheme.colorScheme.secondaryContainer,
                    cornerRadius = 16.dp,
                )
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (info.label.isNotBlank()) {
                Text(
                    info.label,
                    style = MiuixTheme.textStyles.body1,
                    fontWeight = FontWeight.SemiBold,
                    color = MiuixTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            ApkInfoRow("包名", info.packageName.ifBlank { "—" })
            val version = buildString {
                append(info.versionName.ifBlank { "—" })
                if (info.versionCode > 0) append(" (").append(info.versionCode).append(")")
            }
            ApkInfoRow("版本", version)
            ApkInfoRow("大小", formatSize(info.sizeBytes))
            if (info.minSdk > 0 || info.targetSdk > 0) {
                ApkInfoRow("SDK", "${info.minSdk} → ${info.targetSdk}")
            }
            ApkInfoRow("条目", "${info.entryCount} 个")
        }

        if (info.permissions.isNotEmpty()) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .squircleSurface(
                        color = MiuixTheme.colorScheme.secondaryContainer,
                        cornerRadius = 16.dp,
                    )
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    "权限 · ${info.permissions.size} 项",
                    style = MiuixTheme.textStyles.body2,
                    fontWeight = FontWeight.SemiBold,
                    color = MiuixTheme.colorScheme.onSurface,
                )
                info.permissions.take(30).forEach { permission ->
                    Text(
                        permission,
                        style = MiuixTheme.textStyles.footnote2,
                        color = MiuixTheme.colorScheme.onSurfaceSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (info.permissions.size > 30) {
                    Text(
                        "… 其余 ${info.permissions.size - 30} 项",
                        style = MiuixTheme.textStyles.footnote2,
                        color = MiuixTheme.colorScheme.onSurfaceSecondary,
                    )
                }
            }
        }

        if (download?.status == DownloadStatus.Downloading) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    "正在下载 APK… ${(download.progress.coerceIn(0f, 1f) * 100).toInt()}%",
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceSecondary,
                )
                top.yukonga.miuix.kmp.basic.LinearProgressIndicator(
                    progress = download.progress.coerceIn(0f, 1f),
                    modifier = Modifier.fillMaxWidth(),
                    height = 4.dp,
                    colors = top.yukonga.miuix.kmp.basic.ProgressIndicatorDefaults.progressIndicatorColors(
                        foregroundColor = MiuixTheme.colorScheme.primary,
                        backgroundColor = MiuixTheme.colorScheme.surfaceContainerHigh,
                    ),
                )
                top.yukonga.miuix.kmp.basic.TextButton(
                    text = "取消下载",
                    onClick = { model.cancelDownload(download.id) },
                    minWidth = 0.dp,
                    minHeight = 36.dp,
                    insideMargin = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    textStyle = MiuixTheme.textStyles.footnote2,
                )
            }
        } else if (download?.status == DownloadStatus.Failed) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                // 按钮行保持在上方：状态文字在下方消失时按钮位置不跳动
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = { model.retryDownload(download.id) },
                        modifier = Modifier.weight(1f).height(44.dp),
                        colors = ButtonDefaults.buttonColorsPrimary(),
                    ) {
                        Text("继续下载", style = MiuixTheme.textStyles.button)
                    }
                    Button(
                        onClick = { model.removeDownload(download.id, deleteFile = true) },
                        modifier = Modifier.weight(1f).height(44.dp),
                        colors = ButtonDefaults.buttonColors(),
                    ) {
                        Text("删除", style = MiuixTheme.textStyles.button)
                    }
                }
                Text(
                    download.error.ifBlank { "下载失败" },
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.error,
                )
            }
        } else if (downloaded != null) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Button(
                    onClick = { model.installDownload(download.id) },
                    modifier = Modifier.weight(1f).height(44.dp),
                    insideMargin = PaddingValues(horizontal = 4.dp, vertical = 8.dp),
                    colors = ButtonDefaults.buttonColorsPrimary(),
                ) {
                    Text("安装", style = MiuixTheme.textStyles.button, maxLines = 1)
                }
                Button(
                    onClick = {
                        scope.launch {
                            val ok = withContext(Dispatchers.IO) {
                                saveApkToDownloads(context, downloaded, downloaded.name)
                            }
                            Toast.makeText(
                                context,
                                if (ok) "已保存到 Download/${downloaded.name}" else "保存到下载失败",
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    },
                    modifier = Modifier.weight(1f).height(44.dp),
                    insideMargin = PaddingValues(horizontal = 4.dp, vertical = 8.dp),
                    colors = ButtonDefaults.buttonColors(),
                ) {
                    Text("保存下载", style = MiuixTheme.textStyles.button, maxLines = 1)
                }
                Button(
                    onClick = { confirmDelete = true },
                    modifier = Modifier.weight(1f).height(44.dp),
                    insideMargin = PaddingValues(horizontal = 4.dp, vertical = 8.dp),
                    colors = ButtonDefaults.buttonColors(
                        contentColor = MiuixTheme.colorScheme.error,
                    ),
                ) {
                    Text(
                        "删除文件",
                        style = MiuixTheme.textStyles.button,
                        color = MiuixTheme.colorScheme.error,
                        maxLines = 1,
                    )
                }
            }
            Text(
                "已下载：${downloaded.name}",
                style = MiuixTheme.textStyles.footnote2,
                color = MiuixTheme.colorScheme.onSurfaceSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        } else if (hasRemoteSource) {
            Button(
                onClick = { model.downloadPreviewApk() },
                modifier = Modifier.fillMaxWidth().height(44.dp),
                colors = ButtonDefaults.buttonColorsPrimary(),
            ) {
                Symbol(
                    MiuixIcons.Symbol.Download,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = MiuixTheme.colorScheme.onPrimary,
                )
                Spacer(Modifier.width(6.dp))
                Text("下载 APK", style = MiuixTheme.textStyles.button)
            }
        } else {
            Text(
                "本地文件已删除",
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceSecondary,
            )
        }
    }

    if (confirmDelete && download != null) {
        AppDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("删除已下载文件？", style = MiuixTheme.textStyles.title3) },
            text = {
                Text(
                    if (hasRemoteSource) {
                        "删除「${downloaded?.name ?: download.name}」后，可重新下载最新版本。"
                    } else {
                        "删除「${downloaded?.name ?: download.name}」后，本地副本将被移除。"
                    },
                    style = MiuixTheme.textStyles.body1,
                    color = MiuixTheme.colorScheme.onSurfaceSecondary,
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        confirmDelete = false
                        model.removeDownload(download.id, deleteFile = true)
                    },
                    enabled = true,
                    colors = ButtonDefaults.buttonColors(contentColor = MiuixTheme.colorScheme.error),
                ) {
                    Text("删除", style = MiuixTheme.textStyles.button, color = MiuixTheme.colorScheme.error)
                }
            },
            dismissButton = {
                Button(
                    onClick = { confirmDelete = false },
                    enabled = true,
                    colors = ButtonDefaults.buttonColors(),
                ) {
                    Text("取消", style = MiuixTheme.textStyles.button)
                }
            },
        )
    }
}

@Composable
private fun ApkInfoRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Text(
            label,
            style = MiuixTheme.textStyles.footnote2,
            color = MiuixTheme.colorScheme.onSurfaceSecondary,
            modifier = Modifier.width(42.dp),
        )
        Text(
            value,
            style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
    }
}

private fun saveApkToDownloads(context: Context, source: File, name: String): Boolean {
    val resolver = context.contentResolver
    return runCatching {
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            val values = android.content.ContentValues().apply {
                put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "application/vnd.android.package-archive")
                put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, android.os.Environment.DIRECTORY_DOWNLOADS)
                put(android.provider.MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = resolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: return false
            resolver.openOutputStream(uri)?.use { out ->
                source.inputStream().use { input -> input.copyTo(out) }
            } ?: return false
            values.clear()
            values.put(android.provider.MediaStore.MediaColumns.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            true
        } else {
            val dir = android.os.Environment.getExternalStoragePublicDirectory(
                android.os.Environment.DIRECTORY_DOWNLOADS,
            )
            if (!dir.exists()) dir.mkdirs()
            source.copyTo(File(dir, name), overwrite = true)
            true
        }
    }.getOrDefault(false)
}

@Composable
private fun FontPreview(file: File, modifier: Modifier) {
    val tf = remember(file) { runCatching { Typeface.createFromFile(file) }.getOrNull() }
    Column(
        modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (tf == null) {
            Text("字体无法加载", style = MiuixTheme.textStyles.footnote1)
            return@Column
        }
        (listOf(16, 24, 32, 48)).forEach { size ->
            Text(
                "Androc 字体预览 $size — 汉字 0123456789",
                fontFamily = FontFamily(tf),
                fontSize = size.sp,
                color = MiuixTheme.colorScheme.onSurface,
            )
        }
        Text(
            "ABCDEFGHIJKLMNOPQRSTUVWXYZ\nabcdefghijklmnopqrstuvwxyz\n你好，世界！",
            fontFamily = FontFamily(tf),
            fontSize = 20.sp,
            color = MiuixTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun HtmlPreview(content: String, svg: Boolean, modifier: Modifier) {
    val html = remember(content, svg) {
        if (!svg) {
            content
        } else {
            val b64 = Base64.encodeToString(content.toByteArray(), Base64.NO_WRAP)
            "<html><body style='margin:0;padding:8px;background:transparent'>" +
                "<img style='max-width:100%;height:auto' src='data:image/svg+xml;base64,$b64'>" +
                "</body></html>"
        }
    }
    AndroidView(
        modifier = modifier.fillMaxSize(),
        factory = { ctx ->
            WebView(ctx).apply {
                settings.javaScriptEnabled = false
                settings.blockNetworkLoads = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                setBackgroundColor(android.graphics.Color.TRANSPARENT)
                loadDataWithBaseURL(null, html, "text/html", "utf-8", null)
            }
        },
        update = { wv ->
            wv.loadDataWithBaseURL(null, html, "text/html", "utf-8", null)
        },
    )
}

@Composable
private fun HexPreview(dump: String, modifier: Modifier) {
    Column(
        modifier.verticalScroll(rememberScrollState()),
    ) {
        Text(
            dump,
            fontFamily = FontFamily.Monospace,
            fontSize = AndrocTextSize.Detail,
            lineHeight = AndrocTextSize.DetailLineHeight,
            color = MiuixTheme.colorScheme.onSurface,
        )
    }
}
