package com.domgur0.lyricue.core

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Theme preference exposed in Settings → 外观. */
enum class ThemeMode { System, Light, Dark }

/** Which lyric provider chain should be used. */
enum class LyricsSource { Auto, Spotify, Netease, Qq, Lrclib, Musixmatch, Amll, Spicy }

/** What the second text line of the floating overlay shows. */
enum class OverlaySecondary { None, Translation, Romanization }

/**
 * Single place that owns every persisted user preference.
 *
 * Each value is exposed as a [StateFlow] so Compose and the background services
 * observe the same source of truth. Writes go through [set] methods which persist
 * first and then publish, keeping the in-memory value and the disk value in sync.
 */
class SettingsStore(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    // ── Spotify credentials ───────────────────────────────────────────────────

    private val _clientId = MutableStateFlow(prefs.getString(KEY_CLIENT_ID, "").orEmpty())
    val clientId: StateFlow<String> = _clientId.asStateFlow()

    private val _redirectUri = MutableStateFlow(
        prefs.getString(KEY_REDIRECT_URI, DEFAULT_REDIRECT_URI) ?: DEFAULT_REDIRECT_URI,
    )
    val redirectUri: StateFlow<String> = _redirectUri.asStateFlow()

    fun setClientId(value: String) {
        val trimmed = value.trim()
        prefs.edit().putString(KEY_CLIENT_ID, trimmed).apply()
        _clientId.value = trimmed
    }

    fun setRedirectUri(value: String) {
        val trimmed = value.trim().ifEmpty { DEFAULT_REDIRECT_URI }
        prefs.edit().putString(KEY_REDIRECT_URI, trimmed).apply()
        _redirectUri.value = trimmed
    }

    /**
     * Optional confidential-client secret.
     *
     * Kept out of the way by default: PKCE alone is the correct flow for a mobile
     * app. It is only useful for Spotify app registrations that insist on client
     * authentication — and because it ships inside the APK it must be treated as
     * public material, not as a real secret.
     */
    private val _clientSecret = MutableStateFlow(prefs.getString(KEY_CLIENT_SECRET, "").orEmpty())
    val clientSecret: StateFlow<String> = _clientSecret.asStateFlow()

    fun setClientSecret(value: String) {
        val trimmed = value.trim()
        prefs.edit().putString(KEY_CLIENT_SECRET, trimmed).apply()
        _clientSecret.value = trimmed
    }

    /**
     * `sp_dc` session cookie, used only to borrow Spotify's own lyrics through the
     * web player token. Empty means "don't try Spotify lyrics".
     */
    private val _spDc = MutableStateFlow(prefs.getString(KEY_SP_DC, "").orEmpty())
    val spDc: StateFlow<String> = _spDc.asStateFlow()

    fun setSpDc(value: String) {
        val trimmed = value.trim()
        prefs.edit().putString(KEY_SP_DC, trimmed).apply()
        _spDc.value = trimmed
    }

    /** Spicy Lyrics client key (`sl_pk_…`); the provider stays dormant while empty. */
    private val _spicyKey = MutableStateFlow(prefs.getString(KEY_SPICY_KEY, "").orEmpty())
    val spicyKey: StateFlow<String> = _spicyKey.asStateFlow()

    fun setSpicyKey(value: String) {
        val trimmed = value.trim()
        prefs.edit().putString(KEY_SPICY_KEY, trimmed).apply()
        _spicyKey.value = trimmed
    }

    // ── LSP module token ────────────────────────────────────────────────

    /** Per-install random token shared with the LSP module processes. */
    val lspToken: String = prefs.getString(KEY_LSP_TOKEN, null) ?: java.util.UUID.randomUUID().toString().also {
        prefs.edit().putString(KEY_LSP_TOKEN, it).apply()
    }

    // ── Tokens (written by SpotifyAuth only) ─────────────────────────────────

    var accessToken: String?
        get() = prefs.getString(KEY_ACCESS_TOKEN, null)
        set(value) = prefs.edit().putString(KEY_ACCESS_TOKEN, value).apply()

    var refreshToken: String?
        get() = prefs.getString(KEY_REFRESH_TOKEN, null)
        set(value) = prefs.edit().putString(KEY_REFRESH_TOKEN, value).apply()

    var tokenExpiresAt: Long
        get() = prefs.getLong(KEY_EXPIRES_AT, 0L)
        set(value) = prefs.edit().putLong(KEY_EXPIRES_AT, value).apply()

    fun clearTokens() {
        prefs.edit()
            .remove(KEY_ACCESS_TOKEN)
            .remove(KEY_REFRESH_TOKEN)
            .remove(KEY_EXPIRES_AT)
            .apply()
    }

    // ── Display ──────────────────────────────────────────────────────────────

    private val _themeMode = MutableStateFlow(
        ThemeMode.entries.firstOrNull { it.name == prefs.getString(KEY_THEME_MODE, null) }
            ?: ThemeMode.System,
    )
    val themeMode: StateFlow<ThemeMode> = _themeMode.asStateFlow()

    fun setThemeMode(value: ThemeMode) {
        prefs.edit().putString(KEY_THEME_MODE, value.name).apply()
        _themeMode.value = value
    }

    private val _artColor = MutableStateFlow(prefs.getBoolean(KEY_ART_COLOR, true))
    val artColor: StateFlow<Boolean> = _artColor.asStateFlow()

    fun setArtColor(value: Boolean) {
        prefs.edit().putBoolean(KEY_ART_COLOR, value).apply()
        _artColor.value = value
    }

    private val _fontSize = MutableStateFlow(prefs.getInt(KEY_FONT_SIZE, 17))
    val fontSize: StateFlow<Int> = _fontSize.asStateFlow()

    fun setFontSize(value: Int) {
        prefs.edit().putInt(KEY_FONT_SIZE, value).apply()
        _fontSize.value = value
    }

    private val _lyricsSource = MutableStateFlow(
        LyricsSource.entries.firstOrNull { it.name == prefs.getString(KEY_LYRICS_SOURCE, null) }
            ?: LyricsSource.Auto,
    )
    val lyricsSource: StateFlow<LyricsSource> = _lyricsSource.asStateFlow()

    fun setLyricsSource(value: LyricsSource) {
        prefs.edit().putString(KEY_LYRICS_SOURCE, value.name).apply()
        _lyricsSource.value = value
    }

    // ── Floating lyrics ──────────────────────────────────────────────────────

    private val _overlayEnabled = MutableStateFlow(prefs.getBoolean(KEY_OVERLAY_ENABLED, false))
    val overlayEnabled: StateFlow<Boolean> = _overlayEnabled.asStateFlow()

    fun setOverlayEnabled(value: Boolean) {
        prefs.edit().putBoolean(KEY_OVERLAY_ENABLED, value).apply()
        _overlayEnabled.value = value
    }

    /** False until the user explicitly turns the floating lyrics on or off. */
    private val _overlayConfigured = MutableStateFlow(prefs.getBoolean(KEY_OVERLAY_CONFIGURED, false))
    val overlayConfigured: StateFlow<Boolean> = _overlayConfigured.asStateFlow()

    fun markOverlayConfigured() {
        prefs.edit().putBoolean(KEY_OVERLAY_CONFIGURED, true).apply()
        _overlayConfigured.value = true
    }

    private val _overlayOpacity = MutableStateFlow(prefs.getFloat(KEY_OVERLAY_OPACITY, 0.92f))
    val overlayOpacity: StateFlow<Float> = _overlayOpacity.asStateFlow()

    fun setOverlayOpacity(value: Float) {
        val coerced = value.coerceIn(0.3f, 1f)
        prefs.edit().putFloat(KEY_OVERLAY_OPACITY, coerced).apply()
        _overlayOpacity.value = coerced
    }

    private val _overlayColor = MutableStateFlow(
        prefs.getString(KEY_OVERLAY_COLOR, DEFAULT_OVERLAY_COLOR) ?: DEFAULT_OVERLAY_COLOR,
    )
    val overlayColor: StateFlow<String> = _overlayColor.asStateFlow()

    fun setOverlayColor(value: String) {
        prefs.edit().putString(KEY_OVERLAY_COLOR, value).apply()
        _overlayColor.value = value
    }

    /** Extra colour picked with the Miuix colour picker, shown as an extra swatch. */
    private val _overlayCustomColor = MutableStateFlow(
        prefs.getString(KEY_OVERLAY_CUSTOM_COLOR, "").orEmpty(),
    )
    val overlayCustomColor: StateFlow<String> = _overlayCustomColor.asStateFlow()

    fun setOverlayCustomColor(value: String) {
        val normalized = value.trim().uppercase()
        prefs.edit().putString(KEY_OVERLAY_CUSTOM_COLOR, normalized).apply()
        _overlayCustomColor.value = normalized
    }

    /** Floating-lyrics font size, independent from the in-app lyrics size. */
    private val _overlayFontSize = MutableStateFlow(prefs.getInt(KEY_OVERLAY_FONT_SIZE, 22))
    val overlayFontSize: StateFlow<Int> = _overlayFontSize.asStateFlow()

    fun setOverlayFontSize(value: Int) {
        val coerced = value.coerceIn(12, 36)
        prefs.edit().putInt(KEY_OVERLAY_FONT_SIZE, coerced).apply()
        _overlayFontSize.value = coerced
    }

    /** 1 = single line, 2 = current + next, 3 = current + next two. */
    private val _overlayLines = MutableStateFlow(
        prefs.getInt(KEY_OVERLAY_LINES, 2).coerceIn(1, 3),
    )
    val overlayLines: StateFlow<Int> = _overlayLines.asStateFlow()

    fun setOverlayLines(value: Int) {
        val coerced = value.coerceIn(1, 3)
        prefs.edit().putInt(KEY_OVERLAY_LINES, coerced).apply()
        _overlayLines.value = coerced
    }

    private val _overlaySecondary = MutableStateFlow(
        OverlaySecondary.entries.firstOrNull {
            it.name == prefs.getString(KEY_OVERLAY_SECONDARY, null)
        } ?: OverlaySecondary.Translation,
    )
    val overlaySecondary: StateFlow<OverlaySecondary> = _overlaySecondary.asStateFlow()

    fun setOverlaySecondary(value: OverlaySecondary) {
        prefs.edit().putString(KEY_OVERLAY_SECONDARY, value.name).apply()
        _overlaySecondary.value = value
    }

    private val _overlayLocked = MutableStateFlow(prefs.getBoolean(KEY_OVERLAY_LOCKED, false))
    val overlayLocked: StateFlow<Boolean> = _overlayLocked.asStateFlow()

    fun setOverlayLocked(value: Boolean) {
        prefs.edit().putBoolean(KEY_OVERLAY_LOCKED, value).apply()
        _overlayLocked.value = value
    }

    private val _overlayX = MutableStateFlow(prefs.getInt(KEY_OVERLAY_X, 0))
    val overlayX: StateFlow<Int> = _overlayX.asStateFlow()

    private val _overlayY = MutableStateFlow(prefs.getInt(KEY_OVERLAY_Y, 300))
    val overlayY: StateFlow<Int> = _overlayY.asStateFlow()

    fun setOverlayPosition(x: Int, y: Int) {
        prefs.edit().putInt(KEY_OVERLAY_X, x).putInt(KEY_OVERLAY_Y, y).apply()
        _overlayX.value = x
        _overlayY.value = y
    }

    // ── Platform integrations ────────────────────────────────────────────────

    private val _flymeEnabled = MutableStateFlow(prefs.getBoolean(KEY_FLYME_ENABLED, false))
    val flymeEnabled: StateFlow<Boolean> = _flymeEnabled.asStateFlow()

    fun setFlymeEnabled(value: Boolean) {
        prefs.edit().putBoolean(KEY_FLYME_ENABLED, value).apply()
        _flymeEnabled.value = value
    }

    private val _superLyricEnabled = MutableStateFlow(prefs.getBoolean(KEY_SUPERLYRIC_ENABLED, false))
    val superLyricEnabled: StateFlow<Boolean> = _superLyricEnabled.asStateFlow()

    fun setSuperLyricEnabled(value: Boolean) {
        prefs.edit().putBoolean(KEY_SUPERLYRIC_ENABLED, value).apply()
        _superLyricEnabled.value = value
    }

    // ── Compatibility mode ───────────────────────────────────────────────────

    // Compatibility mode is the baseline for every install; LSP only changes the
    // source when it is explicitly enabled.
    private val _compatMode = MutableStateFlow(true)
    val compatMode: StateFlow<Boolean> = _compatMode.asStateFlow()

    fun setCompatMode(value: Boolean) {
        prefs.edit().putBoolean(KEY_COMPAT_MODE, value).apply()
        _compatMode.value = value
    }

    /** LSPosed module mode: read Spotify's own playback state instead of the Web API. */
    private val _noBackground = MutableStateFlow(prefs.getBoolean(KEY_NO_BACKGROUND, true))
    val noBackground: StateFlow<Boolean> = _noBackground.asStateFlow()

    fun setNoBackground(value: Boolean) {
        prefs.edit().putBoolean(KEY_NO_BACKGROUND, value).apply()
        _noBackground.value = value
    }

    /** Show a "词" action on the system media card (LSP mode only). */
    private val _lspCardButton = MutableStateFlow(prefs.getBoolean(KEY_LSP_CARD_BUTTON, true))
    val lspCardButton: StateFlow<Boolean> = _lspCardButton.asStateFlow()

    fun setLspCardButton(value: Boolean) {
        prefs.edit().putBoolean(KEY_LSP_CARD_BUTTON, value).apply()
        _lspCardButton.value = value
    }

    private val _lspEnabled = MutableStateFlow(prefs.getBoolean(KEY_LSP_ENABLED, false))
    val lspEnabled: StateFlow<Boolean> = _lspEnabled.asStateFlow()

    fun setLspEnabled(value: Boolean) {
        prefs.edit().putBoolean(KEY_LSP_ENABLED, value).apply()
        _lspEnabled.value = value
    }

    private val _whitelist = MutableStateFlow(
        prefs.getStringSet(KEY_WHITELIST, emptySet()).orEmpty().toSet(),
    )
    val whitelist: StateFlow<Set<String>> = _whitelist.asStateFlow()

    fun setWhitelist(value: Set<String>) {
        val cleaned = value.mapNotNull { it.trim().ifEmpty { null } }.toSet()
        prefs.edit().putStringSet(KEY_WHITELIST, cleaned).apply()
        _whitelist.value = cleaned
    }

    fun toggleWhitelist(packageName: String) {
        val current = _whitelist.value
        setWhitelist(if (packageName in current) current - packageName else current + packageName)
    }

    companion object {
        private const val PREFS_NAME = "lyricify_settings"

        const val DEFAULT_REDIRECT_URI = "lyricify://callback"
        const val DEFAULT_OVERLAY_COLOR = "#39B4E8"

        private const val KEY_CLIENT_ID = "spotify_client_id"
        private const val KEY_CLIENT_SECRET = "spotify_client_secret"
        private const val KEY_SP_DC = "spotify_sp_dc"
        private const val KEY_SPICY_KEY = "spicy_lyrics_key"
        private const val KEY_REDIRECT_URI = "spotify_redirect_uri"
        private const val KEY_ACCESS_TOKEN = "spotify_access_token"
        private const val KEY_REFRESH_TOKEN = "spotify_refresh_token"
        private const val KEY_EXPIRES_AT = "spotify_expires_at"
        private const val KEY_THEME_MODE = "theme_mode"
        private const val KEY_ART_COLOR = "art_color"
        private const val KEY_FONT_SIZE = "lyrics_font_size"
        private const val KEY_LYRICS_SOURCE = "lyrics_source"
        private const val KEY_OVERLAY_ENABLED = "overlay_enabled"
        private const val KEY_OVERLAY_CONFIGURED = "overlay_configured"
        private const val KEY_OVERLAY_OPACITY = "overlay_opacity"
        private const val KEY_OVERLAY_COLOR = "overlay_lyric_color"
        private const val KEY_OVERLAY_CUSTOM_COLOR = "overlay_custom_color"
        private const val KEY_OVERLAY_FONT_SIZE = "overlay_font_size"
        private const val KEY_OVERLAY_LINES = "overlay_lines"
        private const val KEY_OVERLAY_SECONDARY = "overlay_secondary"
        private const val KEY_OVERLAY_LOCKED = "overlay_locked"
        private const val KEY_OVERLAY_X = "overlay_position_x"
        private const val KEY_OVERLAY_Y = "overlay_position_y"
        private const val KEY_FLYME_ENABLED = "flyme_status_bar_enabled"
        private const val KEY_SUPERLYRIC_ENABLED = "superlyric_enabled"
        private const val KEY_COMPAT_MODE = "compatibility_mode"
        private const val KEY_LSP_ENABLED = "lsp_enabled"
        private const val KEY_LSP_TOKEN = "lsp_token"
        private const val KEY_LSP_CARD_BUTTON = "lsp_card_button"
        private const val KEY_NO_BACKGROUND = "lsp_no_background"
        private const val KEY_WHITELIST = "compat_whitelist"
    }
}
