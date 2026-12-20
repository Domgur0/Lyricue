package com.domgur0.lyricue.lsp

import org.json.JSONObject

/**
 * Diagnostic snapshot for the "悬浮歌词通知" pipeline. Written inside the music app
 * and inside SystemUI, then forwarded to the Lyricue UI so the user can see why
 * the music-app notification did or did not appear.
 */
data class OverlayDiag(
    val at: Long = 0L,
    val kind: String = "",            // "systemui" | "notify"
    val packageName: String = "",
    val shown: Boolean = false,
    val locked: Boolean = false,
    val hidden: Boolean = false,
    val sourcePackage: String = "",
    val lspEnabled: Boolean = true,
    val noBackground: Boolean = true,
    val overlayEnabled: Boolean = true,
    val appOverlay: Boolean = false,
    val appForeground: Boolean = false,
    val result: String = "",          // posted | cancelled | skipped | failed
    val detail: String = "",
) {

    fun toJson(): JSONObject = JSONObject().apply {
        put("at", at)
        put("kind", kind)
        put("package", packageName)
        put("shown", shown)
        put("locked", locked)
        put("hidden", hidden)
        put("source", sourcePackage)
        put("lsp", lspEnabled)
        put("noBackground", noBackground)
        put("overlay", overlayEnabled)
        put("appOverlay", appOverlay)
        put("appForeground", appForeground)
        put("result", result)
        put("detail", detail)
    }

    companion object {
        fun fromJson(json: String): OverlayDiag? = runCatching {
            val node = JSONObject(json)
            OverlayDiag(
                at = node.optLong("at", 0L),
                kind = node.optString("kind"),
                packageName = node.optString("package"),
                shown = node.optBoolean("shown", false),
                locked = node.optBoolean("locked", false),
                hidden = node.optBoolean("hidden", false),
                sourcePackage = node.optString("source"),
                lspEnabled = node.optBoolean("lsp", true),
                noBackground = node.optBoolean("noBackground", true),
                overlayEnabled = node.optBoolean("overlay", true),
                appOverlay = node.optBoolean("appOverlay", false),
                appForeground = node.optBoolean("appForeground", false),
                result = node.optString("result"),
                detail = node.optString("detail"),
            )
        }.getOrNull()
    }
}

/**
 * App-side store of the latest diagnostics. Pure formatting lives in [format] so it
 * can be unit-tested on the JVM.
 */
object OverlayDiagnostics {

    private const val MAX_EVENTS = 40

    @Volatile
    var lastSystemUi: OverlayDiag? = null
        private set

    @Volatile
    var lastNotify: OverlayDiag? = null
        private set

    private val events = ArrayDeque<OverlayDiag>()

    fun record(diag: OverlayDiag) {
        if (diag.kind == "systemui") lastSystemUi = diag else lastNotify = diag
        synchronized(events) {
            events.addLast(diag)
            while (events.size > MAX_EVENTS) events.removeFirst()
        }
    }

    fun clear() {
        lastSystemUi = null
        lastNotify = null
        synchronized(events) { events.clear() }
    }

    /** Text for the diagnostics sheet / clipboard. */
    fun text(): String = format(lastSystemUi, lastNotify, snapshotEvents())

    private fun snapshotEvents(): List<OverlayDiag> = synchronized(events) { events.toList() }

    fun format(
        systemUi: OverlayDiag?,
        notify: OverlayDiag?,
        events: List<OverlayDiag> = emptyList(),
    ): String = buildString {
        appendLine("悬浮歌词通知诊断")
        appendLine("---- SystemUI ----")
        if (systemUi == null) {
            appendLine("尚未收到 SystemUI 状态")
        } else {
            appendLine(
                "shown=${systemUi.shown} locked=${systemUi.locked} hidden=${systemUi.hidden} " +
                    "source=${systemUi.sourcePackage.ifBlank { "(空)" }}",
            )
            appendLine("lsp=${systemUi.lspEnabled} noBackground=${systemUi.noBackground} " +
                "overlay=${systemUi.overlayEnabled} appOverlay=${systemUi.appOverlay} " +
                "appForeground=${systemUi.appForeground}")
        }
        appendLine("---- 音乐软件通知 ----")
        if (notify == null) {
            appendLine("尚未尝试发通知")
        } else {
            appendLine(
                "pkg=${notify.packageName.ifBlank { "(空)" }} result=${notify.result} " +
                    "detail=${notify.detail}",
            )
            appendLine(
                "shown=${notify.shown} locked=${notify.locked} hidden=${notify.hidden} " +
                    "source=${notify.sourcePackage.ifBlank { "(空)" }}",
            )
            appendLine("lsp=${notify.lspEnabled} noBackground=${notify.noBackground} " +
                "overlay=${notify.overlayEnabled}")
        }
        if (events.isNotEmpty()) {
            appendLine("---- 最近事件 ----")
            events.takeLast(10).forEach { e ->
                appendLine("${e.kind} ${e.result} ${e.packageName.ifBlank { "-" }} ${e.detail}".trim())
            }
        }
    }
}
