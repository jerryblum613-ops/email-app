package com.jerryblum.mail.data

import android.content.Context
import androidx.core.content.edit
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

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
    /** Ask Gmail for changes every few seconds, also while the app is closed. */
    var live by flag("live", true)
    var alertImportant by flag("alertImportant", true)
    var alertCodes by flag("alertCodes", true)
    var alertOrders by flag("alertOrders", true)
    var alertOther by flag("alertOther", false)
    /** The one-time question about notifications has been put. */
    var alertsAsked by flag("alertsAsked", false)
    var signInTold by flag("signInTold", false)

    private fun flag(key: String, initial: Boolean) = object : ReadWriteProperty<Settings, Boolean> {
        override fun getValue(thisRef: Settings, property: KProperty<*>) = prefs.getBoolean(key, initial)
        override fun setValue(thisRef: Settings, property: KProperty<*>, value: Boolean) = prefs.edit { putBoolean(key, value) }
    }

    var lastSync: Long
        get() = prefs.getLong("lastSync", 0)
        set(v) = prefs.edit { putLong("lastSync", v) }
    /** Milliseconds from tapping the icon to seeing the inbox, newest last. Kept on the phone. */
    var openings: List<Int>
        get() = prefs.getString("openings", "")!!.split(',').mapNotNull(String::toIntOrNull)
        set(v) = prefs.edit { putString("openings", v.takeLast(20).joinToString(",")) }

    fun clear() = prefs.edit { clear() }
}
