package com.adfreeaccess.app

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.ListView
import android.widget.TextView

/**
 * Pretend short videos, one per page, like Reels and Shorts. Some are ads with a small "Ad"
 * label at the bottom. Lets people see those ads being passed without opening a real app.
 */
class DemoReelsActivity : BaseActivity() {

    private class Reel(val isAd: Boolean, val number: Int, val author: String, val color: Int)

    private val reels: List<Reel> by lazy {
        val names = listOf("Amina", "Youssef", "Sara", "Omar", "Lina", "Karim")
        val calm = listOf(0xFF1565C0, 0xFF2E7D32, 0xFF6A1B9A, 0xFF00695C, 0xFF4E342E, 0xFF283593)
        var normal = 0
        (0 until 24).map { i ->
            if (i % 3 == 1) {
                Reel(true, 0, "SuperShoes Store", 0xFFC62828.toInt())
            } else {
                normal++
                Reel(false, normal, names[normal % names.size], calm[normal % calm.size].toInt())
            }
        }
    }

    private lateinit var status: TextView
    private lateinit var pager: ListView
    /** The page that was showing when the finger went down. */
    private var anchor = 0
    private var fingerMoved = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_demo_reels)
        fitSystemBars(findViewById(R.id.demo_reels_root))
        status = findViewById(R.id.demo_reels_status)
        pager = findViewById(R.id.demo_reels_pager)
        pager.adapter = ReelAdapter()
        // A flick moves one page, as in the real apps: slow the list down, then snap to a page.
        pager.setVelocityScale(0.02f)
        pager.setOnScrollListener(object : AbsListView.OnScrollListener {
            override fun onScrollStateChanged(view: AbsListView, state: Int) {
                when (state) {
                    AbsListView.OnScrollListener.SCROLL_STATE_TOUCH_SCROLL -> {
                        anchor = nearestPage()
                        fingerMoved = true
                    }
                    // Afterwards, not now: the list cancels any scroll started while it handles the lifted finger.
                    AbsListView.OnScrollListener.SCROLL_STATE_IDLE -> pager.post { snap() }
                    else -> Unit
                }
            }

            override fun onScroll(view: AbsListView, first: Int, visible: Int, total: Int) = Unit
        })
    }

    override fun onResume() {
        super.onResume()
        val on = AccessUtils.isServiceEnabled(this) && Prefs(this).enabled
        status.visibility = if (on) View.GONE else View.VISIBLE
    }

    private fun nearestPage(): Int {
        val first = pager.getChildAt(0) ?: return 0
        val position = pager.firstVisiblePosition
        return if (-first.top > first.height / 2) position + 1 else position
    }

    /** Stops on a whole page: the next or previous one after a swipe, else the nearest one. */
    private fun snap() {
        val first = pager.getChildAt(0) ?: return
        val height = first.height.takeIf { it > 0 } ?: return
        val byFinger = fingerMoved
        fingerMoved = false
        if (first.top == 0) return
        val target = if (byFinger) {
            // How far the content moved since the finger went down, in pages.
            val moved = (pager.firstVisiblePosition - anchor) + (-first.top).toFloat() / height
            when {
                moved > PAGE_TURN -> anchor + 1
                moved < -PAGE_TURN -> anchor - 1
                else -> anchor
            }
        } else {
            nearestPage()
        }
        pager.smoothScrollToPositionFromTop(target.coerceIn(0, reels.size - 1), 0, SNAP_MS)
    }

    private inner class ReelAdapter : BaseAdapter() {
        override fun getCount() = reels.size
        override fun getItem(position: Int) = reels[position]
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val view = convertView ?: LayoutInflater.from(parent.context).inflate(R.layout.item_demo_reel, parent, false)
            // Every page is exactly as tall as the list.
            val params = view.layoutParams ?: AbsListView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, parent.height)
            params.height = parent.height
            view.layoutParams = params
            val reel = reels[position]
            view.findViewById<TextView>(R.id.reel_video).apply {
                setBackgroundColor(reel.color)
                text = if (reel.isAd) getString(R.string.demo_ad_photo) else getString(R.string.demo_reel_number, reel.number)
            }
            view.findViewById<TextView>(R.id.reel_author).text = reel.author
            view.findViewById<View>(R.id.reel_ad_label).visibility = if (reel.isAd) View.VISIBLE else View.GONE
            view.findViewById<View>(R.id.reel_cta).visibility = if (reel.isAd) View.VISIBLE else View.GONE
            return view
        }
    }

    private companion object {
        /** Moving a page by this much turns it. */
        const val PAGE_TURN = 0.12f
        const val SNAP_MS = 180
    }
}
