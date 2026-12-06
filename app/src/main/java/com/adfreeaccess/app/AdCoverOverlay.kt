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

/** Where to put one grey box, and what tapping it does. */
internal data class CoverSpec(val rect: Rect, val closeInsteadOfSkip: Boolean)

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
    }

    private class Entry(val view: CoverView, var spec: CoverSpec)

    private val windowManager = service.getSystemService(WindowManager::class.java)
    private val entries = ArrayList<Entry>()
    private val density get() = service.resources.displayMetrics.density

    val isShowing: Boolean get() = entries.isNotEmpty()

    fun show(specs: List<CoverSpec>) {
        while (entries.size > specs.size) remove(entries.removeAt(entries.size - 1))
        for ((index, spec) in specs.withIndex()) {
            val existing = entries.getOrNull(index)
            if (existing == null) {
                val view = CoverView(service, index)
                view.bind(spec)
                try {
                    windowManager.addView(view, params(spec.rect))
                    entries += Entry(view, spec)
                } catch (e: RuntimeException) {
                    return
                }
            } else if (existing.spec != spec) {
                existing.view.bind(spec)
                try {
                    windowManager.updateViewLayout(existing.view, params(spec.rect))
                    existing.spec = spec
                } catch (e: RuntimeException) {
                    // The window went away; it will be created again next time.
                }
            }
        }
    }

    fun hideAll() {
        entries.forEach(::remove)
        entries.clear()
    }

    private fun remove(entry: Entry) {
        try {
            windowManager.removeViewImmediate(entry.view)
        } catch (e: RuntimeException) {
            // Already gone.
        }
    }

    @SuppressLint("RtlHardcoded")
    private fun params(r: Rect) = WindowManager.LayoutParams(
        r.width(), r.height(), r.left, r.top,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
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
        private val hint = TextView(context)
        private var downX = 0f
        private var downY = 0f

        init {
            background = GradientDrawable().apply {
                setColor(0xFF202124.toInt())
                cornerRadius = 12 * density
                setStroke((2 * density).toInt(), 0xFF8E918F.toInt())
            }
            title.setTextColor(0xFFFFFFFF.toInt())
            title.typeface = Typeface.DEFAULT_BOLD
            title.gravity = Gravity.CENTER
            hint.setTextColor(0xFFE8EAED.toInt())
            hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            hint.gravity = Gravity.CENTER
            val column = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                addView(title)
                addView(hint)
            }
            addView(column, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER))
            isClickable = true
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            setOnClickListener { listener.onCoverTapped(index) }
        }

        fun bind(spec: CoverSpec) {
            val small = spec.rect.height() < 96 * density
            title.text = service.getString(R.string.cover_title)
            title.setTextSize(TypedValue.COMPLEX_UNIT_SP, if (small) 16f else 22f)
            hint.text = service.getString(if (spec.closeInsteadOfSkip) R.string.cover_hint_close else R.string.cover_hint)
            hint.visibility = if (small) View.GONE else View.VISIBLE
            contentDescription = service.getString(
                if (spec.closeInsteadOfSkip) R.string.cover_desc_close else R.string.cover_desc
            )
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                }
                MotionEvent.ACTION_UP -> {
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
}
