package com.jerryblum.mail

import android.app.Activity
import android.app.Application
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.PersistableBundle
import android.os.Process
import android.os.SystemClock
import android.view.accessibility.AccessibilityManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.ReportDrawnWhen
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.google.android.gms.common.api.ApiException
import com.jerryblum.mail.data.OpType
import com.jerryblum.mail.data.SignInNeeded
import com.jerryblum.mail.ui.*
import com.jerryblum.mail.work.Alerts
import com.jerryblum.mail.work.Live
import com.jerryblum.mail.work.ReminderWork
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

@Serializable object InboxPage
@Serializable data class ThreadPage(val id: String)
@Serializable object OrdersPage
@Serializable object CodesPage
@Serializable object SearchPage
@Serializable object SettingsPage
@Serializable data class WritePage(val draftId: Long = 0, val fresh: Boolean = false)

class MainActivity : ComponentActivity() {
    private val model: MailModel by viewModels()
    private val asked = MutableStateFlow<Any?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        val splash = installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.isNavigationBarContrastEnforced = false
        // The saved inbox is ready in a few frames. Hold the splash that long, never longer.
        val since = SystemClock.uptimeMillis()
        splash.setKeepOnScreenCondition { model.signedIn.value && model.inbox.value.rows == null && SystemClock.uptimeMillis() - since < 600 }
        if (savedInstanceState == null) take(intent)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                graph.visible = true
                try {
                    // After the inbox is up, so opening stays fast.
                    delay(1_500); Live.start(this@MainActivity)
                    while (true) { delay(15_000); graph.scope.launch { graph.check() } }
                } finally { graph.visible = false }
            }
        }
        setContent {
            MailTheme {
                val signedIn by model.signedIn.collectAsStateWithLifecycle()
                if (signedIn) Mail(model, asked) else SignIn(model)
            }
        }
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); take(intent) }
    private fun take(intent: Intent?) {
        when (intent?.action) {
            ReminderWork.ACTION_ORDERS -> asked.value = OrdersPage
            Alerts.ACTION_THREAD -> intent.data?.schemeSpecificPart?.let { asked.value = ThreadPage(it) }
        }
    }

    /** Icon tap to inbox on screen, measured on every cold start and kept on the phone. */
    fun inboxDrawn() {
        if (!measured.compareAndSet(false, true)) return
        val ms = SystemClock.uptimeMillis() - Process.getStartUptimeMillis()
        // The process may have been started earlier by background sync. That is not an opening.
        if (ms < 10_000) lifecycleScope.launch { graph.settings.apply { openings = openings + ms.toInt() } }
    }

    companion object { private val measured = AtomicBoolean() }
}

@Composable
private fun rememberSignIn(onProblem: (String?) -> Unit, onBusy: (Boolean) -> Unit, onDone: suspend () -> Unit): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val auth = context.graph.auth
    fun explain(e: Exception) = when ((e as? ApiException)?.statusCode) {
        7, 15 -> "This phone is offline. Connect, then try again."
        10 -> "Google does not recognise this app yet. The package name or fingerprint in Google Cloud does not match."
        else -> "Google did not grant access. Please try again."
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        if (r.resultCode != Activity.RESULT_OK) { onBusy(false); onProblem(null); return@rememberLauncherForActivityResult }
        scope.launch {
            try { auth.finish(r.data); onDone() } catch (e: ApiException) { onProblem(explain(e)) } catch (e: SignInNeeded) { onProblem(explain(e)) }
            onBusy(false)
        }
    }
    return {
        onBusy(true); onProblem(null)
        scope.launch {
            try {
                val ask = auth.begin()
                if (ask != null) launcher.launch(IntentSenderRequest.Builder(ask.intentSender).build()) else { onDone(); onBusy(false) }
            } catch (e: ApiException) { onProblem(explain(e)); onBusy(false) } catch (e: SignInNeeded) { onProblem(explain(e)); onBusy(false) }
        }
    }
}

@Composable
private fun SignIn(model: MailModel) {
    var problem by rememberSaveable { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val start = rememberSignIn({ problem = it }, { busy = it }) {
        // One small question to Gmail tells us whose mail this is, then the inbox takes over.
        val graph = context.graph
        val name = runCatching { graph.whoAmI() }
        name.onSuccess { graph.settings.account = it; model.onSignedIn() }
            .onFailure { problem = if (it is java.io.IOException) "This phone is offline. Connect, then try again." else "Gmail did not answer. Check that the Gmail API is turned on in your Google Cloud project." }
    }
    WelcomeScreen(problem, busy, start)
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun Mail(model: MailModel, askedFor: MutableStateFlow<Any?>) {
    val nav = rememberNavController()
    val context = LocalContext.current
    val reduced = LocalReducedMotion.current
    val asked by askedFor.collectAsStateWithLifecycle()
    LaunchedEffect(asked) {
        val page = asked ?: return@LaunchedEffect
        askedFor.value = null
        // Opens on top, so a letter being written is still there on the way back.
        nav.navigate(page)
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) context.unrestrict() }
    LaunchedEffect(Unit) {
        val settings = context.graph.settings
        if (settings.alertsAsked) return@LaunchedEffect
        delay(1_200)
        settings.alertsAsked = true
        if (ReminderWork.allowed(context)) context.unrestrict() else ask.launch(android.Manifest.permission.POST_NOTIFICATIONS)
    }
    LifecycleStartEffect(Unit) { model.refresh(); onStopOrDispose { } }

    Box(Modifier.fillMaxSize().background(colors.paper).semantics { testTagsAsResourceId = true }) {
        SharedTransitionLayout {
            NavHost(
                nav, InboxPage, Modifier.fillMaxSize(),
                enterTransition = { Motion.enter(reduced) },
                exitTransition = { if (reduced) ExitTransition.None else fadeOut(Motion.fade) },
                popEnterTransition = { if (reduced) EnterTransition.None else fadeIn(Motion.fade) },
                popExitTransition = { Motion.exit(reduced) },
            ) {
                composable<InboxPage> {
                    val state by model.inbox.collectAsStateWithLifecycle()
                    val activity = context as? MainActivity
                    val ready = state.rows != null
                    ReportDrawnWhen { ready }
                    Box(Modifier.drawWithContent { drawContent(); if (ready) activity?.inboxDrawn() }) {
                        val again = rememberSignIn({}, {}) { model.refresh() }
                        InboxScreen(
                            state,
                            remember(nav, model) {
                                InboxActions(
                                    open = { nav.open(ThreadPage(it.id)) }, act = { t, a -> model.act(t.id, a) }, section = model::section,
                                    orders = { nav.open(OrdersPage) }, codes = { nav.open(CodesPage) }, search = { nav.open(SearchPage) },
                                    settings = { nav.open(SettingsPage) }, draft = { nav.open(WritePage(it.id)) }, retry = model::refresh,
                                    signIn = again, more = model::more,
                                )
                            },
                            list = rememberLazyListState(),
                            rowModifier = { grow("thread-${it.id}", this@composable, reduced) },
                        ) { m -> Primary("Compose", { nav.open(WritePage()) }, m.then(grow("write-0", this@composable, reduced)), Icons.pen) }
                    }
                }
                composable<ThreadPage>(
                    enterTransition = { still(reduced) }, popExitTransition = { stillOut(reduced) },
                ) { entry ->
                    val id = entry.toRoute<ThreadPage>().id
                    val state by remember(id) { model.thread(id) }.collectAsStateWithLifecycle(ThreadState())
                    LaunchedEffect(id) { model.read(id) }
                    val scope = rememberCoroutineScope()
                    ThreadScreen(
                        state,
                        ThreadActions(
                            back = { nav.back() },
                            act = { model.act(id, it); nav.back() },
                            reply = { m, kind -> scope.launch { nav.open(WritePage(model.reply(m, kind), fresh = true)) } },
                            file = { a -> model.open(a) { context.show(it, a.mime, model) } },
                            link = { context.browse(it) },
                        ),
                        grow("thread-$id", this, reduced),
                    )
                }
                composable<OrdersPage> {
                    val orders by model.orders.collectAsStateWithLifecycle()
                    val mail by model.orderMail.collectAsStateWithLifecycle()
                    var allowed by remember { mutableStateOf(ReminderWork.allowed(context)) }
                    var wanted by remember { mutableStateOf<String?>(null) }
                    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
                        allowed = ok
                        wanted?.let { model.remind(it, true) }
                        if (!ok) model.notice.value = Notice("Allow notifications in phone settings to be reminded", null)
                    }
                    OrdersScreen(
                        OrdersState(orders, mail, allowed),
                        OrdersActions(
                            back = { nav.back() }, search = { nav.open(SearchPage) }, open = { nav.open(ThreadPage(it)) },
                            track = { o -> o.trackingUrl?.let(context::browse) },
                            remind = { o, on -> if (on && !allowed) { wanted = o.id; ask.launch(android.Manifest.permission.POST_NOTIFICATIONS) } else model.remind(o.id, on) },
                            act = { t, a -> model.act(t.id, a) },
                            picture = { url -> if (model.pictures) Pictures.thumbnail(context.graph, context.cacheDir, url, 480)?.asImageBitmap() else null },
                        ),
                        rowModifier = { grow("thread-${it.id}", this@composable, reduced) },
                    )
                }
                composable<CodesPage> {
                    val codes by model.codes.collectAsStateWithLifecycle()
                    CodesScreen(codes, { nav.back() }, { nav.open(ThreadPage(it)) }, context::copyCode)
                }
                composable<SearchPage> {
                    val state by model.search.collectAsStateWithLifecycle()
                    SearchScreen(state, model::search, { model.search(""); nav.back() }, { nav.open(ThreadPage(it.id)) }, rowModifier = { grow("thread-${it.id}", this@composable, reduced) })
                }
                composable<SettingsPage> {
                    var pictures by remember { mutableStateOf(model.pictures) }
                    val s = model.settings
                    fun read() = AlertsState(s.live, s.alertImportant, s.alertCodes, s.alertOrders, s.alertOther, context.canNotify(), context.unrestricted())
                    var alerts by remember { mutableStateOf(read()) }
                    LifecycleResumeEffect(Unit) { alerts = read(); onPauseOrDispose { } }
                    SettingsScreen(
                        model.account, pictures, model.openings, { pictures = it; model.pictures(it) }, { nav.back() }, { model.signOut() }, alerts,
                        onAlerts = {
                            if (it.live != s.live) model.live(it.live)
                            s.alertImportant = it.important; s.alertCodes = it.codes; s.alertOrders = it.orders; s.alertOther = it.other
                            alerts = it
                        },
                        onAllow = { context.startActivity(Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName)) },
                        onUnrestrict = { context.unrestrict() },
                    )
                }
                composable<WritePage>(
                    enterTransition = { still(reduced) }, popExitTransition = { stillOut(reduced) },
                ) { entry ->
                    val (id, fresh) = entry.toRoute<WritePage>()
                    val draft: DraftModel = viewModel(factory = remember(id) { viewModelFactory { initializer { DraftModel(context.applicationContext as Application, id, fresh) } } })
                    val state by draft.state.collectAsStateWithLifecycle()
                    val files = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { if (it.isNotEmpty()) draft.attach(it) }
                    val photos = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(20)) { if (it.isNotEmpty()) draft.attach(it) }
                    val close = { draft.close(); nav.back() }
                    BackHandler(onBack = close)
                    Box(grow("write-$id", this, reduced).fillMaxSize().background(colors.paper)) {
                        state?.let { s ->
                            ComposeScreen(s, ComposeActions(
                                change = draft::change, close = close,
                                send = { draft.send { sent -> nav.back(); model.queued(sent) { nav.open(WritePage(sent)) } } },
                                attach = { files.launch(arrayOf("*/*")) },
                                photo = { photos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)) },
                                dropQuote = draft::dropQuote, removeFile = draft::remove,
                                contacts = { context.graph.repo.dao.contacts(it) },
                            ))
                        }
                    }
                }
            }
        }
        NoticeBar(model, Modifier.align(Alignment.BottomCenter))
    }
}

/** Ignores a second tap while a page is already opening. */
private fun NavHostController.open(page: Any) = navigate(page) { launchSingleTop = true }
private fun NavHostController.back() { if (previousBackStackEntry != null) popBackStack() }

private fun still(reduced: Boolean) = if (reduced) EnterTransition.None else fadeIn(Motion.fade, 0.99f)
private fun stillOut(reduced: Boolean) = if (reduced) ExitTransition.None else fadeOut(Motion.fade, 0.99f)

/** Joins a row to its message, or the button to its page, so one becomes the other. */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun SharedTransitionScope.grow(key: String, scope: AnimatedVisibilityScope, reduced: Boolean): Modifier = if (reduced) Modifier else Modifier.sharedBounds(
    rememberSharedContentState(key), scope, fadeIn(Motion.fade), fadeOut(Motion.fade), Motion.bounds,
    SharedTransitionScope.ResizeMode.scaleToBounds(ContentScale.FillWidth, Alignment.TopCenter),
    clipInOverlayDuringTransition = OverlayClip(RoundedCornerShape(28.dp)),
)

@Composable
private fun NoticeBar(model: MailModel, modifier: Modifier) {
    val notice by model.notice.collectAsStateWithLifecycle()
    var shown by remember { mutableStateOf<Notice?>(null) }
    val context = LocalContext.current
    LaunchedEffect(notice) {
        val n = notice ?: return@LaunchedEffect
        shown = n
        // People using assistive technology get longer. Undo still works after Gmail has been told.
        val flags = AccessibilityManager.FLAG_CONTENT_TEXT or AccessibilityManager.FLAG_CONTENT_CONTROLS
        val advised = context.getSystemService(AccessibilityManager::class.java).getRecommendedTimeoutMillis(n.lastsFor.toInt(), flags)
        delay(maxOf(n.lastsFor, advised.toLong()))
        model.notice.compareAndSet(n, null)
    }
    AnimatedVisibility(
        notice != null, modifier.navigationBarsPadding().imePadding().padding(start = Margin, end = Margin, bottom = 88.dp),
        enter = fadeIn(Motion.fade) + slideInVertically(Motion.place) { it / 2 }, exit = fadeOut(Motion.fade) + slideOutVertically(Motion.place) { it / 2 },
    ) {
        val n = shown ?: return@AnimatedVisibility
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(colors.ink).heightIn(min = 56.dp).padding(start = 24.dp, end = 12.dp)
                .semantics { liveRegion = LiveRegionMode.Polite },
            Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
        ) {
            Words(n.text, Type.body, Modifier.weight(1f).padding(vertical = 8.dp), colors.paper)
            if (n.action != null) Quiet(n.action, { model.notice.value = null; n.onAction() }, color = colors.paper, style = Type.action)
        }
    }
}

internal fun Context.copyCode(code: String) {
    val clip = ClipData.newPlainText("Code", code)
    // Keeps the code out of the clipboard preview and keyboard suggestions.
    clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
    getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
}

private fun Context.canNotify() = getSystemService(android.app.NotificationManager::class.java).areNotificationsEnabled()
private fun Context.unrestricted() = getSystemService(android.os.PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)

/** Android's own question about running while the phone sleeps. Live mail works without it, only slower. */
@android.annotation.SuppressLint("BatteryLife")
private fun Context.unrestrict() {
    if (unrestricted() || !graph.settings.live) return
    try {
        startActivity(Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
    } catch (_: ActivityNotFoundException) { }
}

private fun Context.browse(url: String) {
    val uri = Uri.parse(url)
    val action = when (uri.scheme?.lowercase()) { "http", "https" -> Intent.ACTION_VIEW; "mailto" -> Intent.ACTION_SENDTO; "tel" -> Intent.ACTION_DIAL; else -> return }
    try { startActivity(Intent(action, uri)) } catch (_: ActivityNotFoundException) { }
}

private fun Context.show(file: File, mime: String, model: MailModel) {
    val uri = FileProvider.getUriForFile(this, "$packageName.files", file)
    try {
        startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    } catch (_: ActivityNotFoundException) { model.notice.value = Notice("No app on this phone can open this file", null) }
}
