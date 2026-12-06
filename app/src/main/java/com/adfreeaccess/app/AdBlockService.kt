package com.adfreeaccess.app

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Toast
import com.adfreeaccess.app.core.AdGroup
import com.adfreeaccess.app.core.AdMemory
import com.adfreeaccess.app.core.AdTextMatcher
import com.adfreeaccess.app.core.FeedPlanner
import com.adfreeaccess.app.core.Mode
import com.adfreeaccess.app.core.Row
import kotlin.math.max
import kotlin.math.min

/**
 * The heart of the app. Android lets this service read the screen of the chosen social media
 * apps. Whenever the screen changes it looks for ad labels such as "Sponsored", then either
 * scrolls past the ad or covers it with a grey box.
 *
 * Reading the screen happens on a background thread so the phone stays smooth; drawing the
 * grey boxes and showing messages happens on the main thread.
 */
class AdBlockService : AccessibilityService(),
    SharedPreferences.OnSharedPreferenceChangeListener,
    AdCoverOverlay.Listener {

    /** One ad found on screen. */
    private class AdRegion(
        val container: AccessibilityNodeInfo?,
        val horizontal: Boolean,
        val viewport: Rect,
        val group: AdGroup?,
        val cover: Rect,
        val headerKeys: List<Any>,
        val wantsSkip: Boolean,
        val closeInsteadOfSkip: Boolean
    )

    /** An ad we are following while it scrolls, even after its label has left the screen. */
    private class Tracked(
        val container: AccessibilityNodeInfo,
        val memory: AdMemory,
        var headlessSkips: Int
    )

    private val main = Handler(Looper.getMainLooper())
    private var workerThread: HandlerThread? = null
    private lateinit var worker: Handler
    private lateinit var prefs: Prefs
    private lateinit var stats: Stats
    private lateinit var overlay: AdCoverOverlay
    private lateinit var gestures: GestureHelper

    @Volatile private var config: Config? = null
    @Volatile private var matcher = AdTextMatcher()
    @Volatile private var lastBackwardScrollAt = 0L
    @Volatile private var lastScrollAt = 0L

    // ---- State below is only touched on the worker thread ----
    private var scanQueued = false
    private var lastScanAt = 0L
    private var busyUntil = 0L
    private var pausedUntil = 0L
    private var lastLooseSwipeAt = 0L
    private val actionTimes = ArrayDeque<Long>()
    private var tracked: Tracked? = null
    private val counted = HashSet<Any>()
    private var coverRegions: List<AdRegion> = emptyList()
    private var overlaysVisible = false
    private var lastScreen = Rect()

    // ---- Main thread only ----
    private var lastToastAt = 0L

    private val scanRunnable = Runnable { runScan() }
    private val requestScanRunnable = Runnable { requestScan() }
    private val watchdogRunnable = Runnable { if (overlaysVisible) requestScan() }

    override fun onServiceConnected() {
        super.onServiceConnected()
        prefs = Prefs(this)
        stats = Stats(this)
        val thread = HandlerThread("ad-scanner").also { it.start() }
        workerThread = thread
        worker = Handler(thread.looper)
        overlay = AdCoverOverlay(this, this)
        gestures = GestureHelper(this, worker)
        prefs.sp.registerOnSharedPreferenceChangeListener(this)
        reloadConfig()
        Log.i(TAG, "service connected")
    }

    override fun onSharedPreferenceChanged(sharedPreferences: SharedPreferences?, key: String?) {
        reloadConfig()
    }

    private fun reloadConfig() {
        val cfg = prefs.snapshot()
        config = cfg
        matcher = AdTextMatcher(cfg.includePaidPartnership, cfg.customWords)
        NodeTools.safe {
            val info = serviceInfo
            if (info != null) {
                // Only listen to the apps the user picked (plus our own practice feed).
                val packages = if (cfg.enabled) cfg.enabledPackages + packageName else setOf(packageName)
                info.packageNames = packages.toTypedArray()
                serviceInfo = info
            }
        }
        worker.post {
            reset()
            if (cfg.enabled) requestScan()
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val cfg = config ?: return
        if (event == null) return
        val pkg = event.packageName?.toString() ?: return
        // Our own package only matters for the practice feed; runScan() checks for it.
        if (pkg != packageName && pkg !in cfg.enabledPackages) return
        if (event.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED) {
            val now = SystemClock.uptimeMillis()
            lastScrollAt = now
            // -1 means "unknown", so only a clear upward move counts.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && event.scrollDeltaY < -BACKWARD_MIN_DELTA) {
                // The user is going back up. Do not push them down again; cover ads instead.
                lastBackwardScrollAt = now
            }
        }
        if (!cfg.enabled) return
        worker.post(requestScanRunnable)
    }

    override fun onInterrupt() {
        main.post { overlay.hideAll() }
    }

    override fun onUnbind(intent: Intent?): Boolean {
        shutDown()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        shutDown()
        super.onDestroy()
    }

    private fun shutDown() {
        if (config == null) return
        config = null
        prefs.sp.unregisterOnSharedPreferenceChangeListener(this)
        overlay.hideAll()
        workerThread?.quitSafely()
        workerThread = null
        Log.i(TAG, "service stopped")
    }

    // ------------------------------------------------------------------------------------
    // Worker thread
    // ------------------------------------------------------------------------------------

    private fun requestScan() {
        if (scanQueued) return
        scanQueued = true
        val interval = if (overlaysVisible || config?.mode == Mode.COVER) COVER_INTERVAL_MS else SKIP_INTERVAL_MS
        val wait = (lastScanAt + interval - SystemClock.uptimeMillis()).coerceAtLeast(MIN_DELAY_MS)
        worker.postDelayed(scanRunnable, wait)
    }

    private fun scanAfter(delay: Long) {
        worker.removeCallbacks(scanRunnable)
        scanQueued = true
        worker.postDelayed(scanRunnable, delay)
    }

    private fun runScan() {
        scanQueued = false
        val now = SystemClock.uptimeMillis()
        lastScanAt = now
        val cfg = config ?: return
        if (!cfg.enabled) {
            reset()
            return
        }
        if (now < busyUntil) {
            scanAfter(busyUntil - now + 20)
            return
        }
        val root = NodeTools.safe { rootInActiveWindow }
        if (root == null) {
            hideOverlays()
            return
        }
        val pkg = NodeTools.safe { root.packageName }?.toString()
        val isDemo = pkg == packageName &&
            NodeTools.safe { root.findAccessibilityNodeInfosByViewId(DEMO_LIST_ID) }?.isNotEmpty() == true
        if (pkg == null || (!isDemo && pkg !in cfg.enabledPackages)) {
            reset()
            return
        }
        val screen = NodeTools.bounds(root)
        if (screen.isEmpty) return
        lastScreen = screen

        val allowWeak = isDemo || pkg in SupportedApps.WEAK_LABEL_PACKAGES
        val findSkipButton = cfg.autoSkipVideoAds && pkg in SupportedApps.VIDEO_AD_PACKAGES
        val scan = NodeTools.scan(root, matcher, allowWeak, findSkipButton)

        val skipButton = scan.skipButton
        if (skipButton != null && pressSkipButton(skipButton, now)) return

        val found = analyze(scan.labels, screen)
        counted.retainAll(found.flatMap { it.headerKeys }.toSet())
        if (found.isEmpty()) {
            hideOverlays()
            return
        }

        val skipAllowed = cfg.mode == Mode.SKIP && now >= pausedUntil &&
            now - lastBackwardScrollAt > BACKWARD_GRACE_MS
        if (skipAllowed) {
            val target = found.firstOrNull { it.wantsSkip }
            val stillMoving = SCROLL_IDLE_MS - (now - lastScrollAt)
            if (target != null && stillMoving > 0) {
                // Wait until the list stops moving (finger lifted, fling over) before skipping.
                hideOverlays()
                scanAfter(stillMoving + 10)
                return
            }
            if (target != null && skip(target, now, automatic = true)) return
            // Ads in a list are skipped once they move up; until then nothing is shown.
            // Ads outside a list (stories and similar) are covered.
            val loose = found.filter { it.container == null }
            if (loose.isEmpty()) hideOverlays() else showOverlays(loose)
            return
        }
        showOverlays(found)
    }

    /** Groups the found labels by the list they are in, and works out each ad's area. */
    private fun analyze(labels: List<AccessibilityNodeInfo>, screen: Rect): List<AdRegion> {
        val byContainer = LinkedHashMap<AccessibilityNodeInfo, MutableSet<AccessibilityNodeInfo>>()
        val loose = ArrayList<AccessibilityNodeInfo>()
        for (label in labels) {
            val (container, row) = NodeTools.findContainer(label, screen)
            if (container == null) loose += label else byContainer.getOrPut(container) { HashSet() }.add(row)
        }

        val previous = tracked
        if (previous != null && previous.container !in byContainer) {
            val alive = NodeTools.safe { previous.container.refresh() } == true &&
                NodeTools.safe { previous.container.isVisibleToUser } == true
            if (alive) byContainer[previous.container] = HashSet() else tracked = null
        }

        val out = ArrayList<AdRegion>()
        var newTracked: Tracked? = null
        for ((container, labelRows) in byContainer) {
            val viewport = NodeTools.bounds(container)
            if (viewport.isEmpty) continue
            val children = NodeTools.visibleChildren(container)
            val horizontal = NodeTools.isHorizontal(container, children.map { it.second })
            val rows = children.map { (node, r) ->
                Row(
                    key = node,
                    viewId = NodeTools.safe { node.viewIdResourceName },
                    start = if (horizontal) r.left else r.top,
                    end = if (horizontal) r.right else r.bottom,
                    hasAdLabel = node in labelRows
                )
            }
            val vs = if (horizontal) viewport.left else viewport.top
            val ve = if (horizontal) viewport.right else viewport.bottom
            val memory = if (previous != null && previous.container == container) previous.memory else null
            val groups = FeedPlanner.groupAds(rows, vs, ve, memory, horizontal)
            if (groups.isEmpty()) continue

            if (newTracked == null) {
                val mem = FeedPlanner.remember(groups)
                if (mem != null) {
                    val headless = groups.first().headerKeys.isEmpty()
                    val carried = if (headless && previous != null && previous.container == container) {
                        previous.headlessSkips
                    } else {
                        0
                    }
                    newTracked = Tracked(container, mem, carried)
                }
            }
            for (group in groups) {
                val cover = if (horizontal) {
                    Rect(max(group.start, vs), viewport.top, min(group.end, ve), viewport.bottom)
                } else {
                    Rect(viewport.left, max(group.start, vs), viewport.right, min(group.end, ve))
                }
                if (cover.isEmpty) continue
                out += AdRegion(
                    container = container,
                    horizontal = horizontal,
                    viewport = viewport,
                    group = group,
                    cover = cover,
                    headerKeys = group.headerKeys,
                    wantsSkip = FeedPlanner.shouldSkip(group, vs, ve, horizontal),
                    closeInsteadOfSkip = false
                )
            }
        }
        tracked = newTracked

        for (label in loose) {
            val labelRect = NodeTools.bounds(label)
            // A label near the top of a full-screen viewer (stories) means the whole screen is the ad.
            val fullScreen = labelRect.top < screen.top + screen.height() * 0.25f
            val cover = if (fullScreen) Rect(screen) else NodeTools.cardAround(label, screen)
            if (cover.isEmpty) continue
            out += AdRegion(
                container = null,
                horizontal = true,
                viewport = Rect(screen),
                group = null,
                cover = cover,
                headerKeys = listOf(label),
                wantsSkip = fullScreen,
                closeInsteadOfSkip = touchExplorationOn()
            )
        }
        return out
    }

    /** Moves past an ad. Returns false when nothing could be done (the ad is then covered). */
    private fun skip(region: AdRegion, now: Long, automatic: Boolean): Boolean {
        if (automatic) {
            while (actionTimes.isNotEmpty() && actionTimes.first() < now - LOOP_WINDOW_MS) actionTimes.removeFirst()
            if (actionTimes.size >= LOOP_MAX_ACTIONS) {
                // Something is not working as expected on this screen. Stop moving and cover instead.
                Log.i(TAG, "too many skips in a row; pausing automatic skipping")
                pausedUntil = now + LOOP_PAUSE_MS
                actionTimes.clear()
                return false
            }
            val group = region.group
            val track = tracked
            if (group != null && group.headerKeys.isEmpty()) {
                if (track != null) {
                    if (track.headlessSkips >= MAX_HEADLESS_SKIPS) {
                        tracked = null
                        return false
                    }
                    track.headlessSkips++
                }
            } else {
                track?.headlessSkips = 0
            }
            if (region.container == null && now - lastLooseSwipeAt < LOOSE_COOLDOWN_MS) return false
        }

        val delay = if (overlaysVisible) OVERLAY_REMOVE_DELAY_MS else 0L
        hideOverlays()
        val duration = performMove(region, delay, automatic)
        if (duration < 0) return false

        actionTimes.addLast(now)
        busyUntil = now + delay + duration + SETTLE_MS
        scanAfter(delay + duration + SETTLE_MS + 20)
        val newKeys = region.headerKeys.filter { it !in counted }
        if (newKeys.isNotEmpty()) {
            counted.addAll(newKeys)
            stats.recordAdRemoved()
            feedback(R.string.toast_ad_skipped)
        }
        Log.i(TAG, "skipped ad (automatic=$automatic, horizontal=${region.horizontal}, list=${region.container != null})")
        return true
    }

    /** Scrolls or swipes. Returns how long it takes in ms, or -1 if it was not possible. */
    private fun performMove(region: AdRegion, delay: Long, automatic: Boolean): Long {
        val container = region.container
        val viewport = region.viewport
        val touchExploration = touchExplorationOn()

        if (container == null) {
            if (touchExploration) {
                // With TalkBack on, swipes mean something else. Leave the full-screen ad instead.
                if (automatic) return -1
                performGlobalAction(GLOBAL_ACTION_BACK)
                return ACTION_MS
            }
            lastLooseSwipeAt = SystemClock.uptimeMillis()
            later(delay) {
                gestures.swipeLeft(
                    viewport.left + viewport.width() * 0.82f,
                    viewport.left + viewport.width() * 0.18f,
                    viewport.top + viewport.height() * 0.5f
                ) { }
            }
            return GestureHelper.SWIPE_MS
        }

        if (touchExploration) {
            // TalkBack users: use the same "scroll forward" action TalkBack itself uses.
            return if (NodeTools.safe { container.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) } == true) {
                ACTION_MS
            } else {
                -1
            }
        }

        if (region.horizontal) {
            later(delay) {
                gestures.swipeLeft(
                    viewport.left + viewport.width() * 0.8f,
                    viewport.left + viewport.width() * 0.2f,
                    viewport.exactCenterY()
                ) { result -> if (result == GestureHelper.Result.REJECTED) scrollForward(container) }
            }
            return GestureHelper.SWIPE_MS
        }

        val group = region.group ?: return -1
        val density = resources.displayMetrics.density
        val distance = FeedPlanner.skipDistance(group, viewport.top, viewport.bottom)
        val slop = ViewConfiguration.get(this).scaledTouchSlop.toFloat()
        val bottomSafe = min(viewport.bottom - 24 * density, lastScreen.bottom - 72 * density)
        val topSafe = viewport.top + 16 * density
        val travel = min(distance + slop, bottomSafe - topSafe)
        if (travel <= slop + 4) return -1
        val x = viewport.exactCenterX()
        later(delay) {
            gestures.dragVertical(x, bottomSafe, bottomSafe - travel) { result ->
                // REJECTED: gestures are not possible here, use the scroll action instead.
                // CANCELLED: the user touched the screen; leave the list where they put it.
                if (result == GestureHelper.Result.REJECTED) scrollForward(container)
            }
        }
        return GestureHelper.dragDuration(travel, density)
    }

    private fun scrollForward(container: AccessibilityNodeInfo) {
        NodeTools.safe { container.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) }
    }

    /** Presses the "Skip ad" button of a video ad. */
    private fun pressSkipButton(button: AccessibilityNodeInfo, now: Long): Boolean {
        val clickable = NodeTools.clickableSelfOrParent(button)
        val pressed = if (clickable != null) {
            NodeTools.safe { clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK) } == true
        } else {
            val r = NodeTools.bounds(button)
            if (r.isEmpty || touchExplorationOn()) {
                false
            } else {
                hideOverlays()
                gestures.tap(r.exactCenterX(), r.exactCenterY()) { }
                true
            }
        }
        if (!pressed) return false
        busyUntil = now + VIDEO_SKIP_PAUSE_MS
        scanAfter(VIDEO_SKIP_PAUSE_MS + 50)
        val key: Any = clickable ?: button
        if (counted.add(key)) {
            stats.recordAdRemoved()
            feedback(R.string.toast_video_ad_skipped)
        }
        Log.i(TAG, "pressed skip button of a video ad")
        return true
    }

    private fun showOverlays(list: List<AdRegion>) {
        for (region in list) {
            val newKeys = region.headerKeys.filter { it !in counted }
            if (newKeys.isNotEmpty()) {
                counted.addAll(newKeys)
                stats.recordAdRemoved()
            }
        }
        coverRegions = list
        overlaysVisible = true
        val specs = list.map { CoverSpec(Rect(it.cover), it.closeInsteadOfSkip) }
        main.post { if (config != null) overlay.show(specs) }
        // Keep checking while boxes are shown, so they go away when the user leaves the app.
        worker.removeCallbacks(watchdogRunnable)
        worker.postDelayed(watchdogRunnable, WATCHDOG_MS)
    }

    private fun hideOverlays() {
        if (!overlaysVisible) return
        overlaysVisible = false
        coverRegions = emptyList()
        main.post { overlay.hideAll() }
    }

    private fun reset() {
        tracked = null
        counted.clear()
        hideOverlays()
    }

    private fun later(delay: Long, block: () -> Unit) {
        if (delay <= 0) block() else worker.postDelayed(block, delay)
    }

    private fun touchExplorationOn(): Boolean =
        getSystemService(AccessibilityManager::class.java)?.isTouchExplorationEnabled == true

    // ------------------------------------------------------------------------------------
    // Grey box callbacks (main thread)
    // ------------------------------------------------------------------------------------

    override fun onCoverTapped(index: Int) {
        worker.post {
            val region = coverRegions.getOrNull(index) ?: return@post
            skip(region, SystemClock.uptimeMillis(), automatic = false)
        }
    }

    override fun onCoverSwipedDown(index: Int) {
        lastBackwardScrollAt = SystemClock.uptimeMillis()
        worker.post {
            val container = coverRegions.getOrNull(index)?.container ?: return@post
            hideOverlays()
            later(OVERLAY_REMOVE_DELAY_MS) {
                NodeTools.safe { container.performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) }
                requestScan()
            }
        }
    }

    // ------------------------------------------------------------------------------------
    // Feedback
    // ------------------------------------------------------------------------------------

    private fun feedback(message: Int) {
        val cfg = config ?: return
        main.post {
            val now = SystemClock.uptimeMillis()
            if (cfg.announce && now - lastToastAt > TOAST_GAP_MS) {
                lastToastAt = now
                Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
            }
            if (cfg.vibrate) vibrate()
        }
    }

    private fun vibrate() {
        val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            getSystemService(Vibrator::class.java)
        }
        NodeTools.safe { vibrator?.vibrate(VibrationEffect.createOneShot(40, VibrationEffect.DEFAULT_AMPLITUDE)) }
    }

    private companion object {
        const val TAG = "AdFreeAccess"
        const val DEMO_LIST_ID = "com.adfreeaccess.app:id/demo_list"
        const val SKIP_INTERVAL_MS = 140L
        const val COVER_INTERVAL_MS = 70L
        const val MIN_DELAY_MS = 16L
        const val BACKWARD_GRACE_MS = 2000L
        const val BACKWARD_MIN_DELTA = 8
        const val SCROLL_IDLE_MS = 220L
        const val LOOP_WINDOW_MS = 8000L
        const val LOOP_MAX_ACTIONS = 6
        const val LOOP_PAUSE_MS = 15000L
        const val MAX_HEADLESS_SKIPS = 3
        const val LOOSE_COOLDOWN_MS = 2500L
        const val OVERLAY_REMOVE_DELAY_MS = 80L
        const val SETTLE_MS = 350L
        const val ACTION_MS = 450L
        const val VIDEO_SKIP_PAUSE_MS = 1500L
        const val WATCHDOG_MS = 400L
        const val TOAST_GAP_MS = 2500L
    }
}
