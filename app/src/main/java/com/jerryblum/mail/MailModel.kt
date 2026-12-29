package com.jerryblum.mail

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.jerryblum.mail.data.AttachmentEntity
import com.jerryblum.mail.data.DraftEntity
import com.jerryblum.mail.data.DraftFile
import com.jerryblum.mail.data.DraftState
import com.jerryblum.mail.data.GmailError
import com.jerryblum.mail.data.OpType
import com.jerryblum.mail.data.Repository
import com.jerryblum.mail.data.Section
import com.jerryblum.mail.data.SignInNeeded
import com.jerryblum.mail.data.attempt
import com.jerryblum.mail.parse.Addresses
import com.jerryblum.mail.ui.ComposeState
import com.jerryblum.mail.ui.InboxState
import com.jerryblum.mail.ui.SearchState
import com.jerryblum.mail.ui.ThreadState
import com.jerryblum.mail.ui.settled
import com.jerryblum.mail.work.MailWork
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

class Notice(val text: String, val action: String? = "Undo", val lastsFor: Long = Repository.UNDO_MS, val onAction: () -> Unit = {})

/** Lives as long as the activity, so coming back to the inbox never reloads it. */
@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class MailModel(app: Application) : AndroidViewModel(app) {
    private val graph = app.graph
    private val repo = graph.repo
    private val dao = repo.dao

    val signedIn = MutableStateFlow(graph.settings.account != null)
    val notice = MutableStateFlow<Notice?>(null)
    private val section = MutableStateFlow(Section.IMPORTANT)
    private val limit = MutableStateFlow(150)
    private val synced = MutableStateFlow(graph.settings.lastSync > 0)
    private var olderJob: Job? = null

    private fun <T> Flow<T>.held(initial: T): StateFlow<T> = stateIn(viewModelScope, SharingStarted.Eagerly, initial)

    val orders = dao.orders().map<_, List<com.jerryblum.mail.data.OrderEntity>?> { it }.held(null)
    val orderMail = dao.inbox(Section.ORDERS, 100).held(emptyList())
    val codes = dao.codes().map<_, List<com.jerryblum.mail.data.CodeEntity>?> { it }.held(null)

    private data class Page(val section: Int, val rows: List<com.jerryblum.mail.data.ThreadEntity>)
    private val page = combine(section, limit) { s, l -> s to l }.flatMapLatest { (s, l) -> dao.inbox(s, l).map { Page(s, it) } }

    val inbox: StateFlow<InboxState> = combine(
        page,
        dao.unreadImportant(),
        combine(orders, dao.drafts()) { o, d -> o.orEmpty() to d },
        combine(repo.status, graph.online, synced) { s, o, y -> Triple(s, o, y) },
    ) { p, unread, (orders, drafts), (status, online, synced) ->
        InboxState(p.section, p.rows, unread, orders, drafts, status, online, synced)
    }.held(InboxState(synced = synced.value))

    init {
        viewModelScope.launch { repo.status.collect { if (graph.settings.lastSync > 0) synced.value = true } }
        viewModelScope.launch {
            var before = true
            graph.online.collect { now -> if (now && !before) refresh(); before = now }
        }
    }

    fun refresh() { if (signedIn.value) graph.sync() }

    fun onSignedIn() {
        signedIn.value = true
        MailWork.schedule(getApplication())
        com.jerryblum.mail.work.Live.start(getApplication())
        graph.sync()
    }

    fun signOut() = viewModelScope.launch {
        graph.signOut()
        synced.value = false
        signedIn.value = false
    }

    fun section(s: Int) { limit.value = 150; section.value = s }

    fun more() {
        val rows = inbox.value.rows ?: return
        if (rows.size >= limit.value) { limit.update { it + 150 }; return }
        if (olderJob?.isActive == true || !graph.online.value || !synced.value) return
        olderJob = viewModelScope.launch {
            attempt { try { repo.older() } catch (_: SignInNeeded) { } }
            delay(3_000)
        }
    }

    fun act(threadId: String, type: String) = viewModelScope.launch {
        val undo = graph.act(threadId, type)
        val text = when (type) { OpType.ARCHIVE -> "Archived"; OpType.TRASH -> "Moved to Trash"; else -> return@launch }
        notice.value = Notice(text) {
            viewModelScope.launch { repo.undo(undo); graph.flushSoon(false) }
        }
    }

    fun read(threadId: String) = viewModelScope.launch {
        if (dao.thread(threadId)?.unread == true) graph.act(threadId, OpType.READ)
    }

    // region Reading

    private val loading = MutableStateFlow(emptySet<String>())
    private val failed = MutableStateFlow(emptySet<String>())

    fun thread(id: String): Flow<ThreadState> = combine(
        dao.threadFlow(id), dao.messagesFlow(id), dao.bodiesFlow(id), dao.attachmentsFlow(id), combine(loading, failed) { l, f -> l to f },
    ) { t, m, b, a, (l, f) ->
        ThreadState(t, m, b.associateBy { it.messageId }, a.groupBy { it.messageId }, graph.settings.account.orEmpty(), graph.settings.pictures, l, f)
    }

    fun open(a: AttachmentEntity, show: (File) -> Unit) = viewModelScope.launch {
        if (a.key in loading.value) return@launch
        loading.update { it + a.key }; failed.update { it - a.key }
        try {
            show(repo.download(a.key))
        } catch (_: IOException) { failed.update { it + a.key } } catch (_: GmailError) { failed.update { it + a.key } } catch (_: SignInNeeded) { failed.update { it + a.key } } finally {
            loading.update { it - a.key }
        }
    }

    // endregion

    // region Search

    private val query = MutableStateFlow("")
    private val remote = MutableStateFlow<Triple<String, List<String>?, Boolean>>(Triple("", null, false))
    private var searchJob: Job? = null

    val search: StateFlow<SearchState> = combine(query, remote) { q, r -> q to r }.flatMapLatest { (q, r) ->
        val match = match(q)
        if (q.isBlank()) return@flatMapLatest flowOf(SearchState(q))
        val local = if (match == null) flowOf(emptyList()) else dao.search(match)
        val mine = r.first == q
        val far = if (mine && r.second != null) dao.threadsByIds(r.second!!.take(500)) else flowOf(emptyList())
        combine(local, far) { a, b -> SearchState(q, (a + b).distinctBy { it.id }.sortedByDescending { it.date }, !mine, mine && r.second == null) }
    }.held(SearchState())

    fun search(q: String) {
        query.value = q
        searchJob?.cancel()
        if (q.isBlank()) return
        searchJob = viewModelScope.launch {
            delay(350)
            remote.value = Triple(q, repo.searchGmail(q.trim()), true)
        }
    }

    // endregion

    // region Orders

    fun remind(id: String, on: Boolean) = viewModelScope.launch {
        dao.setRemind(id, on)
        com.jerryblum.mail.work.ReminderWork.reschedule(getApplication())
    }

    // endregion

    // region Writing

    suspend fun reply(messageId: String, kind: com.jerryblum.mail.data.ReplyKind) = repo.reply(messageId, kind)

    val settings get() = graph.settings
    fun live(on: Boolean) { graph.settings.live = on; getApplication<Application>().let { if (on) com.jerryblum.mail.work.Live.start(it) else com.jerryblum.mail.work.Live.stop(it) } }
    val pictures: Boolean get() = graph.settings.pictures
    fun pictures(on: Boolean) { graph.settings.pictures = on }
    val openings get() = graph.settings.openings
    val account get() = graph.settings.account.orEmpty()

    fun queued(draftId: Long, reopen: () -> Unit) {
        notice.value = Notice(if (graph.online.value) "Sending" else "Will send when online") {
            viewModelScope.launch { if (repo.unqueue(draftId)) reopen() else notice.value = Notice("Already sent", null) }
        }
    }

    // endregion

    companion object {
        /** Turns typed words into a safe full-text query. Gmail operators are left to Gmail. */
        fun match(q: String): String? {
            if (Regex("""\b\w+:\S""").containsMatchIn(q)) return null
            val words = q.split(Regex("""[^\p{L}\p{N}]+""")).filter { it.isNotEmpty() }
            return if (words.isEmpty()) null else words.joinToString(" ") { "$it*" }
        }
    }
}

/** One letter being written. Saved to the phone as you type. [fresh] means a reply or forward just begun, not a draft kept earlier. */
class DraftModel(app: Application, private var id: Long, private val fresh: Boolean = false) : AndroidViewModel(app) {
    private val graph = app.graph
    private val repo = graph.repo
    private var draft = DraftEntity(id = id)
    private var original = ComposeState()
    private var saving: Job? = null
    private var finished = false
    val state = MutableStateFlow<ComposeState?>(if (id == 0L) ComposeState() else null)

    init {
        if (id != 0L) viewModelScope.launch {
            // A letter waiting to go out comes back to the desk when opened.
            repo.unqueue(id)
            val d = repo.dao.draft(id)
            if (d != null && d.state != DraftState.SENDING) draft = d
            original = ComposeState(
                Addresses.parse(draft.to), Addresses.parse(draft.cc), Addresses.parse(draft.bcc), subject = draft.subject, body = draft.body, quote = draft.quoteText,
                files = repo.filesOf(draft), isReply = draft.threadId != null,
                problem = when (draft.state) {
                    DraftState.UNSURE -> "The connection dropped while sending. Check your Sent mail before sending this again."
                    DraftState.FAILED -> "Gmail would not accept this. Check the addresses and attachments."
                    else -> null
                },
            )
            state.value = original
        }
    }

    fun change(s: ComposeState) {
        state.value = s.copy(problem = null, saved = false)
        saving?.cancel()
        saving = viewModelScope.launch { delay(400); save(); state.update { it?.copy(saved = true) } }
    }

    private suspend fun save() {
        val s = state.value ?: return
        draft = draft.copy(
            to = s.to.joinToString(", "), cc = s.cc.joinToString(", "), bcc = s.bcc.joinToString(", "), subject = s.subject, body = s.body,
            attachments = repo.encode(s.files), state = DraftState.EDITING,
        )
        id = repo.saveDraft(draft)
        draft = draft.copy(id = id)
    }

    fun dropQuote() {
        draft = draft.copy(quoteText = "", quoteHtml = "")
        state.value?.let { change(it.copy(quote = "")) }
    }

    /** Keeps anything written. An untouched reply or an empty page leaves nothing behind. */
    fun close() {
        if (finished) return
        finished = true
        saving?.cancel()
        val s = state.value?.settled() ?: return
        state.value = s
        val blank = s.subject.isBlank() && s.body.isBlank() && s.to.isEmpty() && s.cc.isEmpty() && s.bcc.isEmpty() && s.files.isEmpty()
        val untouched = s.body.isBlank() && s.copy(saved = false) == original.copy(saved = false)
        graph.scope.launch {
            when {
                blank || (fresh && untouched) -> if (id != 0L) repo.discardDraft(id)
                !untouched -> save()
            }
        }
    }

    fun send(done: (Long) -> Unit) {
        if (finished) return
        val s = state.value?.settled() ?: return
        state.value = s
        s.typing.firstOrNull { it.isNotBlank() }?.let { state.value = s.copy(problem = "“${it.trim()}” is not a complete address."); return }
        if (s.to.isEmpty() && s.cc.isEmpty() && s.bcc.isEmpty()) { state.value = s.copy(problem = "Add an address first."); return }
        if (s.files.sumOf { it.size } > MAX) { state.value = s.copy(problem = "Attachments are over Gmail’s 25 MB limit."); return }
        finished = true
        saving?.cancel()
        viewModelScope.launch { save(); repo.queue(id); graph.sendSoon(); done(id) }
    }

    fun attach(uris: List<Uri>) = viewModelScope.launch {
        if (id == 0L) save()
        val app = getApplication<Application>()
        val added = withContext(Dispatchers.IO) {
            uris.mapNotNull { uri ->
                runCatching {
                    var name = "attachment"
                    app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) name = it.getString(0) ?: name }
                    val dir = File(repo.draftDir(id), System.nanoTime().toString()).apply { mkdirs() }
                    val file = File(dir, Repository.safeName(name))
                    app.contentResolver.openInputStream(uri)!!.use { input -> file.outputStream().use { input.copyTo(it) } }
                    DraftFile(name, app.contentResolver.getType(uri) ?: "application/octet-stream", file.length(), path = file.path)
                }.getOrNull()
            }
        }
        val s = state.value ?: return@launch
        change(s.copy(files = s.files + added))
        if (added.size < uris.size) state.update { it?.copy(problem = "One of those files could not be opened.") }
    }

    fun remove(f: DraftFile) {
        f.path?.let { File(it).delete() }
        state.value?.let { change(it.copy(files = it.files - f)) }
    }

    companion object { const val MAX = 25_000_000L * 3 / 4 }
}
