package com.adfreeaccess.app

import android.graphics.Rect
import android.os.Build
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import com.adfreeaccess.app.core.AdTextMatcher
import kotlin.math.abs

/** Result of reading the screen once. */
internal class ScanResult {
    /** "Sponsored", "Ad" and similar labels. */
    val labels = ArrayList<AccessibilityNodeInfo>()
    /** A ready "Skip ad" button. */
    var skipButton: AccessibilityNodeInfo? = null
    /** Plain "Skip" buttons; only pressed when a video ad is playing next to them. */
    val plainSkips = ArrayList<AccessibilityNodeInfo>()
    /** Parts of a video player that only show while an ad plays ("Ad · 0:15", "Video will play after ad"). */
    val adMarkers = ArrayList<AccessibilityNodeInfo>()
    /** Something on screen advertises YouTube Premium. */
    var premiumPromo = false
    /** A "No thanks" / "Not now" button. */
    var promoDismiss: AccessibilityNodeInfo? = null
    /** Scrolling lists on screen. */
    val scrollables = ArrayList<AccessibilityNodeInfo>()
    var visited = 0
}

/** Where an ad label sits inside a video app. */
internal enum class VideoPlace { PLAYER, SHORTS, OTHER }

/** Helpers for reading another app's screen through the accessibility tree. */
internal object NodeTools {
    private const val MAX_NODES = 4000
    private const val MAX_DEPTH_UP = 40
    private const val MAX_SCROLLABLES = 12
    /** In portrait, a video player is never taller than this share of the screen. */
    private const val PLAYER_MAX_HEIGHT = 0.62f
    /** Words in view ids of full-screen short videos: YouTube Shorts ("reel"), Instagram Reels ("clips"). */
    private val SHORT_VIDEO_WORDS = arrayOf("reel", "reels", "shorts", "short", "clips")

    /**
     * Walks the whole visible screen once and collects ad labels. In video apps it also
     * collects video ad signs, "Skip ad" buttons and Premium pop-ups.
     */
    fun scan(
        root: AccessibilityNodeInfo,
        matcher: AdTextMatcher,
        allowWeak: Boolean,
        videoApp: Boolean
    ): ScanResult {
        val result = ScanResult()
        val stack = ArrayDeque<AccessibilityNodeInfo>()
        stack.addLast(root)
        while (stack.isNotEmpty() && result.visited < MAX_NODES) {
            val node = stack.removeLast()
            result.visited++
            if (safe { node.isVisibleToUser } != true) continue
            val text = safe { node.text }
            val description = safe { node.contentDescription }
            if (safe { node.isScrollable } == true && result.scrollables.size < MAX_SCROLLABLES) result.scrollables.add(node)
            if (videoApp) {
                val id = safe { node.viewIdResourceName }
                val enabled = safe { node.isEnabled } == true
                if (matcher.isVideoAdMarker(id, text, description)) result.adMarkers.add(node)
                if (enabled && result.skipButton == null && matcher.isSkipAdButton(id, text, description)) {
                    result.skipButton = node
                } else if (enabled && matcher.isPlainSkip(text, description)) {
                    result.plainSkips.add(node)
                }
                if (!result.premiumPromo && (matcher.isPremiumPromo(text) || matcher.isPremiumPromo(description))) {
                    result.premiumPromo = true
                }
                if (result.promoDismiss == null && matcher.isPromoDismiss(text, description)) {
                    result.promoDismiss = node
                }
            }
            // Words the user is typing (a search for "Ad…") are never a label.
            if (safe { node.isEditable } == true) continue
            if (matcher.isAdLabelText(text, allowWeak) || matcher.isAdLabelDescription(description, allowWeak)) {
                // A badge such as "Ad · 0:15" belongs to the video player, not to a feed.
                if (!(videoApp && result.adMarkers.lastOrNull() === node)) result.labels.add(node)
                continue
            }
            val count = safe { node.childCount } ?: 0
            for (i in count - 1 downTo 0) {
                safe { node.getChild(i) }?.let { stack.addLast(it) }
            }
        }
        return result
    }

    fun bounds(node: AccessibilityNodeInfo): Rect = Rect().also { node.getBoundsInScreen(it) }

    /**
     * Finds the scrolling list that holds [label], and the list row that contains it.
     * Prefers a list that fills a good part of the screen over a small carousel inside it.
     */
    fun findContainer(label: AccessibilityNodeInfo, screen: Rect): Pair<AccessibilityNodeInfo?, AccessibilityNodeInfo> {
        var child = label
        var parent = safe { label.parent }
        var firstScrollable: Pair<AccessibilityNodeInfo, AccessibilityNodeInfo>? = null
        var depth = 0
        while (parent != null && depth < MAX_DEPTH_UP) {
            if (safe { parent.isScrollable } == true) {
                if (firstScrollable == null) firstScrollable = parent to child
                if (bounds(parent).height() >= screen.height() * 0.45f) return parent to child
            }
            child = parent
            parent = safe { parent.parent }
            depth++
        }
        return firstScrollable ?: (null to child)
    }

    /** The biggest ancestor of [node] that is still smaller than half of the screen (an ad card). */
    fun cardAround(node: AccessibilityNodeInfo, screen: Rect): Rect {
        var best = bounds(node)
        var parent = safe { node.parent }
        var depth = 0
        while (parent != null && depth < MAX_DEPTH_UP) {
            val r = bounds(parent)
            if (r.height() > screen.height() * 0.5f || r.width() > screen.width()) break
            best = r
            parent = safe { parent.parent }
            depth++
        }
        return best
    }

    /** Children of a list that are on screen, with their positions. */
    fun visibleChildren(container: AccessibilityNodeInfo): List<Pair<AccessibilityNodeInfo, Rect>> {
        val out = ArrayList<Pair<AccessibilityNodeInfo, Rect>>()
        val count = safe { container.childCount } ?: 0
        for (i in 0 until count) {
            val child = safe { container.getChild(i) } ?: continue
            if (safe { child.isVisibleToUser } != true) continue
            val r = bounds(child)
            if (r.isEmpty) continue
            out += child to r
        }
        return out
    }

    /** Does this list scroll sideways (stories, carousels) rather than up and down? */
    fun isHorizontal(container: AccessibilityNodeInfo, children: List<Rect>): Boolean {
        val ids = (safe { container.actionList } ?: emptyList()).map { it.id }.toSet()
        val vertical = mutableSetOf(AccessibilityAction.ACTION_SCROLL_UP.id, AccessibilityAction.ACTION_SCROLL_DOWN.id)
        val horizontal = mutableSetOf(AccessibilityAction.ACTION_SCROLL_LEFT.id, AccessibilityAction.ACTION_SCROLL_RIGHT.id)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            vertical += AccessibilityAction.ACTION_PAGE_UP.id
            vertical += AccessibilityAction.ACTION_PAGE_DOWN.id
            horizontal += AccessibilityAction.ACTION_PAGE_LEFT.id
            horizontal += AccessibilityAction.ACTION_PAGE_RIGHT.id
        }
        val hasVertical = ids.any { it in vertical }
        val hasHorizontal = ids.any { it in horizontal }
        if (hasVertical && !hasHorizontal) return false
        if (hasHorizontal && !hasVertical) return true

        safe { container.collectionInfo }?.let { info ->
            if (info.rowCount > 1 && info.columnCount > 1) return false
            if (info.rowCount == 1 && info.columnCount > 1) return true
            if (info.columnCount == 1 && info.rowCount > 1) return false
        }
        val cls = safe { container.className }?.toString() ?: ""
        if (cls.contains("HorizontalScrollView")) return true
        if (cls.endsWith("ScrollView") || cls.endsWith("ListView")) return false

        if (children.size >= 2) {
            val a = children[0]
            val b = children[1]
            if (abs(a.top - b.top) <= 4 && b.left >= a.right - 4) return true
        }
        return false
    }

    /**
     * The video player that shows [marker]: the outermost parent whose id says "player", or else the
     * biggest parent that is not taller than most of the screen. Stops at lists, so a player inside
     * a feed never grows into the whole feed.
     */
    fun playerArea(marker: AccessibilityNodeInfo, screen: Rect): Rect {
        val landscape = screen.width() > screen.height()
        val limit = if (landscape) screen.height() else (screen.height() * PLAYER_MAX_HEIGHT).toInt()
        var best = bounds(marker)
        var byId: Rect? = null
        var node = safe { marker.parent }
        var depth = 0
        while (node != null && depth < MAX_DEPTH_UP) {
            if (safe { node.isScrollable } == true) break
            val r = bounds(node)
            if (r.height() > limit) break
            if (!r.isEmpty) {
                if (r.width().toLong() * r.height() >= best.width().toLong() * best.height()) best = r
                if (AdTextMatcher.hasIdToken(safe { node.viewIdResourceName }, "player")) byId = r
            }
            node = safe { node.parent }
            depth++
        }
        val out = Rect(byId ?: best)
        return if (out.intersect(screen)) out else Rect()
    }

    /**
     * Is [label] part of a video player, of a full-screen short video (Shorts, Reels), or neither?
     * Decided by the ids of its parents, up to the list it is in.
     */
    fun videoPlace(label: AccessibilityNodeInfo): VideoPlace {
        var node: AccessibilityNodeInfo? = label
        var depth = 0
        var player = false
        while (node != null && depth < MAX_DEPTH_UP) {
            val id = safe { node.viewIdResourceName }
            if (AdTextMatcher.hasIdToken(id, *SHORT_VIDEO_WORDS)) return VideoPlace.SHORTS
            if (AdTextMatcher.hasIdToken(id, "player")) player = true
            if (depth > 0 && safe { node.isScrollable } == true) break
            node = safe { node.parent }
            depth++
        }
        return if (player) VideoPlace.PLAYER else VideoPlace.OTHER
    }

    /**
     * Is [label] shown on top of a video player? Known from the ids of its parents, or, when the
     * app gives no ids, from the shape of what it sits in: as wide as the screen and at the top.
     */
    fun inPlayer(label: AccessibilityNodeInfo, screen: Rect): Boolean = when (videoPlace(label)) {
        VideoPlace.PLAYER -> true
        VideoPlace.SHORTS -> false
        VideoPlace.OTHER -> !insideList(label) && looksLikePlayer(playerArea(label, screen), screen)
    }

    fun looksLikePlayer(area: Rect, screen: Rect): Boolean {
        if (area.isEmpty) return false
        if (screen.width() > screen.height()) {
            return area.width() >= screen.width() * 0.6f && area.height() >= screen.height() * 0.5f
        }
        return area.width() >= screen.width() * 0.9f &&
            area.height() >= screen.width() * 0.3f &&
            area.top <= screen.top + screen.height() * 0.2f
    }

    /**
     * Does this list show one full-screen video at a time (Reels, Shorts, TikTok)? Such a list is
     * moved with a quick flick to the next video, not with a slow drag. Every row on screen must
     * be as tall as the list itself; the names of the views make the answer more certain.
     */
    fun isPager(container: AccessibilityNodeInfo, children: List<Rect>, viewport: Rect, screen: Rect): Boolean {
        if (children.isEmpty() || viewport.height() < screen.height() * 0.6f) return false
        var named = false
        for (node in listOf(container, safe { container.parent })) {
            if (node == null) continue
            val tokens = AdTextMatcher.idTokens(safe { node.viewIdResourceName })
            named = named || (safe { node.className }?.toString() ?: "").contains("ViewPager") ||
                tokens.any { it in SHORT_VIDEO_WORDS || it.contains("pager") }
        }
        val tolerance = viewport.height() * (if (named) 0.2f else 0.03f)
        return children.all { abs(it.height() - viewport.height()) <= tolerance }
    }

    /**
     * The list of full-screen videos on screen, if there is one. Used when an ad label is drawn
     * over the videos instead of inside one (so the label alone does not lead to the list).
     */
    fun findPager(scrollables: List<AccessibilityNodeInfo>, screen: Rect): AccessibilityNodeInfo? =
        scrollables.firstOrNull { list ->
            val children = visibleChildren(list).map { it.second }
            !isHorizontal(list, children) && isPager(list, children, bounds(list), screen)
        }

    /** Is [node] inside a scrolling list? */
    fun insideList(node: AccessibilityNodeInfo): Boolean {
        var parent = safe { node.parent }
        var depth = 0
        while (parent != null && depth < MAX_DEPTH_UP) {
            if (safe { parent.isScrollable } == true) return true
            parent = safe { parent.parent }
            depth++
        }
        return false
    }

    fun centerIn(node: AccessibilityNodeInfo, area: Rect): Boolean {
        val r = bounds(node)
        return !r.isEmpty && area.contains(r.centerX(), r.centerY())
    }

    /**
     * The clickable view that owns [node]: the node itself or one of its parents. With [screen]
     * given, a parent much bigger than the button (the whole video, say) is not accepted.
     */
    fun clickableSelfOrParent(node: AccessibilityNodeInfo, screen: Rect? = null): AccessibilityNodeInfo? {
        val own = bounds(node)
        var current: AccessibilityNodeInfo? = node
        var depth = 0
        while (current != null && depth < 5) {
            if (screen != null && depth > 0) {
                val r = bounds(current)
                if (r.width() > screen.width() * 0.6f || r.height() > own.height() * 3 + screen.height() * 0.05f) return null
            }
            if (safe { current.isClickable } == true) return current
            current = safe { current.parent }
            depth++
        }
        return null
    }

    /** Another app can change its screen at any moment; never let that crash us. */
    inline fun <T> safe(block: () -> T): T? = try {
        block()
    } catch (e: RuntimeException) {
        null
    }
}
