package com.jerryblum.mail.work

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.app.NotificationCompat
import com.jerryblum.mail.MainActivity
import com.jerryblum.mail.R
import com.jerryblum.mail.copyCode
import com.jerryblum.mail.data.MailDao
import com.jerryblum.mail.data.MessageEntity
import com.jerryblum.mail.data.OpType
import com.jerryblum.mail.data.Section
import com.jerryblum.mail.data.Settings
import com.jerryblum.mail.graph
import com.jerryblum.mail.ui.spaced
import kotlinx.coroutines.launch

/** Speaks up about new mail, and goes quiet again once that mail has been read anywhere. */
class Alerts(private val context: Context, private val settings: Settings) {
    private val manager = context.getSystemService(NotificationManager::class.java)

    private fun wanted(section: Int) = when (section) {
        Section.IMPORTANT -> settings.alertImportant
        Section.CODES -> settings.alertCodes
        Section.ORDERS -> settings.alertOrders
        else -> settings.alertOther
    }

    suspend fun arrived(messages: List<MessageEntity>, dao: MailDao) {
        if (!ReminderWork.allowed(context)) return
        // One note per conversation, and never a wall of them after a night offline.
        messages.filter { wanted(it.section) }.groupBy { it.threadId }.values.map { m -> m.maxBy { it.date } }
            .sortedBy { it.date }.takeLast(10).forEach { show(it, dao.code(it.id)?.code) }
    }

    private fun show(m: MessageEntity, code: String?) {
        val urgent = m.section == Section.IMPORTANT || code != null
        val (channel, name) = when {
            code != null -> "codes" to R.string.codes
            urgent -> "important" to R.string.important
            else -> "quiet" to R.string.quiet
        }
        manager.createNotificationChannel(
            NotificationChannel(channel, context.getString(name), if (urgent) NotificationManager.IMPORTANCE_HIGH else NotificationManager.IMPORTANCE_LOW)
        )
        val subject = m.subject.ifBlank { "No subject" }
        val hidden = NotificationCompat.Builder(context, channel).setSmallIcon(R.drawable.ic_mail).setContentTitle("New mail").build()
        val b = NotificationCompat.Builder(context, channel).setSmallIcon(R.drawable.ic_mail).setColor(ACCENT)
            .setContentTitle(m.fromName.ifBlank { m.fromEmail }).setWhen(m.date).setShowWhen(true)
            .setCategory(NotificationCompat.CATEGORY_EMAIL).setAutoCancel(true)
            .setPriority(if (urgent) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_LOW)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setPublicVersion(hidden)
            .setContentIntent(open(m.threadId))
        if (code != null) b.setContentText("Your code is ${spaced(code)}").addAction(action("Copy code", COPY, m.threadId, code))
        else b.setContentText(subject).setStyle(NotificationCompat.BigTextStyle().bigText(if (m.snippet.isBlank()) subject else "$subject\n${m.snippet}"))
        b.addAction(action("Archive", ARCHIVE, m.threadId)).addAction(action("Mark as read", READ, m.threadId))
        manager.notify(m.threadId, MAIL, b.build())
    }

    /** Removes notes about mail that has since been read, archived or deleted, here or elsewhere. */
    suspend fun tidy(dao: MailDao) = manager.activeNotifications.filter { it.id == MAIL && it.tag != null }.forEach { n ->
        val t = dao.thread(n.tag)
        if (t == null || !t.unread || !t.inInbox) manager.cancel(n.tag, MAIL)
    }

    /** Says once, and only once, that Google wants a new sign-in. Otherwise new mail would stop in silence. */
    fun signIn(needed: Boolean, visible: Boolean) {
        if (!needed) {
            if (settings.signInTold) { settings.signInTold = false; manager.cancel(SIGN_IN) }
            return
        }
        if (settings.signInTold || visible || !ReminderWork.allowed(context)) return
        settings.signInTold = true
        manager.createNotificationChannel(NotificationChannel("important", context.getString(R.string.important), NotificationManager.IMPORTANCE_HIGH))
        manager.notify(
            SIGN_IN, NotificationCompat.Builder(context, "important").setSmallIcon(R.drawable.ic_mail).setColor(ACCENT)
                .setContentTitle("Please sign in again").setContentText("Google has ended this session, so new mail is not arriving.")
                .setContentIntent(open(null)).setAutoCancel(true).build()
        )
    }

    fun clear() = manager.activeNotifications.filter { it.id == MAIL || it.id == SIGN_IN }.forEach { manager.cancel(it.tag, it.id) }

    private fun open(threadId: String?) = PendingIntent.getActivity(
        context, 0,
        Intent(context, MainActivity::class.java).setAction(if (threadId == null) Intent.ACTION_MAIN else ACTION_THREAD)
            .setData(threadId?.let { Uri.fromParts("mail", it, null) }).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun action(label: String, what: String, threadId: String, code: String? = null) = NotificationCompat.Action.Builder(
        0, label,
        PendingIntent.getBroadcast(
            context, 0, Intent(context, AlertTap::class.java).setAction(what).setData(Uri.fromParts("mail", threadId, null)).putExtra("code", code),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        ),
    ).setAuthenticationRequired(true).build()

    companion object {
        const val ACTION_THREAD = "com.jerryblum.mail.THREAD"
        const val COPY = "copy"
        const val ARCHIVE = "archive"
        const val READ = "read"
        const val MAIL = 2
        const val SIGN_IN = 3
        const val ACCENT = 0xFF2F4BE0.toInt()
    }
}

/** The buttons under a notification. */
class AlertTap : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val threadId = intent.data?.schemeSpecificPart ?: return
        val graph = context.graph
        context.getSystemService(NotificationManager::class.java).cancel(threadId, Alerts.MAIL)
        val type = when (intent.action) {
            Alerts.COPY -> { intent.getStringExtra("code")?.let(context::copyCode); return }
            Alerts.ARCHIVE -> OpType.ARCHIVE
            Alerts.READ -> OpType.READ
            else -> return
        }
        val done = goAsync()
        graph.scope.launch { try { if (graph.repo.dao.thread(threadId) != null) graph.act(threadId, type) } finally { done.finish() } }
    }
}
