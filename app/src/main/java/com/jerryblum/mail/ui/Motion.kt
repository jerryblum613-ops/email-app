package com.jerryblum.mail.ui

import androidx.compose.animation.BoundsTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntOffset

/** Every movement in the app is one of these springs. All come to rest within 300 ms. */
object Motion {
    const val STIFFNESS = 1600f

    /** For things that travel. No bounce: it should feel like paper, not rubber. */
    fun <T> move(threshold: T? = null) = spring(Spring.DampingRatioNoBouncy, STIFFNESS, threshold)
    val fade = spring(Spring.DampingRatioNoBouncy, STIFFNESS, 0.01f)
    val place = move(IntOffset(1, 1))
    val bounds = BoundsTransform { _, _ -> move(Rect(1f, 1f, 1f, 1f)) }

    fun enter(reduced: Boolean): EnterTransition = if (reduced) EnterTransition.None else fadeIn(fade) + slideInVertically(place) { it / 40 }
    fun exit(reduced: Boolean): ExitTransition = if (reduced) ExitTransition.None else fadeOut(fade) + slideOutVertically(place) { it / 40 }
}
