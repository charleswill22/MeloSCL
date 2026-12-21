/*
 * Copyright (C) 2026 Melo Project
 *
 * Licensed under the GNU General Public License, version 3 or later.
 * You may obtain a copy of the License at
 *
 *      https://www.gnu.org/licenses/gpl-3.0.html
 */
package `in`.melo.ui.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import `in`.melo.presentation.utils.LocalReducedMotion

/**
 * Every timing in the app, named once.
 *
 * Each token follows the app's design (see [MeloDesign]): melo's own iOS-like timings, or
 * Material's standard durations, easings and Expressive springs (see [MaterialMotion]) while the
 * Material design is on, so every animation that reads a token switches with the theme.
 *
 * Fades and colour changes use the three durations; anything a finger moves, or that
 * lands somewhere, uses a spring. Keeping to these few is what makes the whole app feel
 * like one thing moving. The composable getters return a cut instead of an animation
 * when Android's "Remove animations" is on.
 */
object MeloMotion {
    /** A control reacting to a touch: press states, toggles, icon swaps. Material: short4. */
    val Fast: Int get() = if (MeloDesign.material) MaterialMotion.Short4 else 150

    /** Something appearing or changing in place: fades, colour, text swaps. Material: medium2. */
    val Standard: Int get() = if (MeloDesign.material) MaterialMotion.Medium2 else 220

    /** Something large arriving: a page's palette, a sheet's content, the player backdrop. Material: long2. */
    val Emphasised: Int get() = if (MeloDesign.material) MaterialMotion.Long2 else 320

    /** Something long and deliberate: a page growing out of a tile, a cover's slow drift. Material: long4. */
    val Slow: Int get() = if (MeloDesign.material) MaterialMotion.Long4 else 450

    /** The press wash coming up under a finger (see [MeloPressHighlight]): quick, so a tap shows. */
    const val PressInMillis = 80

    /** The press wash going: slow and soft. */
    const val PressOutMillis = 280

    /** The app's colours turning between light and dark (see [MeloTheme]). */
    val ChromeToneMillis: Int get() = Emphasised

    /**
     * The curve every timed change uses: iOS's default curve (quick out of the blocks, long gentle
     * landing) in melo's design, Material's emphasized curve in the Material design.
     */
    val Easing: Easing get() = if (MeloDesign.material) MaterialMotion.Emphasized else IosEasing

    private val IosEasing: Easing = CubicBezierEasing(0.25f, 0.1f, 0.25f, 1f)

    /** A pressed control shrinking and coming back: firm, no wobble. Material: Expressive fast spatial spring. */
    val PressDamping: Float get() = if (MeloDesign.material) MaterialMotion.FastSpatialDamping else 0.8f
    val PressStiffness: Float get() = if (MeloDesign.material) MaterialMotion.FastSpatialStiffness else 900f

    /** Something moving into place (a pill, a page, a sheet): settles without bouncing. Material: default spatial spring. */
    val MoveDamping: Float get() = if (MeloDesign.material) MaterialMotion.DefaultSpatialDamping else Spring.DampingRatioNoBouncy
    val MoveStiffness: Float get() = if (MeloDesign.material) MaterialMotion.DefaultSpatialStiffness else 500f

    /** A playful landing with a small overshoot (selection pill, like button). Material: Expressive fast spatial spring. */
    val BounceDamping: Float get() = if (MeloDesign.material) MaterialMotion.FastSpatialDamping else 0.6f
    val BounceStiffness: Float get() = if (MeloDesign.material) MaterialMotion.DefaultSpatialStiffness else 420f

    fun <T> fastSpec(): FiniteAnimationSpec<T> = tween(Fast, easing = Easing)
    fun <T> standardSpec(): FiniteAnimationSpec<T> = tween(Standard, easing = Easing)
    fun <T> emphasisedSpec(): FiniteAnimationSpec<T> = tween(Emphasised, easing = Easing)
    fun <T> slowSpec(): FiniteAnimationSpec<T> = tween(Slow, easing = Easing)
    fun <T> pressSpec(): FiniteAnimationSpec<T> = spring(PressDamping, PressStiffness)
    fun <T> moveSpec(): FiniteAnimationSpec<T> = spring(MoveDamping, MoveStiffness)
    fun <T> bounceSpec(): FiniteAnimationSpec<T> = spring(BounceDamping, BounceStiffness)

    /** [spec], or a cut when the system asks for no animation. */
    @Composable
    @ReadOnlyComposable
    fun <T> orCut(spec: FiniteAnimationSpec<T>): FiniteAnimationSpec<T> =
        if (LocalReducedMotion.current) snap() else spec

    @Composable @ReadOnlyComposable fun <T> fast(): FiniteAnimationSpec<T> = orCut(fastSpec())
    @Composable @ReadOnlyComposable fun <T> standard(): FiniteAnimationSpec<T> = orCut(standardSpec())
    @Composable @ReadOnlyComposable fun <T> emphasised(): FiniteAnimationSpec<T> = orCut(emphasisedSpec())
    @Composable @ReadOnlyComposable fun <T> slow(): FiniteAnimationSpec<T> = orCut(slowSpec())
    @Composable @ReadOnlyComposable fun <T> press(): FiniteAnimationSpec<T> = orCut(pressSpec())
    @Composable @ReadOnlyComposable fun <T> move(): FiniteAnimationSpec<T> = orCut(moveSpec())
    @Composable @ReadOnlyComposable fun <T> bounce(): FiniteAnimationSpec<T> = orCut(bounceSpec())
}

/**
 * Material 3's motion tokens: the standard durations, the easing curves and the Material
 * Expressive motion scheme's springs. [MeloMotion] reads these in the Material design.
 */
object MaterialMotion {
    const val Short1 = 50
    const val Short2 = 100
    const val Short3 = 150
    const val Short4 = 200
    const val Medium1 = 250
    const val Medium2 = 300
    const val Medium3 = 350
    const val Medium4 = 400
    const val Long1 = 450
    const val Long2 = 500
    const val Long3 = 550
    const val Long4 = 600
    const val ExtraLong1 = 700

    /** For things that begin and end on screen. */
    val Emphasized: Easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)

    /** For things entering the screen. */
    val EmphasizedDecelerate: Easing = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)

    /** For things leaving the screen for good. */
    val EmphasizedAccelerate: Easing = CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)

    /** Small utility changes. */
    val Standard: Easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)
    val StandardDecelerate: Easing = CubicBezierEasing(0f, 0f, 0f, 1f)
    val StandardAccelerate: Easing = CubicBezierEasing(0.3f, 0f, 1f, 1f)

    /** Material Expressive's spatial springs (things that move or change size). */
    const val FastSpatialDamping = 0.6f
    const val FastSpatialStiffness = 800f
    const val DefaultSpatialDamping = 0.8f
    const val DefaultSpatialStiffness = 380f
    const val SlowSpatialDamping = 0.8f
    const val SlowSpatialStiffness = 200f

    /** Material Expressive's effects springs (colour and opacity): no overshoot. */
    const val EffectsDamping = 1f
    const val DefaultEffectsStiffness = 1600f
}
