package com.domgur0.lyricue.ui

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.domgur0.lyricue.core.LyricsSource
import com.domgur0.lyricue.core.NotificationAccess
import com.domgur0.lyricue.core.OverlaySecondary
import com.domgur0.lyricue.core.PlayerHub
import com.domgur0.lyricue.core.ThemeMode
import com.domgur0.lyricue.overlay.FloatingLyricsService
import com.domgur0.lyricue.platform.LyricsPublisherService
import com.domgur0.lyricue.ui.sheets.AccountSheet
import com.domgur0.lyricue.ui.sheets.OverlayColorSheet
import com.domgur0.lyricue.ui.sheets.OptionSheet
import com.domgur0.lyricue.ui.sheets.WhitelistSheet
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.NavigationBar
import top.yukonga.miuix.kmp.basic.NavigationBarItem
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SnackbarHost
import top.yukonga.miuix.kmp.basic.SnackbarHostState
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Music
import top.yukonga.miuix.kmp.icon.extended.Refresh
import top.yukonga.miuix.kmp.icon.extended.ScreenMirroring
import top.yukonga.miuix.kmp.icon.extended.Settings
import top.yukonga.miuix.kmp.theme.MiuixTheme

private enum class Sheet { Account, Theme, Source, Whitelist, OverlayLines, OverlaySecondary, OverlayColor }

/**
 * Application shell: one Scaffold, a two-tab NavigationBar, and every modal in one
 * place. Screens stay dumb and read their state from [PlayerHub].
 */
@Composable
fun LyricueApp() {
    val context = LocalContext.current
    val settings = PlayerHub.settings
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val showMessage: (String) -> Unit = remember {
        { message -> scope.launch { snackbar.showSnackbar(message) } }
    }

    // Subscribe to a single boolean instead of the whole state: the shell must not
    // recompose on every 180 ms lyric tick.
    val overlayRunning by remember {
        PlayerHub.state.map { it.overlayRunning }.distinctUntilChanged()
    }.collectAsState(initial = false)

    var tab by rememberSaveable { mutableIntStateOf(0) }
    val settingsScrollBehavior = MiuixScrollBehavior()
    var sheet by remember { mutableStateOf<Sheet?>(null) }

    val overlayEnabled by settings.overlayEnabled.collectAsState()
    val flymeEnabled by settings.flymeEnabled.collectAsState()
    val superLyricEnabled by settings.superLyricEnabled.collectAsState()
    val themeMode by settings.themeMode.collectAsState()
    val lyricsSource by settings.lyricsSource.collectAsState()
    val overlayLines by settings.overlayLines.collectAsState()
    val overlaySecondary by settings.overlaySecondary.collectAsState()
    val overlayColor by settings.overlayColor.collectAsState()
    val overlayCustomColor by settings.overlayCustomColor.collectAsState()
    val fontSize by settings.fontSize.collectAsState()

    // Flyme / SuperLyric publishing needs one foreground service while either is on.
    LaunchedEffect(flymeEnabled, superLyricEnabled) {
        syncPublisherService(context)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = if (tab == 0) "歌词" else "设置",
                largeTitle = if (tab == 0) "正在播放" else "设置",
                subtitle = if (tab == 0) "" else "Lyricue 2.0 · Miuix",
                scrollBehavior = if (tab == 1) settingsScrollBehavior else null,
                actions = {
                    if (tab == 0) {
                        IconButton(onClick = { PlayerHub.refreshNow() }) {
                            Icon(
                                imageVector = MiuixIcons.Refresh,
                                contentDescription = "刷新",
                                tint = MiuixTheme.colorScheme.onSurface,
                            )
                        }
                    }
                    IconButton(
                        onClick = {
                            toggleOverlay(context, enabled = !overlayEnabled, message = showMessage)
                        },
                    ) {
                        Icon(
                            imageVector = MiuixIcons.ScreenMirroring,
                            contentDescription = "悬浮歌词",
                            tint = if (overlayRunning) {
                                MiuixTheme.colorScheme.primary
                            } else {
                                MiuixTheme.colorScheme.onSurface
                            },
                        )
                    }
                },
            )
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = tab == 0,
                    onClick = { tab = 0 },
                    icon = MiuixIcons.Music,
                    label = "歌词",
                )
                NavigationBarItem(
                    selected = tab == 1,
                    onClick = { tab = 1 },
                    icon = MiuixIcons.Settings,
                    label = "设置",
                )
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize()) {
            when (tab) {
                0 -> LyricsScreen(
                    fontSize = fontSize,
                    modifier = Modifier.padding(padding),
                    onOpenSettings = { tab = 1 },
                    onRetryLyrics = { PlayerHub.retryLyrics() },
                )

                else -> SettingsScreen(
                    modifier = Modifier.padding(padding),
                    scrollBehavior = settingsScrollBehavior,
                    onOpenAccount = { sheet = Sheet.Account },
                    onPickTheme = { sheet = Sheet.Theme },
                    onPickSource = { sheet = Sheet.Source },
                    onPickWhitelist = { sheet = Sheet.Whitelist },
                    onOpenNotificationAccess = {
                        runCatching { context.startActivity(NotificationAccess.settingsIntent()) }
                    },
                    onPickOverlayLines = { sheet = Sheet.OverlayLines },
                    onPickOverlaySecondary = { sheet = Sheet.OverlaySecondary },
                    onPickOverlayColor = { sheet = Sheet.OverlayColor },
                    onToggleOverlay = { enabled ->
                        toggleOverlay(context, enabled, showMessage)
                    },
                    onToggleFlyme = { enabled ->
                        settings.setFlymeEnabled(enabled)
                        syncPublisherService(context)
                    },
                    onToggleSuperLyric = { enabled ->
                        settings.setSuperLyricEnabled(enabled)
                        syncPublisherService(context)
                    },
                    onOpenUrl = { url ->
                        runCatching {
                            context.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)))
                        }
                    },
                )
            }

            AccountSheet(
                show = sheet == Sheet.Account,
                onDismiss = { sheet = null },
                onMessage = showMessage,
            )

            OptionSheet(
                show = sheet == Sheet.Theme,
                title = "主题",
                options = listOf("跟随系统", "浅色", "深色"),
                selectedIndex = themeMode.ordinal,
                onSelect = { index ->
                    ThemeMode.entries.getOrNull(index)?.let(settings::setThemeMode)
                    sheet = null
                },
                onDismiss = { sheet = null },
            )

            OptionSheet(
                show = sheet == Sheet.Source,
                title = "歌词来源",
                options = listOf(
                    "自动（多源依次尝试，推荐）",
                    "Spotify 官方（需 sp_dc）",
                    "网易云音乐",
                    "QQ 音乐",
                    "LRCLIB",
                    "Musixmatch",
                    "AMLL / Melisma（需 Spotify ID）",
                    "Spicy Lyrics（需密钥）",
                ),
                selectedIndex = lyricsSource.ordinal,
                onSelect = { index ->
                    LyricsSource.entries.getOrNull(index)?.let(settings::setLyricsSource)
                    if (index == LyricsSource.Spotify.ordinal && settings.spDc.value.isBlank()) {
                        showMessage("Spotify 官方歌词需要先在账号面板填写 sp_dc")
                    }
                    PlayerHub.retryLyrics()
                    sheet = null
                },
                onDismiss = { sheet = null },
            )

            WhitelistSheet(
                show = sheet == Sheet.Whitelist,
                onDismiss = { sheet = null },
                onMessage = showMessage,
            )

            OptionSheet(
                show = sheet == Sheet.OverlayLines,
                title = "悬浮歌词显示行数",
                options = listOf("单行", "双行（当前 + 下一句）", "三行（当前 + 后两句）"),
                selectedIndex = (overlayLines - 1).coerceIn(0, 2),
                onSelect = { index ->
                    settings.setOverlayLines(index + 1)
                    sheet = null
                },
                onDismiss = { sheet = null },
            )

            val secondaryOptions = listOf(
                OverlaySecondary.Translation,
                OverlaySecondary.Romanization,
                OverlaySecondary.None,
            )
            OptionSheet(
                show = sheet == Sheet.OverlaySecondary,
                title = "悬浮歌词副行",
                options = listOf("翻译", "罗马音（需歌词源提供）", "不显示"),
                selectedIndex = secondaryOptions.indexOf(overlaySecondary).coerceAtLeast(0),
                onSelect = { index ->
                    secondaryOptions.getOrNull(index)?.let(settings::setOverlaySecondary)
                    sheet = null
                },
                onDismiss = { sheet = null },
            )

            OverlayColorSheet(
                show = sheet == Sheet.OverlayColor,
                initialHex = overlayCustomColor.ifBlank { overlayColor },
                onSave = { hex ->
                    settings.setOverlayCustomColor(hex)
                    settings.setOverlayColor(hex)
                    showMessage("已应用自定义颜色 $hex")
                    sheet = null
                },
                onDismiss = { sheet = null },
            )
        }
    }
}

private fun syncPublisherService(context: Context) {
    com.domgur0.lyricue.platform.PublisherLauncher.sync(context)
}

private fun toggleOverlay(context: Context, enabled: Boolean, message: (String) -> Unit) {
    val settings = PlayerHub.settings
    val intent = Intent(context, FloatingLyricsService::class.java)
    settings.markOverlayConfigured()
    // LSP + no-background: SystemUI draws the overlay; starting the app's own
    // floating service would suppress the SystemUI window (appOverlay flag).
    val useAppService = !(settings.lspEnabled.value && settings.noBackground.value)
    if (!enabled) {
        settings.setOverlayEnabled(false)
        context.stopService(intent)
        com.domgur0.lyricue.lsp.LspOverlaySettings.push(context, force = true)
        return
    }
    if (useAppService && !NotificationAccess.canDrawOverlays(context)) {
        // Some ROMs keep the appop "allow" while canDrawOverlays() still reports false;
        // let the service try and fail gracefully instead of blocking the toggle here.
        message("如未显示，请在系统设置中允许“显示在其他应用上层”")
    }
    settings.setOverlayEnabled(true)
    if (useAppService) {
        runCatching { ContextCompat.startForegroundService(context, intent) }
            .onFailure {
                settings.setOverlayEnabled(false)
                message("无法启动悬浮歌词服务")
            }
    } else {
        // Stop a leftover app-drawn window from an earlier mode.
        context.stopService(intent)
    }
    com.domgur0.lyricue.lsp.LspOverlaySettings.push(context, force = true)
}
