package com.adfreeaccess.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FeedPlannerTest {
    // A list that fills the screen from y=0 to y=2000.
    private val top = 0
    private val bottom = 2000

    private fun row(key: String, start: Int, end: Int, label: Boolean = false, id: String? = null) =
        Row(key, id, start, end, label)

    @Test
    fun wholePostPerRow() {
        val rows = listOf(
            row("p1", 0, 700),
            row("ad", 700, 1400, label = true),
            row("p2", 1400, 2000)
        )
        val groups = FeedPlanner.groupAds(rows, top, bottom)
        assertEquals(1, groups.size)
        val ad = groups[0]
        assertEquals(listOf("ad"), ad.rows.map { it.key })
        assertEquals(1400, ad.nextStart)
        assertTrue(FeedPlanner.shouldSkip(ad, top, bottom))
        assertEquals(1400, FeedPlanner.skipDistance(ad, top, bottom))
    }

    @Test
    fun waitUntilTheAdMovesUp() {
        val rows = listOf(row("p1", 0, 1500), row("ad", 1500, 2000, label = true))
        val ad = FeedPlanner.groupAds(rows, top, bottom).single()
        assertFalse(FeedPlanner.shouldSkip(ad, top, bottom))
    }

    @Test
    fun postSplitOverSeveralRows() {
        // Instagram style: header, photo, buttons and caption are separate rows.
        val rows = listOf(
            row("caption0", 0, 200, id = "caption"),
            row("header1", 200, 330, label = true, id = "header"),
            row("photo1", 330, 1500, id = "photo"),
            row("buttons1", 1500, 1640, id = "buttons"),
            row("caption1", 1640, 1800, id = "caption"),
            row("header2", 1800, 1930, id = "header"),
            row("photo2", 1930, 2000, id = "photo")
        )
        val ad = FeedPlanner.groupAds(rows, top, bottom).single()
        assertEquals(listOf("header1", "photo1", "buttons1", "caption1"), ad.rows.map { it.key })
        assertEquals(1800, ad.nextStart)
        assertEquals(listOf<Any>("header1"), ad.headerKeys)
        assertEquals(1800, FeedPlanner.skipDistance(ad, top, bottom))
    }

    @Test
    fun adIsFollowedAfterItsLabelScrollsAway() {
        val first = FeedPlanner.groupAds(
            listOf(
                row("p0", 0, 200, id = "caption"),
                row("header1", 200, 330, label = true, id = "header"),
                row("photo1", 330, 1500, id = "photo"),
                row("buttons1", 1500, 1640, id = "buttons"),
                row("caption1", 1640, 1800, id = "caption"),
                row("header2", 1800, 1930, id = "header")
            ),
            top, bottom
        )
        val memory = FeedPlanner.remember(first)!!

        // The user scrolled 400px: the header with the label is gone, the photo is still there.
        val later = FeedPlanner.groupAds(
            listOf(
                row("photo1", 0, 1100, id = "photo"),
                row("buttons1", 1100, 1240, id = "buttons"),
                row("caption1", 1240, 1400, id = "caption"),
                row("header2", 1400, 1530, id = "header"),
                row("photo2", 1530, 2000, id = "photo")
            ),
            top, bottom, memory
        )
        val ad = later.single()
        assertEquals(listOf("photo1", "buttons1", "caption1"), ad.rows.map { it.key })
        assertTrue(ad.headerKeys.isEmpty())
        assertEquals(-200, ad.headerStart)
        assertEquals(1400, FeedPlanner.skipDistance(ad, top, bottom))
    }

    @Test
    fun headerThatLostItsLabelInFullViewIsAnotherPost() {
        val first = FeedPlanner.groupAds(
            listOf(row("p0", 0, 300), row("view3", 300, 900, label = true), row("p1", 900, 2000)),
            top, bottom
        )
        val memory = FeedPlanner.remember(first)!!
        assertEquals(setOf<Any>("view3"), memory.headerKeys)
        // The same view, at the same place and in full view, now shows a post without the label.
        val later = FeedPlanner.groupAds(
            listOf(row("p0", 0, 300), row("view3", 300, 900), row("p1", 900, 2000)),
            top, bottom, memory
        )
        assertTrue(later.isEmpty())
    }

    @Test
    fun wholePostAdStaysAnAdWhileItScrollsOffTheTop() {
        // One row per post. Android reports rows cut off at the edge of the list.
        val first = FeedPlanner.groupAds(
            listOf(row("p0", 0, 400), row("ad", 400, 1400, label = true), row("p1", 1400, 2000)),
            top, bottom
        )
        val memory = FeedPlanner.remember(first)!!
        // Scrolled 700px: the label at the top of the ad has left the screen, 300px of the ad remain.
        val later = FeedPlanner.groupAds(
            listOf(row("ad", 0, 700), row("p1", 700, 1500), row("p2", 1500, 2000)),
            top, bottom, memory
        )
        val ad = later.single()
        assertEquals(listOf("ad"), ad.rows.map { it.key })
        assertTrue(ad.headerKeys.isEmpty())
        assertEquals(700, FeedPlanner.skipDistance(ad, top, bottom))
        // It is still known as the row with the label on the next look.
        assertEquals(setOf<Any>("ad"), FeedPlanner.remember(later, memory)!!.headerKeys)
    }

    @Test
    fun headerCutOffAtTheTopIsStillRemembered() {
        val first = FeedPlanner.groupAds(
            listOf(
                row("header1", 200, 330, label = true, id = "header"),
                row("photo1", 330, 1500, id = "photo"),
                row("header2", 1500, 1630, id = "header")
            ),
            top, bottom
        )
        val memory = FeedPlanner.remember(first)!!
        // Scrolled 250px: the header is cut off at the top (reported as 0..80), its label is hidden.
        val rows = listOf(
            row("header1", 0, 80, id = "header"),
            row("photo1", 80, 1250, id = "photo"),
            row("header2", 1250, 1380, id = "header")
        )
        val later = FeedPlanner.groupAds(rows, top, bottom, memory)
        assertEquals(listOf("header1", "photo1"), later.single().rows.map { it.key })
        assertEquals(setOf<Any>("header1"), FeedPlanner.remember(later, memory)!!.headerKeys)
    }

    @Test
    fun recycledRowIsNotMistakenForTheAd() {
        val memory = AdMemory(mapOf("view7" to 100), "header", 100)
        // The same view now shows another post near the bottom of the screen.
        val groups = FeedPlanner.groupAds(listOf(row("view7", 1900, 2000)), top, bottom, memory)
        assertTrue(groups.isEmpty())
    }

    @Test
    fun adLongerThanTheScreenIsSkippedPageByPage() {
        val rows = listOf(
            row("p1", 0, 600),
            row("header", 600, 730, label = true, id = "header"),
            row("photo", 730, 2000, id = "photo")
        )
        val ad = FeedPlanner.groupAds(rows, top, bottom).single()
        assertNull(ad.nextStart)
        assertTrue(FeedPlanner.shouldSkip(ad, top, bottom))
        assertEquals((2000 * FeedPlanner.PAGE_FRACTION).toInt(), FeedPlanner.skipDistance(ad, top, bottom))
    }

    @Test
    fun adsBackToBackAreSkippedTogether() {
        val rows = listOf(
            row("ad1", 0, 700, label = true),
            row("ad2", 700, 1400, label = true),
            row("p", 1400, 2000)
        )
        val ad = FeedPlanner.groupAds(rows, top, bottom).single()
        assertEquals(listOf<Any>("ad1", "ad2"), ad.headerKeys)
        assertEquals(1400, FeedPlanner.skipDistance(ad, top, bottom))
    }

    @Test
    fun wrongGuessCannotHideMoreThanAboutOneAndAHalfScreens() {
        // The ad header has an id no other row shares, so the end of the ad is unknown.
        val memory = AdMemory(mapOf("a" to 0, "b" to 1000), "unique_ad_header", -2000)
        val rows = listOf(
            row("a", -1000, 0, id = "x"),
            row("b", 0, 900, id = "x"),
            row("c", 900, 2000, id = "x")
        )
        // headerStart is now -3000, so nothing below -3000 + 1.6 * 2000 = 200 belongs to the ad.
        val ad = FeedPlanner.groupAds(rows, top, bottom, memory).single()
        assertEquals(listOf("a", "b"), ad.rows.map { it.key })
    }

    @Test
    fun storiesScrollSideways() {
        val rows = listOf(row("story", 0, 1080, label = true))
        val ad = FeedPlanner.groupAds(rows, 0, 1080, horizontal = true).single()
        assertTrue(FeedPlanner.shouldSkip(ad, 0, 1080, horizontal = true))
    }

    @Test
    fun peekingAdIsIgnored() {
        val rows = listOf(row("p", 0, 1950), row("ad", 1950, 2000, label = true))
        val ad = FeedPlanner.groupAds(rows, top, bottom).single()
        assertFalse(FeedPlanner.shouldSkip(ad, top, bottom))
    }

    @Test
    fun smallAdStaysCoveredUntilItIsNearTheTop() {
        // A small ad (a single line, 300px of a 2000px list) in the middle of the screen.
        val middle = FeedPlanner.groupAds(listOf(row("p", 0, 900), row("ad", 900, 1200, label = true)), top, bottom)
        assertFalse(FeedPlanner.shouldSkip(middle.single(), top, bottom))
        // Near the top it is skipped.
        val nearTop = FeedPlanner.groupAds(listOf(row("p", 0, 300), row("ad", 300, 600, label = true)), top, bottom)
        assertTrue(FeedPlanner.shouldSkip(nearTop.single(), top, bottom))
        // Mostly gone already: leave it.
        val leaving = FeedPlanner.groupAds(listOf(row("ad", -250, 50, label = true), row("p", 50, 2000)), top, bottom)
        assertFalse(FeedPlanner.shouldSkip(leaving.single(), top, bottom))
    }
}
