package com.adfreeaccess.app

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioManager

/**
 * Turns the media sound off while a video ad plays, and back on afterwards.
 *
 * Whether the sound was turned off by this app is saved, so it is turned back on even if
 * the app was stopped in the middle of an ad. Sound the user turned off themselves is
 * never turned back on.
 */
@SuppressLint("ApplySharedPref") // The flag must be saved before the sound goes off.
internal class AdMuter(context: Context) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val sp = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /** True while the sound is off because of us. */
    val mutedByUs: Boolean get() = sp.getBoolean(K_MUTED, false)

    /** Is the media sound off right now, for whatever reason? */
    val isSoundOff: Boolean
        get() = try {
            audio?.isStreamMute(AudioManager.STREAM_MUSIC) == true
        } catch (e: RuntimeException) {
            false
        }

    /** Returns true when the sound is off afterwards. */
    fun mute(): Boolean {
        val am = audio ?: return false
        if (mutedByUs) return true
        if (isSoundOff) return true
        return try {
            sp.edit().putBoolean(K_MUTED, true).commit()
            am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0)
            true
        } catch (e: RuntimeException) {
            // For example a SecurityException while "Do not disturb" is on.
            sp.edit().putBoolean(K_MUTED, false).apply()
            false
        }
    }

    /** Turns the sound back on if we turned it off. */
    fun restore() {
        if (!mutedByUs) return
        sp.edit().putBoolean(K_MUTED, false).apply()
        try {
            audio?.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0)
        } catch (e: RuntimeException) {
            // Nothing more we can do.
        }
    }

    private companion object {
        const val FILE = "runtime"
        const val K_MUTED = "muted_by_app"
    }
}
