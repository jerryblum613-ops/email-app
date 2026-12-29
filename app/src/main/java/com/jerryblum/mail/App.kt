package com.jerryblum.mail

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.os.SystemClock
import androidx.work.Configuration
import com.jerryblum.mail.data.Auth
import com.jerryblum.mail.data.Gmail
import com.jerryblum.mail.data.MailDb
import com.jerryblum.mail.data.OpType
import com.jerryblum.mail.data.Repository
import com.jerryblum.mail.data.Settings
import com.jerryblum.mail.data.SyncStatus
import com.jerryblum.mail.data.attempt
import com.jerryblum.mail.work.Alerts
import com.jerryblum.mail.work.Live
import com.jerryblum.mail.work.MailWork
import com.jerryblum.mail.work.ReminderWork
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.Cache
import okhttp3.CookieJar
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

class App : Application(), Configuration.Provider {
    val graph by lazy { Graph(this) }

    /** Background work starts when first needed, not while the inbox is trying to open. */
    override val workManagerConfiguration get() = Configuration.Builder().build()

    override fun onCreate() {
        super.onCreate()
        if (graph.settings.account != null) graph.scope.launch {
            graph.repo.recoverInterruptedSends()
            MailWork.schedule(this@App)
        }
    }
}

val Context.graph: Graph get() = (applicationContext as App).graph

class Graph(private val app: Context) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val settings = Settings(app)
    val auth = Auth(app, settings)
    private val http = OkHttpClient.Builder()
        .callTimeout(90, TimeUnit.SECONDS).writeTimeout(60, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false).cookieJar(CookieJar.NO_COOKIES).build()

    /** Pictures in mail. No account, no cookies, no referrer, and kept for offline reading. */
    val pictures = OkHttpClient.Builder()
        .callTimeout(20, TimeUnit.SECONDS)
        .cookieJar(CookieJar.NO_COOKIES)
        .cache(Cache(File(app.cacheDir, "pictures"), 150L shl 20))
        .addNetworkInterceptor { chain ->
            val r = chain.proceed(chain.request().newBuilder().header("User-Agent", "Mozilla/5.0").removeHeader("Referer").build())
            r.newBuilder().removeHeader("Pragma").removeHeader("Set-Cookie").removeHeader("Vary").header("Cache-Control", "max-age=7776000").build()
        }.build()

    private val gmail = Gmail(http, auth)
    suspend fun whoAmI() = gmail.profile().emailAddress

    /** True while the inbox is on screen. New mail simply appears there, so no notification is needed. */
    @Volatile var visible = false
    val alerts = Alerts(app, settings)

    val repo: Repository = Repository(MailDb.open(app), gmail, settings, app.filesDir,
        onArrivals = { if (!visible) alerts.arrived(it, repo.dao) },
        onSynced = { status, changed ->
            if (changed) { ReminderWork.reschedule(app); alerts.tidy(repo.dao) }
            if (status == SyncStatus.SIGN_IN || status == SyncStatus.IDLE) alerts.signIn(status == SyncStatus.SIGN_IN, visible)
        })
    private val checking = Mutex()
    private var checkedAt = 0L

    /** The live check. Safe to call from anywhere, as often as you like: it paces itself. */
    suspend fun check() = scope.launch { checkNow() }.join()

    /** Runs on its own, so a caller that stops waiting can never cut a message off mid-send. */
    private suspend fun checkNow() = checking.withLock {
        val gap = when (repo.status.value) { SyncStatus.SIGN_IN -> 5 * 60_000; SyncStatus.ERROR -> 60_000; else -> 8_000 }
        if (settings.account == null || (checkedAt != 0L && SystemClock.elapsedRealtime() - checkedAt < gap)) return@withLock
        try { repo.sync(quiet = true); repo.flushOutbox() } finally { checkedAt = SystemClock.elapsedRealtime() }
    }

    val online: StateFlow<Boolean> = callbackFlow {
        val cm = app.getSystemService(ConnectivityManager::class.java)
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { trySend(true) }
            override fun onLost(network: Network) { trySend(cm.activeNetwork != null) }
        }
        trySend(cm.activeNetwork != null)
        cm.registerDefaultNetworkCallback(cb)
        awaitClose { cm.unregisterNetworkCallback(cb) }
    }.stateIn(scope, SharingStarted.WhileSubscribed(5_000), true)

    fun sync() { scope.launch { if (repo.status.value != SyncStatus.SYNCING) { repo.sync(); repo.flushOutbox() } } }

    /** Applies a change on screen now and tells Gmail once the undo window has passed. */
    suspend fun act(threadId: String, type: String) = repo.act(threadId, type).also { alerts.tidy(repo.dao); flushSoon(type == OpType.ARCHIVE || type == OpType.TRASH) }

    fun flushSoon(afterUndo: Boolean) {
        MailWork.flush(app)
        scope.launch {
            if (afterUndo) delay(Repository.UNDO_MS + 200)
            attempt { runCatchingSignIn { repo.flushOps() } }
        }
    }

    fun sendSoon() {
        MailWork.flush(app)
        scope.launch { delay(Repository.UNDO_MS + 200); repo.flushOutbox() }
    }

    suspend fun signOut() {
        Live.stop(app)
        MailWork.cancel(app)
        auth.signOut()
        repo.wipe()
        alerts.clear()
        attempt { pictures.cache?.evictAll() }
        File(app.cacheDir, "shared").deleteRecursively()
    }

    private suspend fun runCatchingSignIn(block: suspend () -> Unit) = try { block() } catch (_: com.jerryblum.mail.data.SignInNeeded) { }
}
