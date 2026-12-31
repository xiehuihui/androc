package com.a2heng.androc.ui.ui

import top.yukonga.miuix.kmp.basic.Text

import top.yukonga.miuix.kmp.theme.MiuixTheme

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.ChevronForward
import top.yukonga.miuix.kmp.icon.symbol.Folder
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.symbol.Symbol
import top.yukonga.miuix.kmp.basic.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.a2heng.androc.ui.data.AppModel
import com.a2heng.androc.ui.data.joinPath
import com.a2heng.androc.ui.data.normPath
import com.a2heng.androc.ui.data.FsEntry

/**
 * 新建会话时选择（或新建）一个文件夹。
 *
 * 目录来自 /api/fs/list：entry.path 是相对**当前 location** 的，所以拼绝对
 * 路径时要用当前 path（不是固定的根）。
 *
 * `HOME` 和 `项目区` 指向我们自己的规范位置：
 * - `HOME`  = 服务端 HOME（GET /api/location）；
 * - `项目区` = HOME/workspace。真正的 Android 根目录既不能当项目，
 *   还会让整个选择器卡住，所以不在这里暴露。
 *
 * 根节点固定为真实 `/`，不随服务端返回的 location 变化；两个胶囊负责跳到
 * 规范位置，「上一级」不会被重置。
 */
@Composable
fun NewSessionDialog(
    model: AppModel,
    onDismiss: () -> Unit,
    onCreate: (String?) -> Unit,
    onCreateScratch: (() -> Unit)? = null,
) {
    LaunchedEffect(Unit) { model.loadFeatureFlags() }
    val canScratch = onCreateScratch != null && model.featureFlags["no_project"] == true
    val home = model.homeDir.trimEnd('/')
    val initial = model.expandSessionDir(model.current?.directory)
        ?: model.expandSessionDir(model.sessions.firstOrNull()?.directory)
        ?: home
    var path by remember { mutableStateOf(initial) }
    var dirs by remember { mutableStateOf<List<FsEntry>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }

    var creatingFolder by remember { mutableStateOf(false) }
    var folderName by remember { mutableStateOf("") }

    LaunchedEffect(path, reload) {
        val requested = path
        loading = true
        error = null
        try {
            val (location, list) = model.browseDirs(requested.ifBlank { null })
            // 快速点按/切目录时，旧请求可能晚到：只认最后一次。
            if (path != requested) return@LaunchedEffect
            if (path.isBlank()) path = home.ifBlank { location }
            dirs = list.filter { it.isDir && !it.name.startsWith(".") }
                .sortedBy { it.name.lowercase() }
        } catch (e: Exception) {
            if (path == requested) {
                error = e.message
                dirs = emptyList()
            }
        } finally {
            if (path == requested) loading = false
        }
    }

    // 根固定为真根：只靠服务端返回的 location 当根会让「上一级」点一下就被
    // 重置。`~` / `/` 胶囊负责跳到规范位置，向上仍可自由走到任意祖先。
    val baseRoot = "/"
    val upTarget = sessionParentDir(path, baseRoot)
    val screenH = LocalConfiguration.current.screenHeightDp.dp
    // 横竖屏同一套上下结构；横屏可用高度只有竖屏的一半左右，列表按屏幕收缩、
    // 目录行行距压紧。按钮和「新建文件夹」合并到同一行，省出一整行高度。
    val landscape = screenH < 500.dp
    val listHeight = if (landscape) {
        (screenH * 0.38f).coerceIn(110.dp, 220.dp)
    } else {
        360.dp
    }
    val recents = remember(model.sessions, home) {
        model.sessions.mapNotNull { model.expandSessionDir(it.directory) }
            .filter { it.isNotBlank() }
            .distinct()
            .take(6)
    }

    val openDir: (FsEntry) -> Unit = { entry ->
        path = fullPath(path.ifBlank { baseRoot }, entry.path)
    }
    val startCreate = {
        creatingFolder = true
        folderName = ""
    }
    val cancelCreate = {
        creatingFolder = false
        folderName = ""
    }
    val createFolder = {
        val name = folderName.trim()
        val parent = path.ifBlank { baseRoot }
        model.createFolder(parent, name) {
            path = fullPath(parent, name)
            folderName = ""
            creatingFolder = false
            reload++
        }
    }

    AppDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                top.yukonga.miuix.kmp.basic.IconButton(
                    onClick = { upTarget?.let { path = it } },
                    backgroundColor = MiuixTheme.colorScheme.primary.copy(alpha = 0.10f),
                    cornerRadius = 10.dp,
                    minHeight = 36.dp,
                    minWidth = 36.dp,
                ) {
                    top.yukonga.miuix.kmp.symbol.Symbol(
                        MiuixIcons.Symbol.ChevronForward,
                        contentDescription = "上一级",
                        modifier = Modifier.size(18.dp).rotate(-90f),
                        tint = if (upTarget != null) MiuixTheme.colorScheme.onSurface
                        else MiuixTheme.colorScheme.onSurfaceSecondary.copy(alpha = 0.4f),
                    )
                }
                Spacer(Modifier.width(8.dp))
                Text("新建会话", style = MiuixTheme.textStyles.title3)
                Spacer(Modifier.weight(1f))
                Text(
                    sessionPathLabel(path, home),
                    style = MiuixTheme.textStyles.footnote2,
                    color = MiuixTheme.colorScheme.onSurfaceSecondary,
                    maxLines = 1,
                )
            }
        },
        text = {
            Column(Modifier.fillMaxWidth()) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(vertical = if (landscape) 0.dp else 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (canScratch) {
                        SessionChip("临时（无项目）", false) { onCreateScratch?.invoke() }
                    }
                    SessionChip("HOME", path.trimEnd('/') == home) {
                        if (home.isNotBlank()) path = home
                    }
                    recents.forEach { dir ->
                        SessionChip(
                            shortDir(dir, model.homeDir),
                            path.trimEnd('/') == dir.trimEnd('/'),
                        ) { path = dir }
                    }
                }
                top.yukonga.miuix.kmp.basic.HorizontalDivider()
                // 列表高度固定，新建文件夹和底部按钮合并到同一行。
                FolderListPane(
                    loading = loading,
                    error = error,
                    dirs = dirs,
                    onOpen = openDir,
                    compact = landscape,
                    modifier = Modifier.fillMaxWidth().height(listHeight),
                )
            }
        },
        confirmButton = {
            NewSessionBottomRow(
                creatingFolder = creatingFolder,
                folderName = folderName,
                onFolderNameChange = { folderName = it },
                onStartCreate = startCreate,
                onCancelCreate = cancelCreate,
                onCreateFolder = createFolder,
                onCreateSession = { onCreate(model.expandSessionDir(path)) },
                canCreateSession = path.isNotBlank(),
            )
        },
        dismissButton = null,
    )
}

/** 目录列表：横竖屏共用，高度由外层决定。 */
@Composable
private fun FolderListPane(
    loading: Boolean,
    error: String?,
    dirs: List<FsEntry>,
    onOpen: (FsEntry) -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    Box(modifier) {
        when {
            loading -> Box(
                Modifier.fillMaxWidth().fillMaxHeight(),
                contentAlignment = Alignment.Center,
            ) { AppSpinner() }
            error != null -> Text(
                error,
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.error,
                modifier = Modifier.padding(12.dp),
            )
            dirs.isEmpty() -> EmptyState("这个目录下没有子文件夹")
            else -> LazyColumn {
                items(dirs, key = { it.path }) { entry ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickableNoRipple { onOpen(entry) }
                            .padding(
                                vertical = if (compact) 4.dp else 8.dp,
                                horizontal = 4.dp,
                            ),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Symbol(
                            MiuixIcons.Symbol.Folder,
                            contentDescription = null,
                            modifier = Modifier.size(19.dp),
                            tint = MiuixTheme.colorScheme.primary,
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                entry.name,
                                style = MiuixTheme.textStyles.footnote1,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                fsEntryInfo(entry).ifBlank { "\u00A0" },
                                style = MiuixTheme.textStyles.footnote1,
                                color = MiuixTheme.colorScheme.onSurfaceSecondary,
                                maxLines = 1,
                                minLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * 底部操作行：平时左边「新建文件夹」，右边「新建会话」；
 * 创建文件夹时整行变成 输入框 + 创建 / 取消，卡片高度全程不变。
 *
 * 按钮用紧凑内边距：窄屏（竖屏手机）一行也放得下，文字不会被挤没。
 */
@Composable
private fun NewSessionBottomRow(
    creatingFolder: Boolean,
    folderName: String,
    onFolderNameChange: (String) -> Unit,
    onStartCreate: () -> Unit,
    onCancelCreate: () -> Unit,
    onCreateFolder: () -> Unit,
    onCreateSession: () -> Unit,
    canCreateSession: Boolean,
) {
    val compactMargin = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
    if (creatingFolder) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FolderNameInput(
                value = folderName,
                onValueChange = onFolderNameChange,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(6.dp))
            top.yukonga.miuix.kmp.basic.Button(
                onClick = onCreateFolder,
                minWidth = 0.dp,
                insideMargin = compactMargin,
                enabled = folderName.isNotBlank(),
                colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.buttonColorsPrimary(),
            ) {
                top.yukonga.miuix.kmp.basic.Text(
                    text = "创建",
                    style = top.yukonga.miuix.kmp.theme.MiuixTheme.textStyles.button,
                )
            }
            Spacer(Modifier.width(6.dp))
            top.yukonga.miuix.kmp.basic.Button(
                onClick = onCancelCreate,
                minWidth = 0.dp,
                insideMargin = compactMargin,
                colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.buttonColors(),
            ) {
                top.yukonga.miuix.kmp.basic.Text(
                    text = "取消",
                    style = top.yukonga.miuix.kmp.theme.MiuixTheme.textStyles.button,
                )
            }
        }
    } else {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            // 窄屏只留操作，提示让位给按钮文字。
            val showHint = maxWidth >= 400.dp
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                top.yukonga.miuix.kmp.basic.TextButton(
                    text = "新建文件夹",
                    onClick = onStartCreate,
                    minWidth = 0.dp,
                    insideMargin = compactMargin,
                    textStyle = top.yukonga.miuix.kmp.theme.MiuixTheme.textStyles.button,
                )
                if (showHint) {
                    Text(
                        "会话将在此目录运行",
                        style = MiuixTheme.textStyles.footnote2,
                        color = MiuixTheme.colorScheme.onSurfaceSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 8.dp),
                    )
                } else {
                    Spacer(Modifier.weight(1f))
                }
                top.yukonga.miuix.kmp.basic.Button(
                    onClick = onCreateSession,
                    minWidth = 0.dp,
                    insideMargin = compactMargin,
                    enabled = canCreateSession,
                    colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.buttonColorsPrimary(),
                ) {
                    top.yukonga.miuix.kmp.basic.Text(
                        text = "新建会话",
                        style = top.yukonga.miuix.kmp.theme.MiuixTheme.textStyles.button,
                    )
                }
            }
        }
    }
}

@Composable
private fun SessionChip(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Surface(
        color = if (selected) MiuixTheme.colorScheme.primary.copy(alpha = 0.14f) else MiuixTheme.colorScheme.surfaceVariant,
        contentColor = if (selected) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurfaceSecondary,
        shape = RoundedCornerShape(8.dp),
        modifier = modifier.clickableNoRipple(onClick),
    ) {
        Text(
            label,
            style = MiuixTheme.textStyles.footnote2,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
        )
    }
}

private fun fullPath(root: String, relative: String): String = joinPath(root, relative)

private fun isUnder(base: String, path: String): Boolean {
    val b = normPath(base).trimEnd('/')
    val p = normPath(path).trimEnd('/')
    if (b.isEmpty()) return true
    return p == b || p.startsWith("$b/")
}

/** 上一级：与文件页共用 FsNav 规则。 */
private fun sessionParentDir(current: String, base: String): String? = FsNav.up(current, base)

private fun sessionPathLabel(path: String, home: String): String {
    val h = home.trimEnd('/')
    val p = path.trimEnd('/')
    return when {
        p.isBlank() -> if (h.isNotBlank()) "~" else "/"
        h.isNotBlank() && p == h -> "~"
        h.isNotBlank() && p.startsWith("$h/") -> "~/" + p.removePrefix("$h/")
        else -> p
    }
}

private fun shortDir(dir: String, home: String): String {
    val h = home.trimEnd('/')
    return when {
        h.isNotEmpty() && dir.trimEnd('/') == h -> "~"
        h.isNotEmpty() && dir.startsWith("$h/") -> dir.removePrefix("$h/").trimEnd('/')
        else -> dir.trimEnd('/').ifBlank { "/" }
    }
}
