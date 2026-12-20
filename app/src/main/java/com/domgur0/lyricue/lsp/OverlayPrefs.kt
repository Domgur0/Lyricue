package com.domgur0.lyricue.lsp

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import org.json.JSONObject

/**
 * Overlay appearance cached inside the host process (Spotify or SystemUI).
 *
 * The app cannot share its SharedPreferences across UIDs, so it broadcasts the values
 * and the module stores them next to itself; that also keeps them across reboots as
 * soon as the app has sent them once. Changes made from the system overlay's settings
 * panel are stored here too and mirrored back to the app by broadcast.
 */
internal object OverlayPrefs {

    @Volatile
    var accent: Int = 0xFF39B4E8.toInt()

    @Volatile
    var fontSize: Int = 22

    @Volatile
    var lines: Int = 2

    @Volatile
    var secondary: String = "Translation"

    @Volatile
    var opacity: Float = 0.92f

    @Volatile
    var flymeEnabled: Boolean = false

    @Volatile
    var superLyricEnabled: Boolean = false

    /** Freshness stamp for "the in-app floating window is showing". */
    @Volatile
    private var appOverlayAt: Long = 0L

    fun isAppOverlayRunning(): Boolean =
        appOverlayAt > 0L && android.os.SystemClock.elapsedRealtime() - appOverlayAt < 8_000L

    /** When false the app draws the overlay (and Lyricue has to be running). */
    @Volatile
    var noBackground: Boolean = true

    /** The app's 悬浮歌词 switch; false hides this overlay everywhere. */
    @Volatile
    var overlayEnabled: Boolean = false

    @Volatile
    var lspEnabled: Boolean = false

    @Volatile
    var compatMode: Boolean = false

    @Volatile
    var cardButton: Boolean = true

    /** Package of the music app currently owning playback (set by LspPublisher). */
    @Volatile
    var notificationSourcePackage: String = ""

    /** Timestamp of the last "app is foreground" push; 0 means background. */
    @Volatile
    private var appForegroundAt: Long = 0L

    fun isAppForeground(): Boolean =
        appForegroundAt > 0L && android.os.SystemClock.elapsedRealtime() - appForegroundAt < 6_000L

    /** Window y offset in pixels; null means "use the default top position". */
    @Volatile
    var offsetY: Int? = null

    /** Invoked on the main thread when the appearance changes. */
    var onChange: (() -> Unit)? = null

    /** Invoked when the app's overlay switch changed from off to on. */
    var onOverlayEnabled: (() -> Unit)? = null

    private var wasOverlayEnabled: Boolean = overlayEnabled

    /** Extra listeners (e.g. music-app notification refresh); kept separate so a
     *  process-specific listener never replaces the SystemUI overlay's own refresh. */
    private val listeners = java.util.concurrent.CopyOnWriteArrayList<() -> Unit>()

    fun addListener(listener: () -> Unit) {
        if (listeners.none { it === listener }) listeners += listener
    }

    private var installed = false
    private var appContext: Context? = null
    private var lastAppliedJson: String? = null

    fun install(context: Context) {
        if (installed) return
        installed = true
        val appContext = context.applicationContext
        this.appContext = appContext
        LspToken.load(appContext)
        load(appContext)

        val filter = IntentFilter(LspProtocol.ACTION_OVERLAY_SETTINGS)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                when (intent.action) {
                    else -> {
                        val candidate = intent.getStringExtra(LspProtocol.EXTRA_TOKEN)
                        // Always adopt the app's current token: a reinstall or
                        // debug/release switch changes it, and keeping the old one
                        // silently blocks all state and control broadcasts.
                        if (!LspToken.adopt(appContext, candidate)) return
                        // Appearance is always sent by the app itself, so this also
                        // tells us which token to use for messages back to the app.
                        LspToken.adoptApp(appContext, candidate)
                        intent.getStringExtra(LspProtocol.EXTRA_JSON)?.let { apply(appContext, it) }
                    }
                }
            }
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                appContext.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                appContext.registerReceiver(receiver, filter)
            }
        }.onFailure { XposedLog.log("overlay settings receiver failed: ${it.message}") }
    }

    fun parseColor(hex: String?): Int? {
        if (hex.isNullOrBlank()) return null
        return runCatching { android.graphics.Color.parseColor(hex) }.getOrNull()
    }

    fun setAccentHex(hex: String) {
        parseColor(hex)?.let { accent = it }
        persist()
        onChange?.invoke()
        listeners.forEach { runCatching { it() } }
    }

    fun updateFontSize(value: Int) {
        fontSize = value.coerceIn(12, 32)
        persist()
        onChange?.invoke()
        listeners.forEach { runCatching { it() } }
    }

    fun updateLines(value: Int) {
        lines = value.coerceIn(1, 3)
        persist()
        onChange?.invoke()
        listeners.forEach { runCatching { it() } }
    }

    fun updateSecondary(mode: String) {
        secondary = mode
        persist()
        onChange?.invoke()
        listeners.forEach { runCatching { it() } }
    }

    fun setOffset(y: Int) {
        offsetY = y
        persist()
    }

    private fun load(context: Context) {
        val raw = context.getSharedPreferences(prefsName(), Context.MODE_PRIVATE)
            .getString(KEY, null) ?: return
        apply(context, raw, persist = false)
    }

    private fun apply(context: Context, json: String, persist: Boolean = true) {
        if (json == lastAppliedJson) return
        lastAppliedJson = json
        val node = runCatching { JSONObject(json) }.getOrNull() ?: return
        val appearance = OverlayAppearance.fromJsonObject(node)
        parseColor(appearance.accentHex)?.let { accent = it }
        fontSize = appearance.fontSize.coerceIn(12, 32)
        lines = appearance.lines.coerceIn(1, 3)
        secondary = appearance.secondary
        opacity = appearance.opacity.coerceIn(0.2f, 1f)
        flymeEnabled = appearance.flyme
        superLyricEnabled = appearance.superLyric
        noBackground = appearance.noBackground
        overlayEnabled = appearance.overlayEnabled
        lspEnabled = appearance.lspEnabled
        compatMode = appearance.compatMode
        cardButton = appearance.cardButton
        appOverlayAt = if (node.optBoolean("appOverlay", false)) {
            android.os.SystemClock.elapsedRealtime()
        } else {
            0L
        }
        appForegroundAt = if (node.optBoolean("appForeground", false))
            android.os.SystemClock.elapsedRealtime() else 0L
        if (node.has("offsetY")) offsetY = node.optInt("offsetY")

        if (persist) {
            context.getSharedPreferences(prefsName(), Context.MODE_PRIVATE)
                .edit().putString(KEY, json).apply()
        }
        val enabledTurnedOn = appearance.overlayEnabled && !wasOverlayEnabled
        wasOverlayEnabled = appearance.overlayEnabled
        XposedLog.log("appearance accent=${accent} flyme=${flymeEnabled} super=${superLyricEnabled} appOverlay=${isAppOverlayRunning()} overlay=${overlayEnabled} turnedOn=${enabledTurnedOn}")
        onChange?.invoke()
        if (enabledTurnedOn) onOverlayEnabled?.invoke()
        listeners.forEach { runCatching { it() } }
    }

    /** Current appearance as JSON, pushed to music apps when they ask for state. */
    fun currentJson(): String {
        val base = OverlayAppearance(
            accentHex = String.format("#%06X", accent and 0xFFFFFF),
            fontSize = fontSize,
            lines = lines,
            secondary = secondary,
            opacity = opacity,
            noBackground = noBackground,
            flyme = flymeEnabled,
            superLyric = superLyricEnabled,
            overlayEnabled = overlayEnabled,
            lspEnabled = lspEnabled,
            compatMode = compatMode,
            cardButton = cardButton,
        ).toJsonObject().apply {
            offsetY?.let { put("offsetY", it) }
        }.toString()
        return base
    }

    fun persist() {
        val context = appContext ?: return
        val json = OverlayAppearance(
            accentHex = String.format("#%06X", accent and 0xFFFFFF),
            fontSize = fontSize,
            lines = lines,
            secondary = secondary,
            opacity = opacity,
            noBackground = noBackground,
            flyme = flymeEnabled,
            superLyric = superLyricEnabled,
            overlayEnabled = overlayEnabled,
            lspEnabled = lspEnabled,
            compatMode = compatMode,
            cardButton = cardButton,
        ).toJsonObject().apply {
            offsetY?.let { put("offsetY", it) }
        }.toString()
        context.getSharedPreferences(prefsName(), Context.MODE_PRIVATE)
            .edit().putString(KEY, json).apply()
    }

    private fun prefsName(): String =
        "lyricify_lsp_appearance_" + com.domgur0.lyricue.BuildConfig.APPLICATION_ID.replace('.', '_')

    private const val KEY = "overlay"
}
