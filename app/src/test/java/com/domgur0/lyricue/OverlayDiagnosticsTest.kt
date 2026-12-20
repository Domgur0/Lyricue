package com.domgur0.lyricue

import com.domgur0.lyricue.lsp.OverlayDiag
import com.domgur0.lyricue.lsp.OverlayDiagnostics
import org.junit.Assert.assertTrue
import org.junit.Test

class OverlayDiagnosticsTest {

    private fun diag(kind: String, result: String, detail: String) = OverlayDiag(
        at = 1_000L,
        kind = kind,
        packageName = "com.spotify.music",
        shown = false,
        locked = false,
        hidden = true,
        sourcePackage = "com.spotify.music",
        lspEnabled = true,
        noBackground = true,
        overlayEnabled = true,
        result = result,
        detail = detail,
    )

    @Test
    fun formatIncludesSystemUiAndNotifySections() {
        val text = OverlayDiagnostics.format(
            systemUi = diag("systemui", "state", "force=true"),
            notify = diag("notify", "skipped", "owner/mode gate"),
        )
        assertTrue(text.contains("悬浮歌词通知诊断"))
        assertTrue(text.contains("---- SystemUI ----"))
        assertTrue(text.contains("shown=false"))
        assertTrue(text.contains("source=com.spotify.music"))
        assertTrue(text.contains("---- 音乐软件通知 ----"))
        assertTrue(text.contains("result=skipped"))
        assertTrue(text.contains("owner/mode gate"))
    }

    @Test
    fun formatExplainsMissingData() {
        val text = OverlayDiagnostics.format(systemUi = null, notify = null)
        assertTrue(text.contains("尚未收到 SystemUI 状态"))
        assertTrue(text.contains("尚未尝试发通知"))
    }

    @Test
    fun formatIncludesAppOverlayFlags() {
        val diag = OverlayDiag(
            kind = "systemui",
            shown = false,
            locked = false,
            hidden = false,
            overlayEnabled = true,
            appOverlay = true,
            appForeground = false,
            result = "state",
        )
        val text = OverlayDiagnostics.format(diag, null)
        assertTrue(text.contains("appOverlay=true"))
        assertTrue(text.contains("appForeground=false"))
    }

    @Test
    fun formatListsRecentEvents() {
        val events = listOf(
            diag("systemui", "state", "force=true"),
            diag("notify", "posted", "悬浮歌词显示中"),
        )
        val text = OverlayDiagnostics.format(
            systemUi = events[0],
            notify = events[1],
            events = events,
        )
        assertTrue(text.contains("---- 最近事件 ----"))
        assertTrue(text.contains("posted"))
        assertTrue(text.contains("悬浮歌词显示中"))
    }
}
