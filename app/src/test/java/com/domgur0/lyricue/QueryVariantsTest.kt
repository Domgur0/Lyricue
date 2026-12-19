package com.domgur0.lyricue

import com.domgur0.lyricue.data.lyrics.QueryVariants
import com.domgur0.lyricue.data.model.TrackQuery
import org.junit.Assert.assertEquals
import org.junit.Test

class QueryVariantsTest {

    private val query = TrackQuery("最後的最後", "黃霆睿", null, 227_000L)

    @Test
    fun variantsTryOriginalThenConvertedCombinations() {
        val variants = QueryVariants.of(query) { it.replace("最後", "最后").replace("黃", "黄") }
        assertEquals(4, variants.size)
        assertEquals("最後的最後", variants[0].title)
        assertEquals("黃霆睿", variants[0].artist)
        assertEquals("最後的最後", variants[1].title)
        assertEquals("黄霆睿", variants[1].artist)
        assertEquals("最后的最后", variants[2].title)
        assertEquals("黃霆睿", variants[2].artist)
        assertEquals("最后的最后", variants[3].title)
        assertEquals("黄霆睿", variants[3].artist)
    }

    @Test
    fun identityConverterProducesSingleVariant() {
        assertEquals(1, QueryVariants.of(query) { it }.size)
    }
}
