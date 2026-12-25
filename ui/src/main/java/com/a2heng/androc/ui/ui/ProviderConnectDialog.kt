package com.a2heng.androc.ui.ui

import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Scan

import top.yukonga.miuix.kmp.theme.MiuixTheme

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import top.yukonga.miuix.kmp.basic.HorizontalDivider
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.a2heng.androc.ui.data.AppModel
import com.a2heng.androc.ui.data.IntegrationInfo
import com.a2heng.androc.ui.data.bool
import com.a2heng.androc.ui.data.str
import kotlinx.serialization.json.JsonObject

/**
 * 官方 /api/integration 的“连接 Provider”流程：
 * key 直接提交；oauth 打开浏览器并轮询 attempt；env 提示设置环境变量。
 * 和 /model、设置页的模型选择共用同一个入口。
 */
@Composable
fun ProviderConnectDialog(model: AppModel, onDismiss: () -> Unit) {
    var keyFor by remember { mutableStateOf<IntegrationInfo?>(null) }
    var oauth by remember { mutableStateOf<OAuthAttempt?>(null) }
    // 先画常用的，全部列表按需展开：一次组合几十行会卡住打开动画
    var showAllProviders by remember { mutableStateOf(false) }
    // 已连接优先；其余按常用程度（市占/上游常用）排序，最后按名字。
    val integrations = remember(model.integrations) {
        orderedIntegrations(model.integrations)
    }

    LaunchedEffect(Unit) { model.loadIntegrations() }

    AppDialog(
        onDismissRequest = onDismiss,
        title = { Text("连接 Provider", style = MiuixTheme.textStyles.title3) },
        text = {
            val connected = remember(integrations) { integrations.filter { it.connected } }
            val recommended = remember(integrations) {
                integrations.filter { !it.connected && PROVIDER_RANK.containsKey(it.id) }
            }
            val rest = remember(integrations) {
                integrations.filter { !it.connected && !PROVIDER_RANK.containsKey(it.id) }
            }
            Column(Modifier.fillMaxWidth()) {
                if (integrations.isEmpty()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        top.yukonga.miuix.kmp.basic.CircularProgressIndicator(progress = null, size = 16.dp)
                        Spacer(Modifier.width(8.dp))
                        Text("正在读取 Provider…", style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceSecondary)
                    }
                } else {
                    if (connected.isNotEmpty()) {
                        ProviderSection("已连接")
                        top.yukonga.miuix.kmp.basic.Card(insideMargin = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
                            connected.forEachIndexed { index, info ->
                                if (index > 0) ProviderDivider()
                                ProviderRow(
                                    info,
                                    busy = model.integrationBusy == info.id,
                                    onKey = { keyFor = info },
                                    onOAuth = { startProviderOAuth(model, info) { oauth = it } },
                                    onDisconnect = { model.disconnectIntegration(info) },
                                )
                            }
                        }
                    }
                    if (recommended.isNotEmpty()) {
                        ProviderSection("常用")
                        top.yukonga.miuix.kmp.basic.Card(insideMargin = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
                            recommended.forEachIndexed { index, info ->
                                if (index > 0) ProviderDivider()
                                ProviderRow(
                                    info,
                                    busy = model.integrationBusy == info.id,
                                    onKey = { keyFor = info },
                                    onOAuth = { startProviderOAuth(model, info) { oauth = it } },
                                    onDisconnect = { model.disconnectIntegration(info) },
                                )
                            }
                        }
                    }
                    if (rest.isNotEmpty()) {
                        ProviderSection("全部")
                        top.yukonga.miuix.kmp.basic.Card(insideMargin = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
                            val shown = if (showAllProviders) rest else rest.take(8)
                            shown.forEachIndexed { index, info ->
                                if (index > 0) ProviderDivider()
                                ProviderRow(
                                    info,
                                    busy = model.integrationBusy == info.id,
                                    onKey = { keyFor = info },
                                    onOAuth = { startProviderOAuth(model, info) { oauth = it } },
                                    onDisconnect = { model.disconnectIntegration(info) },
                                )
                            }
                            if (shown.size < rest.size) {
                                ProviderDivider()
                                CompactMenuRow(
                                    label = "显示全部（${rest.size}）",
                                    onClick = { showAllProviders = true },
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            top.yukonga.miuix.kmp.basic.Button(
                onClick = { model.loadIntegrations() },
                modifier = Modifier,
                enabled = true,
                colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.buttonColors(),
            ) {
                top.yukonga.miuix.kmp.basic.Text(
                    text = "刷新",
                    style = top.yukonga.miuix.kmp.theme.MiuixTheme.textStyles.button,
                )
            }
        },
        dismissButton = {
            top.yukonga.miuix.kmp.basic.Button(
                onClick = onDismiss,
                modifier = Modifier,
                enabled = true,
                colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.buttonColorsPrimary(),
            ) {
                top.yukonga.miuix.kmp.basic.Text(
                    text = "关闭",
                    style = top.yukonga.miuix.kmp.theme.MiuixTheme.textStyles.button,
                )
            }
        },
        contentHeight = 420.dp,
    )

    keyFor?.let { info ->
        var key by remember(info.id) { mutableStateOf("") }
        var scanning by remember(info.id) { mutableStateOf(false) }
        AppDialog(
            onDismissRequest = { keyFor = null },
            title = { Text("${info.name} · API Key", style = MiuixTheme.textStyles.title3) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "Key 只提交给当前连接的服务器，由服务器保存。",
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceSecondary,
                    )
                    val keyState = androidx.compose.foundation.text.input.rememberTextFieldState(key)
                    var keyLast by remember { mutableStateOf(key) }
                    LaunchedEffect(key) {
                        if (key != keyLast && keyState.text.toString() != key) {
                            keyState.setTextAndPlaceCursorAtEnd(key)
                        }
                    }
                    LaunchedEffect(keyState) {
                        snapshotFlow { keyState.text.toString() }.collect { text ->
                            if (text != key) {
                                keyLast = text
                                key = text
                            }
                        }
                    }
                    top.yukonga.miuix.kmp.basic.TextField(
                        state = keyState,
                        modifier = Modifier.fillMaxWidth(),
                        label = "API Key",
                        useLabelAsPlaceholder = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        lineLimits = androidx.compose.foundation.text.input.TextFieldLineLimits.SingleLine,
                        outputTransformation = androidx.compose.foundation.text.input.OutputTransformation {
                            if (length > 0) replace(0, length, "•".repeat(length))
                        },
                        trailingIcon = {
                            top.yukonga.miuix.kmp.basic.IconButton(
                                onClick = { scanning = true },
                                backgroundColor = MiuixTheme.colorScheme.primary.copy(alpha = 0.10f),
                                cornerRadius = 10.dp,
                                minHeight = 36.dp,
                                minWidth = 36.dp,
                            ) {
                                top.yukonga.miuix.kmp.symbol.Symbol(
                                    MiuixIcons.Symbol.Scan,
                                    contentDescription = "扫描二维码录入 API Key",
                                    modifier = Modifier.size(18.dp),
                                    tint = MiuixTheme.colorScheme.primary,
                                )
                            }
                        },
                    )
                }
            },
            confirmButton = {
                top.yukonga.miuix.kmp.basic.Button(
                    onClick = {
                    model.connectIntegrationKey(info, key.trim())
                    keyFor = null
                    },
                    modifier = Modifier,
                    enabled = key.isNotBlank() && model.integrationBusy == null,
                    colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.buttonColorsPrimary(),
                ) {
                    top.yukonga.miuix.kmp.basic.Text(
                        text = "连接",
                        style = top.yukonga.miuix.kmp.theme.MiuixTheme.textStyles.button,
                    )
                }
            },
            dismissButton = {
                top.yukonga.miuix.kmp.basic.Button(
                    onClick = { keyFor = null },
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
        if (scanning) {
            QrScanDialog(
                onDismiss = { scanning = false },
                onResult = { value ->
                    scanning = false
                    key = value.trim()
                },
                title = "扫描 API Key 二维码",
                subtitle = "对准包含 API Key 的二维码",
                footnote = "二维码只在设备上解析，识别后只填入输入框，不会自动提交。",
                permissionError = "没有相机权限，可以改用手动输入 API Key",
            )
        }
    }

    oauth?.let { state ->
        val context = LocalContext.current
        val url = state.attempt.str("url").orEmpty()
        val instructions = state.attempt.str("instructions").orEmpty()
        val paste = state.attempt.bool("paste") || state.attempt.str("mode") == "code"
        var code by remember(state.attemptID) { mutableStateOf("") }
        AppDialog(
            onDismissRequest = {
                model.cancelOAuth(state.info, state.attemptID)
                oauth = null
            },
            title = { Text("${state.info.name} · OAuth", style = MiuixTheme.textStyles.title3) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        instructions.ifBlank { "在浏览器完成授权，然后回到这里。" },
                        style = MiuixTheme.textStyles.footnote1,
                    )
                    if (url.isNotBlank()) {
                        Text(
                            url,
                            style = MiuixTheme.textStyles.footnote2,
                            color = MiuixTheme.colorScheme.primary,
                            maxLines = 3,
                        )
                    }
                    if (paste) {
                        val codeState = androidx.compose.foundation.text.input.rememberTextFieldState(code)
                        var codeLast by remember { mutableStateOf(code) }
                        LaunchedEffect(code) {
                            if (code != codeLast && codeState.text.toString() != code) {
                                codeState.setTextAndPlaceCursorAtEnd(code)
                            }
                        }
                        LaunchedEffect(codeState) {
                            snapshotFlow { codeState.text.toString() }.collect { text ->
                                if (text != code) {
                                    codeLast = text
                                    code = text
                                }
                            }
                        }
                        top.yukonga.miuix.kmp.basic.TextField(
                            state = codeState,
                            modifier = Modifier.fillMaxWidth(),
                            label = "授权码 / 回调 URL",
                            useLabelAsPlaceholder = true,
                            lineLimits = androidx.compose.foundation.text.input.TextFieldLineLimits.SingleLine,
                        )
                    }
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (paste) {
                        top.yukonga.miuix.kmp.basic.Button(
                            onClick = {
                            model.completeOAuth(state.info, state.attemptID, code.trim())
                            oauth = null
                            },
                            modifier = Modifier,
                            enabled = code.isNotBlank(),
                            colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.buttonColorsPrimary(),
                        ) {
                            top.yukonga.miuix.kmp.basic.Text(
                                text = "提交",
                                style = top.yukonga.miuix.kmp.theme.MiuixTheme.textStyles.button,
                            )
                        }
                    }
                    top.yukonga.miuix.kmp.basic.Button(
                        onClick = {
                        if (url.isNotBlank()) {
                        runCatching {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                        }
                        }
                        },
                        modifier = Modifier,
                        enabled = true,
                        colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.buttonColors(),
                    ) {
                        top.yukonga.miuix.kmp.basic.Text(
                            text = "打开浏览器",
                            style = top.yukonga.miuix.kmp.theme.MiuixTheme.textStyles.button,
                        )
                    }
                }
            },
            dismissButton = {
                top.yukonga.miuix.kmp.basic.Button(
                    onClick = {
                    model.cancelOAuth(state.info, state.attemptID)
                    oauth = null
                    },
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
}

private data class OAuthAttempt(
    val info: IntegrationInfo,
    val attempt: JsonObject,
    val attemptID: String,
)

@Composable
private fun ProviderSection(title: String) {
    Text(
        title,
        style = MiuixTheme.textStyles.footnote2,
        color = MiuixTheme.colorScheme.onSurfaceSecondary,
        modifier = Modifier.padding(top = 10.dp, bottom = 4.dp, start = 2.dp),
    )
}

@Composable
private fun ProviderDivider() {
    HorizontalDivider(
        Modifier.padding(horizontal = 14.dp),
        color = MiuixTheme.colorScheme.dividerLine.copy(
            alpha = if (MiuixTheme.colorScheme.background.luminanceIsDark()) 0.35f else 0.6f,
        ),
    )
}

@Composable
private fun ProviderRow(
    info: IntegrationInfo,
    busy: Boolean,
    onKey: () -> Unit,
    onOAuth: () -> Unit,
    onDisconnect: () -> Unit,
) {
    top.yukonga.miuix.kmp.basic.BasicComponent(
        title = providerLabel(info),
        summary = methodSummary(info),
        endActions = {
            when {
                busy -> top.yukonga.miuix.kmp.basic.CircularProgressIndicator(progress = null, size = 16.dp)
                info.connected -> top.yukonga.miuix.kmp.basic.TextButton(
                    text = "断开",
                    onClick = onDisconnect,
                    modifier = Modifier,
                    textStyle = top.yukonga.miuix.kmp.theme.MiuixTheme.textStyles.button,
                )
                info.keyMethod != null -> top.yukonga.miuix.kmp.basic.TextButton(
                    text = "API Key",
                    onClick = onKey,
                    modifier = Modifier,
                    textStyle = top.yukonga.miuix.kmp.theme.MiuixTheme.textStyles.button,
                )
                info.oauthMethod != null -> top.yukonga.miuix.kmp.basic.TextButton(
                    text = "OAuth",
                    onClick = onOAuth,
                    modifier = Modifier,
                    textStyle = top.yukonga.miuix.kmp.theme.MiuixTheme.textStyles.button,
                )
                info.envMethod != null -> Text(
                    "环境变量",
                    style = MiuixTheme.textStyles.footnote2,
                    color = MiuixTheme.colorScheme.onSurfaceSecondary,
                )
                else -> Text(
                    "服务器端",
                    style = MiuixTheme.textStyles.footnote2,
                    color = MiuixTheme.colorScheme.onSurfaceSecondary,
                )
            }
        },
    )
}

private fun startProviderOAuth(
    model: AppModel,
    info: IntegrationInfo,
    onReady: (OAuthAttempt) -> Unit,
) {
    val method = info.oauthMethod ?: return
    model.startOAuthConnect(info, method) { attempt ->
        val id = attempt?.str("attemptID") ?: return@startOAuthConnect
        onReady(OAuthAttempt(info, attempt, id))
        model.pollOAuth(info, id) { ok, _ ->
            if (ok) model.loadIntegrations()
        }
    }
}

private fun methodSummary(info: IntegrationInfo): String {
    if (info.methods.isEmpty()) return "没有可用的连接方式"
    return info.methods.map { method ->
        when (method.type) {
            "key" -> "API Key"
            "oauth" -> "OAuth"
            "env" -> "环境变量 " + method.envNames.joinToString(", ")
            "command" -> "服务器命令"
            else -> method.type
        }
    }.distinct().joinToString(" · ")
}

/**
 * 常用 Provider 顺序（粗略按市占/开发者使用量，Top 10 之后补 OpenCode 生态与国内常用）。
 * 未列出的按名字排；已连接永远在最前。
 */
private val PROVIDER_PRIORITY = listOf(
    "openai",
    "anthropic",
    "google",
    "github-copilot",
    "openrouter",
    "xai",
    "mistral",
    "groq",
    "deepseek",
    "togetherai",
    "cerebras",
    "fireworks-ai",
    "amazon-bedrock",
    "azure",
    "opencode",
    "opencode-go",
    "zhipuai",
    "zai",
    "moonshotai",
    "moonshotai-cn",
    "alibaba",
    "alibaba-cn",
    "minimax",
    "minimax-cn",
    "volcengine",
    "siliconflow",
    "siliconflow-cn",
    "tencent-tokenhub",
    "modelscope",
    "stepfun",
    "sensenova",
    "ollama-cloud",
    "lmstudio",
    "nvidia",
    "cohere",
    "perplexity",
    "huggingface",
)

private val PROVIDER_RANK: Map<String, Int> =
    PROVIDER_PRIORITY.withIndex().associate { (index, id) -> id to index }

/** 国内/常用 Provider 的中文名；完整 i18n 后续再抽资源。 */
private val PROVIDER_ALIAS = mapOf(
    "alibaba" to "阿里云",
    "alibaba-cn" to "阿里云（国内）",
    "zhipuai" to "智谱 AI",
    "zai" to "智谱 Z.AI",
    "moonshotai" to "月之暗面",
    "moonshotai-cn" to "月之暗面（国内）",
    "minimax" to "MiniMax",
    "minimax-cn" to "MiniMax（国内）",
    "volcengine" to "火山引擎",
    "siliconflow" to "硅基流动",
    "siliconflow-cn" to "硅基流动（国内）",
    "modelscope" to "魔搭 ModelScope",
    "tencent-tokenhub" to "腾讯云 TokenHub",
    "stepfun" to "阶跃星辰",
    "sensenova" to "商汤日日新",
)

private fun providerLabel(info: IntegrationInfo): String {
    val alias = PROVIDER_ALIAS[info.id] ?: return info.name
    return if (info.name.equals(alias, ignoreCase = true)) alias else "$alias · ${info.name}"
}

private fun orderedIntegrations(list: List<IntegrationInfo>): List<IntegrationInfo> =
    list.sortedWith(
        compareBy<IntegrationInfo> { if (it.connected) 0 else 1 }
            .thenBy { PROVIDER_RANK[it.id] ?: Int.MAX_VALUE }
            .thenBy { it.name.lowercase() }
    )
