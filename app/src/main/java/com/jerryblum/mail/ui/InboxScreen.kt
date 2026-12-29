package com.jerryblum.mail.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jerryblum.mail.data.DraftEntity
import com.jerryblum.mail.data.DraftState
import com.jerryblum.mail.data.OrderEntity
import com.jerryblum.mail.data.OrderStage
import com.jerryblum.mail.data.Section
import com.jerryblum.mail.data.SyncStatus
import com.jerryblum.mail.data.ThreadEntity
import java.time.LocalDate

@Immutable
data class InboxState(
    val section: Int = Section.IMPORTANT,
    /** Null until the phone's own copy has been read. */
    val rows: List<ThreadEntity>? = null,
    val unread: Int = 0,
    val orders: List<OrderEntity> = emptyList(),
    val drafts: List<DraftEntity> = emptyList(),
    val status: SyncStatus = SyncStatus.IDLE,
    val online: Boolean = true,
    val synced: Boolean = true,
)

class InboxActions(
    val open: (ThreadEntity) -> Unit = {},
    val act: (ThreadEntity, String) -> Unit = { _, _ -> },
    val section: (Int) -> Unit = {},
    val orders: () -> Unit = {},
    val codes: () -> Unit = {},
    val search: () -> Unit = {},
    val settings: () -> Unit = {},
    val draft: (DraftEntity) -> Unit = {},
    val retry: () -> Unit = {},
    val signIn: () -> Unit = {},
    val more: () -> Unit = {},
)

@Composable
fun InboxScreen(
    state: InboxState,
    actions: InboxActions,
    greeting: String = When.greeting(),
    today: LocalDate = LocalDate.now(),
    list: LazyListState = rememberLazyListState(),
    rowModifier: @Composable (ThreadEntity) -> Modifier = { Modifier },
    composeButton: @Composable (Modifier) -> Unit,
) {
    val density = LocalDensity.current
    val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    var titleHeight by remember { mutableIntStateOf(with(density) { 52.dp.roundToPx() }) }

    LaunchedEffect(list) {
        snapshotFlow { list.layoutInfo.run { totalItemsCount - (visibleItemsInfo.lastOrNull()?.index ?: 0) } }
            .collect { if (it < 12) actions.more() }
    }

    Box(Modifier.fillMaxSize().background(colors.paper)) {
        Column(Modifier.padding(top = top)) {
            Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 12.dp), Arrangement.End, Alignment.CenterVertically) {
                IconAction(Icons.settings, "Settings", actions.settings)
                IconAction(Icons.search, "Search mail", actions.search)
            }
            LazyColumn(Modifier.fillMaxSize(), list, PaddingValues(bottom = bottom + 112.dp)) {
                item("summary", "summary") {
                    Column(Modifier.padding(horizontal = Margin)) {
                        Spacer(Modifier.height(with(density) { titleHeight.toDp() } + 12.dp))
                        Summary(state, today, actions.orders)
                        Spacer(Modifier.height(16.dp))
                    }
                }
                stickyHeader("tabs", "tabs") { Tabs(state.section, actions) }
                notice(state, actions)
                if (state.section == Section.IMPORTANT) items(state.drafts, { "draft-${it.id}" }, { "draft" }) {
                    DraftRow(it, Modifier.animateItem(Motion.fade, Motion.place, Motion.fade)) { actions.draft(it) }
                }
                val rows = state.rows
                when {
                    rows == null || (rows.isEmpty() && !state.synced && state.status == SyncStatus.SYNCING) ->
                        items(7, { "bone-$it" }, { "bone" }) { RowSkeleton(it) }
                    rows.isEmpty() -> if (state.synced) item("empty") {
                        if (state.section == Section.IMPORTANT) Pause("All clear", "Nothing important is waiting for you. New messages will appear here.")
                        else Pause("Nothing else", "Newsletters, notices and the rest will gather here.")
                    }
                    else -> items(rows, { it.id }, { "thread" }) { t ->
                        SwipeRow({ actions.act(t, it) }, Modifier.animateItem(Motion.fade, Motion.place, Motion.fade)) {
                            ThreadRow(t, { actions.open(t) }, rowModifier(t))
                        }
                    }
                }
            }
        }

        // One title, not two: it rides with the list, then settles into the bar.
        BasicText(
            greeting,
            Modifier.padding(start = Margin, end = Margin).onSizeChanged { titleHeight = it.height }.graphicsLayer {
                val open = (top + 60.dp).toPx()
                val small = 24.sp.toPx() / 46.sp.toPx()
                val shut = (top + 28.dp).toPx() - size.height * small / 2
                val scrolled = if (list.firstVisibleItemIndex == 0) list.firstVisibleItemScrollOffset.toFloat() else Float.MAX_VALUE
                val p = (scrolled / (open - shut)).coerceIn(0f, 1f)
                transformOrigin = TransformOrigin(0f, 0f)
                translationY = open + (shut - open) * p
                scaleX = 1f + (small - 1f) * p; scaleY = scaleX
            }.semantics { heading() },
            Type.greeting.copy(color = colors.ink), maxLines = 1, softWrap = false,
            autoSize = TextAutoSize.StepBased(24.sp, 46.sp, 1.sp),
        )

        composeButton(Modifier.align(Alignment.BottomEnd).padding(end = Margin, bottom = bottom + 16.dp))
    }
}

/** Two or three facts, set as a sentence. */
@Composable
private fun Summary(state: InboxState, today: LocalDate, onOrders: () -> Unit) {
    val next = remember(state.orders, today) {
        state.orders.filter { it.stage < OrderStage.DELIVERED && it.expectedDay != null && it.expectedDay in today.toEpochDay()..today.plusDays(1).toEpochDay() }
    }
    val text = remember(state.unread, next, state.rows == null, state.synced, state.online, state.status) { summary(state, next, today) }
    val strong = SpanStyle(color = colors.ink, fontWeight = FontWeight.Medium)
    BasicText(
        buildAnnotatedString { text.forEach { (s, b) -> if (b) withStyle(strong) { append(s) } else append(s) } },
        if (next.isEmpty()) Modifier.heightIn(min = 26.dp) else Modifier.clickable(onClickLabel = "Open deliveries", onClick = onOrders).heightIn(min = 48.dp),
        Type.lead.copy(color = colors.muted),
    )
}

internal fun summary(state: InboxState, next: List<OrderEntity>, today: LocalDate): List<Pair<String, Boolean>> {
    if (state.rows == null) return listOf("Today" to true)
    if (!state.synced) return listOf("Today," to true, (if (state.online && state.status in setOf(SyncStatus.IDLE, SyncStatus.SYNCING)) " your mail is on its way to this phone." else " your mail has yet to arrive.") to false)
    val words = listOf("no", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine")
    val out = mutableListOf("Today," to true)
    out += when (state.unread) {
        0 -> " nothing important is unread"
        1 -> " one important message is unread"
        else -> " ${words.getOrElse(state.unread) { state.unread.toString() }} important messages are unread"
    } to false
    if (next.isNotEmpty()) {
        val day = if (next.first().expectedDay == today.toEpochDay()) "today" else "tomorrow"
        val item = next.first().item?.takeIf { it.length <= 28 }
        out += (if (state.unread == 0) ", but " else " and ") to false
        if (next.size == 1 && item != null) { out += item to true; out += " arrives $day" to false }
        else if (next.size == 1) { out += "a parcel" to true; out += " from ${next.first().merchant} arrives $day" to false }
        else { out += "${words.getOrElse(next.size) { next.size.toString() }} parcels" to true; out += " arrive by tomorrow" to false }
    }
    out += "." to false
    return out
}

@Composable
private fun Tabs(section: Int, actions: InboxActions) = Row(
    Modifier.fillMaxWidth().background(colors.paper).horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 4.dp),
) {
    @Composable
    fun tab(name: String, on: Boolean, go: () -> Unit) = Box(
        Modifier.selectable(on, role = Role.Tab, onClick = go).heightIn(min = 48.dp).padding(horizontal = 12.dp), Alignment.Center,
    ) { Words(name, if (on) Type.action else Type.body, color = if (on) colors.ink else colors.muted, maxLines = 1) }
    tab("Important", section == Section.IMPORTANT) { actions.section(Section.IMPORTANT) }
    tab("Orders & Deliveries", false, actions.orders)
    tab("Codes", false, actions.codes)
    tab("Everything Else", section == Section.OTHER) { actions.section(Section.OTHER) }
}

private fun androidx.compose.foundation.lazy.LazyListScope.notice(state: InboxState, actions: InboxActions) {
    val none = state.rows.isNullOrEmpty()
    when {
        state.status == SyncStatus.SIGN_IN -> item("notice") {
            Pause("Please sign in again", "Google has ended this session. Your saved mail is still here to read.", action = "Continue with Google", onAction = actions.signIn)
        }
        !state.online || state.status == SyncStatus.OFFLINE -> item("notice") {
            if (none && !state.synced) Pause("You are offline", "Your mail will arrive as soon as this phone has a connection.", action = "Try again", onAction = actions.retry)
            else Line("Offline. Reading from this phone. Changes will be sent later.", null) {}
        }
        state.status == SyncStatus.ERROR -> item("notice") {
            if (none && !state.synced) Pause("Gmail did not answer", "Nothing is lost. This is usually over in a minute.", action = "Try again", onAction = actions.retry)
            else Line("Gmail did not answer.", "Try again", actions.retry)
        }
    }
}

@Composable
private fun Line(text: String, action: String?, onAction: () -> Unit) = Row(
    Modifier.fillMaxWidth().padding(horizontal = Margin, vertical = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
) {
    Words(text, Type.small, Modifier.weight(1f), colors.muted)
    if (action != null) Quiet(action, onAction, color = colors.accentText, pad = 0.dp)
}

@Composable
private fun DraftRow(d: DraftEntity, modifier: Modifier, onOpen: () -> Unit) = Column(
    modifier.fillMaxWidth().clickable(onClickLabel = "Open draft", onClick = onOpen).padding(horizontal = Margin, vertical = 14.dp),
) {
    val label = when (d.state) {
        DraftState.QUEUED, DraftState.SENDING -> "Waiting to send"
        DraftState.UNSURE -> "Check before sending again"
        DraftState.FAILED -> "Could not be sent"
        else -> "Draft"
    }
    Words(label, Type.name, color = if (d.state == DraftState.FAILED || d.state == DraftState.UNSURE) colors.ink else colors.muted, maxLines = 1)
    Words(d.subject.ifBlank { d.body.lineSequence().first().ifBlank { if (d.to.isBlank()) "No subject" else "To ${d.to}" } }, Type.row, maxLines = 1)
    if (d.state == DraftState.UNSURE) Words("The connection dropped while sending. Look in Sent first.", Type.row, color = colors.muted)
}
