package com.adfreeaccess.app

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.ListView
import android.widget.TextView
import java.util.Locale

/**
 * A pretend social media feed with some posts marked "Sponsored", and a pretend video that
 * starts with an ad (with "Skip ad" after 5 seconds, like YouTube).
 * Lets people see ad removal working without opening a real app.
 */
class DemoFeedActivity : BaseActivity() {

    private class Post(val author: String, val isAd: Boolean, val number: Int, val color: Int)

    private val posts: List<Post> by lazy {
        val names = listOf("Amina", "Youssef", "Sara", "Omar", "Lina", "Karim", "Nora", "Adam")
        val calm = listOf(0xFF2E7D32, 0xFF1565C0, 0xFF6A1B9A, 0xFF00695C, 0xFF4E342E, 0xFF283593)
        var normal = 0
        (0 until 30).map { i ->
            val isAd = i % 4 == 2
            if (isAd) {
                Post("SuperShoes Store", true, 0, 0xFFC62828.toInt())
            } else {
                normal++
                Post(names[normal % names.size], false, normal, calm[normal % calm.size].toInt())
            }
        }
    }

    private lateinit var status: TextView
    private lateinit var videoContent: TextView
    private lateinit var adBadge: TextView
    private lateinit var adNotice: TextView
    private lateinit var skipButton: Button
    private lateinit var watchAgain: Button

    private val clock = Handler(Looper.getMainLooper())
    private var adSecondsLeft = 0
    private val tick = object : Runnable {
        override fun run() {
            adSecondsLeft--
            if (adSecondsLeft <= 0) {
                endAd()
            } else {
                showAd()
                clock.postDelayed(this, 1000)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_demo)
        fitSystemBars(findViewById(R.id.demo_root))
        status = findViewById(R.id.demo_status)
        val list = findViewById<ListView>(R.id.demo_list)
        val header = LayoutInflater.from(this).inflate(R.layout.demo_video_header, list, false)
        videoContent = header.findViewById(R.id.demo_video_content)
        adBadge = header.findViewById(R.id.demo_ad_badge)
        adNotice = header.findViewById(R.id.demo_ad_notice)
        skipButton = header.findViewById(R.id.demo_skip_ad_button)
        watchAgain = header.findViewById(R.id.demo_watch_again)
        skipButton.setOnClickListener { endAd() }
        watchAgain.setOnClickListener { startAd() }
        list.addHeaderView(header, null, false)
        list.adapter = FeedAdapter()
        startAd()
    }

    override fun onResume() {
        super.onResume()
        val on = AccessUtils.isServiceEnabled(this) && Prefs(this).enabled
        status.visibility = if (on) View.GONE else View.VISIBLE
        if (adSecondsLeft > 0) {
            clock.removeCallbacks(tick)
            clock.postDelayed(tick, 1000)
        }
    }

    override fun onPause() {
        clock.removeCallbacks(tick)
        super.onPause()
    }

    private fun startAd() {
        adSecondsLeft = AD_SECONDS
        showAd()
        clock.removeCallbacks(tick)
        clock.postDelayed(tick, 1000)
    }

    private fun showAd() {
        val canSkip = AD_SECONDS - adSecondsLeft >= SKIPPABLE_AFTER_SECONDS
        videoContent.text = getString(R.string.demo_video_ad)
        videoContent.setBackgroundColor(0xFFC62828.toInt())
        adBadge.text = getString(R.string.demo_ad_badge, String.format(Locale.ROOT, "0:%02d", adSecondsLeft))
        adBadge.visibility = View.VISIBLE
        adNotice.visibility = if (canSkip) View.GONE else View.VISIBLE
        skipButton.visibility = if (canSkip) View.VISIBLE else View.GONE
        watchAgain.visibility = View.GONE
    }

    private fun endAd() {
        clock.removeCallbacks(tick)
        adSecondsLeft = 0
        videoContent.text = getString(R.string.demo_video_playing)
        videoContent.setBackgroundColor(0xFF1565C0.toInt())
        adBadge.visibility = View.GONE
        adNotice.visibility = View.GONE
        skipButton.visibility = View.GONE
        watchAgain.visibility = View.VISIBLE
    }

    private inner class FeedAdapter : BaseAdapter() {
        override fun getCount() = posts.size
        override fun getItem(position: Int) = posts[position]
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val view = convertView ?: LayoutInflater.from(parent.context).inflate(R.layout.item_demo_post, parent, false)
            val post = posts[position]
            view.findViewById<TextView>(R.id.post_author).text = post.author
            view.findViewById<View>(R.id.post_avatar).background.mutate().setTint(post.color)
            view.findViewById<TextView>(R.id.post_label).visibility = if (post.isAd) View.VISIBLE else View.GONE
            view.findViewById<TextView>(R.id.post_photo).apply {
                setBackgroundColor(post.color)
                text = if (post.isAd) getString(R.string.demo_ad_photo) else getString(R.string.demo_post_number, post.number)
            }
            view.findViewById<TextView>(R.id.post_caption).text =
                if (post.isAd) getString(R.string.demo_ad_caption) else getString(R.string.demo_post_caption, post.author)
            return view
        }
    }

    private companion object {
        const val AD_SECONDS = 15
        const val SKIPPABLE_AFTER_SECONDS = 5
    }
}
