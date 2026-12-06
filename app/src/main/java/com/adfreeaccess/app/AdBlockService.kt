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
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.Toast
import com.adfreeaccess.app.core.AdGroup
import com.adfreeaccess.app.core.AdMemory
import com.adfreeaccess.app.core.AdTextMatcher
import com.adfreeaccess.app.core.FeedPlanner
import com.adfreeaccess.app.core.Mode
import com.adfreeaccess.app.core.Row
import kotlin.math.abs
import kotlin.math.min

/**
 * The heart of the app. Android lets this service read the screen of the chosen social media
 * apps. Whenever the screen changes it looks for ads and removes them at once, without asking:
 *
 * * posts labelled "Sponsored" or "Ad" are covered by a grey box straight away, then (in skip
 *   mode) the feed is scrolled past them;
 * * video ads in YouTube are hidden, their sound is turned off, and "Skip ad" is pressed the
 *   moment it appears;
 * * YouTube Premium pop-ups are closed.
 *
 * Reading the screen happens on a background thread so the phone stays smooth; drawing the
 * grey boxes and showing messages happens on the main thread.
 */
class AdBlockService : AccessibilityService(),
    SharedPreferences.OnSharedPreferenceChangeListener,
    AdCoverOverlay.Listener {

    /** What kind of ad a box covers. This decides how the ad is removed. */
    private enum class Kind {
        /** A post in a scrolling feed: scroll past it. */
        LIST,
        /** A full-screen story, or an ad card outside a list: swipe to the next one. */
        STORY,
        /** An ad card in a video app, outside any list: keep it covered. */
        CARD,
        /** A full-screen Shorts video ad: flick up to the next video. */
        SHORTS,
        /** A video ad playing in a player: press "Skip ad", hide it, turn its sound off. */
        PLAYER
    }

    /** One ad found on screen. */
    private class AdRegion(
        val kind: Kind,
        val container: AccessibilityNodeInfo?,
        val horizontal: Boolean,
        val viewport: Rect,
        val group: AdGroup?,
        /** The whole ad, in screen coordinates. May reach outside the list. */
        val area: Rect,
        val headerKeys: List<Any>,
        val wantsSkip: Boolean
    )

    /** An ad we are following while it scrolls, even after its label has left the screen. */
    private class Tracked(
        val container: AccessibilityNodeInfo,
        val memory: AdMemory,
        var headlessSkips: Int
    )

    /** A video ad that is playing right now. */
    private class VideoAd(startedAt: Long) {
        var lastSeenAt = startedAt
        var area = Rect()
        var lastPressAt = 0L
        var announced = false
    }

    private val main = Handler(Looper.getMainLooper())
    private var workerThread: HandlerThread? = null
    private lateinit var worker: Handler
    private lateinit var prefs: Prefs
    private lateinit var stats: Stats
    private lateinit var muter: AdMuter
    private lateinit var overlay: AdCoverOverlay
    private lateinit var gestures: GestureHelper

    @Volatile private var config: Config? = null
    @Volatile private var matcher = AdTextMatcher()
    @Volatile private var lastBackwardScrollAt = 0L
    @Volatile private var lastScrollAt = 0L
    /** Sum of all vertical scroll steps Android reported (main thread writes it). */
    @Volatile private var contentShift = 0
    @Volatile private var manualVideoSkip = false

    // ---- State below is only touched on the worker thread ----
    private var scanQueued = false
    private var queuedFor = 0L
    private var lastScanAt = 0L
    private var busyUntil = 0L
    private var pausedUntil = 0L
    private var lastLooseSwipeAt = 0L
    private var lastPopupCloseAt = 0L
    private val actionTimes = ArrayDeque<Long>()
    private var tracked: Tracked? = null
    private val counted = HashSet<Any>()
    private var coverRegions: List<AdRegion> = emptyList()
    private var overlaysVisible = false
    private var lastScreen = Rect()
    private var videoAd: VideoAd? = null

    // ---- Main thread only ----
    private var lastToastAt = 0L

    private val scanRunnable = Runnable { runScan() }
    private val requestScanRunnable = Runnable { requestScan() }
    private val watchdogRunnable = Runnable { if (overlaysVisible) requestScan() }

    override fun onServiceConnected() {
        super.onServiceConnected()
        prefs = Prefs(this)
        stats = Stats(this)
        muter = AdMuter(this)
        // If the app was stopped in the middle of a video ad, give the sound back.
        muter.restore()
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
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                // -1 means "unknown", so only a clear upward move counts.
                val dy = event.scrollDeltaY
                if (dy < -BACKWARD_MIN_DELTA) {
                    // The user is going back up. Do not push them down again; cover ads instead.
                    lastBackwardScrollAt = now
                }
                // Move the grey boxes with the feed right away. The next full look at the
                // screen corrects any small error.
                if (dy != 0 && dy != -1 && abs(dy) < MAX_SCROLL_STEP_PX) {
                    contentShift -= dy
                    overlay.moveBy(-dy)
                }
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
        muter.restore()
        worker.post { endVideoAd() }
        workerThread?.quitSafely()
        workerThread = null
        Log.i(TAG, "service stopped")
    }

    // ------------------------------------------------------------------------------------
    // Worker thread
    // ------------------------------------------------------------------------------------

    private fun requestScan() {
        val fast = overlaysVisible || videoAd != null || config?.mode == Mode.COVER
        val interval = if (fast) COVER_INTERVAL_MS else SKIP_INTERVAL_MS
        scanWithin((lastScanAt + interval - SystemClock.uptimeMillis()).coerceAtLeast(MIN_DELAY_MS))
    }

    /** Makes sure the screen is read again within [delay] ms. An earlier planned look is kept. */
    private fun scanWithin(delay: Long) {
        val at = SystemClock.uptimeMillis() + delay.coerceAtLeast(0)
        if (scanQueued && queuedFor <= at) return
        worker.removeCallbacks(scanRunnable)
        scanQueued = true
        queuedFor = at
        worker.postAtTime(scanRunnable, at)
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
        scanScreen(cfg, now)
        // Watch a playing video ad closely, so "Skip ad" is pressed the moment it appears.
        if (videoAd != null) scanWithin(VIDEO_POLL_MS)
        if (now < busyUntil) scanWithin(busyUntil - now + 20)
    }

    private fun scanScreen(cfg: Config, now: Long) {
        val root = appRoot()
        if (root == null) {
            endVideoAdIfGone(now)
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

        val videoApp = isDemo || pkg in SupportedApps.VIDEO_AD_PACKAGES
        val allowWeak = isDemo || pkg in SupportedApps.WEAK_LABEL_PACKAGES
        val scan = NodeTools.scan(root, matcher, allowWeak, videoApp)

        if (videoApp && cfg.closePremiumPopups && closePremiumPopup(scan, now)) return

        var labels: List<AccessibilityNodeInfo> = scan.labels
        var player: AdRegion? = null
        if (videoApp) {
            // A label over a video ("Sponsored" in the player) means a video ad, not a feed post.
            val (inPlayer, others) = labels.partition { NodeTools.videoPlace(it) == VideoPlace.PLAYER }
            val area = handleVideoAd(cfg, scan, scan.adMarkers + inPlayer, screen, now)
            labels = if (area == null) others else others.filter { !NodeTools.centerIn(it, area) }
            if (area != null && cfg.hideVideoAds) {
                player = AdRegion(Kind.PLAYER, null, false, Rect(screen), null, area, emptyList(), false)
            }
        }

        val shiftAtRead = contentShift
        val found = analyze(labels, screen, videoApp)
        counted.retainAll(found.flatMap { it.headerKeys }.toSet())
        val regions = if (player != null) found + player else found

        val skipAllowed = cfg.mode == Mode.SKIP && now >= busyUntil && now >= pausedUntil &&
            now - lastBackwardScrollAt > BACKWARD_GRACE_MS
        val target = if (skipAllowed) found.firstOrNull { it.wantsSkip } else null
        if (Log.isLoggable(TAG, Log.DEBUG) && regions.isNotEmpty()) {
            Log.d(
                TAG,
                "ads=${regions.joinToString { "${it.kind}${if (it.wantsSkip) "*" else ""}" }} " +
                    "busy=${busyUntil - now} paused=${pausedUntil - now} back=${now - lastBackwardScrollAt} " +
                    "moving=${SCROLL_IDLE_MS - (now - lastScrollAt)} video=${videoAd != null}"
            )
        }
        if (target != null) {
            val stillMoving = SCROLL_IDLE_MS - (now - lastScrollAt)
            if (stillMoving > 0) {
                // Wait until the list stops moving (finger lifted, fling over). The ad stays covered.
                display(regions, shiftAtRead, now)
                scanWithin(stillMoving + 10)
                return
            }
            skip(target, now, automatic = true)
        }
        display(regions, shiftAtRead, now)
    }

    /**
     * The window of the app the user is looking at. When the user touches one of our grey boxes,
     * Android may treat the box as the active window; the app's window behind it is used then.
     */
    private fun appRoot(): AccessibilityNodeInfo? {
        val active = NodeTools.safe { rootInActiveWindow }
        if (active != null && !isOurCover(active)) return active
        val all = NodeTools.safe { windows } ?: return null
        for (window in all) {
            if (window.type != AccessibilityWindowInfo.TYPE_APPLICATION) continue
            val root = NodeTools.safe { window.root } ?: continue
            if (!isOurCover(root)) return root
        }
        return null
    }

    private fun isOurCover(node: AccessibilityNodeInfo): Boolean =
        NodeTools.safe { node.viewIdResourceName } == "$packageName:id/ad_cover"

    /** Groups the found labels by the list they are in, and works out each ad's area. */
    private fun analyze(labels: List<AccessibilityNodeInfo>, screen: Rect, videoApp: Boolean): List<AdRegion> {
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
                val area = if (horizontal) {
                    Rect(group.start, viewport.top, group.end, viewport.bottom)
                } else {
                    Rect(viewport.left, group.start, viewport.right, group.end)
                }
                if (!Rect(area).intersect(viewport)) continue
                out += AdRegion(
                    kind = Kind.LIST,
                    container = container,
                    horizontal = horizontal,
                    viewport = viewport,
                    group = group,
                    area = area,
                    headerKeys = group.headerKeys,
                    wantsSkip = FeedPlanner.shouldSkip(group, vs, ve, horizontal)
                )
            }
        }
        tracked = newTracked

        var fullScreenAdded = false
        for (label in loose) {
            val kind: Kind
            val area: Rect
            if (videoApp) {
                // YouTube: never swipe sideways. A Shorts ad fills the screen; flick to the next video.
                if (NodeTools.videoPlace(label) == VideoPlace.SHORTS) {
                    kind = Kind.SHORTS
                    area = Rect(screen)
                } else {
                    kind = Kind.CARD
                    area = NodeTools.cardAround(label, screen)
                }
            } else {
                // A label near the top of a full-screen viewer (stories) means the whole screen is the ad.
                val fullScreen = NodeTools.bounds(label).top < screen.top + screen.height() * 0.25f
                kind = Kind.STORY
                area = if (fullScreen) Rect(screen) else NodeTools.cardAround(label, screen)
            }
            if (area.isEmpty) continue
            val fullScreen = area == screen
            if (fullScreen && fullScreenAdded) continue
            fullScreenAdded = fullScreenAdded || fullScreen
            out += AdRegion(
                kind = kind,
                container = null,
                horizontal = kind == Kind.STORY,
                viewport = Rect(screen),
                group = null,
                area = area,
                headerKeys = listOf(label),
                wantsSkip = fullScreen && kind != Kind.CARD
            )
        }
        return out
    }

    // ---- Video ads ----

    /**
     * Handles a video ad in a player: remembers where the player is, turns the sound off and
     * presses "Skip ad" as soon as it can. Returns the player's area while an ad plays.
     */
    private fun handleVideoAd(
        cfg: Config,
        scan: ScanResult,
        markers: List<AccessibilityNodeInfo>,
        screen: Rect,
        now: Long
    ): Rect? {
        val marker = markers.firstOrNull() ?: scan.skipButton
        if (marker == null) {
            endVideoAdIfGone(now)
            // Keep the box for a moment between two ads, so the ad never flashes up.
            return videoAd?.area
        }
        val area = NodeTools.playerArea(marker, screen)
        if (area.isEmpty) return null
        var ad = videoAd
        if (ad == null) {
            ad = VideoAd(now)
            videoAd = ad
            stats.recordAdRemoved()
            feedback(null, vibrate = true)
            Log.i(TAG, "video ad started")
        }
        ad.lastSeenAt = now
        ad.area = area
        if (cfg.hideVideoAds) muter.mute()

        val wantSkip = cfg.autoSkipVideoAds || manualVideoSkip
        if (wantSkip && now - ad.lastPressAt >= SKIP_REPRESS_MS) {
            val button = scan.skipButton
                ?: if (markers.isNotEmpty()) scan.plainSkips.firstOrNull { NodeTools.centerIn(it, area) } else null
            if (button != null && pressButton(button, now)) {
                manualVideoSkip = false
                ad.lastPressAt = now
                if (!ad.announced) {
                    ad.announced = true
                    feedback(R.string.toast_video_ad_skipped, vibrate = false)
                }
                Log.i(TAG, "pressed the skip button of a video ad")
            }
        }
        return area
    }

    private fun endVideoAdIfGone(now: Long) {
        val ad = videoAd ?: return
        if (now - ad.lastSeenAt >= VIDEO_AD_END_MS) endVideoAd()
    }

    private fun endVideoAd() {
        if (videoAd == null && !muter.mutedByUs) return
        videoAd = null
        manualVideoSkip = false
        muter.restore()
        Log.i(TAG, "video ad over")
    }

    /** Presses a button, preferably without touching the screen. */
    private fun pressButton(button: AccessibilityNodeInfo, now: Long): Boolean {
        val clickable = NodeTools.clickableSelfOrParent(button)
        if (clickable != null && NodeTools.safe { clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK) } == true) {
            return true
        }
        val r = NodeTools.bounds(button)
        if (r.isEmpty || touchExplorationOn()) return false
        letTouchesThrough(now, GestureHelper.TAP_MS)
        later(LET_THROUGH_MS) { gestures.tap(r.exactCenterX(), r.exactCenterY()) { } }
        return true
    }

    /** Closes a YouTube Premium pop-up with its own "No thanks" button. */
    private fun closePremiumPopup(scan: ScanResult, now: Long): Boolean {
        val button = scan.promoDismiss ?: return false
        if (!scan.premiumPromo || now - lastPopupCloseAt < POPUP_GAP_MS) return false
        val clickable = NodeTools.clickableSelfOrParent(button) ?: return false
        if (NodeTools.safe { clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK) } != true) return false
        lastPopupCloseAt = now
        feedback(R.string.toast_popup_closed, vibrate = false)
        Log.i(TAG, "closed a Premium pop-up")
        scanWithin(POPUP_SETTLE_MS)
        return true
    }

    // ---- Moving past ads ----

    /** Moves past an ad. Returns false when nothing could be done (the ad then stays covered). */
    private fun skip(region: AdRegion, now: Long, automatic: Boolean): Boolean {
        if (automatic) {
            while (actionTimes.isNotEmpty() && actionTimes.first() < now - LOOP_WINDOW_MS) actionTimes.removeFirst()
            if (actionTimes.size >= LOOP_MAX_ACTIONS) {
                // Something is not working as expected on this screen. Stop moving; the ads stay covered.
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

        val duration = performMove(region, LET_THROUGH_MS, automatic)
        if (duration < 0) return false
        letTouchesThrough(now, duration)

        actionTimes.addLast(now)
        busyUntil = now + LET_THROUGH_MS + duration + SETTLE_MS
        scanWithin(LET_THROUGH_MS + duration + SETTLE_MS + 20)
        countNew(region)
        feedback(R.string.toast_ad_skipped, vibrate = false)
        Log.i(TAG, "skipped ad (automatic=$automatic, kind=${region.kind}, horizontal=${region.horizontal})")
        return true
    }

    /**
     * The boxes stay on the ad while the app moves the screen, but let the app's own finger
     * through to the feed underneath for [duration] ms.
     */
    private fun letTouchesThrough(now: Long, duration: Long) {
        busyUntil = maxOf(busyUntil, now + LET_THROUGH_MS + duration + 100)
        if (overlaysVisible) main.post { overlay.setTouchable(false) }
    }

    /** Scrolls or swipes, after [delay] ms. Returns how long it takes in ms, or -1 if it was not possible. */
    private fun performMove(region: AdRegion, delay: Long, automatic: Boolean): Long {
        val container = region.container
        val viewport = region.viewport
        val touchExploration = touchExplorationOn()

        when (region.kind) {
            Kind.PLAYER, Kind.CARD -> return -1
            Kind.SHORTS -> {
                if (touchExploration) return -1
                lastLooseSwipeAt = SystemClock.uptimeMillis()
                later(delay) {
                    gestures.flickUp(
                        viewport.exactCenterX(),
                        viewport.top + viewport.height() * 0.72f,
                        viewport.top + viewport.height() * 0.22f
                    ) { }
                }
                return GestureHelper.FLICK_MS
            }
            Kind.STORY -> {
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
            Kind.LIST -> Unit
        }
        if (container == null) return -1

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

    // ---- Grey boxes ----

    private fun display(regions: List<AdRegion>, shiftAtRead: Int, now: Long) {
        if (regions.isEmpty()) {
            hideOverlays()
            return
        }
        for (region in regions) countNew(region)
        coverRegions = regions
        overlaysVisible = true
        val soundOff = videoAd != null && muter.isSoundOff
        val specs = regions.map { region ->
            CoverSpec(
                area = Rect(region.area),
                clip = if (region.kind == Kind.LIST) Rect(region.viewport) else Rect(lastScreen),
                followsScroll = region.kind == Kind.LIST && !region.horizontal,
                style = when {
                    region.kind != Kind.PLAYER -> CoverStyle.FEED
                    soundOff -> CoverStyle.VIDEO_MUTED
                    else -> CoverStyle.VIDEO
                }
            )
        }
        val touchable = now >= busyUntil
        main.post { if (config != null) overlay.show(specs, contentShift - shiftAtRead, touchable) }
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

    /** Counts an ad once, the first time it is seen. Returns true if it was new. */
    private fun countNew(region: AdRegion): Boolean {
        val newKeys = region.headerKeys.filter { it !in counted }
        if (newKeys.isEmpty()) return false
        counted.addAll(newKeys)
        stats.recordAdRemoved()
        feedback(null, vibrate = true)
        return true
    }

    private fun reset() {
        tracked = null
        counted.clear()
        hideOverlays()
        endVideoAd()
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
            if (region.kind == Kind.PLAYER) {
                // Press "Skip ad" now (also when automatic pressing is switched off).
                manualVideoSkip = true
                videoAd?.lastPressAt = 0L
                scanWithin(0)
                return@post
            }
            skip(region, SystemClock.uptimeMillis(), automatic = false)
        }
    }

    override fun onCoverSwipedDown(index: Int) {
        lastBackwardScrollAt = SystemClock.uptimeMillis()
        worker.post {
            val container = coverRegions.getOrNull(index)?.container ?: return@post
            hideOverlays()
            later(LET_THROUGH_MS) {
                NodeTools.safe { container.performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) }
                requestScan()
            }
        }
    }

    // ------------------------------------------------------------------------------------
    // Feedback
    // ------------------------------------------------------------------------------------

    /** A short message (read aloud by TalkBack) and/or a short vibration, as the user chose. */
    private fun feedback(message: Int?, vibrate: Boolean) {
        val cfg = config ?: return
        main.post {
            val now = SystemClock.uptimeMillis()
            if (message != null && cfg.announce && now - lastToastAt > TOAST_GAP_MS) {
                lastToastAt = now
                Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
            }
            if (vibrate && cfg.vibrate) vibrate()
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
        const val MAX_SCROLL_STEP_PX = 4000
        const val SCROLL_IDLE_MS = 220L
        const val LOOP_WINDOW_MS = 8000L
        const val LOOP_MAX_ACTIONS = 6
        const val LOOP_PAUSE_MS = 15000L
        const val MAX_HEADLESS_SKIPS = 3
        const val LOOSE_COOLDOWN_MS = 2500L
        /** Time for Android to let touches through the grey boxes before the app's own gesture. */
        const val LET_THROUGH_MS = 80L
        const val SETTLE_MS = 350L
        const val ACTION_MS = 450L
        /** How often the screen is read while a video ad plays. */
        const val VIDEO_POLL_MS = 250L
        /** "Skip ad" is pressed again after this long if the ad is still there. */
        const val SKIP_REPRESS_MS = 700L
        /** A video ad is over once its signs have been gone for this long. */
        const val VIDEO_AD_END_MS = 700L
        const val POPUP_GAP_MS = 2000L
        const val POPUP_SETTLE_MS = 400L
        const val WATCHDOG_MS = 400L
        const val TOAST_GAP_MS = 2500L
    }
}
