package com.jerryblum.mail.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.jerryblum.mail.data.OrderEntity
import com.jerryblum.mail.data.OrderStage
import com.jerryblum.mail.data.ThreadEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate

@Immutable
data class OrdersState(
    val orders: List<OrderEntity>? = null,
    val mail: List<ThreadEntity> = emptyList(),
    val canNotify: Boolean = true,
    val synced: Boolean = true,
)

class OrdersActions(
    val back: () -> Unit = {},
    val search: () -> Unit = {},
    val open: (String) -> Unit = {},
    val track: (OrderEntity) -> Unit = {},
    val remind: (OrderEntity, Boolean) -> Unit = { _, _ -> },
    val act: (ThreadEntity, String) -> Unit = { _, _ -> },
    /** Fetches a product picture, or null when there is none to show. */
    val picture: suspend (String) -> ImageBitmap? = { null },
)

/** Parcels in the order they matter: due soon, on the way, then delivered. */
internal class Shelf(val title: String, val orders: List<OrderEntity>, val large: Boolean)

internal fun shelves(all: List<OrderEntity>, today: LocalDate): List<Shelf> {
    val t = today.toEpochDay()
    val monthAgo = today.minusDays(30).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
    val recent = all.filter { it.updated >= monthAgo }
    val (done, open) = recent.partition { it.stage == OrderStage.DELIVERED }
    // Shops do not always say when a parcel has arrived. Do not promise it forever.
    val live = open.filter { it.expectedDay == null || it.expectedDay >= t - 4 }
    val day = live.filter { it.expectedDay != null }.sortedBy { it.expectedDay }
    return listOf(
        Shelf("Expected earlier", day.filter { it.expectedDay!! < t }, false),
        Shelf("Today", day.filter { it.expectedDay == t }, true),
        Shelf("Tomorrow", day.filter { it.expectedDay == t + 1 }, true),
        Shelf("Later this week", day.filter { it.expectedDay!! in t + 2..t + 6 }, false),
        Shelf("Further ahead", day.filter { it.expectedDay!! > t + 6 }, false),
        Shelf("On the way", live.filter { it.expectedDay == null }, false),
        Shelf("Delivered", done.sortedByDescending { it.updated }, false),
    ).filter { it.orders.isNotEmpty() }
}

@Composable
fun OrdersScreen(state: OrdersState, actions: OrdersActions, today: LocalDate = LocalDate.now(), rowModifier: @Composable (ThreadEntity) -> Modifier = { Modifier }) {
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val shelves = remember(state.orders, today) { state.orders?.let { shelves(it, today) } }
    Column(Modifier.fillMaxSize().background(colors.paper).statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 12.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            IconAction(Icons.back, "Back to inbox", actions.back)
            IconAction(Icons.search, "Search mail", actions.search)
        }
        LazyColumn(contentPadding = PaddingValues(bottom = bottom + 32.dp)) {
            item("title") { Heading("Orders & Deliveries", Type.screen, Modifier.padding(horizontal = Margin, vertical = 4.dp)) }
            when {
                shelves == null -> items(3) { ParcelSkeleton() }
                shelves.isEmpty() -> item("empty") { Pause("Nothing on its way", "When a shop writes about an order, the parcel will appear here with its delivery day.") }
                else -> shelves.forEach { shelf(it, state, actions) }
            }
            if (state.mail.isNotEmpty()) {
                item("mail") { Heading("Messages from shops", Type.section, Modifier.padding(start = Margin, end = Margin, top = 32.dp, bottom = 4.dp)) }
                items(state.mail, { "mail-" + it.id }, { "thread" }) { t ->
                    SwipeRow({ actions.act(t, it) }, Modifier.animateItem(Motion.fade, Motion.place, Motion.fade)) { ThreadRow(t, { actions.open(t.id) }, rowModifier(t)) }
                }
            }
        }
    }
}

private fun LazyListScope.shelf(s: Shelf, state: OrdersState, actions: OrdersActions) {
    item(s.title) { Heading(s.title, Type.section, Modifier.padding(start = Margin, end = Margin, top = 28.dp, bottom = 4.dp)) }
    items(s.orders, { it.id }, { if (s.large) "large" else "small" }) { o ->
        if (s.large) Large(o, s.title == "Tomorrow", state, actions) else Small(o, state, actions)
    }
}

private fun title(o: OrderEntity) = o.item ?: "Parcel from ${o.merchant}"

@Composable
private fun Large(o: OrderEntity, tomorrow: Boolean, state: OrdersState, actions: OrdersActions) = Column(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
    Row(
        Modifier.fillMaxWidth().clickable(onClickLabel = "Open message") { actions.open(o.threadId) }.padding(horizontal = Margin),
        Arrangement.spacedBy(20.dp), Alignment.CenterVertically,
    ) {
        Thumb(o, 136.dp, actions)
        Column(Modifier.weight(1f)) {
            Words(title(o), Type.nameBold, maxLines = 3)
            Words(o.merchant, Type.row, color = colors.muted)
            if (o.window != null) Words("Between ${o.window}", Type.row, color = colors.muted)
            if (o.trackingUrl != null) Quiet("Track package", { actions.track(o) }, color = colors.accentText, style = Type.action, pad = 0.dp)
        }
    }
    Column(Modifier.padding(horizontal = Margin)) {
        Spacer(Modifier.height(20.dp))
        Progress(o.stage)
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            Words("Ordered", Type.tiny, color = if (o.stage == 0) colors.ink else colors.muted)
            if (o.stage in 1..2) Words(stageName(o.stage), Type.tiny.copy(fontWeight = Type.action.fontWeight))
            Words("Delivered", Type.tiny, color = colors.muted)
        }
        if (tomorrow && o.stage < OrderStage.OUT_FOR_DELIVERY) SwitchLine(
            "Remind me this evening at " + When.clock(LocalContext.current, java.time.LocalTime.of(18, 0)), null, o.remind && state.canNotify, { actions.remind(o, it) }, Modifier.padding(top = 12.dp),
        )
    }
}

@Composable
private fun Small(o: OrderEntity, state: OrdersState, actions: OrdersActions) = Row(
    Modifier.fillMaxWidth().clickable(onClickLabel = "Open message") { actions.open(o.threadId) }.padding(start = Margin, end = 12.dp, top = 12.dp, bottom = 12.dp),
    Arrangement.spacedBy(20.dp), Alignment.CenterVertically,
) {
    Thumb(o, 80.dp, actions)
    Column(Modifier.weight(1f).padding(end = if (o.stage == OrderStage.DELIVERED || o.expectedDay == null) 12.dp else 0.dp)) {
        Words(title(o), Type.bodyMedium, maxLines = 2)
        val day = o.expectedDay?.takeIf { o.stage < OrderStage.DELIVERED }?.let { ". " + When.day(LocalDate.ofEpochDay(it)) }.orEmpty()
        Words(o.merchant + day, Type.small, color = colors.muted, maxLines = 2)
        Spacer(Modifier.height(12.dp))
        Progress(o.stage)
    }
    if (o.stage < OrderStage.OUT_FOR_DELIVERY && o.expectedDay != null && o.expectedDay > LocalDate.now().toEpochDay()) {
        val on = o.remind && state.canNotify
        IconAction(
            if (on) Icons.bell else Icons.bellOff,
            if (on) "Reminder on, the evening before. Turn off" else "Reminder off. Turn on for the evening before",
            { actions.remind(o, !on) }, tint = if (on) colors.ink else colors.muted,
        )
    }
}

private fun stageName(stage: Int) = listOf("Ordered", "In transit", "Out for delivery", "Delivered")[stage]

@Composable
private fun Progress(stage: Int) {
    val p by animateFloatAsState(floatArrayOf(0.02f, 0.5f, 0.82f, 1f)[stage], Motion.fade)
    val ink = colors.ink
    val track = colors.track
    Box(Modifier.fillMaxWidth().height(8.dp).semantics { contentDescription = "Progress: ${stageName(stage)}" }.drawBehind {
        val r = 4.dp.toPx(); val h = 2.dp.toPx(); val y = (size.height - h) / 2
        val x = r + (size.width - 2 * r) * p
        drawRoundRect(track, Offset(0f, y), Size(size.width, h), CornerRadius(h))
        drawRoundRect(ink, Offset(0f, y), Size(x, h), CornerRadius(h))
        drawCircle(ink, r, Offset(x, size.height / 2))
    })
}

@Composable
private fun Thumb(o: OrderEntity, size: Dp, actions: OrdersActions) {
    val image by produceState<ImageBitmap?>(null, o.imageUrl) { value = o.imageUrl?.let { withContext(Dispatchers.IO) { actions.picture(it) } } }
    Box(Modifier.size(size).clip(RoundedCornerShape(4.dp)).background(colors.tile), Alignment.Center) {
        val b = image
        if (b != null) Image(b, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Glyph(Icons.parcel, size = size * 0.44f, tint = colors.muted)
    }
}

@Composable
private fun ParcelSkeleton() = Row(Modifier.padding(horizontal = Margin, vertical = 20.dp), Arrangement.spacedBy(20.dp), Alignment.CenterVertically) {
    Box(Modifier.size(80.dp).clip(RoundedCornerShape(4.dp)).background(colors.tile))
    Column(Modifier.weight(1f), Arrangement.spacedBy(12.dp)) { Bar(0.7f, 14.dp); Bar(0.5f, 12.dp); Bar(1f, 2.dp) }
}
