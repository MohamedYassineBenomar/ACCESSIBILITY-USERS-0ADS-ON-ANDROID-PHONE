package com.adfreeaccess.app.core

import kotlin.math.max
import kotlin.math.min

/** How ads are removed. */
enum class Mode { SKIP, COVER }

/**
 * One visible child of a scrolling list. Positions are along the scroll direction:
 * top/bottom for vertical lists, left/right for horizontal ones.
 */
data class Row(
    val key: Any,
    val viewId: String?,
    val start: Int,
    val end: Int,
    val hasAdLabel: Boolean
) {
    val size: Int get() = end - start
}

/** A run of rows that together make up one ad (or several ads back to back). */
data class AdGroup(
    val rows: List<Row>,
    val start: Int,
    val end: Int,
    /** Start of the first row after the ad, if it is on screen. */
    val nextStart: Int?,
    /** Rows that carried the ad label; used to count each ad once. Empty when the label has scrolled away. */
    val headerKeys: List<Any>,
    val headerId: String?,
    /** Where the ad begins, in current screen coordinates (may be above the screen). */
    val headerStart: Int
)

/** What we remember about an ad between two looks at the screen. */
data class AdMemory(
    val rowStarts: Map<Any, Int>,
    val headerId: String?,
    val headerStart: Int,
    /** The rows that carried the ad label. */
    val headerKeys: Set<Any> = emptySet()
)

/**
 * Works out which rows of a list belong to an ad, when to skip it and how far to scroll.
 *
 * Some apps (Instagram, for example) build one post out of several list rows:
 * header, photo, buttons, caption. Only the header carries the "Sponsored" label.
 * When the header row has a view id, the ad is taken to run until the next row with the
 * same id, which is the header of the next post. The rows are remembered so the ad is
 * still recognised after its header has scrolled off the screen.
 *
 * Pure Kotlin so the logic can be unit tested.
 */
object FeedPlanner {
    /** A labelled row smaller than this share of the list is treated as just the header of a post. */
    const val SPLIT_ROW_MAX_FRACTION = 0.45f
    /** A remembered row that jumped down by more than this was recycled for other content. */
    const val RECYCLE_JUMP_FRACTION = 0.6f
    /** No ad is longer than this many screens; stops a wrong guess from hiding real posts. */
    const val MAX_AD_SCREENS = 1.6f
    /** Skip once the ad reaches the upper part of the list. */
    const val SKIP_ZONE_FRACTION = 0.55f
    /** An ad smaller than this share of the list stays covered until it is near the top. */
    const val SMALL_AD_FRACTION = 0.3f
    /** Where a small ad is skipped. */
    const val SMALL_AD_SKIP_ZONE_FRACTION = 0.25f
    /** Ignore ads that only peek in at the edge. */
    const val MIN_VISIBLE_FRACTION = 0.12f
    /** When the end of the ad is not visible, scroll this share of a screen at a time. */
    const val PAGE_FRACTION = 0.85f

    fun groupAds(
        rows: List<Row>,
        viewportStart: Int,
        viewportEnd: Int,
        memory: AdMemory? = null,
        horizontal: Boolean = false
    ): List<AdGroup> {
        val size = viewportEnd - viewportStart
        if (size <= 0 || rows.isEmpty()) return emptyList()
        val sorted = rows.sortedBy { it.start }
        // A row that carried the ad label is in full view without it: the app now shows another
        // post in that row, and what we remembered is out of date. Android cuts the reported
        // position of a row off at the edges of the list, so only a row that touches neither
        // edge is known to be in full view.
        @Suppress("NAME_SHADOWING")
        val memory = memory?.takeUnless { m ->
            sorted.any { it.key in m.headerKeys && !it.hasAdLabel && it.start > viewportStart && it.end < viewportEnd }
        }

        fun rememberedStart(row: Row): Int? {
            val last = memory?.rowStarts?.get(row.key) ?: return null
            // Moving down by most of a screen means the view was reused for something else.
            return if (row.start - last < size * RECYCLE_JUMP_FRACTION) last else null
        }

        // How far the content moved since we last looked. Rows cut off at the top of the list
        // report a shortened position, so prefer a remembered row that is fully in view.
        val shiftRow = sorted.firstOrNull { it.start > viewportStart && rememberedStart(it) != null }
            ?: sorted.firstOrNull { rememberedStart(it) != null }
        val shift: Int? = shiftRow?.let { row -> rememberedStart(row)?.let { row.start - it } }
        val rememberedHeaderStart: Int? =
            if (memory != null && shift != null) memory.headerStart + shift else null

        class Span(val from: Int, val to: Int, val headerKey: Any?, val headerId: String?, val headerStart: Int)

        val spans = ArrayList<Span>()
        var i = 0
        while (i < sorted.size) {
            val row = sorted[i]
            val fromLabel = row.hasAdLabel
            if (!fromLabel && rememberedStart(row) == null) {
                i++
                continue
            }
            val headerId = if (fromLabel) row.viewId else memory?.headerId
            val headerStart = if (fromLabel) row.start else (rememberedHeaderStart ?: row.start)
            val limit = headerStart + (size * MAX_AD_SCREENS).toInt()
            val splitLayout = !horizontal && headerId != null &&
                (!fromLabel || row.size < size * SPLIT_ROW_MAX_FRACTION)

            var j = i + 1
            while (j < sorted.size) {
                val next = sorted[j]
                if (next.hasAdLabel || next.start >= limit) break
                val belongsToAd = if (splitLayout) next.viewId != headerId else rememberedStart(next) != null
                if (!belongsToAd) break
                j++
            }
            spans += Span(i, j, if (fromLabel) row.key else null, headerId, headerStart)
            i = j
        }

        // Ads that follow each other directly are skipped in one go.
        val groups = ArrayList<AdGroup>()
        var k = 0
        while (k < spans.size) {
            val first = spans[k]
            var end = first.to
            val keys = ArrayList<Any>()
            first.headerKey?.let(keys::add)
            var m = k + 1
            while (m < spans.size && spans[m].from == end) {
                end = spans[m].to
                spans[m].headerKey?.let(keys::add)
                m++
            }
            val members = sorted.subList(first.from, end).toList()
            groups += AdGroup(
                rows = members,
                start = members.minOf { it.start },
                end = members.maxOf { it.end },
                nextStart = sorted.getOrNull(end)?.start,
                headerKeys = keys,
                headerId = first.headerId,
                headerStart = first.headerStart
            )
            k = m
        }
        return groups
    }

    /** Memory to carry over to the next look at the screen. */
    fun remember(groups: List<AdGroup>, previous: AdMemory? = null): AdMemory? {
        val first = groups.firstOrNull() ?: return null
        val starts = HashMap<Any, Int>()
        val headers = HashSet<Any>()
        for (group in groups) {
            for (row in group.rows) starts[row.key] = row.start
            headers.addAll(group.headerKeys)
        }
        // A header that is partly off the screen has lost its label for now, but is still the header.
        previous?.headerKeys?.filterTo(headers) { it in starts }
        return AdMemory(starts, first.headerId, first.headerStart, headers)
    }

    /** Part of the ad that is visible inside the list. */
    fun visibleSize(group: AdGroup, viewportStart: Int, viewportEnd: Int): Int =
        max(0, min(group.end, viewportEnd) - max(group.start, viewportStart))

    /** Should this ad be skipped now? (It has moved into the reading area of the screen.) */
    fun shouldSkip(group: AdGroup, viewportStart: Int, viewportEnd: Int, horizontal: Boolean = false): Boolean {
        val size = viewportEnd - viewportStart
        if (size <= 0) return false
        val visible = visibleSize(group, viewportStart, viewportEnd)
        if (horizontal) return visible >= size * 0.5f
        val small = group.end - group.start < size * SMALL_AD_FRACTION
        if (!small && visible < size * MIN_VISIBLE_FRACTION) return false
        // A small ad is already hidden well by its cover; moving the feed for it is only worth it
        // once it reaches the top, where the next posts would otherwise be pushed down.
        val zone = if (small) SMALL_AD_SKIP_ZONE_FRACTION else SKIP_ZONE_FRACTION
        if (small && visible < (group.end - group.start) * 0.5f) return false
        return max(group.start, viewportStart) <= viewportStart + size * zone
    }

    /** How far the content must move up so the post after the ad starts at the top of the list. */
    fun skipDistance(group: AdGroup, viewportStart: Int, viewportEnd: Int): Int {
        val size = viewportEnd - viewportStart
        val next = group.nextStart
        val distance = when {
            next != null && next > viewportStart -> next - viewportStart
            group.end < viewportEnd - 2 && group.end > viewportStart -> group.end - viewportStart
            else -> (size * PAGE_FRACTION).toInt()
        }
        return max(1, distance)
    }
}
