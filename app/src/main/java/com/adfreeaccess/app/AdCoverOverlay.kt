package com.adfreeaccess.app

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs

/** What a box says. */
internal enum class CoverStyle { FEED, VIDEO, VIDEO_MUTED }

/**
 * Where to put one grey box.
 *
 * [area] is the whole ad at the time the screen was read; it may reach outside the list.
 * The box is drawn over the part of [area] that is inside [clip]. When [followsScroll] is
 * set, the box moves with the list as soon as Android reports a scroll, before the next
 * full look at the screen.
 */
internal data class CoverSpec(
    val area: Rect,
    val clip: Rect,
    val followsScroll: Boolean,
    val style: CoverStyle
)

/**
 * Grey boxes drawn over ads. They use the accessibility overlay window type, which an
 * accessibility service may show without any extra permission. Main thread only.
 */
internal class AdCoverOverlay(
    private val service: AccessibilityService,
    private val listener: Listener
) {
    interface Listener {
        /** Tap, or swipe up: get rid of this ad. */
        fun onCoverTapped(index: Int)

        /** Swipe down: the user wants to go back up the feed. */
        fun onCoverSwipedDown(index: Int)

        /** A touch that began at this place reached a box that was meant to let touches through. */
        fun onCoverBlockedTouch(x: Float, y: Float)
    }

    private class Entry(val view: CoverView, var spec: CoverSpec, var offset: Int, var shown: Rect?)

    private val windowManager = service.getSystemService(WindowManager::class.java)
    private val entries = ArrayList<Entry>()
    private val density get() = service.resources.displayMetrics.density
    private var touchable = true

    val isShowing: Boolean get() = entries.isNotEmpty()

    /**
     * Shows exactly these boxes. [scrolledSince] is how far the lists moved (from scroll
     * events) after the screen was read, so the boxes start at the right place.
     */
    fun show(specs: List<CoverSpec>, scrolledSince: Int, touchable: Boolean) {
        val touchChanged = this.touchable != touchable
        this.touchable = touchable
        while (entries.size > specs.size) remove(entries.removeAt(entries.size - 1))
        for ((index, spec) in specs.withIndex()) {
            val offset = if (spec.followsScroll) scrolledSince else 0
            val existing = entries.getOrNull(index)
            if (existing == null) {
                val view = CoverView(service, index)
                view.bind(spec)
                val rect = visibleRect(spec, offset)
                try {
                    windowManager.addView(view, if (rect == null) parked() else params(rect, touchable))
                    view.visibility = if (rect == null) View.GONE else View.VISIBLE
                    entries += Entry(view, spec, offset, rect)
                } catch (e: RuntimeException) {
                    return
                }
            } else {
                if (existing.spec.style != spec.style) existing.view.bind(spec)
                existing.spec = spec
                existing.offset = offset
                place(existing, force = touchChanged)
            }
        }
    }

    /** Lets touches through the boxes (while the app moves the feed itself) or not. */
    fun setTouchable(value: Boolean) {
        if (touchable == value) return
        touchable = value
        for (entry in entries) place(entry, force = true)
    }

    /** The lists moved by [dy] pixels (negative: content moved up). */
    fun moveBy(dy: Int) {
        for (entry in entries) {
            if (!entry.spec.followsScroll) continue
            entry.offset += dy
            place(entry, force = false)
        }
    }

    fun hideAll() {
        entries.forEach(::remove)
        entries.clear()
    }

    private fun place(entry: Entry, force: Boolean) {
        val rect = visibleRect(entry.spec, entry.offset)
        if (!force && rect == entry.shown) return
        try {
            // A hidden box is parked as a tiny window that lets every touch through.
            windowManager.updateViewLayout(entry.view, if (rect == null) parked() else params(rect, touchable))
            entry.view.visibility = if (rect == null) View.GONE else View.VISIBLE
            entry.shown = rect
        } catch (e: RuntimeException) {
            // The window went away; it will be created again next time.
        }
    }

    private fun visibleRect(spec: CoverSpec, offset: Int): Rect? {
        val r = Rect(spec.area)
        r.offset(0, offset)
        return if (r.intersect(spec.clip) && r.height() >= MIN_SIZE_PX && r.width() >= MIN_SIZE_PX) r else null
    }

    private fun remove(entry: Entry) {
        try {
            windowManager.removeViewImmediate(entry.view)
        } catch (e: RuntimeException) {
            // Already gone.
        }
    }

    private fun parked() = params(Rect(0, 0, 1, 1), touchable = false)

    @SuppressLint("RtlHardcoded")
    private fun params(r: Rect, touchable: Boolean) = WindowManager.LayoutParams(
        r.width(), r.height(), r.left, r.top,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            // While the app moves the feed itself, the boxes let its finger through to the list.
            (if (touchable) 0 else WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE),
        PixelFormat.TRANSLUCENT
    ).apply {
        // Screen coordinates are always measured from the left, also in right-to-left languages.
        gravity = Gravity.LEFT or Gravity.TOP
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            fitInsetsTypes = 0
        }
        title = "AdFreeAccessCover"
    }

    private inner class CoverView(context: Context, private val index: Int) : FrameLayout(context) {
        private val title = TextView(context)
        private val detail = TextView(context)
        private var downX = 0f
        private var downY = 0f
        private var downWhileOpen = false

        init {
            id = R.id.ad_cover
            background = GradientDrawable().apply {
                // Square corners, so no part of the ad shows at the edges.
                setColor(0xFF202124.toInt())
                setStroke((2 * density).toInt(), 0xFF8E918F.toInt())
            }
            title.setTextColor(0xFFFFFFFF.toInt())
            title.typeface = Typeface.DEFAULT_BOLD
            title.gravity = Gravity.CENTER
            detail.setTextColor(0xFFE8EAED.toInt())
            detail.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            detail.gravity = Gravity.CENTER
            val column = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                addView(title)
                addView(detail)
            }
            addView(column, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER))
            isClickable = true
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            setOnClickListener { listener.onCoverTapped(index) }
        }

        fun bind(spec: CoverSpec) {
            val small = spec.area.height() < 96 * density
            title.text = service.getString(R.string.cover_title)
            title.setTextSize(TypedValue.COMPLEX_UNIT_SP, if (small) 16f else 22f)
            val muted = spec.style == CoverStyle.VIDEO_MUTED
            detail.text = if (muted) service.getString(R.string.cover_sound_off) else ""
            detail.visibility = if (muted && !small) View.VISIBLE else View.GONE
            contentDescription = service.getString(
                if (muted) R.string.cover_desc_video_muted else R.string.cover_desc
            )
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    // The box was told to let touches through, but Android has not done it yet.
                    downWhileOpen = !touchable
                }
                MotionEvent.ACTION_UP -> if (downWhileOpen) {
                    listener.onCoverBlockedTouch(downX, downY)
                } else {
                    val dx = event.rawX - downX
                    val dy = event.rawY - downY
                    val swipe = 48 * density
                    val still = 24 * density
                    when {
                        abs(dy) > abs(dx) && dy > swipe -> listener.onCoverSwipedDown(index)
                        abs(dy) > abs(dx) && dy < -swipe -> listener.onCoverTapped(index)
                        abs(dx) < still && abs(dy) < still -> performClick()
                    }
                }
            }
            return true
        }

        override fun performClick(): Boolean {
            super.performClick()
            return true
        }
    }

    private companion object {
        const val MIN_SIZE_PX = 8
    }
}
