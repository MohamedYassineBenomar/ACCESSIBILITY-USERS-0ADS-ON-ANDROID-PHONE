package com.adfreeaccess.app

import android.graphics.Rect
import android.os.Build
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import com.adfreeaccess.app.core.AdTextMatcher
import kotlin.math.abs

/** Result of reading the screen once. */
internal class ScanResult {
    val labels = ArrayList<AccessibilityNodeInfo>()
    var skipButton: AccessibilityNodeInfo? = null
    var visited = 0
}

/** Helpers for reading another app's screen through the accessibility tree. */
internal object NodeTools {
    private const val MAX_NODES = 2500
    private const val MAX_DEPTH_UP = 40

    /** Walks the whole visible screen once and collects ad labels and video "Skip ad" buttons. */
    fun scan(
        root: AccessibilityNodeInfo,
        matcher: AdTextMatcher,
        allowWeak: Boolean,
        findSkipButton: Boolean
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
            if (matcher.isAdLabelText(text, allowWeak) || matcher.isAdLabelDescription(description, allowWeak)) {
                result.labels.add(node)
                continue
            }
            if (findSkipButton && result.skipButton == null &&
                safe { node.isEnabled } == true &&
                matcher.isSkipAdButton(safe { node.viewIdResourceName }, text, description)
            ) {
                result.skipButton = node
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

    /** The clickable view that owns [node]: the node itself or one of its parents. */
    fun clickableSelfOrParent(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var current: AccessibilityNodeInfo? = node
        var depth = 0
        while (current != null && depth < 5) {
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
