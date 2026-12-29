package com.jerryblum.mail

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.content.ClipboardManager
import android.content.Intent
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jerryblum.mail.data.*
import com.jerryblum.mail.work.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.Base64

@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class AlertsTest {
    private val app = ApplicationProvider.getApplicationContext<App>()
    private val graph = app.graph
    private val manager = app.getSystemService(NotificationManager::class.java)
    private val alarms get() = shadowOf(app.getSystemService(AlarmManager::class.java)).scheduledAlarms

    @Before fun allow() { shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS); graph.settings.account = "me@x.example" }

    private suspend fun arrive(id: String, subject: String, body: String, vararg labels: String) {
        graph.repo.store(RemoteThread(id, listOf(RemoteMessage(
            "m$id", id, listOf("INBOX", "UNREAD", *labels), "A first line", System.currentTimeMillis().toString(),
            RemotePart(mimeType = "text/plain", headers = listOf(Header("From", "Nora Feldman <n@a.example>"), Header("To", "me@x.example"), Header("Subject", subject)),
                body = RemoteBody(data = Base64.getUrlEncoder().encodeToString(body.toByteArray())))))))
        graph.alerts.arrived(listOf(graph.repo.dao.message("m$id")!!), graph.repo.dao)
    }
    private fun shown() = manager.activeNotifications.map { it.tag }.toSet()
    private fun note(tag: String) = manager.activeNotifications.single { it.tag == tag }.notification
    private fun waitFor(what: () -> Boolean) { val end = System.currentTimeMillis() + 5_000; while (!what()) { check(System.currentTimeMillis() < end) { "Timed out" }; shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(20) } }
    private fun Notification.tap(label: String) { actions.single { it.title == label }.actionIntent.send(); shadowOf(Looper.getMainLooper()).idle() }

    @Test fun `mail speaks up, hides on the lock screen, and opens its message`() = runBlocking {
        arrive("a", "The kitchen drawings", "Here", "IMPORTANT")
        val n = note("a")
        assertEquals("Nora Feldman", n.extras.getCharSequence("android.title").toString()); assertEquals("The kitchen drawings", n.extras.getCharSequence("android.text").toString())
        assertEquals(Notification.VISIBILITY_PRIVATE, n.visibility); assertEquals("New mail", n.publicVersion.extras.getCharSequence("android.title").toString())
        val intent = shadowOf(n.contentIntent).savedIntent
        assertEquals(Alerts.ACTION_THREAD, intent.action); assertEquals("a", intent.data!!.schemeSpecificPart)
    }

    @Test fun `each conversation keeps its own buttons`() = runBlocking {
        arrive("a", "One", "x", "IMPORTANT"); arrive("b", "Two", "x", "IMPORTANT")
        note("a").tap("Archive")
        waitFor { runBlocking { !graph.repo.dao.thread("a")!!.inInbox } }
        assertTrue(graph.repo.dao.thread("b")!!.inInbox); assertEquals(setOf("b"), shown())
        note("b").tap("Mark as read")
        waitFor { runBlocking { !graph.repo.dao.thread("b")!!.unread } }
        assertEquals(emptySet<String>(), shown())
    }

    @Test fun `a code can be copied from the notification`() = runBlocking {
        arrive("c", "Your login code", "Your code is 482913")
        assertEquals("Your code is 482 913", note("c").extras.getCharSequence("android.text").toString())
        note("c").tap("Copy code")
        assertEquals("482913", app.getSystemService(ClipboardManager::class.java).primaryClip!!.getItemAt(0).text)
    }

    @Test fun `quiet by choice, and quiet again once read`() = runBlocking {
        graph.settings.alertImportant = false; arrive("a", "One", "x", "IMPORTANT"); assertTrue(shown().isEmpty())
        graph.settings.alertImportant = true; arrive("b", "Two", "x", "IMPORTANT"); assertEquals(setOf("b"), shown())
        graph.act("b", OpType.READ); assertTrue(shown().isEmpty())
    }

    @Test fun `asks for a new sign-in once`() {
        graph.alerts.signIn(needed = true, visible = false); assertEquals(1, manager.activeNotifications.size)
        manager.cancelAll(); graph.alerts.signIn(needed = true, visible = false); assertEquals(0, manager.activeNotifications.size)
        graph.alerts.signIn(needed = false, visible = false); graph.alerts.signIn(needed = true, visible = false); assertEquals(1, manager.activeNotifications.size)
    }

    @Test fun `live runs only when wanted, and keeps an alarm while asleep`() {
        val c = Robolectric.buildService(Live::class.java, Intent(app, Live::class.java)).create().startCommand(0, 1)
        assertNotNull(shadowOf(c.get()).lastForegroundNotification)
        app.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF)); shadowOf(Looper.getMainLooper()).idle(); assertEquals(1, alarms.size)
        app.sendBroadcast(Intent(Intent.ACTION_SCREEN_ON)); shadowOf(Looper.getMainLooper()).idle(); assertEquals(0, alarms.size)
        c.destroy()
        graph.settings.live = false; Live.alarm(app); assertEquals(0, alarms.size); assertFalse(Live.wanted(app))
    }
}
