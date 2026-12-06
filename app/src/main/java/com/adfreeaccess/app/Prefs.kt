package com.adfreeaccess.app

import android.content.Context
import android.content.SharedPreferences
import com.adfreeaccess.app.core.Mode

/** A snapshot of the settings, handed to the background service. */
data class Config(
    val enabled: Boolean,
    val mode: Mode,
    val announce: Boolean,
    val vibrate: Boolean,
    val autoSkipVideoAds: Boolean,
    val hideVideoAds: Boolean,
    val closePremiumPopups: Boolean,
    val includePaidPartnership: Boolean,
    val customWords: List<String>,
    val enabledPackages: Set<String>
)

/** All settings live here. Kept in one small private file on the phone. */
class Prefs(context: Context) {
    val sp: SharedPreferences =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    var enabled: Boolean
        get() = sp.getBoolean(K_ENABLED, true)
        set(value) = sp.edit().putBoolean(K_ENABLED, value).apply()

    var mode: Mode
        get() = if (sp.getString(K_MODE, MODE_SKIP) == MODE_COVER) Mode.COVER else Mode.SKIP
        set(value) = sp.edit().putString(K_MODE, if (value == Mode.COVER) MODE_COVER else MODE_SKIP).apply()

    var announce: Boolean
        get() = sp.getBoolean(K_ANNOUNCE, true)
        set(value) = sp.edit().putBoolean(K_ANNOUNCE, value).apply()

    var vibrate: Boolean
        get() = sp.getBoolean(K_VIBRATE, false)
        set(value) = sp.edit().putBoolean(K_VIBRATE, value).apply()

    var autoSkipVideoAds: Boolean
        get() = sp.getBoolean(K_VIDEO, true)
        set(value) = sp.edit().putBoolean(K_VIDEO, value).apply()

    var hideVideoAds: Boolean
        get() = sp.getBoolean(K_VIDEO_HIDE, true)
        set(value) = sp.edit().putBoolean(K_VIDEO_HIDE, value).apply()

    var closePremiumPopups: Boolean
        get() = sp.getBoolean(K_PREMIUM, true)
        set(value) = sp.edit().putBoolean(K_PREMIUM, value).apply()

    var includePaidPartnership: Boolean
        get() = sp.getBoolean(K_PAID, false)
        set(value) = sp.edit().putBoolean(K_PAID, value).apply()

    var extraLargeText: Boolean
        get() = sp.getBoolean(K_LARGE_TEXT, false)
        set(value) = sp.edit().putBoolean(K_LARGE_TEXT, value).apply()

    var customWordsRaw: String
        get() = sp.getString(K_WORDS, "") ?: ""
        set(value) = sp.edit().putString(K_WORDS, value.trim()).apply()

    fun isAppEnabled(app: SupportedApp): Boolean = sp.getBoolean(K_APP_PREFIX + app.id, true)

    fun setAppEnabled(app: SupportedApp, value: Boolean) =
        sp.edit().putBoolean(K_APP_PREFIX + app.id, value).apply()

    fun snapshot(): Config = Config(
        enabled = enabled,
        mode = mode,
        announce = announce,
        vibrate = vibrate,
        autoSkipVideoAds = autoSkipVideoAds,
        hideVideoAds = hideVideoAds,
        closePremiumPopups = closePremiumPopups,
        includePaidPartnership = includePaidPartnership,
        customWords = customWordsRaw.split(',', '،', ';', '\n').map { it.trim() }.filter { it.isNotEmpty() },
        enabledPackages = SupportedApps.ALL.filter { isAppEnabled(it) }.flatMap { it.packages }.toSet()
    )

    companion object {
        private const val FILE = "settings"
        const val K_ENABLED = "enabled"
        const val K_MODE = "mode"
        const val K_ANNOUNCE = "announce"
        const val K_VIBRATE = "vibrate"
        const val K_VIDEO = "auto_skip_video_ads"
        const val K_VIDEO_HIDE = "hide_video_ads"
        const val K_PREMIUM = "close_premium_popups"
        const val K_PAID = "include_paid_partnership"
        const val K_LARGE_TEXT = "extra_large_text"
        const val K_WORDS = "custom_words"
        const val K_APP_PREFIX = "app_"
        private const val MODE_SKIP = "skip"
        private const val MODE_COVER = "cover"
    }
}
