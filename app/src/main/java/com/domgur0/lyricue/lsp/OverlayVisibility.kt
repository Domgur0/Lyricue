package com.domgur0.lyricue.lsp

/**
 * Pure visibility rules for the system overlay. Kept out of the window code so they
 * can be unit-tested and reused by any renderer.
 */
internal object OverlayVisibility {

    const val PAUSE_GRACE_MS = 5_000L
    const val STALE_MS = 8_000L

    /** Base conditions: overlay enabled, app window not showing, app UI not foreground. */
    fun canShow(
        overlayEnabled: Boolean,
        appOverlayRunning: Boolean,
        appForeground: Boolean,
        lspEnabled: Boolean = true,
        noBackground: Boolean = true,
    ): Boolean = overlayEnabled && lspEnabled && noBackground &&
        !appOverlayRunning && !appForeground

    /** Who owns the floating lyrics in the current mode: app window or SystemUI. */
    fun appOwnsOverlay(lspEnabled: Boolean, noBackground: Boolean): Boolean =
        !lspEnabled || !noBackground

    /** True when the app's own floating service should be started/stopped. */
    fun usesAppService(lspEnabled: Boolean, noBackground: Boolean): Boolean =
        !(lspEnabled && noBackground)

    /** Turning the overlay switch on clears a previous manual hide. */
    fun shouldResetHidden(wasEnabled: Boolean, nowEnabled: Boolean): Boolean =
        !wasEnabled && nowEnabled

    /** Should the paused overlay stay hidden after the grace period? */
    fun pausedTooLong(state: Int, pausedAt: Long, now: Long): Boolean =
        state == 2 && pausedAt > 0L && now - pausedAt > PAUSE_GRACE_MS

    /** Module went quiet (Spotify killed, bridge stalled). */
    fun stale(lastStateAt: Long, now: Long): Boolean = now - lastStateAt > STALE_MS
}
