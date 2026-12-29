package com.jerryblum.mail.data

import android.content.Context
import androidx.core.content.edit

class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("mail", Context.MODE_PRIVATE)

    var account: String?
        get() = prefs.getString("account", null)
        set(v) = prefs.edit { putString("account", v) }
    var historyId: String?
        get() = prefs.getString("history", null)
        set(v) = prefs.edit { putString("history", v) }
    /** Show pictures in messages. Trackers are blocked either way. */
    var pictures: Boolean
        get() = prefs.getBoolean("pictures", true)
        set(v) = prefs.edit { putBoolean("pictures", v) }
    var lastSync: Long
        get() = prefs.getLong("lastSync", 0)
        set(v) = prefs.edit { putLong("lastSync", v) }
    /** Milliseconds from tapping the icon to seeing the inbox, newest last. Kept on the phone. */
    var openings: List<Int>
        get() = prefs.getString("openings", "")!!.split(',').mapNotNull(String::toIntOrNull)
        set(v) = prefs.edit { putString("openings", v.takeLast(20).joinToString(",")) }

    fun clear() = prefs.edit { clear() }
}
