package com.a2heng.androc.ui.ui

import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.a2heng.androc.ui.data.AppModel
import com.a2heng.androc.ui.data.SessionAsset
import com.a2heng.androc.ui.data.SessionInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.ChevronForward
import top.yukonga.miuix.kmp.icon.symbol.Error1
import top.yukonga.miuix.kmp.icon.symbol.File
import top.yukonga.miuix.kmp.icon.symbol.Image
import top.yukonga.miuix.kmp.icon.symbol.Music1
import top.yukonga.miuix.kmp.icon.symbol.Refresh
import top.yukonga.miuix.kmp.icon.symbol.Video
import top.yukonga.miuix.kmp.symbol.Symbol
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 会话媒体页：聊天顶栏图片按钮进入的独立 Activity（和文件 / 终端 / Git 一致）。
 *
 * · 列表直接按服务端返回顺序（order=desc，最近使用/时间在前）铺开，不再先弹小窗再叠一层；
 * · 点击任意条目在当前页面内打开统一查看器（FilePreviewContent），返回回到列表继续看别的；
 * · 图片行带真实缩略图（blob 优先、路径回退），视频/音频/文档用语义图标。
 */
@Composable
fun SessionMediaScreen(model: AppModel, session: SessionInfo) {
    LaunchedEffect(session.id) {
        if (session.id.isNotBlank()) model.openSessionAssets(session.id)
    }
    if (session.id.isBlank()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                "没有指定会话",
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
        return
    }
    MediaListPage(model, session)
}

@Composable
private fun MediaListPage(model: AppModel, session: SessionInfo) {
    val context = LocalContext.current
    val filter = model.sessionAssetsFilter
    val assets = model.sessionAssets
    val counts = model.sessionAssetsCounts
    val loading = model.sessionAssetsLoading
    val error = model.sessionAssetsError
    val totalCount = if (counts.isNotEmpty()) {
        listOf("image", "video", "audio", "document").sumOf { counts[it] ?: 0L }
    } else {
        assets.size.toLong()
    }
    Column(Modifier.fillMaxSize()) {
        // 顶栏：和 Git 头一样紧凑，图标 + 标题 + 会话/目录小字 + 刷新。
        Row(
            Modifier
                .fillMaxWidth()
                .background(MiuixTheme.colorScheme.surfaceContainerHighest)
                .padding(start = 14.dp, end = 10.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Symbol(
                MiuixIcons.Symbol.Image,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
            Spacer(Modifier.width(6.dp))
            Text(
                "媒体",
                style = MiuixTheme.textStyles.body1,
                fontWeight = FontWeight.SemiBold,
                color = MiuixTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.width(8.dp))
            Text(
                listOf(
                    session.shortTitle,
                    session.directory.trimEnd('/').substringAfterLast('/'),
                ).filter { it.isNotBlank() }.distinct().joinToString(" · "),
                style = MiuixTheme.textStyles.footnote2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (loading) {
                AppSpinner()
                Spacer(Modifier.width(6.dp))
            }
            IconButton(
                onClick = { model.loadSessionAssets(session.id, force = true) },
                backgroundColor = MiuixTheme.colorScheme.primary.copy(alpha = 0.10f),
                cornerRadius = 10.dp,
                minHeight = 32.dp,
                minWidth = 32.dp,
            ) {
                Symbol(
                    MiuixIcons.Symbol.Refresh,
                    contentDescription = "刷新",
                    modifier = Modifier.size(17.dp),
                    tint = MiuixTheme.colorScheme.primary,
                )
            }
        }

        // 分类胶囊：计数来自服务端 counts=true，与全部列表同一套排序。
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val filters = listOf(
                "all" to "全部",
                "image" to "图片",
                "video" to "视频",
                "audio" to "音频",
                "document" to "文档",
            )
            filters.forEach { (key, label) ->
                val active = filter == key
                val count = if (key == "all") totalCount else counts[key]
                Text(
                    if (counts.isNotEmpty() && count != null) "$label $count" else label,
                    fontSize = 12.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (active) MiuixTheme.colorScheme.onPrimary
                    else MiuixTheme.colorScheme.onSurface,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(
                            if (active) MiuixTheme.colorScheme.primary
                            else MiuixTheme.colorScheme.secondaryContainer,
                        )
                        .clickableNoRipple { model.setSessionAssetsFilter(session.id, key) }
                        .padding(horizontal = 9.dp, vertical = 5.dp),
                )
            }
        }

        when {
            loading && assets.isEmpty() -> Box(
                Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AppSpinner()
                    Text(
                        "正在读取会话媒体…",
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
            }

            error != null -> Column(
                Modifier.fillMaxSize().padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Symbol(
                    MiuixIcons.Symbol.Error1,
                    contentDescription = null,
                    tint = MiuixTheme.colorScheme.error,
                    modifier = Modifier.size(28.dp),
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    error,
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.error,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    "会话媒体需要服务端启用 session_asset（OPENCODE_FLAGS=session_asset 或 experimental.session_asset: true）。",
                    style = MiuixTheme.textStyles.footnote2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(12.dp))
                Button(
                    onClick = { model.loadSessionAssets(session.id, force = true) },
                    colors = ButtonDefaults.buttonColors(),
                ) {
                    Text("重试", style = MiuixTheme.textStyles.button)
                }
            }

            assets.isEmpty() -> EmptyState(
                if (filter == "all") "这个会话还没有媒体" else "这个分类下没有内容",
                hint = if (filter == "all") "图片、视频、音频和文档会按时间顺序排在这里" else null,
            )

            else -> {
                if (model.sessionAssetsCanNewer) {
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 2.dp),
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        TextButton(
                            text = "较新",
                            onClick = { model.prevSessionAssetsPage(session.id) },
                            textStyle = MiuixTheme.textStyles.footnote1,
                        )
                    }
                }
                LazyColumn(Modifier.fillMaxSize()) {
                    items(assets, key = { it.id }) { asset ->
                        MediaAssetRow(
                            model = model,
                            asset = asset,
                            sessionID = session.id,
                            baseDir = session.directory,
                            onClick = {
                                com.a2heng.androc.ui.PreviewActivity.startAsset(context, session, asset)
                            },
                        )
                    }
                    item {
                        if (model.sessionAssetsNext != null) {
                            Row(
                                Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                horizontalArrangement = Arrangement.Center,
                            ) {
                                TextButton(
                                    text = if (model.sessionAssetsLoading) "加载中…" else "加载更早",
                                    onClick = {
                                        if (!model.sessionAssetsLoading) model.nextSessionAssetsPage(session.id)
                                    },
                                    textStyle = MiuixTheme.textStyles.footnote1,
                                )
                            }
                        }
                        Spacer(Modifier.height(20.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun MediaAssetRow(
    model: AppModel,
    asset: SessionAsset,
    sessionID: String,
    baseDir: String,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickableNoRipple(onClick)
            .padding(horizontal = 14.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MediaThumb(model, asset, sessionID, baseDir, Modifier.size(52.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                assetTitle(asset),
                style = MiuixTheme.textStyles.body1,
                color = MiuixTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                assetMeta(asset),
                style = MiuixTheme.textStyles.footnote2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Symbol(
            MiuixIcons.Symbol.ChevronForward,
            contentDescription = null,
            modifier = Modifier.size(16.dp),
            tint = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.5f),
        )
    }
}

private val mediaThumbCache: LruCache<String, Bitmap> =
    object : LruCache<String, Bitmap>(12 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int =
            (value.byteCount / 1024).coerceAtLeast(1)
    }

private fun thumbCacheKey(asset: SessionAsset): String =
    asset.blobID?.takeIf { it.isNotBlank() }?.let { "blob:$it" }
        ?: asset.path?.takeIf { it.isNotBlank() }?.let { "path:$it" }
        ?: "id:${asset.id}"

@Composable
private fun MediaThumb(
    model: AppModel,
    asset: SessionAsset,
    sessionID: String,
    baseDir: String,
    modifier: Modifier = Modifier,
) {
    val isImage = asset.type.equals("image", ignoreCase = true) ||
        asset.mime.startsWith("image/")
    val cacheKey = remember(asset.id, asset.blobID, asset.path) { thumbCacheKey(asset) }
    var bitmap by remember(asset.id) {
        mutableStateOf(if (isImage) mediaThumbCache.get(cacheKey) else null)
    }
    LaunchedEffect(asset.id, cacheKey, isImage) {
        if (!isImage || bitmap != null) return@LaunchedEffect
        val bytes = model.sessionAssetBytes(asset, baseDir, sessionID) ?: return@LaunchedEffect
        val decoded = withContext(Dispatchers.Default) { decodeBitmapBytes(bytes, 192) }
        if (decoded != null) {
            mediaThumbCache.put(cacheKey, decoded)
            bitmap = decoded
        }
    }
    Box(
        modifier
            .clip(RoundedCornerShape(10.dp))
            .background(MiuixTheme.colorScheme.secondaryContainer),
        contentAlignment = Alignment.Center,
    ) {
        if (isImage && bitmap != null) {
            Image(
                bitmap = bitmap!!.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Symbol(
                when {
                    asset.type.equals("video", ignoreCase = true) ||
                        asset.mime.startsWith("video/") -> MiuixIcons.Symbol.Video
                    asset.type.equals("audio", ignoreCase = true) ||
                        asset.mime.startsWith("audio/") -> MiuixIcons.Symbol.Music1
                    isImage -> MiuixIcons.Symbol.Image
                    else -> MiuixIcons.Symbol.File
                },
                contentDescription = null,
                tint = MiuixTheme.colorScheme.primary,
                modifier = Modifier.size(22.dp),
            )
        }
    }
}

private fun assetTitle(asset: SessionAsset): String {
    if (asset.name.isNotBlank()) return asset.name
    val textSummary = asset.text
        ?.lineSequence()
        ?.map { it.trim() }
        ?.firstOrNull { it.isNotEmpty() }
        ?.take(48)
    return textSummary
        ?: asset.mime.takeIf { it.isNotBlank() }
        ?: asset.type.takeIf { it.isNotBlank() }
        ?: "会话媒体"
}

private fun assetMeta(asset: SessionAsset): String = buildList {
    typeLabel(asset.type).takeIf { it.isNotBlank() }?.let(::add)
    asset.mime.takeIf { it.isNotBlank() && it != "application/octet-stream" }?.let(::add)
    asset.bytes?.takeIf { it > 0 }?.let { add(formatAssetBytes(it)) }
    asset.durationMs?.takeIf { it > 0 }?.let { add(formatDurationMs(it)) }
    asset.created.takeIf { it > 0 }?.let { add(formatRelative(it)) }
    asset.source.takeIf { it.isNotBlank() }?.let(::add)
}.joinToString(" · ")

private fun typeLabel(type: String): String = when (type.lowercase()) {
    "image" -> "图片"
    "video" -> "视频"
    "audio" -> "音频"
    "document" -> "文档"
    else -> type
}

private fun formatDurationMs(ms: Long): String {
    val total = ms / 1000L
    val m = total / 60
    val s = total % 60
    return if (m > 0) "${m}:${s.toString().padStart(2, '0')}" else "${s}秒"
}

private fun formatAssetBytes(bytes: Long): String = when {
    bytes >= 1024 * 1024 -> String.format(java.util.Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0))
    bytes >= 1024 -> "${bytes / 1024} KB"
    else -> "$bytes B"
}
