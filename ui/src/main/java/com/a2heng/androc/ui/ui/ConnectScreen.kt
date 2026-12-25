package com.a2heng.androc.ui.ui

import top.yukonga.miuix.kmp.symbol.Symbol
import top.yukonga.miuix.kmp.icon.symbol.CloudFill
import top.yukonga.miuix.kmp.icon.symbol.Computer
import top.yukonga.miuix.kmp.icon.symbol.Link
import top.yukonga.miuix.kmp.icon.symbol.Scan
import top.yukonga.miuix.kmp.icon.symbol.Phone
import top.yukonga.miuix.kmp.icon.symbol.Wlan

import top.yukonga.miuix.kmp.basic.Text

import top.yukonga.miuix.kmp.theme.MiuixTheme

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.ArrowDown
import top.yukonga.miuix.kmp.icon.symbol.Delete
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.a2heng.androc.ui.data.AppBuild
import com.a2heng.androc.ui.data.AppModel
import com.a2heng.androc.ui.data.ConnectionKind
import com.a2heng.androc.ui.data.LocalStartStatus
import com.a2heng.androc.ui.data.Pairing
import com.a2heng.androc.ui.data.SavedConnection
import com.a2heng.androc.ui.data.connectionKindOf

/** 登录页的三种来源；ui 版没有「本机」。 */
private enum class LoginMode(val label: String, val kind: ConnectionKind) {
    Local("本机服务器", ConnectionKind.Local),
    Lan("局域网服务器", ConnectionKind.Lan),
    Remote("远程服务器", ConnectionKind.Remote),
}

@Composable
fun ConnectScreen(model: AppModel) {
    val modes = remember { listOf(LoginMode.Local, LoginMode.Lan, LoginMode.Remote) }
    val initialMode = remember {
        val fromUrl = if (model.serverUrl.isBlank()) null else when (connectionKindOf(model.serverUrl)) {
            ConnectionKind.Local -> LoginMode.Local
            ConnectionKind.Lan -> LoginMode.Lan
            ConnectionKind.Remote -> LoginMode.Remote
        }
        when {
            fromUrl == null -> modes.first()
            fromUrl !in modes -> modes.first()
            else -> fromUrl
        }
    }
    var mode by rememberSaveable { mutableStateOf(initialMode) }
    val selected = modes.firstOrNull { it == mode } ?: modes.first()
    val colors = MiuixTheme.colorScheme
    val type = MiuixTheme.textStyles

    // 地址/密码输入在两种手动模式之间共用一份状态，切换标签不会丢。
    val initial = remember { splitServerUrl(model.serverUrl) }
    val initialKind = remember {
        if (model.serverUrl.isBlank()) ConnectionKind.Lan else connectionKindOf(model.serverUrl)
    }
    var lanHost by rememberSaveable {
        mutableStateOf(if (initialKind == ConnectionKind.Lan) initial.second else "")
    }
    var lanPort by rememberSaveable { mutableStateOf(initial.third.ifBlank { "4096" }) }
    var lanPassword by rememberSaveable {
        mutableStateOf(if (initialKind == ConnectionKind.Lan) model.password else "")
    }
    var lanScheme by rememberSaveable { mutableStateOf(if (initial.first == "https") "https" else "http") }

    var remoteLink by rememberSaveable { mutableStateOf("") }
    var remoteHost by rememberSaveable {
        mutableStateOf(if (initialKind == ConnectionKind.Remote) initial.second else "")
    }
    var remotePort by rememberSaveable { mutableStateOf(initial.third.ifBlank { "4096" }) }
    var remotePassword by rememberSaveable {
        mutableStateOf(if (initialKind == ConnectionKind.Remote) model.password else "")
    }
    var remoteScheme by rememberSaveable { mutableStateOf("https") }
    var manualRemote by rememberSaveable { mutableStateOf(false) }
    var showPassword by remember { mutableStateOf(false) }
    var formError by remember { mutableStateOf<String?>(null) }
    var showScanner by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current

    val lanUrl = composeServerUrl(lanScheme, lanHost, lanPort)
    val remoteUrl = composeServerUrl(remoteScheme, remoteHost, remotePort)
    val busy = model.connecting || model.pairing

    fun pickClipboard(): String? {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return null
        return cm.primaryClip?.takeIf { it.itemCount > 0 }
            ?.getItemAt(0)?.coerceToText(context)?.toString()?.trim()?.takeIf { it.isNotEmpty() }
    }

    Box(Modifier.fillMaxSize().background(colors.background)) {
        // Miuix 的「凝光」底：非常淡的强调色光斑，不抢内容。
        Canvas(Modifier.fillMaxSize()) {
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(colors.primary.copy(alpha = 0.14f), Color.Transparent),
                    center = Offset(size.width * 0.9f, size.height * 0.02f),
                    radius = size.width * 0.9f,
                ),
                radius = size.width * 0.9f,
                center = Offset(size.width * 0.9f, size.height * 0.02f),
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(colors.primary.copy(alpha = 0.06f), Color.Transparent),
                    center = Offset(size.width * 0.05f, size.height * 0.55f),
                    radius = size.width * 0.7f,
                ),
                radius = size.width * 0.7f,
                center = Offset(size.width * 0.05f, size.height * 0.55f),
            )
        }
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 24.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(58.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(
                            Brush.linearGradient(
                                listOf(colors.primary, colors.primary.copy(alpha = 0.72f)),
                            ),
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    top.yukonga.miuix.kmp.symbol.Symbol(
                        MiuixIcons.Symbol.Computer,
                        contentDescription = null,
                        modifier = Modifier.size(30.dp),
                        tint = colors.onPrimary,
                    )
                }
                Spacer(Modifier.width(14.dp))
                Column {
                    Text("Androc", style = type.title1)
                    Text(
                        "OpenCode，连接手机与电脑。",
                        style = type.footnote1,
                        color = colors.onSurfaceSecondary,
                        maxLines = 1,
                    )
                }
            }
            Spacer(Modifier.height(24.dp))

            // 模式切换：胶囊组合，内部滑块跟随选择移动。
            top.yukonga.miuix.kmp.basic.TabRowWithContour(
                minWidth = 0.dp,
                // 不设上限：按可用宽度均分，避免最后一项被裁掉还要横向滚动
                maxWidth = 0.dp,
                modifier = Modifier.tabRowWidth(modes.size),
                tabs = modes.map { it.label },
                selectedTabIndex = modes.indexOf(selected),
                onTabSelected = { index ->
                    if (busy) model.cancelConnect()
                    mode = modes[index]
                    formError = null
                    if (model.connectionError != null) model.cancelConnect()
                },
                colors = appTabRowColors(),
            )
            Spacer(Modifier.height(18.dp))

            when (selected) {
                LoginMode.Local -> LocalPanel(model)
                LoginMode.Lan -> {
                    top.yukonga.miuix.kmp.basic.Button(
                        onClick = { showScanner = true },
                        modifier = Modifier.fillMaxWidth(),
                        colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.buttonColors(),
                    ) {
                        top.yukonga.miuix.kmp.symbol.Symbol(
                            MiuixIcons.Symbol.Scan,
                            contentDescription = null,
                            modifier = Modifier.size(17.dp),
                            tint = MiuixTheme.colorScheme.primary,
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("扫码连接", style = MiuixTheme.textStyles.button, maxLines = 1)
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                        var lanSchemeOpen by remember { mutableStateOf(false) }
                        val lanSchemeState = androidx.compose.foundation.text.input.rememberTextFieldState(lanScheme)
                        LaunchedEffect(lanScheme) {
                            if (lanSchemeState.text.toString() != lanScheme) {
                                lanSchemeState.setTextAndPlaceCursorAtEnd(lanScheme)
                            }
                        }
                        Column(Modifier.width(80.dp)) {
                            Text(
                                "协议",
                                style = MiuixTheme.textStyles.footnote2,
                                color = MiuixTheme.colorScheme.onSurfaceSecondary,
                                modifier = Modifier.padding(start = 4.dp, bottom = 4.dp),
                            )
                            Box(Modifier.fillMaxWidth()) {
                                top.yukonga.miuix.kmp.basic.TextField(
                                    state = lanSchemeState,
                                    modifier = Modifier.fillMaxWidth(),
                                    readOnly = true,
                                    insideMargin = androidx.compose.ui.unit.DpSize(8.dp, 10.dp),
                                    textStyle = MiuixTheme.textStyles.footnote1,
                                    trailingIcon = {
                                        top.yukonga.miuix.kmp.symbol.Symbol(
                                            MiuixIcons.Symbol.ArrowDown,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp),
                                            tint = MiuixTheme.colorScheme.onSurfaceSecondary,
                                        )
                                    },
                                )
                                Box(
                                    Modifier
                                        .matchParentSize()
                                        .clickable { lanSchemeOpen = true },
                                )
                                top.yukonga.miuix.kmp.overlay.OverlayListPopup(
                                    show = lanSchemeOpen,
                                    alignment = top.yukonga.miuix.kmp.basic.PopupPositionProvider.Align.TopStart,
                                    onDismissRequest = { lanSchemeOpen = false },
                                    maxHeight = 320.dp,
                                ) {
                                    top.yukonga.miuix.kmp.basic.ListPopupColumn {
                                        listOf("http", "https").forEach { option ->
                                            CompactMenuRow(
                                                label = option,
                                                selected = lanScheme == option,
                                                onClick = {
                                                    lanSchemeOpen = false
                                                    if (model.connecting || model.connectionError != null) model.cancelConnect()
                                                    lanScheme = option
                                                },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.width(8.dp))
                        val hostState = androidx.compose.foundation.text.input.rememberTextFieldState(lanHost)
                        var hostLast by remember { mutableStateOf(lanHost) }
                        LaunchedEffect(lanHost) {
                            if (lanHost != hostLast && hostState.text.toString() != lanHost) {
                                hostState.setTextAndPlaceCursorAtEnd(lanHost)
                            }
                        }
                        LaunchedEffect(hostState) {
                            snapshotFlow { hostState.text.toString() }.collect { text ->
                                if (text != lanHost) {
                                    hostLast = text
                                    formError = null
                                    if (model.connecting || model.connectionError != null) model.cancelConnect()
                                    lanHost = text
                                    model.savedConnectionFor(composeServerUrl(lanScheme, text, lanPort))
                                        ?.let { saved -> lanPassword = saved.password }
                                }
                            }
                        }
                        Column(Modifier.weight(1f)) {
                            Text(
                                "主机 / IP",
                                style = MiuixTheme.textStyles.footnote2,
                                color = MiuixTheme.colorScheme.onSurfaceSecondary,
                                modifier = Modifier.padding(start = 4.dp, bottom = 4.dp),
                            )
                            top.yukonga.miuix.kmp.basic.TextField(
                                state = hostState,
                                modifier = Modifier.fillMaxWidth(),
                                label = "192.168.1.100",
                                useLabelAsPlaceholder = true,
                                insideMargin = androidx.compose.ui.unit.DpSize(8.dp, 10.dp),
                                textStyle = MiuixTheme.textStyles.footnote1,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                                lineLimits = androidx.compose.foundation.text.input.TextFieldLineLimits.SingleLine,
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        val portState = androidx.compose.foundation.text.input.rememberTextFieldState(lanPort)
                        var portLast by remember { mutableStateOf(lanPort) }
                        LaunchedEffect(lanPort) {
                            if (lanPort != portLast && portState.text.toString() != lanPort) {
                                portState.setTextAndPlaceCursorAtEnd(lanPort)
                            }
                        }
                        LaunchedEffect(portState) {
                            snapshotFlow { portState.text.toString() }.collect { text ->
                                if (text != lanPort) {
                                    portLast = text
                                    if (model.connecting || model.connectionError != null) model.cancelConnect()
                                    lanPort = text
                                }
                            }
                        }
                        Column(Modifier.width(64.dp)) {
                            Text(
                                "端口",
                                style = MiuixTheme.textStyles.footnote2,
                                color = MiuixTheme.colorScheme.onSurfaceSecondary,
                                modifier = Modifier.padding(start = 4.dp, bottom = 4.dp),
                            )
                            top.yukonga.miuix.kmp.basic.TextField(
                                state = portState,
                                modifier = Modifier.fillMaxWidth(),
                                label = "4096",
                                useLabelAsPlaceholder = true,
                                insideMargin = androidx.compose.ui.unit.DpSize(8.dp, 10.dp),
                                textStyle = MiuixTheme.textStyles.footnote1,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                lineLimits = androidx.compose.foundation.text.input.TextFieldLineLimits.SingleLine,
                                inputTransformation = androidx.compose.foundation.text.input.InputTransformation {
                                    if (asCharSequence().any { !it.isDigit() } || length > 5) revertAllChanges()
                                },
                            )
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    PasswordInput(
                        value = lanPassword,
                        onValueChange = {
                            if (model.connecting || model.connectionError != null) model.cancelConnect()
                            lanPassword = it
                        },
                        visible = showPassword,
                        onToggle = { showPassword = !showPassword },
                    )
                    Spacer(Modifier.height(16.dp))
                    FormError(formError, model.connectionError)
                    ConnectButton(
                        busy = model.connecting,
                        label = "连接局域网服务器",
                        onClick = {
                            formError = null
                            if (lanHost.isBlank()) {
                                formError = "先填写电脑的 IP 或主机名"
                            } else {
                                model.connect(lanUrl, lanPassword, kind = ConnectionKind.Lan)
                            }
                        },
                        onCancel = { model.cancelConnect() },
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "电脑上用 --hostname 0.0.0.0 启动 opencode serve；默认是 http。",
                        style = type.footnote2,
                        color = colors.onSurfaceSecondary,
                    )
                    SavedSection(
                        model = model,
                        kind = ConnectionKind.Lan,
                        onPick = { saved ->
                            formError = null
                            model.cancelConnect()
                            model.switchTo(saved)
                        },
                        onDelete = { pendingDelete = it },
                    )
                }

                LoginMode.Remote -> {
                    top.yukonga.miuix.kmp.basic.Card {
                        Row(
                            Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                Modifier
                                    .size(42.dp)
                                    .clip(CircleShape)
                                    .background(colors.primary.copy(alpha = 0.12f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                top.yukonga.miuix.kmp.symbol.Symbol(
                                    MiuixIcons.Symbol.Link,
                                    contentDescription = null,
                                    modifier = Modifier.size(20.dp),
                                    tint = colors.primary,
                                )
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text("配对链接", style = type.body2)
                                Text(
                                    "电脑上运行 opencode pair，把链接或二维码带过来",
                                    style = type.footnote2,
                                    color = colors.onSurfaceSecondary,
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    val linkState = androidx.compose.foundation.text.input.rememberTextFieldState(remoteLink)
                    var linkLast by remember { mutableStateOf(remoteLink) }
                    LaunchedEffect(remoteLink) {
                        if (remoteLink != linkLast && linkState.text.toString() != remoteLink) {
                            linkState.setTextAndPlaceCursorAtEnd(remoteLink)
                        }
                    }
                    LaunchedEffect(linkState) {
                        snapshotFlow { linkState.text.toString() }.collect { text ->
                            if (text != remoteLink) {
                                linkLast = text
                                formError = null
                                model.clearPairingError()
                                remoteLink = text
                            }
                        }
                    }
                    Column {
                        Text(
                            "链接 / 二维码内容",
                            style = MiuixTheme.textStyles.footnote2,
                            color = MiuixTheme.colorScheme.onSurfaceSecondary,
                            modifier = Modifier.padding(start = 4.dp, bottom = 4.dp),
                        )
                        top.yukonga.miuix.kmp.basic.TextField(
                            state = linkState,
                            modifier = Modifier.fillMaxWidth(),
                            label = "http://host:4096/auth/connect/…",
                            useLabelAsPlaceholder = true,
                            insideMargin = androidx.compose.ui.unit.DpSize(8.dp, 10.dp),
                            textStyle = MiuixTheme.textStyles.footnote1,
                            lineLimits = androidx.compose.foundation.text.input.TextFieldLineLimits.SingleLine,
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        top.yukonga.miuix.kmp.basic.TextButton(
                            text = "扫描二维码",
                            onClick = {

                            showScanner = true
                            },
                            modifier = Modifier.weight(1f),
                            textStyle = top.yukonga.miuix.kmp.theme.MiuixTheme.textStyles.button,
                        )
                        top.yukonga.miuix.kmp.basic.TextButton(
                            text = "粘贴",
                            onClick = {

                            formError = null
                            val text = pickClipboard()
                            if (text == null) {
                            formError = "剪贴板是空的"
                            } else {
                            remoteLink = text
                            if (Pairing.parse(text) != null) model.connectPairingLink(text)
                            else formError = "剪贴板内容不是配对链接"
                            }
                            },
                            modifier = Modifier.weight(1f),
                            textStyle = top.yukonga.miuix.kmp.theme.MiuixTheme.textStyles.button,
                        )
                    }
                    Spacer(Modifier.height(14.dp))
                    FormError(formError, model.pairingError ?: model.connectionError)
                    ConnectButton(
                        busy = model.pairing || model.connecting,
                        label = if (remoteLink.isBlank()) "配对并连接" else "连接配对服务器",
                        enabled = remoteLink.isNotBlank(),
                        onClick = {
                            formError = null
                            model.clearPairingError()
                            if (Pairing.parse(remoteLink) == null) {
                                formError = "不是配对链接：应为 …/auth/connect/<code>"
                            } else {
                                model.connectPairingLink(remoteLink)
                            }
                        },
                        onCancel = {
                            model.cancelPairing()
                            model.cancelConnect()
                        },
                    )

                    Spacer(Modifier.height(16.dp))
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(colors.surfaceVariant.copy(alpha = if (colors.background.luminanceIsDark()) 0.5f else 1f))
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("没有配对链接？", style = type.footnote2)
                            Text(
                                "远程服务器也可以直接用地址 + 密码登录",
                                style = type.footnote2,
                                color = colors.onSurfaceSecondary,
                            )
                        }
                        top.yukonga.miuix.kmp.basic.TextButton(
                            text = if (manualRemote) "收起地址" else "改用地址",
                            onClick = {

                            manualRemote = !manualRemote
                            },
                            modifier = Modifier,
                            textStyle = top.yukonga.miuix.kmp.theme.MiuixTheme.textStyles.button,
                        )
                    }
                    if (manualRemote) {
                        Spacer(Modifier.height(12.dp))
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                            var remoteSchemeOpen by remember { mutableStateOf(false) }
                            val remoteSchemeState = androidx.compose.foundation.text.input.rememberTextFieldState(remoteScheme)
                            LaunchedEffect(remoteScheme) {
                                if (remoteSchemeState.text.toString() != remoteScheme) {
                                    remoteSchemeState.setTextAndPlaceCursorAtEnd(remoteScheme)
                                }
                            }
                            Column(Modifier.width(80.dp)) {
                                Text(
                                    "协议",
                                    style = MiuixTheme.textStyles.footnote2,
                                    color = MiuixTheme.colorScheme.onSurfaceSecondary,
                                    modifier = Modifier.padding(start = 4.dp, bottom = 4.dp),
                                )
                                Box(Modifier.fillMaxWidth()) {
                                    top.yukonga.miuix.kmp.basic.TextField(
                                        state = remoteSchemeState,
                                        modifier = Modifier.fillMaxWidth(),
                                        readOnly = true,
                                        insideMargin = androidx.compose.ui.unit.DpSize(8.dp, 10.dp),
                                        textStyle = MiuixTheme.textStyles.footnote1,
                                        trailingIcon = {
                                            top.yukonga.miuix.kmp.symbol.Symbol(
                                                MiuixIcons.Symbol.ArrowDown,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp),
                                                tint = MiuixTheme.colorScheme.onSurfaceSecondary,
                                            )
                                        },
                                    )
                                    Box(
                                        Modifier
                                            .matchParentSize()
                                            .clickable { remoteSchemeOpen = true },
                                    )
                                    top.yukonga.miuix.kmp.overlay.OverlayListPopup(
                                        show = remoteSchemeOpen,
                                        alignment = top.yukonga.miuix.kmp.basic.PopupPositionProvider.Align.TopStart,
                                        onDismissRequest = { remoteSchemeOpen = false },
                                        maxHeight = 320.dp,
                                    ) {
                                        top.yukonga.miuix.kmp.basic.ListPopupColumn {
                                            listOf("https", "http").forEach { option ->
                                                CompactMenuRow(
                                                    label = option,
                                                    selected = remoteScheme == option,
                                                    onClick = {
                                                        remoteSchemeOpen = false
                                                        remoteScheme = option
                                                    },
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                            Spacer(Modifier.width(8.dp))
                            val remoteHostState = androidx.compose.foundation.text.input.rememberTextFieldState(remoteHost)
                            var remoteHostLast by remember { mutableStateOf(remoteHost) }
                            LaunchedEffect(remoteHost) {
                                if (remoteHost != remoteHostLast && remoteHostState.text.toString() != remoteHost) {
                                    remoteHostState.setTextAndPlaceCursorAtEnd(remoteHost)
                                }
                            }
                            LaunchedEffect(remoteHostState) {
                                snapshotFlow { remoteHostState.text.toString() }.collect { text ->
                                    if (text != remoteHost) {
                                        remoteHostLast = text
                                        remoteHost = text
                                    }
                                }
                            }
                            Column(Modifier.weight(1f)) {
                                Text(
                                    "主机 / 域名",
                                    style = MiuixTheme.textStyles.footnote2,
                                    color = MiuixTheme.colorScheme.onSurfaceSecondary,
                                    modifier = Modifier.padding(start = 4.dp, bottom = 4.dp),
                                )
                                top.yukonga.miuix.kmp.basic.TextField(
                                    state = remoteHostState,
                                    modifier = Modifier.fillMaxWidth(),
                                    label = "主机或域名",
                                    useLabelAsPlaceholder = true,
                                    insideMargin = androidx.compose.ui.unit.DpSize(8.dp, 10.dp),
                                    textStyle = MiuixTheme.textStyles.footnote1,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                                    lineLimits = androidx.compose.foundation.text.input.TextFieldLineLimits.SingleLine,
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            val remotePortState = androidx.compose.foundation.text.input.rememberTextFieldState(remotePort)
                            var remotePortLast by remember { mutableStateOf(remotePort) }
                            LaunchedEffect(remotePort) {
                                if (remotePort != remotePortLast && remotePortState.text.toString() != remotePort) {
                                    remotePortState.setTextAndPlaceCursorAtEnd(remotePort)
                                }
                            }
                            LaunchedEffect(remotePortState) {
                                snapshotFlow { remotePortState.text.toString() }.collect { text ->
                                    if (text != remotePort) {
                                        remotePortLast = text
                                        remotePort = text
                                    }
                                }
                            }
                            Column(Modifier.width(64.dp)) {
                                Text(
                                    "端口",
                                    style = MiuixTheme.textStyles.footnote2,
                                    color = MiuixTheme.colorScheme.onSurfaceSecondary,
                                    modifier = Modifier.padding(start = 4.dp, bottom = 4.dp),
                                )
                                top.yukonga.miuix.kmp.basic.TextField(
                                    state = remotePortState,
                                    modifier = Modifier.fillMaxWidth(),
                                    label = "4096",
                                    useLabelAsPlaceholder = true,
                                    insideMargin = androidx.compose.ui.unit.DpSize(8.dp, 10.dp),
                                    textStyle = MiuixTheme.textStyles.footnote1,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    lineLimits = androidx.compose.foundation.text.input.TextFieldLineLimits.SingleLine,
                                    inputTransformation = androidx.compose.foundation.text.input.InputTransformation {
                                        if (asCharSequence().any { !it.isDigit() } || length > 5) revertAllChanges()
                                    },
                                )
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        PasswordInput(
                            value = remotePassword,
                            onValueChange = { remotePassword = it },
                            visible = showPassword,
                            onToggle = { showPassword = !showPassword },
                        )
                        Spacer(Modifier.height(12.dp))
                        ConnectButton(
                            busy = model.connecting,
                            label = "用地址连接",
                            enabled = remoteHost.isNotBlank(),
                            onClick = {
                                formError = null
                                if (remoteHost.isBlank()) {
                                    formError = "先填写域名或 IP"
                                } else {
                                    model.connect(remoteUrl, remotePassword, kind = ConnectionKind.Remote)
                                }
                            },
                            onCancel = { model.cancelConnect() },
                        )
                    }
                    SavedSection(
                        model = model,
                        kind = ConnectionKind.Remote,
                        onPick = { saved ->
                            formError = null
                            model.cancelConnect()
                            model.switchTo(saved)
                        },
                        onDelete = { pendingDelete = it },
                    )
                }
            }

            Spacer(Modifier.height(22.dp))
            val version = remember(context) {
                runCatching {
                    context.packageManager.getPackageInfo(context.packageName, 0).versionName
                }.getOrNull().orEmpty()
            }
            Text(
                "Androc $version · 本机运行时按需下载",
                style = type.footnote2,
                color = colors.onSurfaceSecondary,
                modifier = Modifier.fillMaxWidth(),
                textAlign = TextAlign.Center,
            )
        }
    }

    if (model.pairing) {
        top.yukonga.miuix.kmp.overlay.OverlayDialog(
            show = true,
            onDismissRequest = { model.cancelPairing() },
            insideMargin = androidx.compose.ui.unit.DpSize(24.dp, 22.dp),
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                top.yukonga.miuix.kmp.basic.CircularProgressIndicator(progress = null, size = 28.dp)
                Spacer(Modifier.height(12.dp))
                Text(
                    "正在兑换配对链接…",
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceSecondary,
                )
                Spacer(Modifier.height(10.dp))
                top.yukonga.miuix.kmp.basic.TextButton(
                    text = "取消",
                    onClick = { model.cancelPairing() },
                )
            }
        }
    }
    if (model.connecting && !model.pairing && selected == LoginMode.Local) {
        val status = model.localStart
        top.yukonga.miuix.kmp.overlay.OverlayDialog(
            show = true,
            onDismissRequest = { model.cancelConnect() },
            insideMargin = androidx.compose.ui.unit.DpSize(24.dp, 22.dp),
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val stage = status?.stage?.takeIf { it.isNotBlank() } ?: "正在启动本机 OpenCode…"
                Text(
                    stage,
                    style = MiuixTheme.textStyles.title4,
                    textAlign = TextAlign.Center,
                )
                val p = status?.progress ?: -1
                if (p >= 0) {
                    top.yukonga.miuix.kmp.basic.LinearProgressIndicator(
                        progress = (p / 100f).coerceIn(0f, 1f),
                        modifier = Modifier.fillMaxWidth(),
                        height = 6.dp,
                        colors = top.yukonga.miuix.kmp.basic.ProgressIndicatorDefaults.progressIndicatorColors(
                            foregroundColor = MiuixTheme.colorScheme.primary,
                            backgroundColor = MiuixTheme.colorScheme.surfaceContainerHigh,
                        ),
                    )
                    Text(
                        "$p%",
                        style = MiuixTheme.textStyles.footnote2,
                        color = MiuixTheme.colorScheme.onSurfaceSecondary,
                    )
                } else {
                    top.yukonga.miuix.kmp.basic.CircularProgressIndicator(progress = null, size = 28.dp)
                }
                val logs = status?.logs.orEmpty()
                if (logs.isNotEmpty()) {
                    LocalStartLogBox(
                        logs = logs,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(190.dp),
                    )
                }
                top.yukonga.miuix.kmp.basic.TextButton(
                    text = "取消",
                    onClick = { model.cancelConnect() },
                )
            }
        }
    }

    if (showScanner) {
        QrScanDialog(
            onDismiss = { showScanner = false },
            onResult = { value ->
                showScanner = false
                remoteLink = value
                formError = null
                if (Pairing.parse(value) == null) {
                    formError = "二维码不是 opencode 配对链接"
                } else {
                    model.connectPairingLink(value)
                }
            },
        )
    }

    pendingDelete?.let { target ->
        AppDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("删除这个连接？", style = MiuixTheme.textStyles.title3) },
            text = {
                val remark = model.serverRemark(target)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (remark.isNotBlank()) {
                        ServerRemarkCapsule(remark)
                        Spacer(Modifier.width(6.dp))
                    }
                    Text(
                        prettyServer(target),
                        style = MiuixTheme.textStyles.body1,
                        color = MiuixTheme.colorScheme.onSurfaceSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                }
            },
            confirmButton = {
                top.yukonga.miuix.kmp.basic.Button(
                    onClick = {
                    model.forgetConnection(target)
                    pendingDelete = null
                    },
                    modifier = Modifier,
                    enabled = true,
                    colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.buttonColors(contentColor = top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme.error),
                ) {
                    top.yukonga.miuix.kmp.basic.Text(
                        text = "删除",
                        style = top.yukonga.miuix.kmp.theme.MiuixTheme.textStyles.button,
                    )
                }
            },
            dismissButton = {
                top.yukonga.miuix.kmp.basic.Button(
                    onClick = { pendingDelete = null },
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

@Composable
private fun LocalPanel(model: AppModel) {
    LaunchedEffect(Unit) { model.refreshComponents() }
    val colors = MiuixTheme.colorScheme
    val type = MiuixTheme.textStyles
    val oc = model.componentById("oc")
    val busy = componentBusy(oc)
    var confirmInstall by remember { mutableStateOf(false) }
    top.yukonga.miuix.kmp.basic.Card {
        Row(
            Modifier.padding(horizontal = 16.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(52.dp)
                    .clip(CircleShape)
                    .background(colors.primary.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center,
            ) {
                top.yukonga.miuix.kmp.symbol.Symbol(
                    MiuixIcons.Symbol.Computer,
                    contentDescription = null,
                    modifier = Modifier.size(24.dp),
                    tint = colors.primary,
                )
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text("本机 OpenCode", style = type.title3)
                Text(
                    when {
                        oc?.installed == true -> "已安装 · OpenCode ${oc.version}"
                        busy -> "正在准备运行时…"
                        else -> "按需下载 opencode 与 Alpine 运行时"
                    },
                    style = type.footnote1,
                    color = colors.onSurfaceSecondary,
                )
            }
            if (model.connecting || busy) {
                top.yukonga.miuix.kmp.basic.CircularProgressIndicator(progress = null, size = 18.dp)
            }
        }
    }
    Spacer(Modifier.height(14.dp))
    top.yukonga.miuix.kmp.basic.Card {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
            Text("OpenCode 运行在安卓手机上", style = type.body2)
            Text(
                if (oc?.installed == true) {
                    "服务和会话都在这台手机里；占用的存储与内存比远程连接多。"
                } else {
                    "首次使用需要下载 OpenCode 运行时（opencode 内核 + Alpine rootfs + 命令行工具）；安装后即可离线使用。"
                },
                style = type.footnote1,
                color = colors.onSurfaceSecondary,
            )
        }
    }
    Spacer(Modifier.height(16.dp))
    val err = model.connectionError ?: if (oc?.phase == "failed" && !busy) oc.error else null
    if (err != null) {
        FormError(null, err)
        Spacer(Modifier.height(10.dp))
    }
    val failedLogs = if (!model.connecting) model.localStart?.logs.orEmpty() else emptyList()
    if (failedLogs.isNotEmpty()) {
        top.yukonga.miuix.kmp.basic.Card {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
            ) {
                Text(
                    "启动日志",
                    style = type.footnote1,
                    color = colors.onSurfaceSecondary,
                )
                Spacer(Modifier.height(6.dp))
                LocalStartLogBox(
                    logs = failedLogs,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(160.dp),
                )
            }
        }
        Spacer(Modifier.height(10.dp))
    }
    when {
        oc == null -> {
            top.yukonga.miuix.kmp.basic.Button(
                onClick = { model.startLocalNow() },
                modifier = Modifier.fillMaxWidth(),
                colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.buttonColorsPrimary(),
            ) {
                top.yukonga.miuix.kmp.basic.Text(
                    text = if (model.connecting) "正在启动本机…" else "启动并连接",
                    style = MiuixTheme.textStyles.button,
                )
            }
        }
        oc.installed -> {
            top.yukonga.miuix.kmp.basic.Button(
                onClick = {
                    if (model.connecting) model.cancelConnect() else model.startLocalNow()
                },
                modifier = Modifier.fillMaxWidth(),
                colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.buttonColorsPrimary(),
            ) {
                top.yukonga.miuix.kmp.basic.Text(
                    text = if (model.connecting) "正在启动本机…" else "启动并连接",
                    style = MiuixTheme.textStyles.button,
                )
            }
            Spacer(Modifier.height(10.dp))
            Text(
                "运行时已就绪，服务只在这台手机上启动。",
                style = type.footnote2,
                color = colors.onSurfaceSecondary,
            )
        }
        busy -> {
            top.yukonga.miuix.kmp.basic.Card {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
                    ComponentProgressBlock(oc)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "下载在后台继续，可离开此页面；取消后进度会保留。",
                        style = type.footnote2,
                        color = colors.onSurfaceSecondary,
                    )
                    Spacer(Modifier.height(10.dp))
                    top.yukonga.miuix.kmp.basic.Button(
                        onClick = { model.cancelComponent(oc.id) },
                        modifier = Modifier.fillMaxWidth(),
                        colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.buttonColors(),
                    ) {
                        top.yukonga.miuix.kmp.basic.Text(
                            text = "取消下载",
                            style = MiuixTheme.textStyles.button,
                        )
                    }
                }
            }
        }
        else -> {
            top.yukonga.miuix.kmp.basic.Button(
                onClick = { confirmInstall = true },
                modifier = Modifier.fillMaxWidth(),
                colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.buttonColorsPrimary(),
            ) {
                top.yukonga.miuix.kmp.basic.Text(
                    text = if (oc.phase == "failed") "重试下载运行时" else "下载并安装运行时（${fmtBytes(oc.downloadBytes)}）",
                    style = MiuixTheme.textStyles.button,
                )
            }
            Spacer(Modifier.height(10.dp))
            Text(
                "下载约 ${fmtBytes(oc.downloadBytes)}，解压安装后约占用 ${fmtBytes(oc.unpackBytes)} 存储；支持断点续传，建议在 Wi-Fi 下进行。",
                style = type.footnote2,
                color = colors.onSurfaceSecondary,
            )
        }
    }
    if (confirmInstall && oc != null) {
        ComponentInstallConfirmDialog(model, oc, onDismiss = { confirmInstall = false })
    }
}

/** 启动进度弹窗里的实时日志窗口：等宽小字、自动滚到最新一行。 */
@Composable
private fun LocalStartLogBox(logs: List<String>, modifier: Modifier = Modifier) {
    val colors = MiuixTheme.colorScheme
    val scroll = rememberScrollState()
    LaunchedEffect(logs.size) {
        try {
            scroll.scrollTo(scroll.maxValue)
        } catch (_: Exception) {
        }
    }
    Column(
        modifier
            .clip(RoundedCornerShape(8.dp))
            .background(colors.surfaceContainerHigh)
            .verticalScroll(scroll)
            .padding(horizontal = 8.dp, vertical = 6.dp),
    ) {
        logs.forEach { line ->
            Text(
                line,
                style = MiuixTheme.textStyles.footnote2,
                color = colors.onSurfaceSecondary,
                fontFamily = FontFamily.Monospace,
                lineHeight = 15.sp,
            )
        }
    }
}

@Composable
private fun PasswordInput(
    value: String,
    onValueChange: (String) -> Unit,
    visible: Boolean,
    onToggle: () -> Unit,
) {
    val state = androidx.compose.foundation.text.input.rememberTextFieldState(value)
    var lastEmitted by remember { mutableStateOf(value) }
    LaunchedEffect(value) {
        if (value != lastEmitted && state.text.toString() != value) {
            state.setTextAndPlaceCursorAtEnd(value)
        }
    }
    LaunchedEffect(state) {
        snapshotFlow { state.text.toString() }.collect { text ->
            if (text != value) {
                lastEmitted = text
                onValueChange(text)
            }
        }
    }
    Column {
        Text(
            "密码",
            style = MiuixTheme.textStyles.footnote2,
            color = MiuixTheme.colorScheme.onSurfaceSecondary,
            modifier = Modifier.padding(start = 4.dp, bottom = 4.dp),
        )
        top.yukonga.miuix.kmp.basic.TextField(
            state = state,
            modifier = Modifier.fillMaxWidth(),
            label = "服务器密码",
            useLabelAsPlaceholder = true,
            insideMargin = androidx.compose.ui.unit.DpSize(8.dp, 10.dp),
            textStyle = MiuixTheme.textStyles.footnote1,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            lineLimits = androidx.compose.foundation.text.input.TextFieldLineLimits.SingleLine,
            trailingIcon = {
                Text(
                    if (visible) "隐藏" else "显示",
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.primary,
                    modifier = Modifier
                        .clickableNoRipple { onToggle() }
                        .padding(horizontal = 4.dp),
                )
            },
            outputTransformation = if (!visible) {
                androidx.compose.foundation.text.input.OutputTransformation {
                    if (length > 0) replace(0, length, "•".repeat(length))
                }
            } else {
                null
            },
        )
    }
}

@Composable
private fun FormError(local: String?, remote: String?) {
    val message = local ?: remote ?: return
    Text(
        message,
        style = MiuixTheme.textStyles.footnote1,
        color = MiuixTheme.colorScheme.error,
    )
    Spacer(Modifier.height(10.dp))
}

@Composable
private fun ConnectButton(
    busy: Boolean,
    label: String,
    onClick: () -> Unit,
    onCancel: () -> Unit,
    enabled: Boolean = true,
) {
    top.yukonga.miuix.kmp.basic.Button(
        onClick = { if (busy) onCancel() else onClick() },
        modifier = Modifier.fillMaxWidth(),
        enabled = busy || enabled,
        colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.buttonColorsPrimary(),
    ) {
        top.yukonga.miuix.kmp.basic.Text(
            text = if (busy) "取消" else label,
            style = MiuixTheme.textStyles.button,
        )
    }
}

@Composable
private fun SavedSection(
    model: AppModel,
    kind: ConnectionKind,
    onPick: (SavedConnection) -> Unit,
    onDelete: (String) -> Unit,
) {
    val saved = model.savedConnectionsOf(kind)
    if (saved.isEmpty()) {
        Spacer(Modifier.height(18.dp))
        return
    }
    val colors = MiuixTheme.colorScheme
    val type = MiuixTheme.textStyles
    Spacer(Modifier.height(22.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("最近连接", style = type.body2, modifier = Modifier.weight(1f))
        Box(
            Modifier
                .clip(RoundedCornerShape(8.dp))
                .background(MiuixTheme.colorScheme.onSurfaceSecondary.copy(alpha = 0.12f))
                .padding(horizontal = 8.dp, vertical = 3.dp),
        ) {
            Text(
                "${saved.size} 个",
                style = MiuixTheme.textStyles.footnote2,
                color = MiuixTheme.colorScheme.onSurfaceSecondary,
                maxLines = 1,
            )
        }
    }
    Spacer(Modifier.height(8.dp))
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        saved.forEach { item ->
            top.yukonga.miuix.kmp.basic.Card(onClick = { onPick(item) }) {
                Row(
                    Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(colors.primary.copy(alpha = 0.10f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        top.yukonga.miuix.kmp.symbol.Symbol(
                            when (kind) {
                                ConnectionKind.Remote -> MiuixIcons.Symbol.CloudFill
                                ConnectionKind.Lan -> MiuixIcons.Symbol.Wlan
                                ConnectionKind.Local -> MiuixIcons.Symbol.Phone
                            },
                            contentDescription = null,
                            modifier = Modifier.size(17.dp),
                            tint = colors.primary,
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        val remark = model.serverRemark(item.url)
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (remark.isNotBlank()) {
                                ServerRemarkCapsule(remark, maxWidth = 72.dp)
                                Spacer(Modifier.width(6.dp))
                            }
                            Text(
                                prettyServer(item.url),
                                style = type.body1,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        Text(
                            if (item.password.isBlank()) "无密码" else "已保存凭据 · ${item.kind.label}",
                            style = type.footnote2,
                            color = colors.onSurfaceSecondary,
                        )
                    }
                    Spacer(Modifier.width(6.dp))
                    Text("连接", style = type.footnote2, color = colors.primary)
                    Spacer(Modifier.width(10.dp))
                    top.yukonga.miuix.kmp.basic.IconButton(
                        onClick = { onDelete(item.url) },
                        cornerRadius = 10.dp,
                        minHeight = 36.dp,
                        minWidth = 36.dp,
                    ) {
                        top.yukonga.miuix.kmp.symbol.Symbol(
                            MiuixIcons.Symbol.Delete,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = colors.error,
                        )
                    }
                }
            }
        }
    }
}

private fun prettyServer(url: String): String =
    url.removePrefix("http://").removePrefix("https://").trimEnd('/')

/** "http://host:port" → (scheme, host, port)。 */
private fun splitServerUrl(raw: String): Triple<String, String, String> {
    val text = raw.trim()
    val scheme = if (text.startsWith("https://", ignoreCase = true)) "https" else "http"
    val rest = text.removePrefix("https://").removePrefix("http://").trimEnd('/')
    val host = rest.substringBefore(':')
    val port = rest.substringAfter(':', "").takeWhile { it.isDigit() }
    return Triple(scheme, host, port)
}

/** 三个输入合回一个 URL；主机为空时返回空串。 */
private fun composeServerUrl(scheme: String, host: String, port: String): String {
    val h = host.trim()
    if (h.isEmpty()) return ""
    return if (port.isBlank()) "$scheme://$h" else "$scheme://$h:${port.trim()}"
}

