package com.domgur0.lyricue.ui.sheets

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.TextFieldBuffer
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.domgur0.lyricue.core.PlayerHub
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.ColorPicker
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.overlay.OverlayBottomSheet
import top.yukonga.miuix.kmp.preference.CheckboxPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.preference.RadioButtonPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** Spotify credentials + PKCE sign-in, plus the optional advanced fields. */
@Composable
fun AccountSheet(
    show: Boolean,
    onDismiss: () -> Unit,
    onMessage: (String) -> Unit,
) {
    val context = LocalContext.current
    val settings = PlayerHub.settings
    val authState by PlayerHub.auth.state.collectAsState()

    val clientIdState = rememberTextFieldState(settings.clientId.value)
    val redirectState = rememberTextFieldState(settings.redirectUri.value)
    val secretState = rememberTextFieldState(settings.clientSecret.value)
    val spDcState = rememberTextFieldState(settings.spDc.value)
    var useSecret by remember { mutableStateOf(settings.clientSecret.value.isNotBlank()) }

    fun persist() {
        settings.setClientId(clientIdState.text.toString())
        settings.setRedirectUri(redirectState.text.toString())
        settings.setClientSecret(if (useSecret) secretState.text.toString() else "")
        settings.setSpDc(spDcState.text.toString())
    }

    OverlayBottomSheet(
        show = show,
        title = "Spotify 账号",
        onDismissRequest = onDismiss,
    ) {
        Column(
            modifier = Modifier
                .padding(horizontal = 20.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            Text(
                text = if (authState.loggedIn) "已登录，正在读取播放状态" else "未登录",
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
            Spacer(Modifier.height(14.dp))

            TextField(
                state = clientIdState,
                label = "Client ID",
                useLabelAsPlaceholder = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(10.dp))
            TextField(
                state = redirectState,
                label = "Redirect URI",
                useLabelAsPlaceholder = true,
                modifier = Modifier.fillMaxWidth(),
            )

            Spacer(Modifier.height(14.dp))
            Text(
                text = "高级：Client Secret（可选）",
                style = MiuixTheme.textStyles.subtitle,
                color = MiuixTheme.colorScheme.onBackground,
            )
            Spacer(Modifier.height(6.dp))
            SwitchPreference(
                title = "使用 Client Secret",
                summary = "仅当 Spotify 应用要求客户端认证时开启；手机 App 里的 Secret 无法真正保密",
                checked = useSecret,
                onCheckedChange = { enabled ->
                    useSecret = enabled
                    if (!enabled) settings.setClientSecret("")
                },
            )
            if (useSecret) {
                Spacer(Modifier.height(6.dp))
                TextField(
                    state = secretState,
                    label = "Client Secret",
                    useLabelAsPlaceholder = true,
                    outputTransformation = PasswordMask,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            Spacer(Modifier.height(14.dp))
            Text(
                text = "Spotify 官方歌词（可选）",
                style = MiuixTheme.textStyles.subtitle,
                color = MiuixTheme.colorScheme.onBackground,
            )
            Spacer(Modifier.height(6.dp))
            TextField(
                state = spDcState,
                label = "sp_dc Cookie",
                useLabelAsPlaceholder = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = "用它借用网页版播放器的令牌，读取 Spotify 自带歌词（含官方逐行时间轴）。" +
                    "获取方式：浏览器登录 open.spotify.com → 开发者工具 → Cookies → 复制 sp_dc。" +
                    "它等同于账号登录凭证，只保存在本机；留空则跳过 Spotify 歌词。",
                style = MiuixTheme.textStyles.footnote2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )

            if (authState.error != null) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = authState.error.orEmpty(),
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.error,
                )
            }

            Spacer(Modifier.height(18.dp))
            Button(
                onClick = {
                    persist()
                    val url = runCatching { PlayerHub.auth.createAuthorizeUrl() }
                        .onFailure { PlayerHub.auth.setError(it.message) }
                        .getOrNull() ?: return@Button
                    runCatching {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                    }.onFailure { onMessage("无法打开浏览器") }
                },
                colors = ButtonDefaults.buttonColorsPrimary(),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("保存并登录 Spotify")
            }

            Spacer(Modifier.height(4.dp))
            TextButton(
                text = "仅保存",
                onClick = {
                    persist()
                    onMessage("已保存")
                    onDismiss()
                },
                modifier = Modifier.fillMaxWidth(),
            )

            if (authState.loggedIn) {
                TextButton(
                    text = "退出登录",
                    onClick = {
                        PlayerHub.signOut()
                        onMessage("已退出 Spotify")
                        onDismiss()
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            Spacer(Modifier.height(24.dp))
        }
    }
}

/** Replaces every character with a bullet; the underlying value stays untouched. */
private object PasswordMask : OutputTransformation {
    override fun TextFieldBuffer.transformOutput() {
        for (index in 0 until length) {
            replace(index, index + 1, "•")
        }
    }
}

/** A single-choice list rendered as a Miuix bottom sheet. */
@Composable
fun OptionSheet(
    show: Boolean,
    title: String,
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    OverlayBottomSheet(
        show = show,
        title = title,
        onDismissRequest = onDismiss,
    ) {
        Column(modifier = Modifier.padding(bottom = 20.dp)) {
            options.forEachIndexed { index, option ->
                RadioButtonPreference(
                    title = option,
                    selected = index == selectedIndex,
                    onClick = { onSelect(index) },
                )
            }
        }
    }
}

/** Compatibility-mode whitelist: only these apps' media sessions are followed. */
@Composable
fun WhitelistSheet(
    show: Boolean,
    onDismiss: () -> Unit,
    onMessage: (String) -> Unit,
) {
    val context = LocalContext.current
    val settings = PlayerHub.settings
    val whitelist by settings.whitelist.collectAsState()
    val queryState = rememberTextFieldState("")
    val apps = remember { loadLauncherApps(context.packageManager) }

    val query = queryState.text.toString().trim()
    val filtered = remember(query, apps, whitelist) {
        val base = if (query.isEmpty()) {
            apps
        } else {
            apps.filter {
                it.label.contains(query, ignoreCase = true) || it.packageName.contains(query, ignoreCase = true)
            }
        }
        // Selected apps first so the current choice is visible without scrolling.
        base.sortedWith(
            compareByDescending<LauncherApp> { it.packageName in whitelist }
                .thenBy { it.label.lowercase() },
        )
    }

    OverlayBottomSheet(
        show = show,
        title = "应用白名单",
        onDismissRequest = onDismiss,
    ) {
        Column(modifier = Modifier.padding(horizontal = 20.dp)) {
            Text(
                text = "只跟踪选中的应用；不选表示跟踪全部应用。",
                style = MiuixTheme.textStyles.footnote2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
            Spacer(Modifier.height(10.dp))
            TextField(
                state = queryState,
                label = "搜索应用",
                useLabelAsPlaceholder = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
                items(filtered, key = { it.packageName }) { app ->
                    CheckboxPreference(
                        title = app.label,
                        summary = app.packageName,
                        checked = app.packageName in whitelist,
                        onCheckedChange = { settings.toggleWhitelist(app.packageName) },
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            TextButton(
                text = "完成",
                onClick = {
                    onMessage(
                        if (whitelist.isEmpty()) "将跟随所有应用" else "已选择 ${whitelist.size} 个应用",
                    )
                    onDismiss()
                },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

private data class LauncherApp(val label: String, val packageName: String)

private fun loadLauncherApps(packageManager: android.content.pm.PackageManager): List<LauncherApp> {
    val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    return runCatching {
        packageManager.queryIntentActivities(intent, 0)
            .mapNotNull { it.activityInfo?.applicationInfo }
            .distinctBy { it.packageName }
            .map {
                LauncherApp(
                    label = runCatching { packageManager.getApplicationLabel(it).toString() }
                        .getOrDefault(it.packageName),
                    packageName = it.packageName,
                )
            }
            .sortedBy { it.label.lowercase() }
    }.getOrDefault(emptyList())
}

/** Colour picker for the floating-lyrics accent colour. */
@Composable
fun OverlayColorSheet(
    show: Boolean,
    initialHex: String,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var draft by remember(show) {
        mutableStateOf(initialHex.toColorOrNull() ?: Color(0xFF39B4E8))
    }

    OverlayBottomSheet(
        show = show,
        title = "自定义歌词颜色",
        onDismissRequest = onDismiss,
    ) {
        Column(modifier = Modifier.padding(horizontal = 20.dp)) {
            ColorPicker(
                color = draft,
                onColorChanged = { draft = it },
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(26.dp)
                        .clip(CircleShape)
                        .background(draft),
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = draft.toHexString(),
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
                Spacer(Modifier.weight(1f))
                Button(
                    onClick = { onSave(draft.toHexString()) },
                    colors = ButtonDefaults.buttonColorsPrimary(),
                ) {
                    Text("应用")
                }
            }
            Spacer(Modifier.height(20.dp))
        }
    }
}

private fun String.toColorOrNull(): Color? =
    takeIf { it.isNotBlank() }?.let {
        runCatching { Color(android.graphics.Color.parseColor(it)) }.getOrNull()
    }

private fun Color.toHexString(): String = String.format("#%06X", toArgb() and 0xFFFFFF)
