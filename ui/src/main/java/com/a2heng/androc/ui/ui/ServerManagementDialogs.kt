package com.a2heng.androc.ui.ui

import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.a2heng.androc.ui.data.AppModel
import com.a2heng.androc.ui.data.bool
import com.a2heng.androc.ui.data.long
import com.a2heng.androc.ui.data.obj
import com.a2heng.androc.ui.data.str
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/* ------------------------------------------------------------------------- */
/* 通用小控件                                                                 */
/* ------------------------------------------------------------------------- */

@Composable
private fun SmallAction(label: String, enabled: Boolean = true, danger: Boolean = false, onClick: () -> Unit) {
    Text(
        label,
        fontSize = 12.sp,
        color = when {
            !enabled -> MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.5f)
            danger -> MiuixTheme.colorScheme.error
            else -> MiuixTheme.colorScheme.primary
        },
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .then(if (enabled) Modifier.clickableNoRipple(onClick) else Modifier)
            .padding(horizontal = 7.dp, vertical = 4.dp),
    )
}

@Composable
private fun DialogLabel(text: String) {
    Text(
        text,
        style = MiuixTheme.textStyles.footnote2,
        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
    )
}

@Composable
private fun DialogInput(
    value: String,
    onChange: (String) -> Unit,
    placeholder: String = "",
    mono: Boolean = false,
) {
    Box(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(MiuixTheme.colorScheme.surface)
            .padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        if (value.isEmpty() && placeholder.isNotEmpty()) {
            Text(
                placeholder,
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.6f),
            )
        }
        BasicTextField(
            value = value,
            onValueChange = onChange,
            textStyle = MiuixTheme.textStyles.footnote1.copy(
                color = MiuixTheme.colorScheme.onSurface,
                fontFamily = if (mono) FontFamily.Monospace else FontFamily.Default,
            ),
            cursorBrush = SolidColor(MiuixTheme.colorScheme.primary),
            maxLines = if (mono) 8 else 3,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun LoadingRow(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        AppSpinner()
        Text(text, style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
    }
}

@Composable
private fun CloseButton(onClick: () -> Unit) {
    top.yukonga.miuix.kmp.basic.Button(
        onClick = onClick,
        colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.buttonColors(),
    ) {
        Text("关闭", style = MiuixTheme.textStyles.button)
    }
}

/* ------------------------------------------------------------------------- */
/* 已保存权限                                                                 */
/* ------------------------------------------------------------------------- */

@Composable
fun SavedPermissionsDialog(model: AppModel, onDismiss: () -> Unit) {
    LaunchedEffect(Unit) { model.loadSavedPermissions() }
    var editing by remember { mutableStateOf<JsonObject?>(null) }
    var editAction by remember { mutableStateOf("") }
    var editResource by remember { mutableStateOf("") }

    if (editing != null) {
        AppDialog(
            onDismissRequest = { editing = null },
            title = { Text("修改已保存权限", style = MiuixTheme.textStyles.title3) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    DialogLabel("动作 action")
                    DialogInput(editAction, { editAction = it })
                    DialogLabel("资源 resource")
                    DialogInput(editResource, { editResource = it })
                }
            },
            confirmButton = {
                top.yukonga.miuix.kmp.basic.Button(
                    onClick = {
                        val id = editing?.str("id") ?: return@Button
                        model.updateSavedPermission(id, editAction, editResource)
                        editing = null
                    },
                    colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.buttonColorsPrimary(),
                ) { Text("保存", style = MiuixTheme.textStyles.button) }
            },
            dismissButton = { CloseButton { editing = null } },
        )
        return
    }

    AppDialog(
        onDismissRequest = onDismiss,
        title = { Text("已保存的权限", style = MiuixTheme.textStyles.title3) },
        text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                model.savedPermissionsError?.let {
                    Text(it, style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.error)
                }
                when {
                    model.savedPermissionsLoading && model.savedPermissions.isEmpty() -> LoadingRow("正在读取…")
                    model.savedPermissions.isEmpty() -> Text(
                        "还没有保存的权限规则（\"总是允许\" 会记录在这里）。",
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                    else -> model.savedPermissions.forEach { item ->
                        val action = item.str("action") ?: ""
                        val resource = item.str("resource") ?: ""
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(MiuixTheme.colorScheme.surface.copy(alpha = 0.65f))
                                .padding(horizontal = 9.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    action.ifBlank { "action" },
                                    style = MiuixTheme.textStyles.footnote1,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    resource.ifBlank { "—" },
                                    style = MiuixTheme.textStyles.footnote2,
                                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            SmallAction("编辑") {
                                editAction = action
                                editResource = resource
                                editing = item
                            }
                            SmallAction("删除", danger = true) {
                                model.removeSavedPermission(item.str("id") ?: return@SmallAction)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { CloseButton(onDismiss) },
    )
}

/* ------------------------------------------------------------------------- */
/* MCP                                                                        */
/* ------------------------------------------------------------------------- */

@Composable
fun McpDialog(model: AppModel, onDismiss: () -> Unit) {
    LaunchedEffect(Unit) { model.loadMcpServers() }
    var adding by remember { mutableStateOf(false) }
    var addName by remember { mutableStateOf("") }
    var addConfig by remember {
        mutableStateOf("""{"type":"remote","url":"https://example.com/mcp"}""")
    }

    if (adding) {
        AppDialog(
            onDismissRequest = { adding = false },
            title = { Text("添加 MCP 服务器", style = MiuixTheme.textStyles.title3) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    DialogLabel("名称")
                    DialogInput(addName, { addName = it }, "my-mcp")
                    DialogLabel("配置 JSON（local 或 remote）")
                    DialogInput(addConfig, { addConfig = it }, mono = true)
                    model.mcpError?.let {
                        Text(it, style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.error)
                    }
                    Text(
                        "local 例：{\"type\":\"local\",\"command\":[\"npx\",\"-y\",\"pkg\"]}",
                        style = MiuixTheme.textStyles.footnote2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
            },
            confirmButton = {
                top.yukonga.miuix.kmp.basic.Button(
                    onClick = {
                        model.addMcpServer(addName, addConfig) {
                            adding = false
                            addName = ""
                        }
                    },
                    enabled = addName.isNotBlank() && addConfig.isNotBlank(),
                    colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.buttonColorsPrimary(),
                ) { Text("添加", style = MiuixTheme.textStyles.button) }
            },
            dismissButton = { CloseButton { adding = false } },
        )
        return
    }

    AppDialog(
        onDismissRequest = onDismiss,
        title = { Text("MCP 服务器", style = MiuixTheme.textStyles.title3) },
        text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "连接状态与运行时管理",
                        style = MiuixTheme.textStyles.footnote2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        modifier = Modifier.weight(1f),
                    )
                    SmallAction("刷新") { model.loadMcpServers() }
                    SmallAction("添加") { adding = true }
                }
                model.mcpError?.let {
                    Text(it, style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.error)
                }
                when {
                    model.mcpLoading && model.mcpServers.isEmpty() -> LoadingRow("正在读取 MCP…")
                    model.mcpServers.isEmpty() -> Text(
                        "还没有配置 MCP 服务器。",
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                    else -> model.mcpServers.forEach { server ->
                        val name = server.str("name") ?: ""
                        val status = server.obj("status")?.str("status") ?: "unknown"
                        val error = server.obj("status")?.str("error")
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(MiuixTheme.colorScheme.surface.copy(alpha = 0.65f))
                                .padding(horizontal = 9.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    server.str("title")?.takeIf { it.isNotBlank() } ?: name,
                                    style = MiuixTheme.textStyles.footnote1,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    buildString {
                                        append(status)
                                        if (!error.isNullOrBlank()) append(" · $error")
                                        if (server.str("integrationID") != null) append(" · ${server.str("integrationID")}")
                                    },
                                    style = MiuixTheme.textStyles.footnote2,
                                    color = if (status == "failed" || status == "needs_auth") MiuixTheme.colorScheme.error
                                    else MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            when (status) {
                                "connected" -> SmallAction("断开") { model.mcpAction(name, "disconnect") }
                                "disabled" -> SmallAction("连接") { model.mcpAction(name, "connect") }
                                else -> SmallAction("连接") { model.mcpAction(name, "connect") }
                            }
                            SmallAction("删除", danger = true) { model.mcpAction(name, "remove") }
                        }
                    }
                }
            }
        },
        confirmButton = { CloseButton(onDismiss) },
    )
}

/* ------------------------------------------------------------------------- */
/* 插件                                                                       */
/* ------------------------------------------------------------------------- */

@Composable
fun PluginsDialog(model: AppModel, onDismiss: () -> Unit) {
    LaunchedEffect(Unit) { model.loadPlugins() }
    val pluginId: (JsonObject) -> String = { p ->
        val source = p.obj("source")
        p.str("id")?.takeIf { it.isNotBlank() }
            ?: source?.str("target")
            ?: source?.str("path")
            ?: source?.str("type")
            ?: "plugin"
    }
    val outdatedIds = model.plugins.filter { p ->
        val source = p.obj("source")
        source?.str("type") == "package" && source.bool("outdated")
    }.mapNotNull { it.obj("source")?.str("target") }

    AppDialog(
        onDismissRequest = onDismiss,
        title = { Text("插件", style = MiuixTheme.textStyles.title3) },
        text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        model.pluginsMessage ?: "共 ${model.plugins.size} 个插件",
                        style = MiuixTheme.textStyles.footnote2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        modifier = Modifier.weight(1f),
                    )
                    SmallAction("刷新", enabled = !model.pluginsLoading) { model.loadPlugins() }
                    SmallAction("检查更新", enabled = !model.pluginsLoading) { model.checkPlugins() }
                    if (outdatedIds.isNotEmpty()) {
                        SmallAction("全部更新", enabled = !model.pluginsLoading) { model.updatePlugins(outdatedIds) }
                    }
                }
                when {
                    model.pluginsLoading && model.plugins.isEmpty() -> LoadingRow("正在读取插件…")
                    model.plugins.isEmpty() -> Text(
                        "服务端没有返回插件。",
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                    else -> model.plugins.forEach { p ->
                        val source = p.obj("source")
                        val state = p.obj("state")
                        val status = state?.str("status") ?: "unknown"
                        val target = source?.str("target") ?: source?.str("path") ?: source?.str("type") ?: ""
                        val version = source?.str("version").orEmpty()
                        val outdated = source?.bool("outdated") == true
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(MiuixTheme.colorScheme.surface.copy(alpha = 0.65f))
                                .padding(horizontal = 9.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    pluginId(p),
                                    style = MiuixTheme.textStyles.footnote1,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    buildString {
                                        append(source?.str("type") ?: "plugin")
                                        if (version.isNotBlank()) append(" $version")
                                        if (target.isNotBlank() && target != source?.str("type")) append(" · $target")
                                        if (status != "active") {
                                            append(" · $status")
                                            state?.str("error")?.let { append(" ($it)") }
                                        }
                                        if (outdated) append(" · 有更新")
                                    },
                                    style = MiuixTheme.textStyles.footnote2,
                                    color = if (status != "active") MiuixTheme.colorScheme.error
                                    else MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (outdated) {
                                val updateTarget = source?.str("target") ?: p.str("id")
                                SmallAction("更新", enabled = !model.pluginsLoading) {
                                    if (!updateTarget.isNullOrBlank()) model.updatePlugins(listOf(updateTarget))
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { CloseButton(onDismiss) },
    )
}

/* ------------------------------------------------------------------------- */
/* 技能                                                                       */
/* ------------------------------------------------------------------------- */

@Composable
fun SkillsDialog(model: AppModel, onDismiss: () -> Unit) {
    LaunchedEffect(Unit) { model.loadSkills() }
    val scope = rememberCoroutineScope()
    var previewTitle by remember { mutableStateOf<String?>(null) }
    var previewText by remember { mutableStateOf<String?>(null) }
    var previewLoading by remember { mutableStateOf(false) }

    if (previewTitle != null) {
        AppDialog(
            onDismissRequest = { previewTitle = null; previewText = null },
            title = { Text(previewTitle ?: "技能", style = MiuixTheme.textStyles.title3) },
            text = {
                if (previewLoading) LoadingRow("正在读取 SKILL.md…")
                else Text(
                    previewText?.takeIf { it.isNotBlank() } ?: "（空）",
                    style = MiuixTheme.textStyles.footnote1,
                    fontFamily = FontFamily.Monospace,
                    color = MiuixTheme.colorScheme.onSurface,
                )
            },
            confirmButton = { CloseButton { previewTitle = null; previewText = null } },
        )
        return
    }

    AppDialog(
        onDismissRequest = onDismiss,
        title = { Text("技能", style = MiuixTheme.textStyles.title3) },
        text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "共 ${model.skills.size} 个技能（点开看 SKILL.md）",
                        style = MiuixTheme.textStyles.footnote2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        modifier = Modifier.weight(1f),
                    )
                    SmallAction("刷新") { model.loadSkills() }
                }
                when {
                    model.skillsLoading && model.skills.isEmpty() -> LoadingRow("正在读取技能…")
                    model.skills.isEmpty() -> Text(
                        "没有已注册的技能。",
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                    else -> model.skills.forEach { skill ->
                        val id = skill.str("id") ?: ""
                        val name = skill.str("name") ?: id
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(MiuixTheme.colorScheme.surface.copy(alpha = 0.65f))
                                .clickableNoRipple {
                                    previewTitle = name
                                    val inline = skill.str("content")
                                    if (!inline.isNullOrBlank()) {
                                        previewText = inline
                                    } else {
                                        previewLoading = true
                                        previewText = ""
                                        scope.launch {
                                            val text = model.loadSkillFile(id, "SKILL.md")
                                            previewText = text ?: "（读取失败）"
                                            previewLoading = false
                                        }
                                    }
                                }
                                .padding(horizontal = 9.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    name,
                                    style = MiuixTheme.textStyles.footnote1,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val desc = skill.str("description").orEmpty()
                                val path = skill.str("path").orEmpty()
                                Text(
                                    desc.ifBlank { path }.ifBlank { id },
                                    style = MiuixTheme.textStyles.footnote2,
                                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (skill.bool("autoinvoke")) {
                                Text(
                                    "自动",
                                    style = MiuixTheme.textStyles.footnote2,
                                    color = MiuixTheme.colorScheme.primary,
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { CloseButton(onDismiss) },
    )
}

/* ------------------------------------------------------------------------- */
/* 后台任务                                                                   */
/* ------------------------------------------------------------------------- */

private fun jobTitle(job: JsonObject): String =
    job.str("title")?.takeIf { it.isNotBlank() }
        ?: job.str("command")?.takeIf { it.isNotBlank() }
        ?: job.str("description")?.takeIf { it.isNotBlank() }
        ?: job.str("path")?.takeIf { it.isNotBlank() }
        ?: job.str("kind")
        ?: "任务"

private fun jobProgressPercent(job: JsonObject): Int? {
    val p = job.obj("progress") ?: return null
    val value = (p["progress"] as? JsonPrimitive)?.content?.toDoubleOrNull() ?: return null
    val total = (p["total"] as? JsonPrimitive)?.content?.toDoubleOrNull()
    val fraction = if (total != null && total > 0) value / total else value
    if (!fraction.isFinite()) return null
    return (fraction.coerceIn(0.0, 1.0) * 100).toInt()
}

@Composable
fun JobsDialog(model: AppModel, onDismiss: () -> Unit) {
    var onlyCurrent by remember { mutableStateOf(true) }
    val sessionID = model.current?.id
    LaunchedEffect(sessionID, onlyCurrent) {
        model.loadJobs(if (onlyCurrent) sessionID else null)
    }
    AppDialog(
        onDismissRequest = onDismiss,
        title = { Text("后台任务", style = MiuixTheme.textStyles.title3) },
        text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Row(
                        Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val scopes = listOf(true to "当前会话", false to "全部")
                        scopes.forEach { (currentOnly, label) ->
                            val active = onlyCurrent == currentOnly
                            Text(
                                label,
                                fontSize = 12.sp,
                                color = if (active) MiuixTheme.colorScheme.onPrimary else MiuixTheme.colorScheme.onSurface,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(if (active) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.secondaryContainer)
                                    .clickableNoRipple {
                                        onlyCurrent = currentOnly
                                    }
                                    .padding(horizontal = 9.dp, vertical = 5.dp),
                            )
                        }
                    }
                    SmallAction("刷新") { model.loadJobs(if (onlyCurrent) sessionID else null) }
                }
                model.jobsError?.let {
                    Text(it, style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.error)
                }
                when {
                    model.jobsLoading && model.jobs.isEmpty() -> LoadingRow("正在读取后台任务…")
                    model.jobs.isEmpty() -> Text(
                        if (onlyCurrent && sessionID != null) "当前会话没有后台任务。" else "没有后台任务。",
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                    else -> model.jobs.forEach { job ->
                        val id = job.str("id") ?: return@forEach
                        val status = job.str("status") ?: "unknown"
                        val kind = job.str("kind") ?: "job"
                        val progress = job.obj("progress")
                        val pct = jobProgressPercent(job)
                        val running = status == "running"
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(MiuixTheme.colorScheme.surface.copy(alpha = 0.65f))
                                .padding(horizontal = 9.dp, vertical = 7.dp),
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        jobTitle(job),
                                        style = MiuixTheme.textStyles.footnote1,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        buildString {
                                            append(kind).append(" · ").append(status)
                                            progress?.str("message")?.takeIf { it.isNotBlank() }?.let { append(" · $it") }
                                            progress?.str("phase")?.takeIf { it.isNotBlank() }?.let { append(" · $it") }
                                            val eta = (progress?.get("etaSeconds") as? JsonPrimitive)?.content?.toDoubleOrNull()
                                            if (eta != null && eta > 0) append(" · 约 ${eta.toInt()}s")
                                            pct?.let { append(" · $it%") }
                                            val started = job.obj("time")?.long("started") ?: 0L
                                            if (started > 0) append(" · ${formatRelative(started)}")
                                        },
                                        style = MiuixTheme.textStyles.footnote2,
                                        color = if (status == "error") MiuixTheme.colorScheme.error
                                        else MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                        maxLines = 3,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                if (running) {
                                    SmallAction("取消", danger = true) { model.cancelJob(id) }
                                }
                            }
                            if (pct != null) {
                                Box(
                                    Modifier
                                        .fillMaxWidth()
                                        .height(4.dp)
                                        .clip(RoundedCornerShape(2.dp))
                                        .background(MiuixTheme.colorScheme.secondaryContainer),
                                ) {
                                    Box(
                                        Modifier
                                            .fillMaxWidth((pct.coerceIn(0, 100)) / 100f)
                                            .height(4.dp)
                                            .background(MiuixTheme.colorScheme.primary),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { CloseButton(onDismiss) },
    )
}

/* ------------------------------------------------------------------------- */
/* 自动化                                                                     */
/* ------------------------------------------------------------------------- */

private fun automationTriggerSummary(trigger: JsonObject?): String {
    trigger ?: return "未知触发"
    return when (trigger.str("type")) {
        "at" -> "定时 ${trigger.str("at").orEmpty()}"
        "every" -> "每 ${trigger.str("every").orEmpty()}"
        "cron" -> "cron ${trigger.str("cron").orEmpty()}"
        "event" -> "事件 ${trigger.str("server").orEmpty()}/${trigger.str("event").orEmpty()}"
        else -> trigger.str("type") ?: "触发"
    }
}

private fun automationActionSummary(action: JsonObject?): String {
    action ?: return "未知动作"
    return when (action.str("type")) {
        "prompt" -> "提示词：" + action.str("prompt").orEmpty().replace('\n', ' ').take(80)
        "shell" -> "命令：" + action.str("command").orEmpty().replace('\n', ' ').take(80)
        "code" -> "Code Mode：" + action.str("code").orEmpty().replace('\n', ' ').take(80)
        else -> action.str("type") ?: "动作"
    }
}

@Composable
fun AutomationsDialog(model: AppModel, onDismiss: () -> Unit) {
    LaunchedEffect(Unit) { model.loadAutomations() }
    var creating by remember { mutableStateOf(false) }
    var deleteTarget by remember { mutableStateOf<JsonObject?>(null) }

    var name by remember { mutableStateOf("") }
    var triggerType by remember { mutableStateOf("every") }
    var triggerValue by remember { mutableStateOf("1 hour") }
    var actionType by remember { mutableStateOf("prompt") }
    var actionValue by remember { mutableStateOf("") }
    var expires by remember { mutableStateOf("") }

    deleteTarget?.let { target ->
        AppDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("删除自动化？", style = MiuixTheme.textStyles.title3) },
            text = {
                Text(
                    target.str("name") ?: target.str("id") ?: "这个自动化",
                    style = MiuixTheme.textStyles.footnote1,
                )
            },
            confirmButton = {
                top.yukonga.miuix.kmp.basic.Button(
                    onClick = {
                        val id = target.str("id")
                        deleteTarget = null
                        if (!id.isNullOrBlank()) model.automationAction(id, "delete")
                    },
                    colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.buttonColors(
                        contentColor = MiuixTheme.colorScheme.error,
                    ),
                ) { Text("删除", style = MiuixTheme.textStyles.button) }
            },
            dismissButton = { CloseButton { deleteTarget = null } },
        )
        return
    }

    if (creating) {
        val canSubmit = name.isNotBlank() && triggerValue.isNotBlank() && actionValue.isNotBlank() &&
            model.current != null && !model.automationsLoading
        AppDialog(
            onDismissRequest = { creating = false },
            title = { Text("新建自动化", style = MiuixTheme.textStyles.title3) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (model.current == null) {
                        Text(
                            "创建自动化需要先在一个会话里打开（自动化会归属当前会话 / 目录）。",
                            style = MiuixTheme.textStyles.footnote2,
                            color = MiuixTheme.colorScheme.error,
                        )
                    }
                    DialogLabel("名称")
                    DialogInput(name, { name = it }, "每日总结")
                    DialogLabel("触发方式")
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("at" to "定时", "every" to "间隔", "cron" to "cron").forEach { (key, label) ->
                            val active = triggerType == key
                            Text(
                                label,
                                fontSize = 12.sp,
                                color = if (active) MiuixTheme.colorScheme.onPrimary else MiuixTheme.colorScheme.onSurface,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(if (active) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.secondaryContainer)
                                    .clickableNoRipple {
                                        triggerType = key
                                        triggerValue = when (key) {
                                            "at" -> "in 10 minutes"
                                            "every" -> "1 hour"
                                            else -> "0 9 * * 1-5"
                                        }
                                    }
                                    .padding(horizontal = 10.dp, vertical = 5.dp),
                            )
                        }
                    }
                    DialogInput(
                        triggerValue,
                        { triggerValue = it },
                        when (triggerType) {
                            "at" -> "in 10 minutes 或 2026-01-01T09:00"
                            "every" -> "1 hour / 30 minutes"
                            else -> "0 9 * * 1-5"
                        },
                        mono = triggerType == "cron",
                    )
                    DialogLabel("执行动作")
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("prompt" to "发消息", "shell" to "命令", "code" to "Code").forEach { (key, label) ->
                            val active = actionType == key
                            Text(
                                label,
                                fontSize = 12.sp,
                                color = if (active) MiuixTheme.colorScheme.onPrimary else MiuixTheme.colorScheme.onSurface,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(if (active) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.secondaryContainer)
                                    .clickableNoRipple { actionType = key }
                                    .padding(horizontal = 10.dp, vertical = 5.dp),
                            )
                        }
                    }
                    DialogInput(
                        actionValue,
                        { actionValue = it },
                        when (actionType) {
                            "prompt" -> "例如：检查当前改动并总结风险和待办"
                            "shell" -> "例如：git status --short"
                            else -> "Code Mode JavaScript，例如：return { done: true }"
                        },
                        mono = actionType != "prompt",
                    )
                    DialogLabel("到期时间（可选）")
                    DialogInput(expires, { expires = it }, "例如 in 8 hours 或 2026-12-31T23:59")
                    model.automationsError?.let {
                        Text(it, style = MiuixTheme.textStyles.footnote2, color = MiuixTheme.colorScheme.error)
                    }
                    Text(
                        "来源会话：${model.current?.let { it.directory.ifBlank { it.id } } ?: "未打开会话"}",
                        style = MiuixTheme.textStyles.footnote2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
            },
            confirmButton = {
                top.yukonga.miuix.kmp.basic.Button(
                    onClick = {
                        val trigger = buildJsonObject {
                            put("type", JsonPrimitive(triggerType))
                            when (triggerType) {
                                "at" -> put("at", JsonPrimitive(triggerValue.trim()))
                                "every" -> put("every", JsonPrimitive(triggerValue.trim()))
                                "cron" -> put("cron", JsonPrimitive(triggerValue.trim()))
                            }
                        }
                        val action = buildJsonObject {
                            put("type", JsonPrimitive(actionType))
                            when (actionType) {
                                "prompt" -> put("prompt", JsonPrimitive(actionValue.trim()))
                                "shell" -> put("command", JsonPrimitive(actionValue.trim()))
                                "code" -> put("code", JsonPrimitive(actionValue.trim()))
                            }
                        }
                        model.createAutomation(
                            name = name,
                            trigger = trigger,
                            action = action,
                            expires = expires.takeIf { it.isNotBlank() },
                        ) {
                            creating = false
                            name = ""
                            actionValue = ""
                            expires = ""
                        }
                    },
                    enabled = canSubmit,
                    colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.buttonColorsPrimary(),
                ) { Text(if (model.automationsLoading) "创建中…" else "创建", style = MiuixTheme.textStyles.button) }
            },
            dismissButton = { CloseButton { creating = false } },
        )
        return
    }

    AppDialog(
        onDismissRequest = onDismiss,
        title = { Text("自动化", style = MiuixTheme.textStyles.title3) },
        text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "定时 / 间隔 / cron 触发提示词、命令或 Code Mode",
                        style = MiuixTheme.textStyles.footnote2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        modifier = Modifier.weight(1f),
                    )
                    SmallAction("刷新", enabled = !model.automationsLoading) { model.loadAutomations() }
                    SmallAction("新建", enabled = !model.automationsLoading) {
                        model.clearAutomationsError()
                        creating = true
                    }
                }
                model.automationsError?.let {
                    Text(it, style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.error)
                }
                when {
                    model.automationsLoading && model.automations.isEmpty() -> LoadingRow("正在读取自动化…")
                    model.automations.isEmpty() -> Text(
                        "还没有自动化。",
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                    else -> model.automations.forEach { item ->
                        val id = item.str("id") ?: return@forEach
                        val status = item.str("status") ?: "active"
                        val running = item.bool("running")
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(MiuixTheme.colorScheme.surface.copy(alpha = 0.65f))
                                .padding(horizontal = 9.dp, vertical = 7.dp),
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        item.str("name") ?: id,
                                        style = MiuixTheme.textStyles.footnote1,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        buildString {
                                            append(status)
                                            if (running) append(" · 运行中")
                                            append(" · ${automationTriggerSummary(item.obj("trigger"))}")
                                            append(" · 已运行 ${item.long("runCount")} 次")
                                            item.str("nextDueAt")?.let { append(" · 下次 $it") }
                                            item.str("lastRunAt")?.let { append(" · 上次 $it") }
                                        },
                                        style = MiuixTheme.textStyles.footnote2,
                                        color = if (status == "paused") MiuixTheme.colorScheme.onSurfaceVariantSummary
                                        else MiuixTheme.colorScheme.primary,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        automationActionSummary(item.obj("action")),
                                        style = MiuixTheme.textStyles.footnote2,
                                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    item.str("lastOutput")?.takeIf { it.isNotBlank() }?.let { out ->
                                        Text(
                                            "${item.str("lastOutcome") ?: "上次输出"} · ${out.take(120)}",
                                            style = MiuixTheme.textStyles.footnote2,
                                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.8f),
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                if (status == "paused") {
                                    SmallAction("继续") { model.automationAction(id, "resume") }
                                } else if (status == "active") {
                                    SmallAction("暂停") { model.automationAction(id, "pause") }
                                    SmallAction("立即运行") { model.automationAction(id, "run") }
                                }
                                SmallAction("删除", danger = true) { deleteTarget = item }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { CloseButton(onDismiss) },
    )
}
