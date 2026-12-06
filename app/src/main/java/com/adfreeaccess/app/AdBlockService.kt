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
        /** A full-screen video in a list of such videos (Reels, Shorts, TikTok): flick to the next one. */
        PAGER,
        /** A full-screen story, or an ad card outside a list: swipe to the next one. */
        STORY,
        /** An ad card in a video app, outside any list: keep it covered. */
        CARD,
        /** A full-screen short video ad outside any list: flick up to the next video. */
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

    /** A touch of our own that is on its way to the app under the boxes. */
    private class OwnTouch(val x: Float, val y: Float, val duration: Long, val gesture: () -> Unit) {
        var repeats = 0
    }

    /** A video ad that is playing right now. */
    private class VideoAd(startedAt: Long) {
        var lastSeenAt = startedAt
        var area = Rect()
        var lastPressAt = 0L
        var presses = 0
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
    /** Last time the user scrolled or the app showed a new screen: read the screen quickly then. */
    @Volatile private var lastUrgentEventAt = 0L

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
    /** Looks at the screen in a row that found no ad. Reading slows down while nothing happens. */
    private var quietScans = 0
    private var lastPagerKey: Any? = null
    private var pagerTries = 0
    private val greetedAt = HashMap<String, Long>()
    private var ownTouch: OwnTouch? = null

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
        ServiceState.running = true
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
        val type = event.eventType
        if (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED || type == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
            lastUrgentEventAt = SystemClock.uptimeMillis()
        }
        if (type == AccessibilityEvent.TYPE_VIEW_SCROLLED) {
            val now = SystemClock.uptimeMillis()
            lastScrollAt = now
            lastUrgentEventAt = now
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
        ServiceState.running = false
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
        val now = SystemClock.uptimeMillis()
        val urgent = now - lastUrgentEventAt < URGENT_WINDOW_MS || quietScans < QUIET_AFTER
        val interval = when {
            overlaysVisible || videoAd != null -> COVER_INTERVAL_MS
            // Nothing but a playing video or a ticking clock: look less often, to save battery.
            !urgent -> QUIET_INTERVAL_MS
            config?.mode == Mode.COVER -> COVER_INTERVAL_MS
            else -> SKIP_INTERVAL_MS
        }
        scanWithin((lastScanAt + interval - now).coerceAtLeast(MIN_DELAY_MS))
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
        val isDemo = pkg == packageName && DEMO_IDS.any { id ->
            NodeTools.safe { root.findAccessibilityNodeInfosByViewId(id) }?.isNotEmpty() == true
        }
        if (pkg == null || (!isDemo && pkg !in cfg.enabledPackages)) {
            reset()
            return
        }
        val screen = NodeTools.bounds(root)
        if (screen.isEmpty) return
        lastScreen = screen
        if (!isDemo) greet(pkg, now)

        val videoApp = isDemo || pkg in SupportedApps.VIDEO_AD_PACKAGES
        val allowWeak = isDemo || pkg in SupportedApps.WEAK_LABEL_PACKAGES
        val scan = NodeTools.scan(root, matcher, allowWeak, videoApp)

        if (videoApp && cfg.closePremiumPopups && closePremiumPopup(scan, now)) return

        var labels: List<AccessibilityNodeInfo> = scan.labels
        var player: AdRegion? = null
        if (videoApp) {
            // A label over a video ("Sponsored" in the player) means a video ad, not a feed post.
            val (inPlayer, others) = labels.partition { NodeTools.inPlayer(it, screen) }
            // An ad sign on a short video (Shorts) marks that whole video; it is passed, not waited for.
            val (onShorts, playerSigns) = scan.adMarkers.partition { NodeTools.videoPlace(it) == VideoPlace.SHORTS }
            val area = handleVideoAd(cfg, scan, playerSigns + inPlayer, screen, now)
            labels = (if (area == null) others else others.filter { !NodeTools.centerIn(it, area) }) + onShorts
            if (area != null && cfg.hideVideoAds) {
                player = AdRegion(Kind.PLAYER, null, false, Rect(screen), null, area, emptyList(), false)
            }
        }

        val shiftAtRead = contentShift
        val found = analyze(labels, scan.scrollables, screen, videoApp)
        counted.retainAll(found.flatMap { it.headerKeys }.toSet())
        val regions = if (player != null) found + player else found
        quietScans = if (regions.isEmpty()) quietScans + 1 else 0
        if (Diagnostics.isRecording) {
            Diagnostics.capture(
                root, pkg, screen,
                "${scan.labels.size} ${scan.adMarkers.size} ${scan.skipButton != null} ${regions.joinToString { it.kind.name }}",
                "labels=${scan.labels.size} adSigns=${scan.adMarkers.size} skipButton=${scan.skipButton != null} " +
                    "plainSkips=${scan.plainSkips.size} parts=${scan.visited} videoAd=${videoAd != null} " +
                    "removed=[${regions.joinToString { "${it.kind}${if (it.wantsSkip) "*" else ""} ${it.area.toShortString()}" }}]",
                now
            )
        }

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
    private fun analyze(
        labels: List<AccessibilityNodeInfo>,
        scrollables: List<AccessibilityNodeInfo>,
        screen: Rect,
        videoApp: Boolean
    ): List<AdRegion> {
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
            // Full-screen videos, one per page: each page says for itself whether it is an ad.
            val pager = !horizontal && NodeTools.isPager(container, children.map { it.second }, viewport, screen)
            val memory = if (!pager && previous != null && previous.container == container) previous.memory else null
            val groups = FeedPlanner.groupAds(rows, vs, ve, memory, horizontal)
            if (groups.isEmpty()) continue

            if (newTracked == null && !pager) {
                val mem = FeedPlanner.remember(groups, memory)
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
                    kind = if (pager) Kind.PAGER else Kind.LIST,
                    container = container,
                    horizontal = horizontal,
                    viewport = viewport,
                    group = group,
                    area = area,
                    headerKeys = group.headerKeys,
                    wantsSkip = if (pager) {
                        // The ad is the video on screen (not one that is only sliding in or out).
                        FeedPlanner.visibleSize(group, vs, ve) >= (ve - vs) * 0.5f
                    } else {
                        FeedPlanner.shouldSkip(group, vs, ve, horizontal)
                    }
                )
            }
        }
        tracked = newTracked

        var fullScreenAdded = false
        // A label drawn over full-screen videos, not inside one: the video on screen is the ad.
        val pagerUnder = if (loose.isEmpty() || out.any { it.kind == Kind.PAGER }) null else NodeTools.findPager(scrollables, screen)
        for (label in loose) {
            val kind: Kind
            val area: Rect
            val topOfScreen = NodeTools.bounds(label).top < screen.top + screen.height() * 0.25f
            if (pagerUnder != null && !fullScreenAdded && NodeTools.videoPlace(label) != VideoPlace.PLAYER &&
                (videoApp || !topOfScreen)
            ) {
                val viewport = NodeTools.bounds(pagerUnder)
                if (viewport.isEmpty) continue
                fullScreenAdded = true
                out += AdRegion(Kind.PAGER, pagerUnder, false, viewport, null, Rect(viewport), listOf(label), true)
                continue
            }
            if (NodeTools.videoPlace(label) == VideoPlace.SHORTS) {
                // A Shorts or Reels ad fills the screen; flick to the next video.
                kind = Kind.SHORTS
                area = Rect(screen)
            } else if (videoApp) {
                // YouTube: never swipe sideways.
                kind = Kind.CARD
                area = NodeTools.cardAround(label, screen)
            } else {
                // A label near the top of a full-screen viewer (stories) means the whole screen is the ad.
                kind = Kind.STORY
                area = if (topOfScreen) Rect(screen) else NodeTools.cardAround(label, screen)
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
        val marker = markers.firstOrNull()
            ?: scan.skipButton?.takeIf { NodeTools.videoPlace(it) != VideoPlace.SHORTS }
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
            // If the first way of pressing did not end the ad, the other way is tried next time.
            if (button != null && pressButton(button, now, preferTouch = ad.presses % 2 == 1)) {
                manualVideoSkip = false
                ad.lastPressAt = now
                ad.presses++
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

    /**
     * Presses a button: by asking the app to press it, or ([preferTouch]) with a tap on the screen.
     * Whichever way is not possible, the other one is used.
     */
    private fun pressButton(button: AccessibilityNodeInfo, now: Long, preferTouch: Boolean): Boolean {
        val r = NodeTools.bounds(button)
        val canTouch = !r.isEmpty && !touchExplorationOn()
        if (!(preferTouch && canTouch)) {
            val clickable = NodeTools.clickableSelfOrParent(button, lastScreen)
            if (clickable != null &&
                NodeTools.safe { clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK) } == true
            ) {
                return true
            }
        }
        if (!canTouch) return false
        letTouchesThrough(now, GestureHelper.TAP_MS)
        touchThroughBoxes(r.exactCenterX(), r.exactCenterY(), GestureHelper.TAP_MS) {
            gestures.tap(r.exactCenterX(), r.exactCenterY()) { }
        }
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
            // An ad known only from a label outside any list: never swipe again right away.
            if (region.group == null && now - lastLooseSwipeAt < LOOSE_COOLDOWN_MS) return false
        }

        val duration = performMove(region, automatic)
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

    /**
     * Sends a touch of our own, starting at ([x], [y]) and lasting [duration] ms, to the app under
     * the boxes. The boxes are told to let touches through first, and the short wait for Android
     * to apply that only starts once they have been told, so a busy phone does not make the
     * touch land on a box. If it lands on one anyway, [onCoverBlockedTouch] sends it again.
     */
    private fun touchThroughBoxes(x: Float, y: Float, duration: Long, gesture: () -> Unit) {
        val touch = OwnTouch(x, y, duration, gesture)
        ownTouch = touch
        main.post {
            overlay.setTouchable(false)
            worker.postDelayed({ startOwnTouch(touch) }, LET_THROUGH_MS)
        }
    }

    private fun startOwnTouch(touch: OwnTouch) {
        if (ownTouch !== touch || config == null) return
        // The touch starts now: nothing else moves until it is over and the screen has settled.
        busyUntil = maxOf(busyUntil, SystemClock.uptimeMillis() + touch.duration + SETTLE_MS)
        touch.gesture()
    }

    /** Scrolls or swipes. Returns how long it takes in ms, or -1 if it was not possible. */
    private fun performMove(region: AdRegion, automatic: Boolean): Long {
        val container = region.container
        val viewport = region.viewport
        val touchExploration = touchExplorationOn()

        when (region.kind) {
            Kind.PLAYER, Kind.CARD -> return -1
            Kind.SHORTS -> {
                if (touchExploration) return -1
                lastLooseSwipeAt = SystemClock.uptimeMillis()
                flickToNext(viewport, null)
                return GestureHelper.FLICK_MS
            }
            Kind.PAGER -> {
                if (container == null) return -1
                if (region.group == null) lastLooseSwipeAt = SystemClock.uptimeMillis()
                // Same video again: the last try did not move it, so try the other way this time.
                val key = region.headerKeys.firstOrNull()
                pagerTries = if (key != null && key == lastPagerKey) pagerTries + 1 else 0
                lastPagerKey = key
                if (touchExploration || pagerTries % 2 == 1) {
                    val moved = NodeTools.safe { container.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) } == true
                    if (moved || touchExploration) return if (moved) ACTION_MS else -1
                }
                flickToNext(viewport, container)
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
                val fromX = viewport.left + viewport.width() * 0.82f
                val y = viewport.top + viewport.height() * 0.5f
                touchThroughBoxes(fromX, y, GestureHelper.SWIPE_MS) {
                    gestures.swipeLeft(fromX, viewport.left + viewport.width() * 0.18f, y) { }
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
            val fromX = viewport.left + viewport.width() * 0.8f
            val y = viewport.exactCenterY()
            touchThroughBoxes(fromX, y, GestureHelper.SWIPE_MS) {
                gestures.swipeLeft(fromX, viewport.left + viewport.width() * 0.2f, y) { result ->
                    if (result == GestureHelper.Result.REJECTED) scrollForward(container)
                }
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
        val duration = GestureHelper.dragDuration(travel, density)
        touchThroughBoxes(x, bottomSafe, duration) {
            gestures.dragVertical(x, bottomSafe, bottomSafe - travel) { result ->
                // REJECTED: gestures are not possible here, use the scroll action instead.
                // CANCELLED: the user touched the screen; leave the list where they put it.
                if (result == GestureHelper.Result.REJECTED) scrollForward(container)
            }
        }
        return duration
    }

    /** A quick flick up over the middle of [viewport], the way people move to the next short video. */
    private fun flickToNext(viewport: Rect, container: AccessibilityNodeInfo?) {
        val x = viewport.exactCenterX()
        val fromY = viewport.top + viewport.height() * 0.72f
        touchThroughBoxes(x, fromY, GestureHelper.FLICK_MS) {
            gestures.flickUp(x, fromY, viewport.top + viewport.height() * 0.22f) { result ->
                if (result == GestureHelper.Result.REJECTED && container != null) scrollForward(container)
            }
        }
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
                clip = if (region.container != null) Rect(region.viewport) else Rect(lastScreen),
                followsScroll = region.container != null && !region.horizontal,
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

    /** Once in a while, when a chosen app is opened: a short sign that ad removal is working there. */
    private fun greet(pkg: String, now: Long) {
        val last = greetedAt[pkg]
        if (last != null && now - last < GREET_GAP_MS) {
            greetedAt[pkg] = now
            return
        }
        greetedAt[pkg] = now
        feedback(R.string.toast_working, vibrate = false)
    }

    private fun reset() {
        tracked = null
        quietScans = 0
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

    /**
     * A box was touched at ([x], [y]) while it should have let touches through. If that is where
     * our own touch started, Android had not opened the box yet: send the touch again.
     */
    override fun onCoverBlockedTouch(x: Float, y: Float) {
        worker.post {
            val touch = ownTouch ?: return@post
            if (abs(x - touch.x) > OWN_TOUCH_SLOP_PX || abs(y - touch.y) > OWN_TOUCH_SLOP_PX) return@post
            if (touch.repeats >= MAX_TOUCH_REPEATS) return@post
            touch.repeats++
            Log.i(TAG, "own touch landed on a box; sending it again")
            busyUntil = maxOf(busyUntil, SystemClock.uptimeMillis() + LET_THROUGH_MS + touch.duration + SETTLE_MS)
            worker.postDelayed({ startOwnTouch(touch) }, LET_THROUGH_MS)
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
        val DEMO_IDS = listOf("com.adfreeaccess.app:id/demo_list", "com.adfreeaccess.app:id/demo_reels_pager")
        const val SKIP_INTERVAL_MS = 100L
        const val COVER_INTERVAL_MS = 70L
        /** How often the screen is read while nothing but a video or a clock changes. */
        const val QUIET_INTERVAL_MS = 250L
        const val URGENT_WINDOW_MS = 600L
        const val QUIET_AFTER = 3
        /** The "working here" sign is shown again after the app was not used for this long. */
        const val GREET_GAP_MS = 20 * 60_000L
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
        const val LET_THROUGH_MS = 100L
        const val OWN_TOUCH_SLOP_PX = 4f
        const val MAX_TOUCH_REPEATS = 2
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
