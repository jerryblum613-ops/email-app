package com.jerryblum.mail.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jerryblum.mail.data.OpType
import com.jerryblum.mail.data.ThreadEntity
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.sign

@Composable
fun ThreadRow(t: ThreadEntity, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val time = remember(t.date) { When.short(context, t.date) }
    Box(
        modifier.fillMaxWidth().background(colors.paper).clickable(onClickLabel = "Open", onClick = onOpen)
            .semantics(mergeDescendants = true) { if (t.unread) stateDescription = "Unread" }
    ) {
        if (t.unread) Box(Modifier.offset(8.dp, 10.dp + with(LocalDensity.current) { 12.sp.toDp() }).size(8.dp).clip(CircleShape).background(colors.accent))
        Column(Modifier.padding(horizontal = Margin, vertical = 14.dp)) {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp)) {
                Words(t.sender, if (t.unread) Type.nameBold else Type.name, Modifier.weight(1f).alignByBaseline(), maxLines = 1)
                Words(time, Type.tiny, Modifier.alignByBaseline(), if (t.unread) colors.ink else colors.muted, 1)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Words(t.subject, if (t.unread) Type.rowMedium else Type.row, Modifier.weight(1f, fill = false), maxLines = 1)
                if (t.hasAttachment) { Spacer(Modifier.width(6.dp)); Glyph(Icons.clip, size = 15.dp, tint = colors.muted) }
            }
            Words(t.snippet, Type.row, color = colors.muted, maxLines = 1)
        }
    }
}

/**
 * Right archives, left deletes. The row stays under the finger, colour and icon arrive with
 * distance, and one light tap marks the point where letting go will act.
 */
@Composable
fun SwipeRow(onAction: (String) -> Unit, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val palette = colors
    val act by rememberUpdatedState(onAction)
    val x = remember { Animatable(0f) }
    var width by remember { mutableStateOf(1) }
    var armed by remember { mutableStateOf(false) }
    val density = LocalDensity.current
    val trigger = with(density) { 104.dp.toPx() }
    val flick = with(density) { 900.dp.toPx() }

    fun type(v: Float) = if (v > 0) OpType.ARCHIVE else OpType.TRASH
    val drag = rememberDraggableState { d ->
        val next = x.value + d
        val now = abs(next) >= trigger
        if (now && !armed) haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
        armed = now
        scope.launch { x.snapTo(next) }
    }
    Box(
        modifier.onSizeChanged { width = it.width }
            .semantics {
                customActions = listOf(
                    CustomAccessibilityAction("Archive") { act(OpType.ARCHIVE); true },
                    CustomAccessibilityAction("Delete") { act(OpType.TRASH); true },
                )
            }
            .drawBehind {
                val v = x.value
                if (v == 0f) return@drawBehind
                val p = (abs(v) / trigger).coerceIn(0f, 1f)
                drawRect(
                    lerp(palette.paper, if (v > 0) palette.archive else palette.delete, p),
                    Offset(if (v > 0) 0f else size.width + v, 0f), Size(abs(v), size.height),
                )
            }
            .draggable(drag, Orientation.Horizontal, onDragStopped = { velocity ->
                val v = x.value
                val flung = abs(velocity) > flick && sign(velocity) == sign(v) && abs(v) > trigger / 3
                if (armed || flung) {
                    val kind = type(v)
                    x.animateTo(sign(v) * width, Motion.move(1f), velocity)
                    act(kind)
                } else {
                    x.animateTo(0f, Motion.move(1f), velocity)
                }
                armed = false
            })
    ) {
        @Composable
        fun mark(right: Boolean) = Glyph(
            if (right) Icons.archive else Icons.trash,
            Modifier.align(if (right) Alignment.CenterStart else Alignment.CenterEnd).padding(horizontal = 32.dp).graphicsLayer {
                val v = if (right) x.value else -x.value
                val p = ((v - 32.dp.toPx()) / (trigger - 32.dp.toPx())).coerceIn(0f, 1f)
                alpha = p
                scaleX = 0.7f + 0.3f * p; scaleY = scaleX
            }, tint = palette.onSwipe,
        )
        mark(true); mark(false)
        Box(Modifier.graphicsLayer { translationX = x.value }) { content() }
    }
}
