package com.domgur0.lyricue.lsp

import org.json.JSONObject

/**
 * Single appearance payload shared by the app and the module overlays.
 *
 * Both sides used to hand-roll JSON keys in three places; this codec is the only
 * place that knows the wire format.
 */
data class OverlayAppearance(
    val accentHex: String = "#39B4E8",
    val fontSize: Int = 22,
    val lines: Int = 2,
    val secondary: String = "Translation",
    val opacity: Float = 0.92f,
    val noBackground: Boolean = true,
    val flyme: Boolean = false,
    val superLyric: Boolean = false,
    val overlayEnabled: Boolean = true,
    val lspEnabled: Boolean = true,
    val compatMode: Boolean = false,
    val cardButton: Boolean = true,
) {

    fun toJsonObject(): JSONObject = JSONObject().apply {
        put("v", VERSION)
        put("accent", accentHex)
        put("fontSize", fontSize)
        put("lines", lines)
        put("secondary", secondary)
        put("opacity", opacity.toDouble())
        put("noBackground", noBackground)
        put("flyme", flyme)
        put("superLyric", superLyric)
        put("overlayEnabled", overlayEnabled)
        put("lspEnabled", lspEnabled)
        put("compatMode", compatMode)
        put("cardButton", cardButton)
    }

    companion object {
        const val VERSION = 2

        /** Pure normalization shared by JSON decoding and callers. */
        fun of(
            accentHex: String = "#39B4E8",
            fontSize: Int = 22,
            lines: Int = 2,
            secondary: String = "Translation",
            opacity: Float = 0.92f,
            noBackground: Boolean = true,
            flyme: Boolean = false,
            superLyric: Boolean = false,
            overlayEnabled: Boolean = true,
            lspEnabled: Boolean = true,
            compatMode: Boolean = false,
            cardButton: Boolean = true,
        ): OverlayAppearance = OverlayAppearance(
            accentHex = accentHex,
            fontSize = fontSize.coerceIn(12, 32),
            lines = lines.coerceIn(1, 3),
            secondary = secondary,
            opacity = opacity.coerceIn(0.2f, 1f),
            noBackground = noBackground,
            flyme = flyme,
            superLyric = superLyric,
            overlayEnabled = overlayEnabled,
            lspEnabled = lspEnabled,
            compatMode = compatMode,
            cardButton = cardButton,
        )

        fun fromJsonObject(node: JSONObject): OverlayAppearance = of(
            accentHex = node.optString("accent", "#39B4E8"),
            fontSize = node.optInt("fontSize", 22),
            lines = node.optInt("lines", 2),
            secondary = node.optString("secondary", "Translation"),
            opacity = node.optDouble("opacity", 0.92).toFloat(),
            noBackground = node.optBoolean("noBackground", true),
            flyme = node.optBoolean("flyme", false),
            superLyric = node.optBoolean("superLyric", false),
            overlayEnabled = node.optBoolean("overlayEnabled", true),
            lspEnabled = node.optBoolean("lspEnabled", true),
            compatMode = node.optBoolean("compatMode", false),
            cardButton = node.optBoolean("cardButton", true),
        )

        fun fromJson(json: String): OverlayAppearance? =
            runCatching { fromJsonObject(JSONObject(json)) }.getOrNull()
    }
}
