package com.adfreeaccess.app

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.view.View
import android.view.WindowInsets

/** Shared by all screens: optional extra large text, and room for the status and navigation bars. */
abstract class BaseActivity : Activity() {

    override fun attachBaseContext(newBase: Context) {
        if (Prefs(newBase).extraLargeText) {
            val config = Configuration(newBase.resources.configuration)
            config.fontScale = maxOf(config.fontScale, 1f) * EXTRA_LARGE_SCALE
            super.attachBaseContext(newBase.createConfigurationContext(config))
        } else {
            super.attachBaseContext(newBase)
        }
    }

    /** Draws edge to edge but keeps [root]'s content clear of system bars, notches and the keyboard. */
    protected fun fitSystemBars(root: View) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        window.setDecorFitsSystemWindows(false)
        val left = root.paddingLeft
        val top = root.paddingTop
        val right = root.paddingRight
        val bottom = root.paddingBottom
        root.setOnApplyWindowInsetsListener { view, insets ->
            val bars = insets.getInsets(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime()
            )
            view.setPadding(left + bars.left, top + bars.top, right + bars.right, bottom + bars.bottom)
            WindowInsets.CONSUMED
        }
    }

    private companion object {
        const val EXTRA_LARGE_SCALE = 1.3f
    }
}
