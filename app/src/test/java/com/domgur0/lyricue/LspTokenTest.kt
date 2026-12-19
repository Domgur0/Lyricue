package com.domgur0.lyricue

import com.domgur0.lyricue.lsp.LspToken
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LspTokenTest {

    @Test
    fun generatedTokenIsNonEmptyAndUnique() {
        val a = LspToken.newToken()
        val b = LspToken.newToken()
        assertTrue(a.isNotBlank())
        assertEquals(36, a.length)
        assertTrue(a != b)
    }

    @Test
    fun matchesRequiresAdoptedValue() {
        LspToken.setAppToken("tok-123")
        assertTrue(LspToken.matches("tok-123"))
        assertFalse(LspToken.matches("wrong"))
        assertFalse(LspToken.matches(null))
    }
}
