package com.jerryblum.mail.work

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.jerryblum.mail.MainActivity
import com.jerryblum.mail.R
import com.jerryblum.mail.data.Reminders
import com.jerryblum.mail.graph
import java.time.Duration
import java.time.LocalDateTime
import java.util.concurrent.TimeUnit

/** One quiet notification the evening before a parcel is due. */
class ReminderWork(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val context = applicationContext
        if (!allowed(context)) return Result.success()
        val dao = context.graph.repo.dao
        val now = LocalDateTime.now()
        val due = dao.allOrders().filter { o -> Reminders.due(o, now)?.let { !it.isAfter(now) } == true }
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.reminders), NotificationManager.IMPORTANCE_DEFAULT)
        )
        due.forEach { o ->
            val open = PendingIntent.getActivity(
                context, o.id.hashCode(),
                Intent(context, MainActivity::class.java).setAction(ACTION_ORDERS).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val text = "From ${o.merchant}" + (o.window?.let { ", between $it" } ?: "")
            manager.notify(
                o.id, 1,
                NotificationCompat.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_parcel)
                    .setContentTitle("${o.item ?: "Your parcel"} arrives tomorrow").setContentText(text)
                    .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                    .setContentIntent(open).setAutoCancel(true).build(),
            )
            dao.setReminded(o.id, o.expectedDay!!)
        }
        reschedule(context, ExistingWorkPolicy.APPEND_OR_REPLACE)
        return Result.success()
    }

    companion object {
        const val ACTION_ORDERS = "com.jerryblum.mail.ORDERS"
        private const val CHANNEL = "deliveries"

        fun allowed(context: Context) = Build.VERSION.SDK_INT < 33 ||
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

        suspend fun reschedule(context: Context, policy: ExistingWorkPolicy = ExistingWorkPolicy.REPLACE) {
            val now = LocalDateTime.now()
            val next = context.graph.repo.dao.allOrders().mapNotNull { Reminders.due(it, now) }.minOrNull()
            val work = WorkManager.getInstance(context)
            if (next == null || !allowed(context)) {
                if (policy == ExistingWorkPolicy.REPLACE) work.cancelUniqueWork("reminder")
                return
            }
            work.enqueueUniqueWork(
                "reminder", policy,
                OneTimeWorkRequestBuilder<ReminderWork>()
                    .setInitialDelay(Duration.between(now, next).toMillis().coerceAtLeast(0), TimeUnit.MILLISECONDS).build(),
            )
        }
    }
}
