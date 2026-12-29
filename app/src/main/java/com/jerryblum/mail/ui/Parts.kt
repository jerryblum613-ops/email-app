package com.jerryblum.mail.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.graphics.graphicsLayer

val Margin = 24.dp

@Composable
fun Words(text: String, style: TextStyle, modifier: Modifier = Modifier, color: Color = colors.ink, maxLines: Int = Int.MAX_VALUE) =
    BasicText(text, modifier, style.copy(color = color), maxLines = maxLines, overflow = TextOverflow.Ellipsis)

@Composable
fun Heading(text: String, style: TextStyle, modifier: Modifier = Modifier) = Words(text, style, modifier.semantics { heading() })

@Composable
fun Glyph(icon: ImageVector, modifier: Modifier = Modifier, size: Dp = 24.dp, tint: Color = colors.ink) =
    Image(rememberVectorPainter(icon), null, modifier.size(size), colorFilter = ColorFilter.tint(tint))

@Composable
fun IconAction(icon: ImageVector, label: String, onClick: () -> Unit, modifier: Modifier = Modifier, tint: Color = colors.ink) = Box(
    modifier.size(48.dp).clip(CircleShape).clickable(onClickLabel = null, role = Role.Button, onClick = onClick).semantics { contentDescription = label },
    Alignment.Center,
) { Glyph(icon, tint = tint) }

/** The one filled button. Cobalt means this is the main thing to do here. */
@Composable
fun Primary(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, icon: ImageVector? = null, height: Dp = 56.dp) = Row(
    modifier.clip(RoundedCornerShape(28.dp)).background(colors.accent).clickable(role = Role.Button, onClick = onClick)
        .defaultMinSize(minHeight = height).padding(horizontal = 24.dp),
    Arrangement.Center, Alignment.CenterVertically,
) {
    if (icon != null) { Glyph(icon, size = 22.dp, tint = colors.onAccent); Spacer(Modifier.width(10.dp)) }
    Words(text, Type.action, color = colors.onAccent, maxLines = 1)
}

@Composable
fun Quiet(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, color: Color = colors.ink, style: TextStyle = Type.bodyMedium, pad: Dp = 12.dp) = Box(
    modifier.clip(RoundedCornerShape(24.dp)).clickable(role = Role.Button, onClick = onClick).heightIn(min = 48.dp).padding(horizontal = pad),
    Alignment.CenterStart,
) { Words(text, style, color = color) }

@Composable
fun SwitchLine(text: String, detail: String?, on: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier) = Row(
    modifier.fillMaxWidth().toggleable(on, role = Role.Switch, onValueChange = onChange).heightIn(min = 56.dp),
    Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f)) {
        Words(text, Type.body)
        if (detail != null) Words(detail, Type.small, color = colors.muted)
    }
    val x by animateFloatAsState(if (on) 1f else 0f, Motion.fade)
    Box(Modifier.size(52.dp, 30.dp).clip(CircleShape).background(if (on) colors.ink else colors.muted)) {
        Box(Modifier.offset(4.dp, 4.dp).graphicsLayer { translationX = x * 22.dp.toPx() }.size(22.dp).clip(CircleShape).background(colors.paper))
    }
}

/** The one shape used for every empty, error and offline moment. */
@Composable
fun Pause(title: String, body: String, modifier: Modifier = Modifier, action: String? = null, onAction: () -> Unit = {}) =
    Column(modifier.fillMaxWidth().padding(horizontal = Margin, vertical = 40.dp)) {
        Heading(title, Type.section)
        Spacer(Modifier.height(8.dp))
        Words(body, Type.lead, color = colors.muted)
        if (action != null) Quiet(action, onAction, Modifier.padding(top = 8.dp), colors.accentText, Type.action, 0.dp)
    }

@Composable
fun Bar(width: Float, height: Dp, modifier: Modifier = Modifier) =
    Box(modifier.fillMaxWidth(width).height(height).clip(RoundedCornerShape(3.dp)).background(colors.tile))

/** Holds the exact shape of a row while it loads. It does not shimmer. */
@Composable
fun RowSkeleton(seed: Int) = Column(Modifier.fillMaxWidth().padding(horizontal = Margin, vertical = 17.dp)) {
    val a = listOf(0.42f, 0.34f, 0.5f, 0.38f)[seed % 4]
    val b = listOf(0.7f, 0.58f, 0.64f, 0.76f)[seed % 4]
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) { Bar(a, 16.dp); Bar(0.3f, 12.dp) }
    Spacer(Modifier.height(10.dp)); Bar(b, 12.dp)
    Spacer(Modifier.height(10.dp)); Bar(0.94f, 12.dp)
}
