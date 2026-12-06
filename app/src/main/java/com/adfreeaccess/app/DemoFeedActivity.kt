package com.adfreeaccess.app

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.ListView
import android.widget.TextView

/**
 * A pretend social media feed with some posts marked "Sponsored".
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_demo)
        fitSystemBars(findViewById(R.id.demo_root))
        status = findViewById(R.id.demo_status)
        findViewById<ListView>(R.id.demo_list).adapter = FeedAdapter()
    }

    override fun onResume() {
        super.onResume()
        val on = AccessUtils.isServiceEnabled(this) && Prefs(this).enabled
        status.visibility = if (on) View.GONE else View.VISIBLE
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
}
