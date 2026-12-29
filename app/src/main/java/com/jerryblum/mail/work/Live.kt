package com.jerryblum.mail.work

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import com.jerryblum.mail.MainActivity
import com.jerryblum.mail.R
import com.jerryblum.mail.graph
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** How often to ask Gmail whether anything changed. Each question is a few hundred bytes. */
object Pace {
    fun awake(saver: Boolean) = if (saver) 60_000L else 15_000L
    /** [resting]: the phone is lying still and has settled into deep sleep. */
    fun asleep(saver: Boolean, resting: Boolean) = if (saver || resting) 5 * 60_000L else 60_000L
}

/**
 * Keeps mail live without any server: the phone itself asks Gmail, often while in use, and
 * from an alarm while the screen is off so the processor can sleep in between.
 */
class Live : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val nudge = Channel<Unit>(Channel.CONFLATED)
    private val screen = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_OFF) alarm(context) else cancelAlarm(context)
            nudge.trySend(Unit)
        }
    }

    override fun onBind(intent: Intent?) = null

    override fun onCreate() {
        super.onCreate()
        registerReceiver(screen, IntentFilter(Intent.ACTION_SCREEN_ON).apply { addAction(Intent.ACTION_SCREEN_OFF) })
        val power = getSystemService(PowerManager::class.java)
        scope.launch { graph.online.collect { if (it) nudge.trySend(Unit) } }
        scope.launch {
            while (true) {
                if (!wanted(this@Live)) { stopSelf(); break }
                if (!power.isInteractive) { nudge.receive(); if (!power.isInteractive) graph.check(); continue }
                graph.check()
                withTimeoutOrNull(Pace.awake(power.isPowerSaveMode)) { nudge.receive() }
            }
        }
        if (!power.isInteractive) alarm(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel("live", getString(R.string.live), NotificationManager.IMPORTANCE_MIN).apply { setShowBadge(false) })
        val note = NotificationCompat.Builder(this, "live").setSmallIcon(R.drawable.ic_mail).setContentTitle("Mail is live")
            .setContentText("New mail arrives as it is sent. You can hide this note.").setPriority(NotificationCompat.PRIORITY_MIN)
            .setVisibility(NotificationCompat.VISIBILITY_SECRET).setOngoing(true).setShowWhen(false)
            .setContentIntent(PendingIntent.getActivity(this, 1, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)).build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(NOTE, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else startForeground(NOTE, note)
        nudge.trySend(Unit)
        return START_STICKY
    }

    override fun onDestroy() {
        unregisterReceiver(screen)
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val NOTE = 4

        fun wanted(context: Context) = context.graph.settings.run { live && account != null }

        /** Starts, or nudges, the service. Android may refuse from the background; the next alarm or opening tries again. */
        fun start(context: Context) {
            if (wanted(context)) try { context.startForegroundService(Intent(context, Live::class.java)) } catch (_: IllegalStateException) { }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, Live::class.java))
            cancelAlarm(context)
        }

        private fun tick(context: Context) =
            PendingIntent.getBroadcast(context, 0, Intent(context, LiveTick::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

        fun cancelAlarm(context: Context) = context.getSystemService(AlarmManager::class.java).cancel(tick(context))

        fun alarm(context: Context) {
            if (!wanted(context)) return
            val alarms = context.getSystemService(AlarmManager::class.java)
            val power = context.getSystemService(PowerManager::class.java)
            val at = SystemClock.elapsedRealtime() + Pace.asleep(power.isPowerSaveMode, power.isDeviceIdleMode)
            // Exact alarms come with the battery exemption. Without it Android chooses a nearby moment.
            val exact = Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms()
            try {
                if (exact) alarms.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, tick(context))
                else alarms.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, tick(context))
            } catch (_: SecurityException) {
                alarms.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, tick(context))
            }
        }
    }
}

/** Wakes for a moment while the screen is off, and brings mail back after a restart or an update. */
class LiveTick : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (!Live.wanted(context)) return
        Live.start(context)
        if (intent.action != null) return
        val done = goAsync()
        context.graph.scope.launch {
            try {
                // Set first, so one slow answer never ends the chain.
                if (!context.getSystemService(PowerManager::class.java).isInteractive) Live.alarm(context)
                withTimeoutOrNull(25_000) { context.graph.check() }
            } finally { done.finish() }
        }
    }
}
