package com.domgur0.lyricue.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.dp
import com.domgur0.lyricue.BuildConfig
import com.domgur0.lyricue.core.LyricsSource
import com.domgur0.lyricue.core.NotificationAccess
import com.domgur0.lyricue.core.OverlaySecondary
import com.domgur0.lyricue.core.PlayerHub
import com.domgur0.lyricue.core.ThemeMode
import com.domgur0.lyricue.lsp.LspOverlaySettings
import com.domgur0.lyricue.lsp.LspStateClient
import com.domgur0.lyricue.lsp.LspPlaybackSource
import com.domgur0.lyricue.ui.components.ColorSwatchRow
import com.domgur0.lyricue.ui.components.SectionSpacer
import com.domgur0.lyricue.ui.components.SourcePill
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.overlay.OverlayBottomSheet
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.preference.SliderPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val OVERLAY_COLORS = listOf(
    0xFF39B4E8,
    0xFFE05252,
    0xFF52C57A,
    0xFFC9A84C,
    0xFF7B5CC7,
)

@Composable
fun SettingsScreen(
    modifier: Modifier = Modifier,
    scrollBehavior: ScrollBehavior? = null,
    onOpenAccount: () -> Unit,
    onPickTheme: () -> Unit,
    onPickSource: () -> Unit,
    onPickWhitelist: () -> Unit,
    onOpenNotificationAccess: () -> Unit,
    onToggleOverlay: (Boolean) -> Unit,
    onPickOverlayLines: () -> Unit,
    onPickOverlaySecondary: () -> Unit,
    onPickOverlayColor: () -> Unit,
    onToggleFlyme: (Boolean) -> Unit,
    onToggleSuperLyric: (Boolean) -> Unit,
    onOpenUrl: (String) -> Unit,
    onDemoToggled: () -> Unit = {},
) {
    val context = LocalContext.current
    val settings = PlayerHub.settings
    val authState by PlayerHub.auth.state.collectAsState()

    val themeMode by settings.themeMode.collectAsState()
    val fontSize by settings.fontSize.collectAsState()
    val artColor by settings.artColor.collectAsState()
    val lyricsSource by settings.lyricsSource.collectAsState()
    val compatMode by settings.compatMode.collectAsState()
    val lspEnabled by settings.lspEnabled.collectAsState()
    val noBackground by settings.noBackground.collectAsState()
    val lspConnected by LspPlaybackSource.connected.collectAsState()
    val lspCardButton by settings.lspCardButton.collectAsState()
    val whitelist by settings.whitelist.collectAsState()
    val overlayEnabled by settings.overlayEnabled.collectAsState()
    val overlayOpacity by settings.overlayOpacity.collectAsState()
    val overlayColor by settings.overlayColor.collectAsState()
    val overlayCustomColor by settings.overlayCustomColor.collectAsState()
    val overlayFontSize by settings.overlayFontSize.collectAsState()
    val overlayLines by settings.overlayLines.collectAsState()
    val overlaySecondary by settings.overlaySecondary.collectAsState()
    val flymeEnabled by settings.flymeEnabled.collectAsState()
    val superLyricEnabled by settings.superLyricEnabled.collectAsState()
    val superLyricStatus by com.domgur0.lyricue.platform.SuperLyricPublisher.statusFlow.collectAsState()
    val spicyKey by settings.spicyKey.collectAsState()
    var showSpicyKey by remember { mutableStateOf(false) }

    var resumeTick by remember { mutableStateOf(0) }
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) resumeTick++
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val notificationAccess = remember(resumeTick, compatMode) { NotificationAccess.isEnabled(context) }
    val overlayPermission = remember(resumeTick, overlayEnabled) { NotificationAccess.canDrawOverlays(context) }
    val statusIssue = when {
        lspEnabled -> when {
            !lspConnected -> "LSP 未连接"
            !noBackground && overlayEnabled && !overlayPermission -> "悬浮窗权限未授予"
            else -> null
        }
        !notificationAccess -> "通知使用权未授予"
        overlayEnabled && !overlayPermission -> "悬浮窗权限未授予"
        else -> null
    }
    var showOverlayStyle by remember { mutableStateOf(false) }
    var showLspHelp by remember { mutableStateOf(false) }
    var showNotifyDiag by remember { mutableStateOf(false) }

    Box(modifier = modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .then(if (scrollBehavior != null) Modifier.nestedScroll(scrollBehavior.nestedScrollConnection) else Modifier),
            contentPadding = PaddingValues(bottom = 24.dp),
        ) {
            item {
                Card(modifier = Modifier.padding(horizontal = 12.dp).padding(top = 8.dp)) {
                    ArrowPreference(
                        title = "配置检查",
                        summary = statusIssue ?: "一切正常 · " + when {
                            lspEnabled -> "LSP 精准模式"
                            else -> "兼容模式"
                        },
                        onClick = {
                            when {
                                statusIssue == null -> Unit
                                lspEnabled && !lspConnected -> showLspHelp = true
                                !lspEnabled && !notificationAccess -> onOpenNotificationAccess()
                                overlayEnabled && !overlayPermission ->
                                    runCatching {
                                        context.startActivity(NotificationAccess.overlayPermissionIntent(context))
                                    }
                            }
                        },
                        endActions = {
                            SourcePill(text = if (statusIssue == null) "正常" else "需处理")
                        },
                    )
                }
            }

            item { SectionSpacer() }

            item {
                SmallTitle("播放与歌词")
                Card(modifier = Modifier.padding(horizontal = 12.dp)) {
                    SwitchPreference(
                        title = "LSP 精准模式",
                        summary = "直接读取音乐软件的播放状态；在 LSPosed 中启用本模块并勾选对应音乐软件",
                        checked = lspEnabled,
                        onCheckedChange = { enabled ->
                            settings.setLspEnabled(enabled)
                            if (enabled) {
                                LspPlaybackSource.clear()
                                LspStateClient.start(context, "ui")
                            } else {
                                LspStateClient.stop(context, "ui")
                                PlayerHub.onLspDisabled()
                            }
                            LspOverlaySettings.push(context)
                            com.domgur0.lyricue.platform.PublisherLauncher.sync(context)
                            PlayerHub.refreshNow()
                        },
                    )
                    if (lspEnabled) {
                        SwitchPreference(
                            title = "无后台模式",
                            summary = "由模块/SystemUI 直接绘制，不启动 Lyricue 服务",
                            checked = noBackground,
                            onCheckedChange = {
                                settings.setNoBackground(it)
                                com.domgur0.lyricue.platform.PublisherLauncher.sync(context)
                                LspOverlaySettings.push(context, force = true)
                            },
                        )
                    }
                    if (lspEnabled) {
                        SwitchPreference(
                            title = "媒体卡片「词」按钮",
                            summary = "尝试在系统媒体卡片显示『词』按钮（部分 ROM 不显示）",
                            checked = lspCardButton,
                            onCheckedChange = settings::setLspCardButton,
                        )
                    }
                    ArrowPreference(
                        title = "歌词来源",
                        summary = lyricsSource.label(),
                        onClick = onPickSource,
                    )
                    ArrowPreference(
                        title = "应用白名单",
                        summary = when {
                            whitelist.isEmpty() -> "全部应用"
                            else -> "${whitelist.size} 个应用"
                        },
                        onClick = onPickWhitelist,
                    )
                }
            }

            item { SectionSpacer() }

            item {
                SmallTitle("悬浮歌词")
                Card(modifier = Modifier.padding(horizontal = 12.dp)) {
                    SwitchPreference(
                        title = "显示悬浮歌词",
                        summary = "在其它应用上层显示滚动歌词",
                        checked = overlayEnabled,
                        onCheckedChange = onToggleOverlay,
                    )
                    ArrowPreference(
                        title = "样式",
                        summary = "字号 " + overlayFontSize + "sp · " + when (overlayLines) {
                            1 -> "单行"
                            3 -> "三行"
                            else -> "双行"
                        } + " · " + overlaySecondary.label(),
                        enabled = overlayEnabled,
                        onClick = { showOverlayStyle = true },
                    )
                    if (lspEnabled) {
                        ArrowPreference(
                            title = "通知诊断",
                            summary = "查看音乐软件通知为什么没有出现",
                            onClick = { showNotifyDiag = true },
                        )
                    }
                }
            }

            item { SectionSpacer() }

            item {
                SmallTitle("外观")
                Card(modifier = Modifier.padding(horizontal = 12.dp)) {
                    ArrowPreference(
                        title = "主题",
                        summary = themeMode.label(),
                        onClick = onPickTheme,
                    )
                    SwitchPreference(
                        title = "跟随封面取色",
                        summary = "用专辑封面的主色调渲染整套界面",
                        checked = artColor,
                        onCheckedChange = settings::setArtColor,
                    )
                    SliderPreference(
                        title = "歌词字号",
                        value = fontSize.toFloat(),
                        onValueChange = { settings.setFontSize(it.toInt()) },
                        valueRange = 12f..32f,
                        steps = 19,
                        valueText = "${fontSize}sp",
                    )
                }
            }

            item { SectionSpacer() }

            item {
                SmallTitle("系统集成")
                Card(modifier = Modifier.padding(horizontal = 12.dp)) {
                    AccountRows(
                        loggedIn = authState.loggedIn,
                        expiresAt = authState.expiresAt,
                        onOpenAccount = onOpenAccount,
                    )
                    ArrowPreference(
                        title = "通知使用权",
                        summary = if (notificationAccess) "已授予" else "未授予 · 读取系统媒体需要",
                        onClick = onOpenNotificationAccess,
                    )
                    SwitchPreference(
                        title = "Flyme 状态栏歌词",
                        summary = if (lspEnabled && noBackground) {
                            "由音乐软件经模块发送 · 作用域只勾该音乐软件"
                        } else {
                            "由 Lyricue 发送 · 作用域只勾 Lyricue"
                        },
                        checked = flymeEnabled,
                        onCheckedChange = onToggleFlyme,
                    )
                    SwitchPreference(
                        title = "SuperLyric 集成",
                        summary = "向 SuperLyric 模块推送逐行歌词 · " + superLyricStatus,
                        checked = superLyricEnabled,
                        onCheckedChange = onToggleSuperLyric,
                    )
                    ArrowPreference(
                        title = "Spicy Lyrics 密钥",
                        summary = if (spicyKey.isBlank()) {
                            "未设置 · 在 developers.spicylyrics.org 获取 sl_pk_… 后填入"
                        } else {
                            "已设置 · 作为额外歌词源"
                        },
                        onClick = { showSpicyKey = true },
                    )
                }
            }

            item { SectionSpacer() }

            item {
                SmallTitle("关于")
                Card(modifier = Modifier.padding(horizontal = 12.dp)) {
                    ArrowPreference(
                        title = "版本",
                        summary = "2.0.0 · Miuix 0.9.4",
                    )
                    ArrowPreference(
                        title = "歌词数据",
                        summary = "Spotify / 网易云 / QQ / LRCLIB / Musixmatch / AMLL / Spicy",
                    )
                    ArrowPreference(
                        title = "GitHub",
                        summary = "Domgur0/Lyricue-Lyrics-Helper",
                        onClick = { onOpenUrl("https://github.com/Domgur0/Lyricue-Lyrics-Helper") },
                    )
                    if (BuildConfig.DEBUG) {
                        ArrowPreference(
                            title = "演示模式（Debug）",
                            summary = if (PlayerHub.isDemoEnabled()) "已开启，再次点击关闭" else "用示例数据预览完整界面",
                            onClick = {
                                PlayerHub.toggleDemo()
                                onDemoToggled()
                            },
                        )
                    }
                }
            }
        }

        if (showSpicyKey) {
            SpicyKeySheet(
                initial = spicyKey,
                onDismiss = { showSpicyKey = false },
                onSave = {
                    settings.setSpicyKey(it)
                    showSpicyKey = false
                },
            )
        }
        if (showOverlayStyle) {
            OverlayStyleSheet(
                onDismiss = { showOverlayStyle = false },
                onPickLines = onPickOverlayLines,
                onPickSecondary = onPickOverlaySecondary,
                onPickColor = onPickOverlayColor,
            )
        }
        if (showLspHelp) {
            LspHelpSheet(onDismiss = { showLspHelp = false })
        }
        if (showNotifyDiag) {
            NotifyDiagSheet(onDismiss = { showNotifyDiag = false })
        }
    }
}

@Composable
private fun OverlayStyleSheet(
    onDismiss: () -> Unit,
    onPickLines: () -> Unit,
    onPickSecondary: () -> Unit,
    onPickColor: () -> Unit,
) {
    val settings = PlayerHub.settings
    val overlayFontSize by settings.overlayFontSize.collectAsState()
    val overlayLines by settings.overlayLines.collectAsState()
    val overlaySecondary by settings.overlaySecondary.collectAsState()
    val overlayOpacity by settings.overlayOpacity.collectAsState()
    val overlayColor by settings.overlayColor.collectAsState()
    val overlayCustomColor by settings.overlayCustomColor.collectAsState()

    OverlayBottomSheet(show = true, title = "悬浮歌词样式", onDismissRequest = onDismiss) {
        Column(modifier = Modifier.padding(horizontal = 20.dp)) {
            SliderPreference(
                title = "字号",
                value = overlayFontSize.toFloat(),
                onValueChange = { settings.setOverlayFontSize(it.toInt()) },
                valueRange = 12f..36f,
                steps = 23,
                valueText = "${overlayFontSize}sp",
            )
            SliderPreference(
                title = "不透明度",
                value = overlayOpacity,
                onValueChange = { settings.setOverlayOpacity(it) },
                valueRange = 0.3f..1f,
                steps = 13,
                valueText = "${(overlayOpacity * 100).toInt()}%",
            )
            ArrowPreference(
                title = "颜色",
                summary = overlayColor,
                onClick = onPickColor,
            )
            ArrowPreference(
                title = "显示行数",
                summary = when (overlayLines) {
                    1 -> "单行"
                    3 -> "三行（当前 + 后两句）"
                    else -> "双行（当前 + 下一句）"
                },
                onClick = onPickLines,
            )
            ArrowPreference(
                title = "副行文本",
                summary = overlaySecondary.label(),
                onClick = onPickSecondary,
            )
            Button(
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
            ) {
                Text("完成")
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun LspHelpSheet(onDismiss: () -> Unit) {
    OverlayBottomSheet(show = true, title = "LSP 未连接", onDismissRequest = onDismiss) {
        Column(modifier = Modifier.padding(horizontal = 20.dp)) {
            Text(
                text = "1. 在 LSPosed 中启用 Lyricue 模块\n" +
                    "2. 作用域勾选「系统界面」与对应音乐软件\n" +
                    "3. 重启音乐软件或重启手机\n" +
                    "4. 在音乐软件里播放一首歌\n\n" +
                    "没有 root 建议改用兼容模式。",
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
            Button(
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
            ) {
                Text("知道了")
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun NotifyDiagSheet(onDismiss: () -> Unit) {
    val context = LocalContext.current
    var tick by remember { mutableStateOf(0) }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        com.domgur0.lyricue.lsp.SystemUiBridge.queryDiagFromModules(context)
    }
    val text = remember(tick) {
        com.domgur0.lyricue.lsp.OverlayDiagnostics.text()
    }
    OverlayBottomSheet(show = true, title = "悬浮歌词通知诊断", onDismissRequest = onDismiss) {
        Column(modifier = Modifier.padding(horizontal = 20.dp)) {
            Text(
                text = text,
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
            Button(
                onClick = {
                    val clipboard = context.getSystemService(android.content.ClipboardManager::class.java)
                    clipboard?.setPrimaryClip(
                        android.content.ClipData.newPlainText("lyricify-diag", text),
                    )
                    tick++
                },
                modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
            ) {
                Text("复制诊断信息")
            }
            Button(
                onClick = {
                    com.domgur0.lyricue.lsp.OverlayDiagnostics.clear()
                    tick++
                },
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            ) {
                Text("清空诊断")
            }
            Button(
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            ) {
                Text("完成")
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun SpicyKeySheet(
    initial: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    val state = rememberTextFieldState(initial)
    OverlayBottomSheet(
        show = true,
        title = "Spicy Lyrics 密钥",
        onDismissRequest = onDismiss,
    ) {
        Column(modifier = Modifier.padding(horizontal = 20.dp)) {
            Text(
                text = "在 developers.spicylyrics.org 的 Melisma 页面生成 sl_pk_ 开头的客户端密钥",
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
            Spacer(Modifier.height(12.dp))
            TextField(
                state = state,
                label = "Client key",
                useLabelAsPlaceholder = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(16.dp))
            Button(
                onClick = { onSave(state.text.toString()) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("保存")
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun AccountRows(
    loggedIn: Boolean,
    expiresAt: Long,
    onOpenAccount: () -> Unit,
) {
    val summary = if (!loggedIn) {
        "未登录 · 点击配置 Client ID 并授权"
    } else {
        val date = remember(expiresAt) {
            if (expiresAt <= 0L) "" else SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())
                .format(Date(expiresAt))
        }
        "已登录 · 令牌有效至 $date"
    }
    ArrowPreference(
        title = "Spotify 账号",
        summary = summary,
        onClick = onOpenAccount,
        endActions = {
            SourcePill(text = if (loggedIn) "已连接" else "未连接")
        },
    )
}

@Composable
private fun OverlayColorRow(
    selected: String,
    custom: String,
    enabled: Boolean,
    onSelect: (String) -> Unit,
    onCustom: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text(
            text = "当前行颜色",
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onBackground.copy(alpha = if (enabled) 1f else 0.4f),
        )
    }
    val options = buildList {
        addAll(OVERLAY_COLORS)
        custom.removePrefix("#").toLongOrNull(16)?.let { add(0xFF000000 or it) }
    }
    ColorSwatchRow(
        options = options,
        selected = selected.removePrefix("#").toLongOrNull(16)?.let { 0xFF000000 or it } ?: OVERLAY_COLORS[0],
        onSelect = { argb ->
            if (enabled) {
                onSelect(String.format("#%06X", argb and 0xFFFFFF))
            }
        },
        modifier = Modifier.padding(horizontal = 4.dp),
    )
    ArrowPreference(
        title = "自定义颜色",
        summary = if (custom.isBlank()) "用取色器选择任意颜色" else custom,
        enabled = enabled,
        onClick = onCustom,
    )
}

private fun ThemeMode.label(): String = when (this) {
    ThemeMode.System -> "跟随系统"
    ThemeMode.Light -> "浅色"
    ThemeMode.Dark -> "深色"
}

private fun LyricsSource.label(): String = when (this) {
    LyricsSource.Auto -> "自动（多源依次尝试，推荐）"
    LyricsSource.Spotify -> "Spotify 官方（需 sp_dc）"
    LyricsSource.Netease -> "网易云音乐"
    LyricsSource.Qq -> "QQ 音乐"
    LyricsSource.Lrclib -> "LRCLIB"
    LyricsSource.Musixmatch -> "Musixmatch"
    LyricsSource.Amll -> "AMLL / Melisma（需 Spotify ID）"
    LyricsSource.Spicy -> "Spicy Lyrics（需密钥）"
}

private fun OverlaySecondary.label(): String = when (this) {
    OverlaySecondary.None -> "不显示"
    OverlaySecondary.Translation -> "翻译"
    OverlaySecondary.Romanization -> "罗马音（需歌词源提供）"
}

