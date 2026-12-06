package com.adfreeaccess.app

import android.content.Context
import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo

/** Whether the ad remover is alive right now. Android can stop it in the background on some phones. */
internal object ServiceState {
    @Volatile var running = false
}

/**
 * The optional problem report.
 *
 * Nothing is recorded unless the user presses "Start recording" in this app. For the next few
 * minutes the layout of the chosen social media apps is then kept in memory: the names and
 * positions of the parts of the screen, with their words cut short. It stays on the phone; the
 * user decides whether to share it. It shows why an ad was not recognised.
 */
internal object Diagnostics {
    const val RECORD_MS = 3 * 60_000L
    private const val MAX_SCREENS = 20
    private const val MAX_LINES = 600
    private const val MAX_VISITED = 4000
    private const val MAX_TEXT = 32
    private const val MIN_GAP_MS = 800L
    /** A look that found something new is kept even if the last one was a moment ago. */
    private const val MIN_GAP_CHANGED_MS = 120L

    @Volatile private var recordUntil = 0L
    @Volatile private var startedAt = 0L
    @Volatile private var lastAt = 0L
    @Volatile private var lastHash = 0
    @Volatile private var lastFound = ""
    private val screens = ArrayDeque<String>()

    val isRecording: Boolean get() = SystemClock.uptimeMillis() < recordUntil

    val screenCount: Int get() = synchronized(screens) { screens.size }

    fun start() {
        synchronized(screens) { screens.clear() }
        lastHash = 0
        lastFound = ""
        lastAt = 0L
        startedAt = SystemClock.uptimeMillis()
        recordUntil = startedAt + RECORD_MS
    }

    /**
     * Keeps one look at the screen, unless nothing changed since the last one. [found] says in a
     * few words what was recognised; [decision] gives the details. Worker thread.
     */
    fun capture(root: AccessibilityNodeInfo, pkg: String, screen: Rect, found: String, decision: String, now: Long) {
        if (now >= recordUntil) return
        if (now - lastAt < (if (found != lastFound) MIN_GAP_CHANGED_MS else MIN_GAP_MS)) return
        val body = describe(root)
        val hash = body.hashCode() * 31 + decision.hashCode()
        if (hash == lastHash) return
        lastHash = hash
        lastFound = found
        lastAt = now
        val seconds = (now - startedAt) / 100 / 10.0
        val entry = "=== +${seconds}s $pkg ${screen.width()}x${screen.height()}\n--- $decision\n$body"
        synchronized(screens) {
            screens.addLast(entry)
            while (screens.size > MAX_SCREENS) screens.removeFirst()
        }
    }

    fun report(context: Context, cfg: Config, stats: Stats): String {
        val out = StringBuilder()
        out.append("AdFree Access report\n")
        out.append("version ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})\n")
        out.append("Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT}), ${Build.MANUFACTURER} ${Build.MODEL}\n")
        out.append("switched on in Android settings: ${AccessUtils.isServiceEnabled(context)}\n")
        out.append("running: ${ServiceState.running}\n")
        out.append(
            "settings: enabled=${cfg.enabled} mode=${cfg.mode} skipVideoAds=${cfg.autoSkipVideoAds} " +
                "hideVideoAds=${cfg.hideVideoAds} popups=${cfg.closePremiumPopups} paid=${cfg.includePaidPartnership} " +
                "ownWords=${cfg.customWords.size}\n"
        )
        out.append("apps: ${SupportedApps.ALL.filter { app -> app.packages.any { it in cfg.enabledPackages } }.joinToString { it.id }}\n")
        out.append("ads removed: today ${stats.today()}, total ${stats.total()}\n")
        val copy = synchronized(screens) { screens.toList() }
        out.append("screens recorded: ${copy.size}\n")
        out.append("each line: depth class#id left,top,right,bottom flags \"text\" | \"description\"\n")
        out.append("flags: C can be pressed, S scrolls, E text field, D disabled\n\n")
        for (entry in copy) out.append(entry).append('\n')
        return out.toString()
    }

    private fun describe(root: AccessibilityNodeInfo): String {
        val out = StringBuilder()
        val stack = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
        stack.addLast(root to 0)
        var visited = 0
        var lines = 0
        val r = Rect()
        while (stack.isNotEmpty() && visited < MAX_VISITED && lines < MAX_LINES) {
            val (node, depth) = stack.removeLast()
            visited++
            if (NodeTools.safe { node.isVisibleToUser } != true) continue
            val editable = NodeTools.safe { node.isEditable } == true
            val text = NodeTools.safe { node.text }
            val description = NodeTools.safe { node.contentDescription }
            val id = NodeTools.safe { node.viewIdResourceName }?.substringAfter(":id/")
            val scrollable = NodeTools.safe { node.isScrollable } == true
            val clickable = NodeTools.safe { node.isClickable } == true
            if (!text.isNullOrEmpty() || !description.isNullOrEmpty() || id != null || scrollable || clickable) {
                NodeTools.safe { node.getBoundsInScreen(r) }
                out.append(depth).append(' ')
                out.append((NodeTools.safe { node.className }?.toString() ?: "?").substringAfterLast('.'))
                if (id != null) out.append('#').append(id)
                out.append(' ').append(r.left).append(',').append(r.top).append(',').append(r.right).append(',').append(r.bottom)
                val flags = StringBuilder()
                if (clickable) flags.append('C')
                if (scrollable) flags.append('S')
                if (editable) flags.append('E')
                if (NodeTools.safe { node.isEnabled } == false) flags.append('D')
                if (flags.isNotEmpty()) out.append(' ').append(flags)
                // What the user types is never recorded.
                if (editable) {
                    out.append(" \"(typed text not recorded)\"")
                } else {
                    if (!text.isNullOrEmpty()) out.append(' ').append(shorten(text))
                    if (!description.isNullOrEmpty()) out.append(" | ").append(shorten(description))
                }
                out.append('\n')
                lines++
            }
            val count = NodeTools.safe { node.childCount } ?: 0
            for (i in count - 1 downTo 0) {
                NodeTools.safe { node.getChild(i) }?.let { stack.addLast(it to depth + 1) }
            }
        }
        if (stack.isNotEmpty()) out.append("(more parts not listed)\n")
        return out.toString()
    }

    private fun shorten(value: CharSequence): String {
        val flat = value.toString().replace('\n', '⏎')
        return if (flat.length <= MAX_TEXT) "\"$flat\"" else "\"${flat.take(MAX_TEXT)}…\"(${flat.length})"
    }
}
