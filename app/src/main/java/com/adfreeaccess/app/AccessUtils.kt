package com.adfreeaccess.app

import android.content.ComponentName
import android.content.Context
import android.provider.Settings

object AccessUtils {
    /** Is our accessibility service switched on in Android's settings? */
    fun isServiceEnabled(context: Context): Boolean {
        val enabled = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        val me = ComponentName(context, AdBlockService::class.java)
        return enabled.split(':').any { ComponentName.unflattenFromString(it) == me }
    }
}
