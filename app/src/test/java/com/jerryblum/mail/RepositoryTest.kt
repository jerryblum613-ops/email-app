package com.jerryblum.mail

import android.content.Context
import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jerryblum.mail.data.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList

@RunWith(AndroidJUnit4::class)
@Config(application = android.app.Application::class, sdk = [36])
class RepositoryTest {
    private val server = MockWebServer()
    private val calls = CopyOnWriteArrayList<String>()
    private val threads = mutableMapOf<String, String>()
    private var history = """{"historyId":"11"}"""
    private var sendReply: () -> MockResponse = { MockResponse().setBody("""{"id":"s1","threadId":"a"}""") }
    private var clock = 1_800_000_000_000L
    private lateinit var db: MailDb
    private lateinit var repo: Repository
    private val arrived = CopyOnWriteArrayList<String>()
    private val changes = CopyOnWriteArrayList<Boolean>()

    private fun b64(s: String) = Base64.getUrlEncoder().encodeToString(s.toByteArray())
    private fun thread(id: String, subject: String, body: String, labels: String = "\"INBOX\",\"UNREAD\",\"IMPORTANT\"", date: Long = clock) {
        threads[id] = """{"id":"$id","messages":[{"id":"m$id","threadId":"$id","labelIds":[$labels],"internalDate":"$date","snippet":"s","payload":{"mimeType":"text/plain","headers":[
          {"name":"From","value":"Nora Feldman <nora@a.example>"},{"name":"To","value":"me@x.example, Dan <dan@a.example>"},{"name":"Subject","value":"$subject"},{"name":"Message-ID","value":"<$id@a>"}],
          "body":{"size":3,"data":"${b64(body)}"}}}]}"""
    }

    @Before fun start() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path!!.substringAfter("/users/me/")
                calls += request.method + " " + path.substringBefore('?')
                return when {
                    path.startsWith("profile") -> MockResponse().setBody("""{"emailAddress":"me@x.example","historyId":"10"}""")
                    path.startsWith("threads?") -> MockResponse().setBody(if ("purchases" in path || "before" in path) "{}" else """{"threads":[${threads.keys.joinToString { "{\"id\":\"$it\"}" }}]}""")
                    path.startsWith("history") -> if (history.isEmpty()) MockResponse().setResponseCode(404) else MockResponse().setBody(history)
                    "messages/send" in path -> sendReply()
                    request.method == "POST" -> MockResponse().setBody("{}")
                    path.startsWith("threads/") -> threads[path.substringAfter('/').substringBefore('?')]?.let { MockResponse().setBody(it) } ?: MockResponse().setResponseCode(404)
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, MailDb::class.java).build()
        val tokens = object : TokenSource { override suspend fun token() = "t"; override suspend fun invalidate(token: String) = Unit }
        repo = Repository(db, Gmail(OkHttpClient.Builder().retryOnConnectionFailure(false).build(), tokens, server.url("").toString().trimEnd('/')), Settings(context).also { it.clear() }, File(context.filesDir, "t"), { clock }, { m -> arrived += m.map { it.id } }, { _, c -> changes += c })
    }
    @After fun stop() { db.close(); server.shutdown() }

    private suspend fun inbox(section: Int = Section.IMPORTANT) = repo.dao.inbox(section, 50).first()
    private fun posts() = calls.filter { it.startsWith("POST") }

    @Test fun `first sync files mail, later syncs fetch only changes`() = runBlocking {
        thread("a", "Hello", "Dear you"); thread("b", "Your login code", "Your code is 482913")
        assertEquals(SyncStatus.IDLE, repo.sync())
        assertEquals(listOf("a"), inbox().map { it.id }); assertEquals("482913", repo.dao.codes().first().single().code)
        assertTrue(inbox().single().unread)

        calls.clear()
        history = """{"historyId":"12","history":[{"labelsRemoved":[{"message":{"id":"ma","threadId":"a"},"labelIds":["UNREAD"]}]}]}"""
        repo.sync()
        assertFalse(inbox().single().unread)
        assertEquals("A label change needs no download", listOf("GET history"), calls)

        calls.clear(); thread("c", "New", "Hi")
        history = """{"historyId":"13","history":[{"messagesAdded":[{"message":{"id":"mc","threadId":"c","labelIds":["INBOX"]}}]}]}"""
        repo.sync()
        assertEquals(listOf("GET history", "GET threads/c"), calls); assertEquals(2, inbox().size); assertEquals("13", repo.settings.historyId)
    }

    @Test fun `only new unread inbox mail is announced, once`() = runBlocking {
        thread("a", "Hello", "x"); repo.sync()
        assertTrue("The first sync is silent", arrived.isEmpty())
        fun added(id: String, h: Int, labels: String = "\"INBOX\",\"UNREAD\"") { history = """{"historyId":"$h","history":[{"messagesAdded":[{"message":{"id":"m$id","threadId":"$id","labelIds":[$labels]}}]}]}""" }
        thread("b", "New", "x"); added("b", 12); repo.sync(quiet = true)
        assertEquals(listOf("mb"), arrived); assertTrue(changes.last())
        history = """{"historyId":"12"}"""; calls.clear(); repo.sync(quiet = true)
        assertEquals(1, arrived.size); assertFalse("Nothing new costs one question", changes.last()); assertEquals(listOf("GET history"), calls)
        // Already read elsewhere, sent by me, or archived by a filter
        thread("c", "Read", "x", "\"INBOX\""); added("c", 13); repo.sync(quiet = true)
        thread("d", "Mine", "x", "\"SENT\",\"INBOX\",\"UNREAD\""); added("d", 14); repo.sync(quiet = true)
        thread("e", "Filtered", "x", "\"UNREAD\""); added("e", 15, "\"UNREAD\""); repo.sync(quiet = true)
        assertEquals(1, arrived.size)
        // Gmail forgot our place: only mail newer than the last sync is news
        clock += 3_600_000; thread("f", "Later", "x"); history = ""; repo.sync(quiet = true)
        assertEquals(listOf("mb", "mf"), arrived)
    }

    @Test fun `a quiet check does not flicker the screen`() = runBlocking {
        thread("a", "Hello", "x"); repo.sync()
        val seen = CopyOnWriteArrayList<SyncStatus>()
        val watch = launch(kotlinx.coroutines.Dispatchers.Unconfined) { repo.status.collect { seen += it } }
        repo.sync(quiet = true); repo.sync(quiet = true); watch.cancel()
        assertEquals(listOf(SyncStatus.IDLE), seen)
    }

    @Test fun `archive is instant, undo inside the window never reaches Gmail`() = runBlocking {
        thread("a", "Hello", "x"); repo.sync(); calls.clear()
        val u = repo.act("a", OpType.ARCHIVE)
        assertTrue(inbox().isEmpty())
        repo.flushOps(); assertTrue("Held back", posts().isEmpty())
        repo.undo(u); clock += 60_000; repo.flushOps()
        assertEquals(1, inbox().size); assertTrue(posts().isEmpty())
    }

    @Test fun `late undo is sent as the opposite`() = runBlocking {
        thread("a", "Hello", "x"); repo.sync(); calls.clear()
        val u = repo.act("a", OpType.TRASH); clock += 6_000; repo.flushOps()
        assertEquals(listOf("POST threads/a/trash"), posts())
        repo.undo(u); repo.flushOps()
        assertEquals(listOf("POST threads/a/trash", "POST threads/a/untrash", "POST threads/a/modify"), posts()); assertEquals(1, inbox().size)
    }

    @Test fun `a sync does not undo a waiting change`() = runBlocking {
        thread("a", "Hello", "x"); repo.sync(); repo.act("a", OpType.ARCHIVE)
        history = """{"historyId":"12","history":[{"messagesAdded":[{"message":{"id":"ma","threadId":"a","labelIds":["INBOX"]}}]}]}"""
        repo.sync(); assertTrue(inbox().isEmpty())
    }

    @Test fun `offline changes wait and then go out`() = runBlocking {
        thread("a", "Hello", "x"); repo.sync(); repo.act("a", OpType.ARCHIVE); clock += 6_000
        val real = server.dispatcher
        server.dispatcher = object : Dispatcher() { override fun dispatch(request: RecordedRequest) = MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST) }
        assertEquals(SyncStatus.OFFLINE, repo.sync()); assertEquals(1, repo.dao.ops().size)
        server.dispatcher = real; calls.clear(); repo.sync()
        assertEquals(listOf("POST threads/a/modify"), posts()); assertTrue(repo.dao.ops().isEmpty())
    }

    @Test fun `lost history leads to a full sync and drops what left the inbox`() = runBlocking {
        thread("a", "A", "x"); thread("b", "B", "x"); repo.sync()
        threads.remove("b"); history = ""
        repo.sync(); assertEquals(listOf("a"), inbox().map { it.id })
    }

    private suspend fun letter(): Long = repo.saveDraft(DraftEntity(to = "nora@a.example", subject = "Hi", body = "Hello")).also { repo.settings.account = "me@x.example" }

    @Test fun `nothing is sent without the button, and undo stops it`() = runBlocking {
        val id = letter(); clock += 60_000; repo.flushOutbox(); assertTrue(posts().isEmpty())
        repo.queue(id); repo.flushOutbox(); assertTrue("Undo window", posts().isEmpty())
        assertTrue(repo.unqueue(id)); clock += 60_000; repo.flushOutbox(); assertTrue(posts().isEmpty())
        repo.queue(id); clock += 6_000; repo.flushOutbox(); repo.flushOutbox()
        assertEquals(1, posts().size); assertNull(repo.dao.draft(id))
    }

    @Test fun `a connection lost mid-send is never retried by itself`() = runBlocking {
        val id = letter(); repo.queue(id); clock += 6_000
        sendReply = { MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST) }
        repo.flushOutbox(); assertEquals(DraftState.UNSURE, repo.dao.draft(id)!!.state)
        repo.flushOutbox(); assertEquals(1, posts().size)
    }

    @Test fun `replies address the right people`() = runBlocking {
        thread("a", "Hello", "Tea?"); repo.sync()
        val one = repo.dao.draft(repo.reply("ma", ReplyKind.ONE))!!
        assertEquals("Nora Feldman <nora@a.example>", one.to); assertEquals("", one.cc); assertEquals("Re: Hello", one.subject); assertEquals("<a@a>", one.inReplyTo); assertEquals("a", one.threadId)
        val all = repo.dao.draft(repo.reply("ma", ReplyKind.ALL))!!
        assertEquals("Dan <dan@a.example>", all.cc)
        val f = repo.dao.draft(repo.reply("ma", ReplyKind.FORWARD))!!
        assertEquals("", f.to); assertNull(f.threadId); assertTrue("Tea?" in f.quoteText); assertTrue(posts().isEmpty())
    }

    @Test fun `several letters make one parcel`() = runBlocking {
        thread("a", "Your order is confirmed", "Order #HB-20491. We will ship it soon.", date = clock - 9e7.toLong())
        thread("b", "Your order has shipped", "Order #HB-20491. Arriving tomorrow. Tracking number: 1Z999AA10123456784")
        thread("c", "Out for delivery today", "Tracking number: 1Z999AA10123456784. Your parcel arrives today", date = clock + 9e7.toLong())
        repo.sync()
        val o = repo.dao.allOrders().single()
        assertEquals(OrderStage.OUT_FOR_DELIVERY, o.stage); assertEquals("HB-20491", o.orderNumber); assertEquals("c", o.threadId)
    }

    @Test fun `search finds words offline`() = runBlocking {
        thread("a", "Kitchen", "The joiner comes Thursday"); repo.sync()
        assertEquals(1, repo.dao.search(MailModel.match("join")!!).first().size)
        assertEquals(1, repo.dao.search(MailModel.match("nora kitch")!!).first().size)
        assertNull(MailModel.match("from:nora")); assertEquals("a* b*", MailModel.match("a\" OR* b")?.replace("OR* ", ""))
    }

    @Test fun `reminders come the evening before`() {
        val day = LocalDate.of(2026, 12, 31)
        val o = OrderEntity("1", "t", "Shop", null, null, null, null, null, OrderStage.SHIPPED, day.toEpochDay(), null, 0)
        fun at(d: Int, h: Int, m: Int = 0) = LocalDateTime.of(2026, 12, d, h, m)
        assertEquals(at(30, 18), Reminders.due(o, at(28, 9))); assertEquals(at(30, 20), Reminders.due(o, at(30, 20)))
        assertNull(Reminders.due(o, at(30, 22))); assertNull(Reminders.due(o, at(31, 9)))
        assertNull(Reminders.due(o.copy(remind = false), at(28, 9))); assertNull(Reminders.due(o.copy(remindedFor = day.toEpochDay()), at(28, 9)))
        assertNull(Reminders.due(o.copy(stage = OrderStage.DELIVERED), at(28, 9)))
    }

    @Test fun `names cannot escape the folder`() {
        assertEquals("_etc_passwd", Repository.safeName("../../etc/passwd").removePrefix("_..")); assertEquals("attachment", Repository.safeName("..."))
    }

    /** The inbox query with a large mailbox. The phone's own opening time is shown in Settings. */
    @Test fun `inbox query stays fast with ten thousand conversations`() = runBlocking {
        db.withTransaction { repeat(10_000) { i ->
            db.dao().putThread(ThreadEntity("t$i", "S$i", "s@x", "Subject $i", "Snippet", i.toLong(), i % 3 == 0, i % 4, true, false, false, 1))
        } }
        inbox()
        val ms = (1..20).map { val t = System.nanoTime(); repo.dao.inbox(0, 150).first(); (System.nanoTime() - t) / 1e6 }.sorted()[10]
        println("MEASURED inbox query, 10,000 conversations: %.1f ms".format(ms)); assertTrue(ms < 100)
    }
}
