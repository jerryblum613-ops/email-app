package com.jerryblum.mail.data

import androidx.room.withTransaction
import com.jerryblum.mail.parse.Address
import com.jerryblum.mail.parse.Addresses
import com.jerryblum.mail.parse.OrderInfo
import com.jerryblum.mail.parse.Outgoing
import com.jerryblum.mail.parse.Part
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.net.ConnectException
import java.net.UnknownHostException
import java.time.LocalDate

object OpType {
    const val ARCHIVE = "archive"
    const val UNARCHIVE = "unarchive"
    const val TRASH = "trash"
    /** Out of the trash and back to the inbox. */
    const val UNTRASH = "untrash"
    /** Out of the trash, for mail that was already archived. */
    const val RESTORE = "restore"
    const val READ = "read"
    const val UNREAD = "unread"
}

enum class SyncStatus { IDLE, SYNCING, OFFLINE, ERROR, SIGN_IN }

/** A file on this phone, or one still in Gmail that a forward will carry along. */
@Serializable
data class DraftFile(val name: String, val mime: String, val size: Long, val path: String? = null, val key: String? = null)

class Undo(val threadId: String, val type: String, val opId: Long, val wasInInbox: Boolean)

/**
 * The single source of truth is the database. Screens read it, taps change it at once, and
 * Gmail is told afterwards.
 */
class Repository(
    private val db: MailDb,
    private val gmail: Gmail,
    val settings: Settings,
    private val files: File,
    private val now: () -> Long = System::currentTimeMillis,
    /** Unread inbox mail this phone has not seen before. Never called for the first sync. */
    private val onArrivals: suspend (List<MessageEntity>) -> Unit = {},
    /** After every sync, and whether anything on the phone changed. */
    private val onSynced: suspend (SyncStatus, Boolean) -> Unit = { _, _ -> },
) {
    val dao = db.dao()
    private val syncLock = Mutex()
    private val opLock = Mutex()
    private val sendLock = Mutex()
    private val parallel = Semaphore(8)
    private val _status = MutableStateFlow(SyncStatus.IDLE)
    val status: StateFlow<SyncStatus> = _status

    // region Sync

    /** A [quiet] sync is the live check that runs every few seconds. It shows nothing unless the outcome changes. */
    suspend fun sync(quiet: Boolean = false): SyncStatus = syncLock.withLock {
        if (!quiet) _status.value = SyncStatus.SYNCING
        var changed = !quiet
        val result = try {
            flushOps()
            val since = settings.historyId
            when (if (since == null) null else changesSince(since)) {
                null -> { everything(); changed = true }
                true -> changed = true
                false -> Unit
            }
            if (changed || now() - settings.lastSync > 60_000) settings.lastSync = now()
            SyncStatus.IDLE
        } catch (e: CancellationException) {
            if (!quiet) _status.value = SyncStatus.IDLE
            throw e
        } catch (_: SignInNeeded) {
            SyncStatus.SIGN_IN
        } catch (_: IOException) {
            SyncStatus.OFFLINE
        } catch (_: GmailError) {
            SyncStatus.ERROR
        }
        _status.value = result
        onSynced(result, changed)
        result
    }

    /** First run, or when Gmail no longer remembers our place in its history. */
    private suspend fun everything() {
        val profile = gmail.profile()
        val before = settings.lastSync
        settings.account = profile.emailAddress
        val inbox = gmail.threads("in:inbox", 100).threads.map { it.id }
        fetch(inbox)
        // Parcels are often archived long before they arrive.
        attempt { fetch(gmail.threads("category:purchases newer_than:30d", 40).threads.map { it.id }.filter { it !in inbox && dao.thread(it) == null }) }
        val oldest = inbox.mapNotNull { dao.thread(it)?.date }.minOrNull()
        val gone = dao.inboxIdsSince(if (inbox.size < 100) 0 else oldest ?: 0) - inbox.toSet()
        fetch(gone)
        if (before > 0) announce(inbox.flatMap { dao.messages(it) }.filter { it.date > before }.map { it.id })
        settings.historyId = profile.historyId
    }

    private suspend fun announce(ids: Collection<String>) {
        val fresh = ids.mapNotNull { dao.message(it) }.filter { it.has("UNREAD") && it.has("INBOX") && !it.has("SENT") }
        if (fresh.isNotEmpty()) onArrivals(fresh)
    }

    /** Applies only what changed. Returns whether anything did, or null when a full sync is needed instead. */
    private suspend fun changesSince(since: String): Boolean? {
        val changes = mutableListOf<History>()
        var page: String? = null
        var latest = since
        try {
            do {
                val r = gmail.history(since, page)
                changes += r.history
                if (r.historyId.isNotEmpty()) latest = r.historyId
                page = r.nextPageToken
            } while (page != null)
        } catch (e: GmailError) {
            if (e.status == 404) return null
            throw e
        }
        val fetch = linkedSetOf<String>()
        val touched = linkedSetOf<String>()
        db.withTransaction {
            for (h in changes) {
                h.messagesAdded.forEach { c ->
                    val known = dao.thread(c.message.threadId) != null
                    if ("DRAFT" !in c.message.labelIds && (known || "INBOX" in c.message.labelIds)) fetch += c.message.threadId
                }
                h.messagesDeleted.forEach { c -> removeMessage(c.message.id); touched += c.message.threadId }
                suspend fun relabel(c: MessageChange, change: (Set<String>) -> Set<String>) {
                    val m = dao.message(c.message.id)
                    if (m == null) { if ("INBOX" in c.message.labelIds) fetch += c.message.threadId; return }
                    dao.putMessages(listOf(m.copy(labels = Convert.labels(change(m.labelSet())))))
                    touched += m.threadId
                }
                h.labelsAdded.forEach { c -> relabel(c) { it + c.labelIds } }
                h.labelsRemoved.forEach { c -> relabel(c) { it - c.labelIds.toSet() } }
            }
            (touched - fetch).forEach { overlay(it); refile(it) }
        }
        fetch(fetch.toList())
        // Before moving our place in the history, so a crash repeats a note instead of losing it.
        announce(changes.flatMap { it.messagesAdded }.map { it.message.id }.distinct())
        if (latest != since) settings.historyId = latest
        return changes.isNotEmpty()
    }

    suspend fun older(): Boolean {
        val oldest = dao.oldestInbox() ?: return false
        val ids = gmail.threads("in:inbox before:${oldest / 1000}", 50).threads.map { it.id }
        val missing = ids.filter { dao.thread(it) == null }
        fetch(missing)
        return missing.isNotEmpty()
    }

    private suspend fun fetch(ids: List<String>) = coroutineScope {
        ids.map { id ->
            async(Dispatchers.Default) {
                parallel.withPermit {
                    try {
                        store(gmail.thread(id))
                    } catch (e: GmailError) {
                        if (e.status == 404) removeThread(id) else throw e
                    }
                }
            }
        }.awaitAll()
    }

    suspend fun store(remote: RemoteThread) {
        val all = remote.messages.filter { "DRAFT" !in it.labelIds }.map { Convert.message(it) }
        if (all.isEmpty()) return
        db.withTransaction {
            val keep = all.map { it.message.id }.toSet()
            dao.messages(remote.id).filter { it.id !in keep }.forEach { removeMessage(it.id) }
            dao.putMessages(all.map { it.message })
            dao.putBodies(all.map { it.body })
            all.forEach { c ->
                dao.putAttachments(c.attachments)
                c.code?.let { dao.putCode(it) }
                c.order?.takeIf { it.isPackage }?.let { putOrder(it, c.message) }
            }
            overlay(remote.id)
            refile(remote.id)
            dao.unindex(remote.id)
            dao.index(
                SearchEntity(
                    remote.id,
                    all.flatMap { listOf(it.message.fromName, it.message.fromEmail, it.message.to) }.distinct().joinToString(" "),
                    all.last().message.subject,
                    all.joinToString("\n") { it.body.text.take(20_000) + "\n" + it.attachments.joinToString(" ") { a -> a.name } },
                )
            )
        }
    }

    private fun MessageEntity.labelSet() = labels.trim().split(' ').filter { it.isNotEmpty() }.toSet()

    /** Re-applies taps that Gmail has not seen yet, so a sync never undoes them on screen. */
    private suspend fun overlay(threadId: String) = dao.opsFor(threadId).forEach { applyLabels(threadId, it.type) }

    private suspend fun applyLabels(threadId: String, type: String) {
        dao.putMessages(dao.messages(threadId).map { m ->
            val l = m.labelSet()
            val inbox = if ("SENT" in l) emptySet() else setOf("INBOX")
            m.copy(labels = Convert.labels(when (type) {
                OpType.ARCHIVE -> l - "INBOX"
                OpType.UNARCHIVE -> l + inbox
                OpType.TRASH -> l - "INBOX" + "TRASH"
                OpType.UNTRASH -> l - "TRASH" + inbox
                OpType.RESTORE -> l - "TRASH"
                OpType.READ -> l - "UNREAD"
                else -> l + "UNREAD"
            }))
        })
    }

    /** Rebuilds the row shown in lists from the messages behind it. */
    private suspend fun refile(threadId: String) {
        val all = dao.messages(threadId)
        if (all.isEmpty()) return dao.deleteThread(threadId)
        val live = all.filter { !it.has("TRASH") }.ifEmpty { all }
        val received = live.lastOrNull { !it.has("SENT") }
        val face = received ?: live.last()
        val last = live.last()
        dao.putThread(
            ThreadEntity(
                id = threadId,
                sender = if (received == null) "To " + (Addresses.parse(face.to).firstOrNull()?.let { it.name.ifEmpty { it.email } } ?: "nobody") else face.fromName,
                senderEmail = face.fromEmail,
                subject = live.first().subject.ifEmpty { "No subject" },
                snippet = (if (last.has("SENT") && received != null) "You: " else "") + last.snippet,
                date = last.date,
                unread = live.any { it.has("UNREAD") },
                section = face.section,
                inInbox = live.any { it.has("INBOX") && !it.has("TRASH") },
                trashed = all.all { it.has("TRASH") || it.has("SPAM") },
                hasAttachment = live.any { m -> dao.attachments(m.id).any { it.cid == null } },
                messageCount = live.size,
            )
        )
    }

    private suspend fun removeMessage(id: String) {
        dao.attachments(id).forEach { a -> a.localPath?.let { File(it).delete() } }
        dao.deleteMessage(id); dao.deleteBody(id); dao.deleteAttachments(id); dao.deleteCode(id)
    }

    private suspend fun removeThread(id: String) = db.withTransaction {
        dao.messages(id).forEach { removeMessage(it.id) }
        dao.deleteThread(id)
        dao.unindex(id)
    }

    /** Several messages describe one parcel. Join them by number, or by shop when only one is open. */
    private suspend fun putOrder(o: OrderInfo, m: MessageEntity) {
        val all = dao.allOrders()
        val recent = 21 * 86_400_000L
        val old = all.firstOrNull { o.trackingNumber != null && it.trackingNumber == o.trackingNumber }
            ?: all.firstOrNull { o.orderNumber != null && it.orderNumber == o.orderNumber && it.merchant.equals(o.merchant, true) }
            ?: all.firstOrNull { it.threadId == m.threadId }
            ?: all.filter {
                it.merchant.equals(o.merchant, true) && kotlin.math.abs(it.updated - m.date) < recent &&
                    (it.orderNumber == null || o.orderNumber == null) && (it.trackingNumber == null || o.trackingNumber == null)
            }.singleOrNull()
        val newer = old == null || m.date >= old.updated
        fun <T> pick(new: T?, before: T?): T? = if (newer) new ?: before else before ?: new
        dao.putOrder(
            OrderEntity(
                id = old?.id ?: m.id,
                threadId = if (newer) m.threadId else old!!.threadId,
                merchant = old?.merchant ?: o.merchant,
                item = pick(o.item, old?.item),
                imageUrl = pick(o.imageUrl, old?.imageUrl),
                orderNumber = pick(o.orderNumber, old?.orderNumber),
                trackingNumber = pick(o.trackingNumber, old?.trackingNumber),
                trackingUrl = pick(o.trackingUrl, old?.trackingUrl),
                stage = maxOf(o.stage, old?.stage ?: 0),
                expectedDay = pick(o.expected?.toEpochDay(), old?.expectedDay),
                window = pick(o.window, old?.window),
                updated = maxOf(m.date, old?.updated ?: 0),
                remind = old?.remind ?: true,
                remindedFor = old?.remindedFor,
            )
        )
    }

    // endregion

    // region Actions: the screen changes first, Gmail hears after the undo window

    suspend fun act(threadId: String, type: String): Undo {
        val was = dao.thread(threadId)?.inInbox == true
        val wait = if (type == OpType.ARCHIVE || type == OpType.TRASH) UNDO_MS else 0
        val op = db.withTransaction {
            applyLabels(threadId, type)
            refile(threadId)
            dao.addOp(OpEntity(threadId = threadId, type = type, notBefore = now() + wait))
        }
        return Undo(threadId, type, op, was)
    }

    suspend fun undo(u: Undo) {
        val reverse = when {
            u.type == OpType.ARCHIVE -> OpType.UNARCHIVE
            u.wasInInbox -> OpType.UNTRASH
            else -> OpType.RESTORE
        }
        db.withTransaction { applyLabels(u.threadId, reverse); refile(u.threadId) }
        opLock.withLock {
            // If Gmail was already told, tell it the opposite. Otherwise it never needs to know.
            if (dao.deleteOp(u.opId) == 0) dao.addOp(OpEntity(threadId = u.threadId, type = reverse, notBefore = now()))
        }
    }

    suspend fun markRead(threadId: String) {
        if (dao.thread(threadId)?.unread == true) act(threadId, OpType.READ)
    }

    suspend fun flushOps() = opLock.withLock {
        val held = mutableSetOf<String>()
        for (op in dao.ops()) {
            // Keep each conversation's changes in order.
            if (op.threadId in held || op.notBefore > now()) { held += op.threadId; continue }
            try {
                val t = op.threadId
                when (op.type) {
                    OpType.ARCHIVE -> gmail.modify(t, emptyList(), listOf("INBOX"))
                    OpType.UNARCHIVE -> gmail.modify(t, listOf("INBOX"), emptyList())
                    OpType.TRASH -> gmail.trash(t)
                    OpType.UNTRASH -> { gmail.untrash(t); gmail.modify(t, listOf("INBOX"), emptyList()) }
                    OpType.RESTORE -> gmail.untrash(t)
                    OpType.READ -> gmail.modify(t, emptyList(), listOf("UNREAD"))
                    OpType.UNREAD -> gmail.modify(t, listOf("UNREAD"), emptyList())
                }
            } catch (e: GmailError) {
                if (e.status !in setOf(400, 404)) throw e
            }
            dao.deleteOp(op.id)
        }
    }

    // endregion

    // region Search

    /** Null when the phone could not ask Gmail. Local results are shown either way. */
    suspend fun searchGmail(query: String): List<String>? = try {
        val ids = gmail.threads(query, 30).threads.map { it.id }
        fetch(ids.filter { dao.thread(it) == null })
        ids
    } catch (_: IOException) { null } catch (_: GmailError) { null } catch (_: SignInNeeded) { null }

    // endregion

    // region Attachments

    suspend fun download(key: String): File = withContext(Dispatchers.IO) {
        val a = dao.attachment(key) ?: throw IOException("Attachment is gone")
        a.localPath?.let { p -> File(p).takeIf(File::exists)?.let { return@withContext it } }
        val bytes = try {
            gmail.attachment(a.messageId, a.remoteId)
        } catch (e: GmailError) {
            // Attachment ids can go stale. Look the part up again.
            val fresh = Convert.message(gmail.message(a.messageId)).attachments.firstOrNull { it.key == key } ?: throw e
            gmail.attachment(a.messageId, fresh.remoteId)
        }
        val dir = File(files, "attachments/" + a.messageId + "/" + key.substringAfter('/').replace('.', '_')).apply { mkdirs() }
        val file = File(dir, safeName(a.name))
        val part = File(dir, ".part")
        part.writeBytes(bytes)
        if (!part.renameTo(file)) throw IOException("Could not save the file")
        dao.setAttachmentPath(key, file.path)
        file
    }

    // endregion

    // region Writing

    suspend fun saveDraft(d: DraftEntity): Long {
        val id = dao.putDraft(d.copy(updated = now()))
        return if (d.id != 0L) d.id else id
    }

    suspend fun discardDraft(id: Long) {
        dao.deleteDraft(id)
        draftDir(id).deleteRecursively()
    }

    fun draftDir(id: Long) = File(files, "drafts/$id")

    /** Called only from the Send button. */
    suspend fun queue(id: Long) {
        dao.draft(id)?.let { dao.putDraft(it.copy(state = DraftState.QUEUED, sendAfter = now() + UNDO_MS)) }
    }

    /** Takes a message back before it leaves. False when it is already on its way. */
    suspend fun unqueue(id: Long): Boolean = dao.moveDraft(id, DraftState.QUEUED, DraftState.EDITING) == 1

    /** After a crash mid-send we cannot know if it left, so we ask instead of sending twice. */
    suspend fun recoverInterruptedSends() = sendLock.withLock {
        dao.draftsIn(DraftState.SENDING).forEach { dao.setDraftState(it.id, DraftState.UNSURE) }
    }

    /** Sends what the user has already told us to send. Returns false when the phone is offline. */
    suspend fun flushOutbox(): Boolean = sendLock.withLock {
        for (d in dao.draftsIn(DraftState.QUEUED).filter { it.sendAfter <= now() }) {
            val mail = try {
                compose(d)
            } catch (_: IOException) { return false } catch (_: SignInNeeded) { return false } catch (_: GmailError) {
                dao.setDraftState(d.id, DraftState.FAILED); continue
            }
            if (dao.moveDraft(d.id, DraftState.QUEUED, DraftState.SENDING) == 0) continue
            try {
                val sent = gmail.send(mail, d.threadId)
                discardDraft(d.id)
                attempt { fetch(listOf(sent.threadId)) }
            } catch (e: CancellationException) {
                kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { dao.setDraftState(d.id, DraftState.UNSURE) }
                throw e
            } catch (_: SignInNeeded) {
                dao.setDraftState(d.id, DraftState.QUEUED); _status.value = SyncStatus.SIGN_IN; return false
            } catch (e: GmailError) {
                dao.setDraftState(d.id, if (e.status == 401 || e.status == 429) DraftState.QUEUED else if (e.status >= 500) DraftState.UNSURE else DraftState.FAILED)
                if (e.status == 401 || e.status == 429) return false
            } catch (e: IOException) {
                val neverLeft = e is UnknownHostException || e is ConnectException
                dao.setDraftState(d.id, if (neverLeft) DraftState.QUEUED else DraftState.UNSURE)
                if (neverLeft) return false
            }
        }
        true
    }

    private suspend fun compose(d: DraftEntity): Outgoing {
        val parts = filesOf(d).map { f ->
            val file = f.path?.let(::File) ?: download(f.key!!)
            Part(f.name, f.mime, file.length()) { file.inputStream() }
        }
        val quoted = d.quoteText.isNotEmpty() || d.quoteHtml.isNotEmpty()
        val text = if (d.quoteText.isEmpty()) d.body else d.body + "\n\n" + d.quoteText
        val html = if (!quoted) null else "<div>" + escape(d.body) + "</div><br>" + d.quoteHtml
        return Outgoing(
            from = Address("", settings.account.orEmpty()),
            to = Addresses.parse(d.to), cc = Addresses.parse(d.cc), bcc = Addresses.parse(d.bcc),
            subject = d.subject, text = text, html = html,
            inReplyTo = d.inReplyTo, references = d.references, parts = parts,
        )
    }

    /** Prepares a reply or forward as a draft. Nothing is sent. */
    suspend fun reply(messageId: String, kind: ReplyKind): Long {
        val m = dao.message(messageId) ?: return saveDraft(DraftEntity())
        val body = dao.body(messageId)
        val me = settings.account.orEmpty()
        val sentByMe = m.has("SENT")
        val sender = if (sentByMe) Addresses.parse(m.to) else Addresses.parse(m.replyTo).ifEmpty { listOf(Address(m.fromName, m.fromEmail)) }
        val others = if (kind != ReplyKind.ALL) emptyList() else (if (sentByMe) emptyList() else Addresses.parse(m.to)) + Addresses.parse(m.cc)
        val cc = others.filter { o -> !o.email.equals(me, true) && sender.none { it.email.equals(o.email, true) } }.distinctBy { it.email.lowercase() }
        val whenSent = java.time.format.DateTimeFormatter.ofPattern("d MMMM yyyy 'at' HH:mm")
            .format(java.time.Instant.ofEpochMilli(m.date).atZone(java.time.ZoneId.systemDefault()))
        val original = body?.html?.let { org.jsoup.Jsoup.parse(it).body().html() } ?: escape(body?.text.orEmpty())
        val who = Address(m.fromName, m.fromEmail).toString()
        val refs = (m.references + " " + m.rfcId).trim()
        if (kind == ReplyKind.FORWARD) {
            val head = listOf("From: $who", "Date: $whenSent", "Subject: ${m.subject}", "To: ${m.to}")
            return saveDraft(DraftEntity(
                subject = prefixed("Fwd: ", m.subject),
                quoteText = "---------- Forwarded message ---------\n" + head.joinToString("\n") + "\n\n" + body?.text.orEmpty(),
                quoteHtml = "<div class=\"gmail_quote\">---------- Forwarded message ---------<br>" + head.joinToString("<br>") { escape(it) } + "<br><br>" + original + "</div>",
                attachments = json.encodeToString(dao.attachments(messageId).filter { it.cid == null }.map { DraftFile(it.name, it.mime, it.size, key = it.key) }),
            ))
        }
        return saveDraft(DraftEntity(
            to = sender.joinToString(", "), cc = cc.joinToString(", "), subject = prefixed("Re: ", m.subject),
            quoteText = "On $whenSent, $who wrote:\n" + body?.text.orEmpty().lines().joinToString("\n") { "> $it" },
            quoteHtml = "<div class=\"gmail_quote\">On $whenSent, ${escape(who)} wrote:<br><blockquote style=\"margin:0 0 0 .8ex;border-left:1px solid #ccc;padding-left:1ex\">$original</blockquote></div>",
            threadId = m.threadId, inReplyTo = m.rfcId, references = refs,
        ))
    }

    fun filesOf(d: DraftEntity): List<DraftFile> = runCatching { json.decodeFromString<List<DraftFile>>(d.attachments) }.getOrDefault(emptyList())
    fun encode(f: List<DraftFile>) = json.encodeToString(f)

    // endregion

    suspend fun wipe() = withContext(Dispatchers.IO) {
        syncLock.withLock { opLock.withLock { sendLock.withLock {
            db.clearAllTables()
            settings.clear()
            files.listFiles { f -> f.name == "attachments" || f.name == "drafts" }?.forEach { it.deleteRecursively() }
            _status.value = SyncStatus.IDLE
        } } }
    }

    companion object {
        const val UNDO_MS = 5_000L
        private val json = Json { ignoreUnknownKeys = true }

        fun prefixed(p: String, s: String) = if (s.startsWith(p.trim(), true)) s else p + s
        fun escape(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("\n", "<br>")

        /** A sender chooses the name, so it must not be able to choose the folder. */
        fun safeName(name: String) = name.replace(Regex("""[/\\:*?"<>|\p{Cntrl}]"""), "_").trimStart('.').takeLast(120).ifBlank { "attachment" }
    }
}

enum class ReplyKind { ONE, ALL, FORWARD }
