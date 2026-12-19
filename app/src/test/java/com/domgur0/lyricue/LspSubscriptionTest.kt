package com.domgur0.lyricue

import com.domgur0.lyricue.lsp.LspSubscription
import org.junit.Assert.assertEquals
import org.junit.Test

class LspSubscriptionTest {

    @Test
    fun ownersAreReferenceCounted() {
        LspSubscription.subscribe(null, "a")
        assertEquals(1, LspSubscription.activeOwners())
        LspSubscription.subscribe(null, "b")
        assertEquals(2, LspSubscription.activeOwners())
        LspSubscription.unsubscribe(null, "a")
        assertEquals(1, LspSubscription.activeOwners())
        LspSubscription.unsubscribe(null, "b")
        assertEquals(0, LspSubscription.activeOwners())
    }
}
