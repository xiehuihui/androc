package com.a2heng.androc.ui.ui

import top.yukonga.miuix.kmp.icon.symbol.Back
import top.yukonga.miuix.kmp.icon.symbol.More

import android.content.Context
import android.content.Intent
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.rememberCoroutineScope
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.squircle.squircleSurface
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.AddFolder
import top.yukonga.miuix.kmp.icon.symbol.ChevronForward
import top.yukonga.miuix.kmp.icon.symbol.Close1
import top.yukonga.miuix.kmp.icon.symbol.Delete
import top.yukonga.miuix.kmp.icon.symbol.Document
import top.yukonga.miuix.kmp.icon.symbol.Download
import top.yukonga.miuix.kmp.icon.symbol.Folder
import top.yukonga.miuix.kmp.icon.symbol.Refresh
import top.yukonga.miuix.kmp.symbol.Symbol
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Surface
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.a2heng.androc.ui.data.AppModel
import com.a2heng.androc.ui.data.DownloadItem
import com.a2heng.androc.ui.data.DownloadStartResult
import com.a2heng.androc.ui.data.DownloadStatus
import com.a2heng.androc.ui.data.FsEntry
import com.a2heng.androc.ui.data.normPath

@Composable
fun FilesScreen(
    model: AppModel,
    wide: Boolean = false,
    standalone: Boolean = false,
    startDir: String? = null,
    listWidth: androidx.compose.ui.unit.Dp = 320.dp,
    sessionId: String? = null,
    useRememberedDir: Boolean = true,
) {
    // 从会话进入时：首次默认会话目录，之后默认该会话上次浏览的目录（按会话记忆）；
    // 从文件夹链接进入（useRememberedDir=false）直接打开被点的文件夹并更新记忆。
    LaunchedEffect(Unit) { model.ensureFilesHome() }
    LaunchedEffect(startDir, model.filesHome, sessionId, useRememberedDir) {
        model.ensureDrives()
        val remembered = model.sessionFsDir(sessionId)
        val target = when {
            startDir.isNullOrBlank() -> remembered
            useRememberedDir -> remembered ?: startDir
            else -> startDir
        }
        if (!target.isNullOrBlank()) {
            model.rememberSessionFsDir(sessionId, target)
            model.loadDir(target)
        } else {
            val home = model.filesHome.ifBlank { model.homeDir }
            if (home.isNotBlank()) model.loadDir(home)
            else if (model.fsDir.isBlank()) model.loadDir(null)
        }
    }

    val openDir: (String?) -> Unit = { dir ->
        model.rememberSessionFsDir(sessionId, dir)
        model.loadDir(dir)
    }
    FsListPane(model, onOpenDir = openDir)
}

@Composable
private fun FsListPane(
    model: AppModel,
    onOpenDir: (String?) -> Unit,
) {
    val rootBase = model.fsBase()
    val context = LocalContext.current
    var showDownloads by remember { mutableStateOf(false) }
    var pendingRedownload by remember { mutableStateOf<Pair<String, String>?>(null) }
    var pendingDownloadRemove by remember { mutableStateOf<DownloadItem?>(null) }
    var creatingFolder by remember { mutableStateOf(false) }
    var folderName by remember { mutableStateOf("") }
    // (完整路径, 当前名称)
    var renameTarget by remember { mutableStateOf<Pair<String, String>?>(null) }

    Column(Modifier.fillMaxSize()) {
        val quickDirs = buildList {
            // 只有 Windows 服务端才有「此电脑」。
            val win = model.fsDrives.isNotEmpty() ||
                Regex("^[A-Za-z]:").containsMatchIn(model.homeDir)
            if (win) add("此电脑" to com.a2heng.androc.ui.data.AppModel.DRIVES_PATH)
            // Home 用服务器/本机真正的用户目录；远程 Windows 是 %USERPROFILE%。
            val home = model.filesHome.ifBlank { model.homeDir }.trimEnd('/')
            if (home.isNotBlank()) add("Home" to home)
            model.expandSessionDir(model.current?.directory)?.let { add("当前会话" to it) }
            model.sessions.forEach { s ->
                val dir = model.expandSessionDir(s.directory) ?: return@forEach
                if (none { it.second == dir }) {
                    add(dir.trimEnd('/').substringAfterLast('/').ifBlank { dir } to dir)
                }
            }
        }.distinctBy { it.second }.take(12)
        androidx.compose.foundation.layout.FlowRow(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            quickDirs.forEach { (label, dir) ->
                FsChip(
                    label = label,
                    selected = model.fsDir.trimEnd('/') == dir.trimEnd('/'),
                ) {
                    onOpenDir(dir)
                }
            }
        }

        val up = parentDir(model.fsDir, rootBase)
        // 固定一行：左侧「上一级」、右侧「新建文件夹」；新建文件夹时原地变成输入框 + 创建/取消，
        // 并隐藏「上一级」。所有控件统一使用 Miuix 标准圆角矩形和同一高度，列表不会跳。
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp)
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            if (creatingFolder) {
                FolderNameInput(
                    value = folderName,
                    onValueChange = { folderName = it },
                    modifier = Modifier.weight(1f).height(FilesButtonHeight),
                )
                Spacer(Modifier.width(FilesButtonGap))
                TextButton(
                    text = "创建",
                    onClick = {
                        val name = folderName.trim().trim('/')
                        creatingFolder = false
                        folderName = ""
                        if (name.isNotEmpty()) {
                            model.createFolder(model.fsDir, name) {
                                model.loadDir(model.fsDir)
                            }
                        }
                    },
                    modifier = Modifier.height(FilesButtonHeight),
                    enabled = folderName.isNotBlank(),
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                )
                Spacer(Modifier.width(FilesButtonGap))
                TextButton(
                    text = "取消",
                    onClick = {
                        creatingFolder = false
                        folderName = ""
                    },
                    modifier = Modifier.height(FilesButtonHeight),
                )
            } else {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Button(
                        onClick = { up?.let { onOpenDir(it) } },
                        modifier = Modifier.height(FilesButtonHeight),
                        enabled = up != null,
                        colors = ButtonDefaults.buttonColors(),
                    ) {
                        Symbol(
                            MiuixIcons.Symbol.ChevronForward,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp).rotate(-90f),
                            tint = LocalContentColor.current,
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("上一级", style = MiuixTheme.textStyles.button)
                    }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = { model.updateFilesReverseOrder(!model.filesReverseOrder) },
                        modifier = Modifier.height(FilesButtonHeight),
                        colors = if (model.filesReverseOrder) ButtonDefaults.buttonColorsPrimary()
                        else ButtonDefaults.buttonColors(),
                    ) {
                        Text("逆序", style = MiuixTheme.textStyles.button)
                    }
                }
                Button(
                    onClick = {
                        folderName = ""
                        creatingFolder = true
                    },
                    modifier = Modifier.height(FilesButtonHeight),
                    colors = ButtonDefaults.buttonColors(),
                ) {
                    Symbol(
                        MiuixIcons.Symbol.AddFolder,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = LocalContentColor.current,
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("新建文件夹", style = MiuixTheme.textStyles.button)
                }
            }
        }

        // 路径面包屑单独一行，不再带「文件」标题和「上一级」。
        Row(
            Modifier.fillMaxWidth().heightIn(min = 38.dp).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FsBreadcrumb(
                dir = model.fsDir,
                base = rootBase,
                modifier = Modifier.weight(1f),
            ) {
                onOpenDir(it)
            }
            if (model.fsLoading) {
                Spacer(Modifier.width(6.dp))
                AppSpinner()
            }
            Spacer(Modifier.width(6.dp))
            Box {
                IconButton(
                    onClick = { showDownloads = true },
                    modifier = Modifier.size(36.dp),
                    backgroundColor = MiuixTheme.colorScheme.surfaceContainerHigh,
                    cornerRadius = 18.dp,
                    minHeight = 36.dp,
                    minWidth = 36.dp,
                ) {
                    Symbol(
                        MiuixIcons.Symbol.Download,
                        contentDescription = "最近下载",
                        modifier = Modifier.size(18.dp),
                        tint = MiuixTheme.colorScheme.onSurface,
                    )
                }
                top.yukonga.miuix.kmp.overlay.OverlayListPopup(
                    show = showDownloads,
                    alignment = top.yukonga.miuix.kmp.basic.PopupPositionProvider.Align.TopEnd,
                    onDismissRequest = { showDownloads = false },
                    maxHeight = 320.dp,
                ) {
                    top.yukonga.miuix.kmp.basic.ListPopupColumn {
                        Text(
                            "最近下载",
                            style = MiuixTheme.textStyles.body2,
                            fontWeight = FontWeight.SemiBold,
                            color = MiuixTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 6.dp),
                        )
                        val items = model.downloads
                        if (items.isEmpty()) {
                            Text(
                                "还没有下载",
                                style = MiuixTheme.textStyles.footnote1,
                                color = MiuixTheme.colorScheme.onSurfaceSecondary,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                            )
                        } else {
                            items.forEach { item ->
                                DownloadHistoryRow(
                                    item = item,
                                    onOpen = {
                                        val file = File(item.localPath)
                                        if (!file.isFile) {
                                            Toast.makeText(context, "文件已不存在", Toast.LENGTH_SHORT).show()
                                        } else {
                                            com.a2heng.androc.ui.PreviewActivity.startLocalFile(context, file.absolutePath)
                                        }
                                    },
                                    onRetry = { model.retryDownload(item.id) },
                                    onCancel = { model.cancelDownload(item.id) },
                                    onRemove = { pendingDownloadRemove = item },
                                )
                            }
                        }
                    }
                }
            }
        }

        model.fsError?.let {
            Text(
                it,
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.error,
                modifier = Modifier.padding(horizontal = 14.dp),
            )
        }

        if (model.fsEntries.isEmpty() && !model.fsLoading) {
            EmptyState("目录是空的")
        } else {
            val orderedEntries = if (model.filesReverseOrder) model.fsEntries.asReversed()
            else model.fsEntries
            LazyColumn(Modifier.fillMaxSize()) {
                items(orderedEntries, key = { it.path }) { entry ->
                    val context = LocalContext.current
                    val scope = rememberCoroutineScope()
                    FsRow(
                        entry = entry,
                        onClick = {
                            val full = fullPath(model.fsDir.ifBlank { rootBase }, entry.path)
                            if (entry.isDir) onOpenDir(full)
                            else com.a2heng.androc.ui.PreviewActivity.startFile(context, full)
                        },
                        onLongClick = {
                            val full = fullPath(model.fsDir.ifBlank { rootBase }, entry.path)
                            scope.launch { shareEntry(context, model, full, entry.path, entry.isDir) }
                        },
                        onDownload = if (entry.isDir) null else {
                            {
                                val full = fullPath(model.fsDir.ifBlank { rootBase }, entry.path)
                                val name = entry.path.trimEnd('/').substringAfterLast('/')
                                when (val result = model.startDownload(full, name = name)) {
                                    is DownloadStartResult.Started ->
                                        Toast.makeText(context, "已开始下载：$name", Toast.LENGTH_SHORT).show()
                                    is DownloadStartResult.AlreadyDownloading ->
                                        Toast.makeText(context, "正在下载中，请查看最近下载", Toast.LENGTH_SHORT).show()
                                    is DownloadStartResult.NeedsOverwrite ->
                                        pendingRedownload = full to name
                                    null ->
                                        Toast.makeText(context, "尚未连接服务器", Toast.LENGTH_SHORT).show()
                                }
                            }
                        },
                        onRename = {
                            val full = fullPath(model.fsDir.ifBlank { rootBase }, entry.path)
                            renameTarget = full to entry.path.trimEnd('/').substringAfterLast('/')
                        },
                    )
                }
                item { Spacer(Modifier.height(20.dp)) }
            }
        }
    }

    renameTarget?.let { target ->
        val (full, currentName) = target
        var newName by remember(full) { mutableStateOf(currentName) }
        AppDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("重命名", style = MiuixTheme.textStyles.title3) },
            text = {
                val nameState = androidx.compose.foundation.text.input.rememberTextFieldState(newName)
                var nameLast by remember { mutableStateOf(newName) }
                LaunchedEffect(newName) {
                    if (newName != nameLast && nameState.text.toString() != newName) {
                        nameState.setTextAndPlaceCursorAtEnd(newName)
                    }
                }
                LaunchedEffect(nameState) {
                    snapshotFlow { nameState.text.toString() }.collect { text ->
                        if (text != newName) {
                            nameLast = text
                            newName = text
                        }
                    }
                }
                top.yukonga.miuix.kmp.basic.TextField(
                    state = nameState,
                    modifier = Modifier.fillMaxWidth(),
                    label = "名称",
                    useLabelAsPlaceholder = true,
                    lineLimits = androidx.compose.foundation.text.input.TextFieldLineLimits.SingleLine,
                )
            },
            confirmButton = {
                top.yukonga.miuix.kmp.basic.Button(
                    onClick = {
                    val name = newName.trim()
                    renameTarget = null
                    model.renamePath(full, name) { model.loadDir(model.fsDir) }
                    },
                    modifier = Modifier,
                    enabled = newName.isNotBlank() && newName.trim() != currentName,
                    colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.buttonColorsPrimary(),
                ) {
                    top.yukonga.miuix.kmp.basic.Text(
                        text = "重命名",
                        style = top.yukonga.miuix.kmp.theme.MiuixTheme.textStyles.button,
                    )
                }
            },
            dismissButton = {
                top.yukonga.miuix.kmp.basic.Button(
                    onClick = { renameTarget = null },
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

    pendingDownloadRemove?.let { item ->
        DownloadDeleteDialog(
            item = item,
            onDismiss = { pendingDownloadRemove = null },
            onConfirmDelete = {
                pendingDownloadRemove = null
                model.removeDownload(item.id, deleteFile = true)
            },
        )
    }

    pendingRedownload?.let { (full, name) ->
        AppDialog(
            onDismissRequest = { pendingRedownload = null },
            title = { Text("重新下载？", style = MiuixTheme.textStyles.title3) },
            text = {
                Text(
                    "「$name」已经下载过。如果服务器文件发生了变化，可以重新下载并覆盖本地文件。",
                    style = MiuixTheme.textStyles.body1,
                    color = MiuixTheme.colorScheme.onSurfaceSecondary,
                )
            },
            confirmButton = {
                top.yukonga.miuix.kmp.basic.Button(
                    onClick = {
                        pendingRedownload = null
                        when (model.startDownload(full, name = name, replace = true)) {
                            is DownloadStartResult.Started ->
                                Toast.makeText(context, "开始重新下载：$name", Toast.LENGTH_SHORT).show()
                            is DownloadStartResult.AlreadyDownloading ->
                                Toast.makeText(context, "正在下载中，请查看最近下载", Toast.LENGTH_SHORT).show()
                            is DownloadStartResult.NeedsOverwrite, null -> Unit
                        }
                    },
                    enabled = true,
                    colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.buttonColorsPrimary(),
                ) {
                    Text("重新下载", style = MiuixTheme.textStyles.button)
                }
            },
            dismissButton = {
                top.yukonga.miuix.kmp.basic.Button(
                    onClick = { pendingRedownload = null },
                    enabled = true,
                    colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.buttonColors(),
                ) {
                    Text("取消", style = MiuixTheme.textStyles.button)
                }
            },
        )
    }

}

/** 把路径拆成可点击的面包屑：[显示名 to 绝对路径]，最后一段是当前目录。 */
private fun breadcrumbOf(dirRaw: String, baseRaw: String): List<Pair<String, String>> {
    val base = normPath(baseRaw).trimEnd('/')
    val dir = normPath(dirRaw).trimEnd('/').ifBlank { base }
    val out = mutableListOf<Pair<String, String>>()
    if (base.isNotBlank() && base != "/" && (dir == base || dir.startsWith("$base/"))) {
        out += "~" to base
        var cur = base
        dir.removePrefix(base).trim('/').split('/').filter { it.isNotBlank() }.forEach { name ->
            cur = "$cur/$name"
            out += name to cur
        }
        return out
    }
    if (Regex("^[A-Za-z]:").containsMatchIn(dir)) {
        val drive = dir.take(2)
        out += drive to "$drive/"
        var cur = drive
        dir.drop(2).trim('/').split('/').filter { it.isNotBlank() }.forEach { name ->
            cur = "$cur/$name"
            out += name to cur
        }
        return out
    }
    out += "/" to "/"
    var cur = ""
    dir.trim('/').split('/').filter { it.isNotBlank() }.forEach { name ->
        cur = "$cur/$name"
        out += name to cur
    }
    return out
}

@Composable
private fun FsBreadcrumb(
    dir: String,
    base: String,
    modifier: Modifier = Modifier,
    onJump: (String) -> Unit,
) {
    val segments = remember(dir, base) { breadcrumbOf(dir, base) }
    // 官方 Miuix 面包屑：胶囊项 + 箭头分隔，超宽时自己横向滚动
    top.yukonga.miuix.kmp.basic.BreadcrumbBar(
        items = segments.map { (label, path) ->
            top.yukonga.miuix.kmp.basic.BreadcrumbItem(path = path, text = label)
        },
        onItemClick = { index -> segments.getOrNull(index)?.let { onJump(it.second) } },
        modifier = modifier,
        highlightIndex = segments.lastIndex,
    )
}

private fun fullPath(root: String, relative: String): String = FsNav.join(root, relative)

private fun isUnder(base: String, path: String): Boolean {
    val b = normPath(base).trimEnd('/')
    val p = normPath(path).trimEnd('/')
    if (b.isEmpty()) return true
    return p == b || p.startsWith("$b/")
}

private fun sameRoot(a: String, b: String): Boolean? {
    val ra = Regex("^[A-Za-z]:").find(a)?.value?.lowercase()
    val rb = Regex("^[A-Za-z]:").find(b)?.value?.lowercase()
    if (ra != null || rb != null) return ra == rb
    return true
}

/** 已经是根（"/" 或 Windows 的 "D:/"）就没有上一级。 */
private fun isRootPath(p: String): Boolean =
    p.isEmpty() || p == "/" || Regex("^[A-Za-z]:$").matches(p)

/** 上一级；规则集中在 FsNav。 */
private fun parentDir(current: String, base: String): String? = FsNav.up(current, base)

/** Ruta visible: relativa a HOME; la propia raiz se muestra como "~". */
private fun pathLabel(base: String, dir: String): String {
    val b = normPath(base).trimEnd('/')
    val d = normPath(dir).trimEnd('/')
    return when {
        d.isBlank() -> "~"
        b.isNotEmpty() && d == b -> "~"
        b.isNotEmpty() && b != "/" && d.startsWith("$b/") -> "~" + d.removePrefix(b)
        else -> d
    }
}


private val FilesButtonHeight = 48.dp
private val FilesButtonGap = 12.dp

@Composable
private fun FsChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .squircleSurface(
                color = if (selected) MiuixTheme.colorScheme.primary.copy(alpha = 0.22f)
                else AndrocColor.RowCard,
                cornerRadius = 16.dp,
            )
            .clickableNoRipple(onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = MiuixTheme.textStyles.footnote2.copy(
                fontSize = AndrocTextSize.DetailMeta,
                lineHeight = AndrocTextSize.MetaLineHeight,
            ),
            color = if (selected) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurfaceSecondary,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
        )
    }
}

private fun zipDir(src: File, dest: File) {
    ZipOutputStream(BufferedOutputStream(FileOutputStream(dest))).use { zos ->
        src.walkTopDown().forEach { f ->
            if (f == src) return@forEach
            val rel = f.relativeTo(src).path.replace('\\', '/')
            if (rel.isBlank()) return@forEach
            val name = if (f.isDirectory) "$rel/" else rel
            zos.putNextEntry(ZipEntry(name))
            if (f.isFile) f.inputStream().use { it.copyTo(zos) }
            zos.closeEntry()
        }
    }
}

private suspend fun shareEntry(
    context: Context,
    model: AppModel,
    path: String,
    relativePath: String,
    isDir: Boolean,
) {
    val name = relativePath.trimEnd('/').substringAfterLast('/')
        .ifBlank { path.substringAfterLast('/').ifBlank { "file" } }
    if (isDir) {
        val dirFile = File(path)
        if (!dirFile.isDirectory) {
            withContext(Dispatchers.Main) {
                Toast.makeText(context, "网络文件夹暂不支持直接分享", Toast.LENGTH_SHORT).show()
            }
            return
        }
        withContext(Dispatchers.Main) {
            Toast.makeText(context, "正在打包文件夹…", Toast.LENGTH_SHORT).show()
        }
        val zip = withContext(Dispatchers.IO) {
            val dir = File(context.cacheDir, "share").apply { mkdirs() }
            val safe = dirFile.name.ifBlank { "folder" }.replace(Regex("[^A-Za-z0-9._-]"), "_")
            File(dir, "$safe-${System.currentTimeMillis()}.zip").also { zipFile ->
                zipDir(dirFile, zipFile)
            }
        }
        withContext(Dispatchers.Main) {
            shareFile(context, zip, "application/zip", "分享")
        }
        return
    }
    val local = File(path).takeIf { it.isFile }
        ?: model.downloadFileForShare(path, name)
    if (local == null) {
        withContext(Dispatchers.Main) {
            Toast.makeText(context, "分享失败：无法下载文件", Toast.LENGTH_SHORT).show()
        }
        return
    }
    val mime = MimeTypeMap.getSingleton()
        .getMimeTypeFromExtension(local.extension.lowercase())
        ?: "*/*"
    withContext(Dispatchers.Main) {
        shareFile(context, local, mime, "分享")
    }
}

@Composable
private fun DownloadHistoryRow(
    item: DownloadItem,
    onOpen: () -> Unit,
    onRetry: () -> Unit,
    onCancel: () -> Unit,
    onRemove: () -> Unit,
) {
    val canRetry = item.sourcePath.isNotBlank() || item.blobID.isNotBlank()
    val statusColor = when (item.status) {
        DownloadStatus.Failed -> MiuixTheme.colorScheme.error
        DownloadStatus.Done -> MiuixTheme.colorScheme.onSurfaceSecondary
        DownloadStatus.Downloading -> MiuixTheme.colorScheme.primary
    }
    val summary = when (item.status) {
        DownloadStatus.Downloading -> {
            val percent = "${(item.progress.coerceIn(0f, 1f) * 100).toInt()}%"
            if (item.totalBytes > 0) {
                "下载中 $percent · ${formatDownloadSize(item.downloadedBytes)} / ${formatDownloadSize(item.totalBytes)}"
            } else {
                "下载中 $percent · ${formatDownloadSize(item.downloadedBytes)}"
            }
        }
        DownloadStatus.Done -> listOfNotNull(
            "已完成",
            formatDownloadSize(item.downloadedBytes),
            item.createdAt.takeIf { it > 0L }?.let { formatFsTime(it) },
            "点按打开",
        ).joinToString(" · ")
        DownloadStatus.Failed -> buildString {
            append("下载失败")
            if (item.error.isNotBlank()) append(" · ").append(item.error)
            if (canRetry) append(" · 点按重试")
        }
    }
    val rowClick = when {
        item.status == DownloadStatus.Done -> onOpen
        item.status == DownloadStatus.Failed && canRetry -> onRetry
        else -> null
    }
        Row(
            Modifier.fillMaxWidth().then(rowClick?.let { Modifier.clickableNoRipple(it) } ?: Modifier)
                .padding(start = 16.dp, end = 10.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    item.name,
                    style = MiuixTheme.textStyles.body1,
                    fontWeight = FontWeight.Medium,
                    color = MiuixTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    summary,
                    style = MiuixTheme.textStyles.footnote1,
                    color = statusColor,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (item.status == DownloadStatus.Downloading) {
                    top.yukonga.miuix.kmp.basic.LinearProgressIndicator(
                        progress = item.progress.coerceIn(0f, 1f),
                        modifier = Modifier.fillMaxWidth(),
                        height = 4.dp,
                        colors = top.yukonga.miuix.kmp.basic.ProgressIndicatorDefaults.progressIndicatorColors(
                            foregroundColor = MiuixTheme.colorScheme.primary,
                            backgroundColor = MiuixTheme.colorScheme.surfaceContainerHigh,
                        ),
                    )
                }
            }
            Spacer(Modifier.width(6.dp))
            when (item.status) {
                DownloadStatus.Downloading -> DownloadRowIcon(
                    icon = MiuixIcons.Symbol.Close1,
                    description = "取消下载",
                    onClick = onCancel,
                )
                DownloadStatus.Failed -> {
                    if (canRetry) {
                        DownloadRowIcon(
                            icon = MiuixIcons.Symbol.Refresh,
                            description = "重试下载",
                            onClick = onRetry,
                        )
                        Spacer(Modifier.width(3.dp))
                    }
                    DownloadRowIcon(
                        icon = MiuixIcons.Symbol.Delete,
                        description = "删除下载",
                        onClick = onRemove,
                    )
                }
                DownloadStatus.Done -> DownloadRowIcon(
                    icon = MiuixIcons.Symbol.Delete,
                    description = "删除下载",
                    onClick = onRemove,
                )
            }
        }
}

/**
 * 下载列表里的删除确认：用独立 Dialog 窗口，保证盖在下载列表弹层之上。
 * 两行操作：上面红色删除记录及文件，下面取消。
 */
@Composable
private fun DownloadDeleteDialog(
    item: DownloadItem,
    onDismiss: () -> Unit,
    onConfirmDelete: () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.38f))
                .clickableNoRipple(onDismiss)
                .padding(horizontal = 24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clickableNoRipple { }
                    .squircleSurface(
                        color = MiuixTheme.colorScheme.surfaceContainerHighest,
                        cornerRadius = 24.dp,
                    )
                    .padding(horizontal = 18.dp, vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    "删除下载",
                    style = MiuixTheme.textStyles.title3,
                    color = MiuixTheme.colorScheme.onSurface,
                )
                Text(
                    "确定要删除「${item.name}」的下载记录并删除本地文件吗？",
                    style = MiuixTheme.textStyles.body1,
                    color = MiuixTheme.colorScheme.onSurfaceSecondary,
                )
                Spacer(Modifier.height(2.dp))
                top.yukonga.miuix.kmp.basic.Button(
                    onClick = onConfirmDelete,
                    modifier = Modifier.fillMaxWidth().height(44.dp),
                    colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.buttonColors(
                        contentColor = MiuixTheme.colorScheme.error,
                    ),
                ) {
                    Text(
                        "删除下载记录并删除文件",
                        style = MiuixTheme.textStyles.button,
                        color = MiuixTheme.colorScheme.error,
                    )
                }
                top.yukonga.miuix.kmp.basic.Button(
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth().height(44.dp),
                    colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.buttonColors(),
                ) {
                    Text("取消", style = MiuixTheme.textStyles.button)
                }
            }
        }
    }
}

@Composable
private fun DownloadRowIcon(
    icon: top.yukonga.miuix.kmp.symbol.VariableSymbol,
    description: String,
    onClick: () -> Unit,
) {
    IconButton(
        onClick = onClick,
        modifier = Modifier.size(32.dp),
        backgroundColor = MiuixTheme.colorScheme.surfaceContainerHigh,
        cornerRadius = 16.dp,
        minHeight = 32.dp,
        minWidth = 32.dp,
    ) {
        Symbol(
            icon,
            contentDescription = description,
            modifier = Modifier.size(17.dp),
            tint = MiuixTheme.colorScheme.onSurfaceSecondary,
        )
    }
}

private fun formatDownloadSize(bytes: Long): String = when {
    bytes < 0 -> ""
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "${bytes / 1024} KB"
    else -> String.format(java.util.Locale.getDefault(), "%.1f MB", bytes / 1024.0 / 1024.0)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FsRow(
    entry: FsEntry,
    onClick: () -> Unit,
    onLongClick: () -> Unit = {},
    onDownload: (() -> Unit)? = null,
    onRename: () -> Unit = {},
) {
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 3.dp)
            .squircleSurface(
                color = AndrocColor.RowCard,
                cornerRadius = 16.dp,
            )
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FileTypeIcon(
            path = entry.path,
            isDir = entry.isDir,
            size = 32.dp,
        )
        Spacer(Modifier.size(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                entry.path.trimEnd('/').substringAfterLast('/'),
                style = MiuixTheme.textStyles.body1,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                fsEntryInfo(entry).ifBlank { "\u00A0" },
                style = MiuixTheme.textStyles.footnote1,
                color = if (entry.isDir) MiuixTheme.colorScheme.onSurfaceSecondary
                else MiuixTheme.colorScheme.onSurfaceSecondary,
                maxLines = 1,
                minLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box {
            IconButton(
                onClick = { menu = true },
                modifier = Modifier.size(30.dp),
                backgroundColor = MiuixTheme.colorScheme.surfaceContainerHigh,
                cornerRadius = 16.dp,
                minHeight = 30.dp,
                minWidth = 30.dp,
            ) {
                top.yukonga.miuix.kmp.symbol.Symbol(
                    MiuixIcons.Symbol.More,
                    contentDescription = "更多",
                    modifier = Modifier.size(18.dp),
                    tint = MiuixTheme.colorScheme.onSurfaceSecondary,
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
                    buildList {
                        if (onDownload != null) add("download" to "下载")
                        add("rename" to "重命名")
                        add("share" to "分享")
                    }.forEach { (value, label) ->
                        CompactMenuRow(
                            label = label,
                            onClick = {
                                menu = false
                                when (value) {
                                    "download" -> onDownload?.invoke()
                                    "rename" -> onRename()
                                    "share" -> onLongClick()
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}
