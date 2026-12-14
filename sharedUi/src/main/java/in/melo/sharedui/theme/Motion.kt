/*
 * Copyright (C) 2026 Melo Project
 *
 * Licensed under the GNU General Public License, version 3 or later.
 * You may obtain a copy of the License at
 *
 *      https://www.gnu.org/licenses/gpl-3.0.html
 */
package `in`.melo.sharedui.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.staticCompositionLocalOf

/** True when Android's Remove animations option is on: shimmer and other loops hold still. */
val LocalReducedMotion = staticCompositionLocalOf { false }

/**
 * Melo's motion, named once: how long a change of shape takes and how it eases. Each spec
 * takes `reduced` (see [LocalReducedMotion]), which turns movement into a short crossfade's
 * worth of time.
 */
object MeloMotion {
    /** Strong ease-out with a slow tail: things that change size or place. */
    val EmphasizedEasing = CubicBezierEasing(0.2f, 0f, 0f, 1f)

    /** Arriving things, decelerating to rest. */
    val DecelerateEasing = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)

    /** Small state changes. */
    val StandardEasing = CubicBezierEasing(0.2f, 0f, 0f, 1f)

    const val EmphasizedMillis = 380
    const val DecelerateMillis = 280
    const val ExitMillis = 90
    const val StandardMillis = 250
    const val PageSlideMillis = 340

    /** What every spec shortens to when animations are reduced. */
    const val ReducedMillis = 90

    /** A pane growing or shrinking, the player docking or undocking. */
    fun <T> emphasized(reduced: Boolean = false): FiniteAnimationSpec<T> =
        tween(if (reduced) ReducedMillis else EmphasizedMillis, easing = EmphasizedEasing)

    /** Something arriving on screen. */
    fun <T> decelerate(reduced: Boolean = false): FiniteAnimationSpec<T> =
        tween(if (reduced) ReducedMillis else DecelerateMillis, easing = DecelerateEasing)

    /** The out half of a fade-through. */
    fun <T> exit(): FiniteAnimationSpec<T> = tween(ExitMillis, easing = LinearEasing)

    /** A small state change. */
    fun <T> standard(reduced: Boolean = false): FiniteAnimationSpec<T> =
        tween(if (reduced) ReducedMillis else StandardMillis, easing = StandardEasing)

    /** Navigating between pages in a lane. */
    fun <T> pageSlide(reduced: Boolean = false): FiniteAnimationSpec<T> =
        tween(if (reduced) ReducedMillis else PageSlideMillis, easing = EmphasizedEasing)

    /** A split following a resize: settles without overshoot. */
    fun <T> paneSpring(reduced: Boolean = false): FiniteAnimationSpec<T> =
        if (reduced) tween(ReducedMillis) else spring(dampingRatio = 0.9f, stiffness = 380f)
}
