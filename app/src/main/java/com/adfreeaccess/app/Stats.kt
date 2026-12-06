package com.adfreeaccess.app

import android.content.Context
import android.content.SharedPreferences
import java.time.LocalDate

/** Counts removed ads. Kept apart from the settings so counting never reloads the service. */
class Stats(context: Context) {
    val sp: SharedPreferences =
        context.applicationContext.getSharedPreferences("stats", Context.MODE_PRIVATE)

    fun recordAdRemoved() {
        synchronized(LOCK) {
            val today = LocalDate.now().toString()
            val todayCount = if (sp.getString(K_DAY, null) == today) sp.getInt(K_TODAY, 0) + 1 else 1
            sp.edit()
                .putString(K_DAY, today)
                .putInt(K_TODAY, todayCount)
                .putLong(K_TOTAL, sp.getLong(K_TOTAL, 0L) + 1)
                .apply()
        }
    }

    fun today(): Int =
        if (sp.getString(K_DAY, null) == LocalDate.now().toString()) sp.getInt(K_TODAY, 0) else 0

    fun total(): Long = sp.getLong(K_TOTAL, 0L)

    private companion object {
        val LOCK = Any()
        const val K_DAY = "day"
        const val K_TODAY = "today"
        const val K_TOTAL = "total"
    }
}
