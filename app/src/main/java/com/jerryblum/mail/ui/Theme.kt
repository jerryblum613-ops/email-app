package com.jerryblum.mail.ui

import android.provider.Settings.Global
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.jerryblum.mail.R
import kotlinx.coroutines.launch

@Immutable
class Palette(
    val dark: Boolean,
    val paper: Color,
    val ink: Color,
    val muted: Color,
    val tile: Color,
    val track: Color,
    /** Cobalt. Unread marks and primary buttons only. */
    val accent: Color,
    /** Cobalt for words. Lifted in the dark, where the button blue is too dim to read. */
    val accentText: Color,
    val onAccent: Color,
    val archive: Color,
    val delete: Color,
    val onSwipe: Color,
)

private val Cobalt = Color(0xFF2F4BE0)
val Light = Palette(
    dark = false, paper = Color(0xFFFAF8F5), ink = Color(0xFF17161A), muted = Color(0xFF67636B), tile = Color(0xFFEAE4DA),
    track = Color(0xFFD9D3C8), accent = Cobalt, accentText = Cobalt, onAccent = Color.White,
    archive = Color(0xFF5B6B57), delete = Color(0xFFA23B2A), onSwipe = Color.White,
)
val Dark = Palette(
    dark = true, paper = Color.Black, ink = Color(0xFFF2ECE0), muted = Color(0xFFA39D93), tile = Color(0xFF211F20),
    track = Color(0xFF3A3738), accent = Cobalt, accentText = Color(0xFF93A3FF), onAccent = Color.White,
    archive = Color(0xFF4C5B48), delete = Color(0xFF8F3324), onSwipe = Color(0xFFF2ECE0),
)

val LocalPalette = staticCompositionLocalOf { Light }
/** True when the phone is set to remove animations. */
val LocalReducedMotion = staticCompositionLocalOf { false }

val colors: Palette @Composable @ReadOnlyComposable get() = LocalPalette.current

@OptIn(ExperimentalTextApi::class)
private val Serif = FontFamily(
    Font(R.font.fraunces, FontWeight.Normal, variationSettings = FontVariation.Settings(FontVariation.weight(400), FontVariation.Setting("opsz", 36f), FontVariation.Setting("SOFT", 0f), FontVariation.Setting("WONK", 0f))),
)

@OptIn(ExperimentalTextApi::class)
private val Sans = FontFamily(
    listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold).map {
        Font(R.font.inter, it, variationSettings = FontVariation.Settings(FontVariation.weight(it.weight), FontVariation.Setting("opsz", 16f)))
    }
)

private val even = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None)
private fun serif(size: Int, line: Int, track: Double) = TextStyle(fontFamily = Serif, fontSize = size.sp, lineHeight = line.sp, letterSpacing = track.em, lineHeightStyle = even)
private fun sans(size: Int, line: Int, weight: FontWeight = FontWeight.Normal) = TextStyle(fontFamily = Sans, fontSize = size.sp, lineHeight = line.sp, fontWeight = weight, lineHeightStyle = even)

object Type {
    val greeting = serif(46, 52, -0.02)
    val screen = serif(38, 46, -0.02)
    val subject = serif(34, 40, -0.015)
    val section = serif(24, 32, -0.01)
    val reading = sans(17, 28)
    val lead = sans(17, 26)
    val name = sans(17, 24)
    val nameBold = sans(17, 24, FontWeight.SemiBold)
    val body = sans(16, 24)
    val bodyMedium = sans(16, 24, FontWeight.Medium)
    val action = sans(16, 24, FontWeight.SemiBold)
    val row = sans(15, 22)
    val rowMedium = sans(15, 22, FontWeight.Medium)
    val small = sans(14, 20)
    val tiny = sans(13, 20)
    val code = sans(44, 52).copy(letterSpacing = 0.1.em, fontFeatureSettings = "tnum")
}

/** A soft wash of ink under a pressed or focused control. */
private class Press(private val ink: Color) : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = Node(interactionSource, ink)
    override fun equals(other: Any?) = other is Press && other.ink == ink
    override fun hashCode() = ink.hashCode()

    private class Node(val source: InteractionSource, val ink: Color) : Modifier.Node(), DrawModifierNode {
        private var on = 0
        override fun onAttach() {
            coroutineScope.launch {
                source.interactions.collect {
                    when (it) {
                        is PressInteraction.Press, is FocusInteraction.Focus -> on++
                        is PressInteraction.Release, is PressInteraction.Cancel, is FocusInteraction.Unfocus -> on = maxOf(0, on - 1)
                    }
                    invalidateDraw()
                }
            }
        }
        override fun ContentDrawScope.draw() {
            if (on > 0) drawRect(ink, alpha = 0.07f)
            drawContent()
        }
    }
}

@Composable
fun MailTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val palette = if (dark) Dark else Light
    val resolver = LocalContext.current.contentResolver
    val reduced = remember { Global.getFloat(resolver, Global.ANIMATOR_DURATION_SCALE, 1f) == 0f || Global.getFloat(resolver, Global.TRANSITION_ANIMATION_SCALE, 1f) == 0f }
    CompositionLocalProvider(
        LocalPalette provides palette,
        LocalReducedMotion provides reduced,
        LocalIndication provides remember(palette) { Press(palette.ink) },
        LocalTextSelectionColors provides TextSelectionColors(palette.accentText, palette.accentText.copy(alpha = 0.28f)),
        content = content,
    )
}
