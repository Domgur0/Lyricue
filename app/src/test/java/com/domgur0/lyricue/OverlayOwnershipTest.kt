package com.domgur0.lyricue

import com.domgur0.lyricue.lsp.OverlayVisibility
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OverlayOwnershipTest {

    @Test
    fun compatAndLspWithBackgroundAreOwnedByApp() {
        assertTrue(OverlayVisibility.appOwnsOverlay(lspEnabled = false, noBackground = true))
        assertTrue(OverlayVisibility.appOwnsOverlay(lspEnabled = true, noBackground = false))
        assertFalse(OverlayVisibility.appOwnsOverlay(lspEnabled = true, noBackground = true))
    }

    @Test
    fun systemOverlayOnlyShowsInLspNoBackground() {
        assertTrue(OverlayVisibility.canShow(true, false, false, lspEnabled = true, noBackground = true))
        assertFalse(OverlayVisibility.canShow(true, false, false, lspEnabled = true, noBackground = false))
        assertFalse(OverlayVisibility.canShow(true, false, false, lspEnabled = false, noBackground = true))
        assertFalse(OverlayVisibility.canShow(false, false, false, lspEnabled = true, noBackground = true))
        assertFalse(OverlayVisibility.canShow(true, true, false, lspEnabled = true, noBackground = true))
        assertFalse(OverlayVisibility.canShow(true, false, true, lspEnabled = true, noBackground = true))
    }

    @Test
    fun appFloatingServiceIsNotUsedInLspNoBackground() {
        assertFalse(OverlayVisibility.usesAppService(lspEnabled = true, noBackground = true))
        assertTrue(OverlayVisibility.usesAppService(lspEnabled = true, noBackground = false))
        assertTrue(OverlayVisibility.usesAppService(lspEnabled = false, noBackground = true))
    }

    @Test
    fun enablingOverlayResetsManualHide() {
        assertTrue(OverlayVisibility.shouldResetHidden(wasEnabled = false, nowEnabled = true))
        assertFalse(OverlayVisibility.shouldResetHidden(wasEnabled = true, nowEnabled = true))
        assertFalse(OverlayVisibility.shouldResetHidden(wasEnabled = true, nowEnabled = false))
    }
}
