package com.a2heng.androc.ui.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.ChevronForward
import top.yukonga.miuix.kmp.icon.symbol.Document
import top.yukonga.miuix.kmp.icon.symbol.Folder
import androidx.compose.foundation.shape.RoundedCornerShape
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.symbol.Symbol
import top.yukonga.miuix.kmp.basic.Surface
import top.yukonga.miuix.kmp.basic.Text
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.a2heng.androc.ui.data.AppModel
import com.a2heng.androc.ui.data.FsEntry
import com.a2heng.androc.ui.data.isAbsolutePath
import com.a2heng.androc.ui.data.joinPath
import com.a2heng.androc.ui.data.normPath

/**
 * 从工作目录里选一个文件，插入 `@相对路径` 引用（opencode 的 mention 写法）。
 * 全屏子页（PickerPage），不是弹窗；目录优先，文件点了就插入。
 */
@Composable
private fun QuickDir(text: String, onClick: () -> Unit) {
    Surface(
        color = MiuixTheme.colorScheme.secondaryContainer,
        contentColor = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        shape = RoundedCornerShape(50),
        modifier = Modifier.clickableNoRipple(onClick),
    ) {
        Text(
            text,
            style = MiuixTheme.textStyles.footnote2,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
        )
    }
}

@Composable
fun FileMentionPage(
    model: AppModel,
    startDir: String,
    onDismiss: () -> Unit,
    onPick: (absolutePath: String) -> Unit,
) {
    var path by remember { mutableStateOf(startDir) }
    var root by remember { mutableStateOf("") }
    var entries by remember { mutableStateOf<List<FsEntry>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }

    LaunchedEffect(path, reload) {
        loading = true
        error = null
        try {
            val (r, list) = model.browseDirs(path.ifBlank { null })
            root = r
            if (path.isBlank()) path = r
            val listed = list.filter { !it.name.startsWith(".") }
                .sortedWith(compareByDescending<FsEntry> { it.isDir }.thenBy { it.name.lowercase() })
            entries = listed
            // 文件名先出来，再补体积和修改时间
            entries = model.fillFsStats(listed, r)
        } catch (e: Exception) {
            error = e.message
        } finally {
            loading = false
        }
    }

    PickerPage(title = "插入文件引用", onBack = onDismiss) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(
                onClick = {
                    val r = normPath(root).trimEnd('/')
                    var cur = normPath(path).trimEnd('/')
                    if (cur.isNotEmpty() && !isAbsolutePath(cur)) {
                        cur = if (r.isNotEmpty()) joinPath(r, cur) else "/" + cur.trimStart('/')
                        cur = cur.trimEnd('/')
                    }
                    val rawParent = cur.substringBeforeLast('/', "")
                    val parent = when {
                        rawParent.isEmpty() -> "/"
                        Regex("^[A-Za-z]:$").matches(rawParent) -> "$rawParent/"
                        else -> rawParent
                    }
                    val atRoot = cur.isEmpty() || cur == r ||
                        cur == "/" || Regex("^[A-Za-z]:$").matches(cur)
                    if (!atRoot && parent.length >= r.length) {
                        path = parent
                    }
                },
                enabled = path.trimEnd('/').isNotEmpty() && path.trimEnd('/') != root.trimEnd('/'),
            ) {
                Symbol(
                    MiuixIcons.Symbol.ChevronForward,
                    contentDescription = "上一级",
                    modifier = Modifier.size(20.dp).rotate(-90f),
                )
            }
            Text(
                path,
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val fileDir = model.fsDir.ifBlank { model.homeDir }
            QuickDir("工作目录") { path = startDir }
            QuickDir("文件浏览") { path = fileDir }
            QuickDir("Home") { path = model.homeDir }
        }
        HorizontalDivider()
        when {
            loading -> Box(
                Modifier.fillMaxWidth().weight(1f),
                contentAlignment = Alignment.Center,
            ) {
                AppSpinner()
            }
            error != null -> Text(
                error ?: "",
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.error,
                modifier = Modifier.padding(12.dp),
            )
            entries.isEmpty() -> EmptyState("目录是空的")
            else -> LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
                items(entries, key = { it.path }) { entry ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickableNoRipple {
                                val full = fullPath(root, entry.path)
                                if (entry.isDir) {
                                    path = full
                                } else {
                                    onPick(full)
                                    onDismiss()
                                }
                            }
                            .padding(vertical = 8.dp, horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Symbol(
                            if (entry.isDir) MiuixIcons.Symbol.Folder else MiuixIcons.Symbol.Document,
                            contentDescription = null,
                            modifier = Modifier.size(19.dp),
                            tint = if (entry.isDir) MiuixTheme.colorScheme.secondary
                            else MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                entry.name,
                                style = MiuixTheme.textStyles.body1,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                fsEntryInfo(entry).ifBlank { "\u00A0" },
                                style = MiuixTheme.textStyles.footnote1,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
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

private fun fullPath(root: String, relative: String): String = joinPath(root, relative)
