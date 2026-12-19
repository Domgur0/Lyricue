package com.domgur0.lyricue.lsp

/**
 * Pure rules for the music-app overlay notification. Kept out of Android classes so
 * the action mapping and ownership check can be unit-tested on the JVM.
 */
internal object OverlayNotificationRules {

    enum class Action { SHOW, LOCK, UNLOCK, HIDE }

    data class Spec(
        val title: String,
        val text: String,
        val actions: List<Action>,
    )

    fun spec(shown: Boolean, locked: Boolean, hidden: Boolean): Spec = when {
        !shown -> Spec("悬浮歌词未显示", "点按显示歌词", listOf(Action.SHOW))
        locked -> Spec(
            "悬浮歌词已锁定",
            "点按解锁悬浮歌词",
            listOf(Action.UNLOCK, Action.HIDE),
        )
        else -> Spec(
            "悬浮歌词显示中",
            "可锁定位置或隐藏悬浮歌词",
            listOf(Action.LOCK, Action.HIDE),
        )
    }

    /**
     * Only the package that currently owns playback posts the notification.
     * In LSP + no-background the notification stays while the overlay is hidden
     * (overlayEnabled=false) so its "显示歌词" action can bring the lyrics back.
     */
    fun shouldNotify(
        packageName: String,
        sourcePackage: String,
        lspEnabled: Boolean,
        noBackground: Boolean,
        overlayEnabled: Boolean,
    ): Boolean = packageName == sourcePackage &&
        lspEnabled && noBackground
}
