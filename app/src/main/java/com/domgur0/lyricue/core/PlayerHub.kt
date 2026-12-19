package com.domgur0.lyricue.core

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Log
import com.domgur0.lyricue.data.lyrics.LyricsRepository
import com.domgur0.lyricue.data.model.LyricLine
import com.domgur0.lyricue.data.model.Lyrics
import com.domgur0.lyricue.data.model.PlaybackSourceKind
import com.domgur0.lyricue.data.model.Track
import com.domgur0.lyricue.data.spotify.SpotifyApi
import com.domgur0.lyricue.data.spotify.SpotifyAuth
import com.domgur0.lyricue.lsp.LyricIndex
import com.domgur0.lyricue.lsp.LspPlaybackSource
import com.domgur0.lyricue.lsp.LspProtocol
import com.domgur0.lyricue.lsp.LspToken
import com.domgur0.lyricue.playback.MediaSessionPlaybackSource
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Process-wide owner of "what is playing" and "which lyric line is active".
 *
 * UI, the floating-lyrics service, the Flyme ticker, and the SuperLyric bridge all
 * read the same [state] flow, so there is exactly one polling loop and exactly one
 * notion of the current line no matter which of them is alive.
 */
object PlayerHub {

    private const val TAG = "Lyricue/Hub"
    private const val SPOTIFY_POLL_MS = 1_600L
    private const val COMPAT_POLL_MS = 1_000L

    /** LSP snapshots are already local; a short interval keeps seeks snappy. */
    private const val LSP_POLL_MS = 300L
    private const val TICK_MS = 180L

    data class State(
        val auth: SpotifyAuth.State = SpotifyAuth.State(),
        val track: Track? = null,
        val lyrics: Lyrics = Lyrics.Empty,
        val artwork: Bitmap? = null,
        val accentColor: Int? = null,
        val positionMs: Long = 0L,
        val activeLineIndex: Int = -1,
        val activeLineText: String = "",
        val nextLineText: String = "",
        val isLoadingLyrics: Boolean = false,
        val message: String? = null,
        val compatMode: Boolean = false,
        val lspMode: Boolean = false,
        val overlayRunning: Boolean = false,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    lateinit var settings: SettingsStore
        private set
    lateinit var auth: SpotifyAuth
        private set
    lateinit var api: SpotifyApi
        private set
    lateinit var lyricsRepository: LyricsRepository
        private set

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val mediaSource = MediaSessionPlaybackSource(
        whitelist = { settings.whitelist.value },
        context = { _context() },
    )

    private val consumers = mutableSetOf<String>()
    private var pollJob: Job? = null
    private var tickJob: Job? = null
    private var lyricsJob: Job? = null
    private var lastSnapshotAt = 0L

    /** Anchor for [PlaybackSnapshot.positionAt]; keeps one clock for both sources. */
    private var lastAnchor: com.domgur0.lyricue.lsp.PlaybackSnapshot? = null
    private val initialized = AtomicBoolean(false)

    fun initialize(context: Context) {
        if (!initialized.compareAndSet(false, true)) return
        settings = SettingsStore(context.applicationContext)
        com.domgur0.lyricue.lsp.LspToken.setAppToken(settings.lspToken)
        auth = SpotifyAuth(settings)
        api = SpotifyApi(auth)
        lyricsRepository = LyricsRepository(settings)

        _state.update {
            it.copy(auth = auth.state.value, compatMode = settings.compatMode.value)
        }

        scope.launch {
            auth.state.collect { authState ->
                _state.update { it.copy(auth = authState) }
                if (authState.loggedIn && !settings.compatMode.value) refreshNow()
            }
        }
        scope.launch {
            settings.compatMode.collect { compat ->
                _state.update { it.copy(compatMode = compat) }
                if (consumers.isNotEmpty()) {
                    resetTrack()
                    refreshNow()
                }
            }
        }
        scope.launch {
            settings.lspEnabled.collect { enabled ->
                _state.update { it.copy(lspMode = enabled) }
                if (enabled) LspPlaybackSource.clear()
                if (consumers.isNotEmpty()) {
                    resetTrack()
                    refreshNow()
                }
            }
        }
        _state.update {
            it.copy(
                compatMode = settings.compatMode.value,
                lspMode = settings.lspEnabled.value,
            )
        }
    }

    // ── Consumers (UI, overlay service, Flyme service) ───────────────────────

    @Synchronized
    fun addConsumer(key: String) {
        consumers += key
        ensurePolling()
        if (_state.value.track == null) refreshNow()
    }

    @Synchronized
    fun removeConsumer(key: String) {
        consumers -= key
        if (consumers.isEmpty()) stopPolling()
    }

    fun setOverlayRunning(running: Boolean) {
        _state.update { it.copy(overlayRunning = running) }
    }

    /** Forces one immediate poll, e.g. after the user pressed play. */
    fun refreshNow() {
        scope.launch { pollOnce() }
    }

    // ── Playback controls ────────────────────────────────────────────────────

    fun togglePlayback() {
        val current = _state.value.track ?: return
        when (current.source) {
            PlaybackSourceKind.MediaSession -> {
                val controller = mediaSource.currentController() ?: return
                runCatching {
                    val controls = controller.transportControls
                    if (controller.playbackState?.state == android.media.session.PlaybackState.STATE_PLAYING) {
                        controls.pause()
                    } else {
                        controls.play()
                    }
                }
                scope.launch {
                    delay(250)
                    pollOnce()
                }
            }

            PlaybackSourceKind.Lsp -> {
                sendLspControl(LspProtocol.CMD_TOGGLE)
                scope.launch {
                    delay(250)
                    pollOnce()
                }
            }

            PlaybackSourceKind.Spotify -> scope.launch {
                runCatching { if (current.isPlaying) api.pause() else api.resume() }
                delay(350)
                pollOnce()
            }
        }
    }

    fun next() = command(LspProtocol.CMD_NEXT) { api.next() }

    fun previous() = command(LspProtocol.CMD_PREVIOUS) { api.previous() }

    fun seekTo(positionMs: Long) {
        val current = _state.value.track ?: return
        val target = positionMs.coerceAtLeast(0L)
        when (current.source) {
            PlaybackSourceKind.MediaSession -> {
                val controller = mediaSource.currentController() ?: return
                runCatching { controller.transportControls.seekTo(target) }
                lastSnapshotAt = SystemClock.elapsedRealtime()
                _state.update { it.copy(positionMs = target) }
                scope.launch {
                    delay(250)
                    pollOnce()
                }
            }

            PlaybackSourceKind.Lsp -> {
                sendLspControl(LspProtocol.CMD_SEEK, target)
                lastSnapshotAt = SystemClock.elapsedRealtime()
                _state.update { it.copy(positionMs = target) }
                scope.launch {
                    delay(250)
                    pollOnce()
                }
            }

            PlaybackSourceKind.Spotify -> scope.launch {
                runCatching { api.seek(target) }
                lastSnapshotAt = SystemClock.elapsedRealtime()
                _state.update { it.copy(positionMs = target) }
                delay(300)
                pollOnce()
            }
        }
    }

    /** Sends a transport command through the LSPosed module (Spotify process) or Web API. */
    private fun command(lspCommand: String, spotify: suspend () -> Unit) {
        val current = _state.value.track ?: return
        when (current.source) {
            PlaybackSourceKind.MediaSession -> {
                val controller = mediaSource.currentController() ?: return
                runCatching {
                    val controls = controller.transportControls
                    when (lspCommand) {
                        LspProtocol.CMD_NEXT -> controls.skipToNext()
                        LspProtocol.CMD_PREVIOUS -> controls.skipToPrevious()
                    }
                }
                scope.launch {
                    delay(250)
                    pollOnce()
                }
            }

            PlaybackSourceKind.Lsp -> {
                sendLspControl(lspCommand)
                scope.launch {
                    delay(250)
                    pollOnce()
                }
            }

            PlaybackSourceKind.Spotify -> scope.launch {
                runCatching { spotify() }
                delay(300)
                pollOnce()
            }
        }
    }

    private fun sendLspControl(command: String, positionMs: Long = 0L) {
        // Implicit: every scoped music app hears it, only the active session acts.
        val intent = android.content.Intent(LspProtocol.ACTION_CONTROL)
            .putExtra(LspProtocol.EXTRA_COMMAND, command)
            .putExtra(LspProtocol.EXTRA_POSITION, positionMs)
            .putExtra(LspProtocol.EXTRA_TOKEN, LspToken.value)
            .addFlags(android.content.Intent.FLAG_RECEIVER_FOREGROUND)
        runCatching { AppContextHolder.require().sendBroadcast(intent) }
            .onFailure { Log.w(TAG, "LSP control failed: ${it.message}") }
    }

    fun retryLyrics() {
        val track = _state.value.track ?: return
        lyricsRepository.invalidate(track)
        _state.update { it.copy(isLoadingLyrics = true) }
        loadLyrics(track)
    }

    fun signOut() {
        auth.signOut()
        resetTrack()
    }

    // ── Debug-only demo data ─────────────────────────────────────────────────

    private var demoEnabled = false
    private var demoStart = 0L

    /** Debug builds only: shows a fully populated UI without Spotify. */
    fun toggleDemo() {
        demoEnabled = !demoEnabled
        if (!demoEnabled) {
            resetTrack()
            return
        }
        demoStart = SystemClock.elapsedRealtime() - 8_000L
        val track = demoTrack()
        _state.update {
            it.copy(
                track = track,
                lyrics = demoLyrics(),
                artwork = demoArtwork(),
                accentColor = 0xFF7C4DFF.toInt(),
                isLoadingLyrics = false,
                message = null,
                positionMs = track.positionMs,
            )
        }
        tick()
    }

    fun isDemoEnabled(): Boolean = demoEnabled

    private fun demoTrack(): Track = Track(
        id = "demo",
        title = "Neon Skyline",
        artist = "Lyricue Demo",
        album = "Interface Studies",
        durationMs = DEMO_LYRICS.last().timeMs + 6_000L,
        positionMs = (SystemClock.elapsedRealtime() - demoStart).coerceAtLeast(0L),
        isPlaying = true,
    )

    private fun demoLyrics(): Lyrics = Lyrics(
        lines = DEMO_LYRICS,
        provider = "演示数据",
        synced = true,
    )

    private fun demoArtwork(): Bitmap {
        val size = 320
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bitmap)
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        paint.shader = android.graphics.LinearGradient(
            0f, 0f, size.toFloat(), size.toFloat(),
            intArrayOf(0xFF2B1B54.toInt(), 0xFF7C4DFF.toInt(), 0xFF35C8E8.toInt()),
            null,
            android.graphics.Shader.TileMode.CLAMP,
        )
        canvas.drawRect(0f, 0f, size.toFloat(), size.toFloat(), paint)
        return bitmap
    }

    // ── Polling ──────────────────────────────────────────────────────────────

    @Synchronized
    private fun ensurePolling() {
        if (pollJob?.isActive == true) return
        pollJob = scope.launch {
            while (isActive) {
                val lsp = settings.lspEnabled.value
                val compat = settings.compatMode.value
                pollOnce()
                delay(
                    when {
                        lsp -> LSP_POLL_MS
                        compat -> COMPAT_POLL_MS
                        else -> SPOTIFY_POLL_MS
                    },
                )
            }
        }
        if (tickJob?.isActive != true) {
            tickJob = scope.launch {
                while (isActive) {
                    tick()
                    delay(TICK_MS)
                }
            }
        }
    }

    private fun stopPolling() {
        pollJob?.cancel()
        tickJob?.cancel()
        pollJob = null
        tickJob = null
    }

    private suspend fun pollOnce() {
        if (demoEnabled) {
            val position = SystemClock.elapsedRealtime() - demoStart
            lastSnapshotAt = SystemClock.elapsedRealtime()
            _state.update { snapshot ->
                snapshot.copy(
                    track = snapshot.track?.copy(positionMs = position, isPlaying = true),
                )
            }
            tick()
            return
        }

        val compat = settings.compatMode.value
        val compact = NotificationAccess.isEnabled(_context())
        val track = runCatching {
            when {
                // LSP is the preferred source, but a missed module broadcast must not
                // leave the page empty: fall back to the system media session.
                settings.lspEnabled.value ->
                    LspPlaybackSource.snapshot() ?: if (compact) mediaSource.snapshot() else null
                compat -> if (compact) mediaSource.snapshot() else null
                else -> api.currentlyPlaying()
            }
        }.onFailure { Log.w(TAG, "poll failed: ${it.message}") }
            .getOrNull()

        applyTrack(track, compat)
    }

    /** Called by [LspStateReceiver] as soon as the module pushes a fresh snapshot. */
    fun onLspState() {
        if (demoEnabled || !initialized.get()) return
        if (!settings.lspEnabled.value) return
        scope.launch {
            applyTrack(LspPlaybackSource.snapshot(), compat = false)
            tick()
        }
    }

    private suspend fun applyTrack(track: Track?, compat: Boolean) {
        if (track == null) {
            if (_state.value.track != null) resetTrack()
            val lsp = settings.lspEnabled.value
            val message = when {
                lsp -> "LSP 模式：在音乐软件播放歌曲"
                compat && !NotificationAccess.isEnabled(_context()) -> "兼容模式需要通知使用权"
                compat -> "兼容模式：等待系统媒体播放"
                !_state.value.auth.loggedIn -> "未连接 Spotify，请在设置中登录"
                else -> ""
            }
            _state.update { it.copy(message = message) }
            return
        }

        lastSnapshotAt = SystemClock.elapsedRealtime()
        lastAnchor = com.domgur0.lyricue.lsp.PlaybackSnapshot(
            title = track.title,
            artist = track.artist,
            album = track.album.orEmpty(),
            durationMs = track.durationMs,
            positionMs = track.positionMs,
            speed = track.speed,
            isPlaying = track.isPlaying,
            anchorAt = lastSnapshotAt,
        )
        if (track.cacheKey != _state.value.track?.cacheKey) {
            _state.update {
                it.copy(
                    track = track,
                    positionMs = track.positionMs,
                    lyrics = Lyrics.Empty,
                    activeLineIndex = -1,
                    activeLineText = track.title,
                    nextLineText = track.artist,
                    isLoadingLyrics = true,
                    message = null,
                    artwork = null,
                    accentColor = null,
                )
            }
            lyricsJob?.cancel()
            loadArtwork(track)
            val pending = pendingLspLyrics
            val reuseModuleLyrics = track.source == PlaybackSourceKind.Lsp &&
                pending != null &&
                pending.second.isNotEmpty() &&
                pending.first.equals(track.title, ignoreCase = true) &&
                pending.third.equals(track.artist, ignoreCase = true)
            if (reuseModuleLyrics && pending != null) {
                _state.update {
                    it.copy(
                        lyrics = Lyrics(pending.second, "LSP", true),
                        isLoadingLyrics = false,
                        message = null,
                    )
                }
                tick()
            } else {
                loadLyrics(track)
            }
        } else {
            // Same song: refresh the snapshot (play state / seek) but keep the lyrics.
            _state.update { it.copy(track = track, positionMs = track.positionMs) }
        }
    }

    /** Leaves LSP mode: drop the pushed track/lyrics so compat mode starts clean. */
    fun onLspDisabled() {
        LspPlaybackSource.clear()
        pendingLspLyrics = null
        resetTrack()
        _state.update { it.copy(message = "已关闭 LSP 模式") }
    }

    /** Lyrics fetched by the module for the current track; reused by the app page. */
    private var pendingLspLyrics: Triple<String, List<LyricLine>, String>? = null

    fun onLspLyrics(title: String, lines: List<LyricLine>, artist: String = "") {
        if (lines.isEmpty()) return
        pendingLspLyrics = Triple(title, lines, artist)
        val current = _state.value.track ?: return
        if (current.source != PlaybackSourceKind.Lsp) return
        if (title.isNotBlank() && !current.title.equals(title, ignoreCase = true)) return
        _state.update {
            it.copy(
                lyrics = Lyrics(lines, "LSP", lines.any { line -> line.timeMs > 0 }),
                isLoadingLyrics = false,
                message = null,
            )
        }
        tick()
    }

    private fun loadLyrics(track: Track) {
        lyricsJob = scope.launch {
            val lyrics = runCatching { lyricsRepository.lyricsFor(track) }.getOrElse { Lyrics.Empty }
            if (_state.value.track?.cacheKey != track.cacheKey) return@launch
            // LSP lyrics may have arrived while the generic fetch was running; those
            // are the authoritative words for this track, so never overwrite them
            // (and never clear them with a slow/empty provider result).
            _state.update { current ->
                val existing = current.lyrics
                if (existing.provider == "LSP" && existing.lines.isNotEmpty()) {
                    current
                } else {
                    current.copy(
                        lyrics = lyrics,
                        isLoadingLyrics = false,
                        message = if (lyrics.isEmpty) "${track.title} - ${track.artist}" else null,
                    )
                }
            }
            tick()
        }
    }

    private fun loadArtwork(track: Track) {
        scope.launch {
            val bitmap = track.artwork ?: ArtworkLoader.load(track.artworkUrl)
            if (_state.value.track?.cacheKey != track.cacheKey) return@launch
            val accent = bitmap?.let { ArtworkLoader.accentColor(it) }
            _state.update { it.copy(artwork = bitmap, accentColor = accent) }
        }
    }

    private fun tick() {
        val snapshot = _state.value
        val track = snapshot.track ?: return
        val now = SystemClock.elapsedRealtime()
        val position = lastAnchor?.positionAt(now) ?: run {
            val speed = track.speed.takeIf { it > 0f } ?: 1f
            val elapsed = if (track.isPlaying) ((now - lastSnapshotAt) * speed).toLong() else 0L
            var fallback = track.positionMs + elapsed
            if (track.durationMs > 0) fallback = fallback.coerceAtMost(track.durationMs)
            fallback
        }

        val lines = snapshot.lyrics.lines
        val index = LyricIndex.indexAt(lines, position)
        val active = lines.getOrNull(index)?.text ?: track.title
        val next = lines.getOrNull(index + 1)?.text ?: ""

        _state.update {
            it.copy(
                positionMs = position,
                activeLineIndex = index,
                activeLineText = active,
                nextLineText = next,
            )
        }
    }

    private fun resetTrack() {
        lyricsJob?.cancel()
        lastAnchor = null
        _state.update {
            it.copy(
                track = null,
                lyrics = Lyrics.Empty,
                artwork = null,
                accentColor = null,
                positionMs = 0L,
                activeLineIndex = -1,
                activeLineText = "",
                nextLineText = "",
                isLoadingLyrics = false,
            )
        }
    }

    private fun indexAt(lines: List<LyricLine>, positionMs: Long): Int {
        if (lines.isEmpty()) return -1
        var low = 0
        var high = lines.size - 1
        var answer = -1
        while (low <= high) {
            val mid = (low + high) ushr 1
            if (lines[mid].timeMs <= positionMs) {
                answer = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        return answer
    }

    private fun _context(): Context = AppContextHolder.require()
}

/** Sample lyrics used by the debug-only demo mode. */
private val DEMO_LYRICS = listOf(
    LyricLine(0L, "（前奏）", ""),
    LyricLine(6_000L, "城市把夜色折成一条线", "Neon skyline, folding the night"),
    LyricLine(12_000L, "光沿着窗台慢慢落下", "Light falls softly on the sill"),
    LyricLine(18_000L, "我在人潮里听见你的名字", "I hear your name inside the crowd"),
    LyricLine(24_000L, "像一颗星子落进汽水", "Like a star into soda water"),
    LyricLine(30_000L, "轻轻一碰就亮起来", "One small touch and it glows"),
    LyricLine(36_000L, "如果旋律有形状", "If a melody had a shape"),
    LyricLine(42_000L, "它一定是此刻的风", "It would be this very wind"),
    LyricLine(48_000L, "穿过霓虹也穿过我", "Through the neon, through me"),
    LyricLine(54_000L, "把整座城唱得很轻", "Singing the whole city softly"),
    LyricLine(60_000L, "Neon skyline, stay a while", "霓虹天际，停留片刻"),
    LyricLine(66_000L, "让这一句再长一点", "Let this line last a little longer"),
)
