/*
 * Copyright (C) 2026 Melo Project
 *
 * Licensed under the GNU General Public License, version 3 or later.
 * You may obtain a copy of the License at
 *
 *      https://www.gnu.org/licenses/gpl-3.0.html
 */
package `in`.melo.presentation.navigation

import `in`.melo.ui.theme.MeloMotion
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.LinearEasing
import `in`.melo.ui.theme.MaterialMotion
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally

/**
 * Page motion stays separate from the persistent navigation bar and player.
 *
 * Three kinds:
 * - between tabs, a fade-through: the old tab goes quickly, the new one fades and grows in;
 * - a page opened from a Speed Dial tile grows out of the tile while Home sinks back, and
 *   shrinks into it on the way back (see [TileLaunch]);
 * - any other page slides in from the side, the page under it drifting a third as far and
 *   sinking a little, and the reverse on the way back.
 */
internal class PageTransitions(
    private val reducedMotion: Boolean,
    private val forwardSign: Int,
    private val tabDistancePx: Int,
    private val detailDistancePx: Int,
    /** The Material design: Material's fade through, shared axis and container transform instead. */
    private val material: Boolean = false,
    /** Material's shared-axis travel (30dp). */
    private val sharedAxisDistancePx: Int = detailDistancePx * 30 / 48,
) {
    private val easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)

    private fun isTabSwitch(from: String?, to: String?): Boolean =
        isMainRootRoute(from) && isMainRootRoute(to)

    private fun direction(from: String?, to: String?, isPop: Boolean): Int {
        val fromIndex = mainRootRouteIndex(from)
        val toIndex = mainRootRouteIndex(to)
        val next = if (fromIndex != null && toIndex != null) toIndex > fromIndex else !isPop
        return if (next) forwardSign else -forwardSign
    }

    /**
     * Pages that are a WebView. Its surface redraws on every frame of an alpha or
     * offset animation and flickers, so these pages cut in and out instead.
     */
    private val webPages = setOf(Screen.GoogleSignIn.route, Screen.SoundCloudSignIn.route, Screen.DiscordLogin.route)

    private fun isWebPage(from: String?, to: String?): Boolean = from in webPages || to in webPages

    fun enter(from: String?, to: String?, isPop: Boolean = false): EnterTransition {
        if (reducedMotion || from == to || isWebPage(from, to)) return EnterTransition.None
        if (material) return materialEnter(from, to, isPop)
        TileLaunch.opening(from, to, isPop)?.let { tile ->
            return scaleIn(tween(MeloMotion.Slow, easing = easing), initialScale = TILE_START_SCALE, transformOrigin = tile) +
                fadeIn(tween(MeloMotion.Standard, easing = LinearOutSlowInEasing))
        }
        if (TileLaunch.closing(from, to, isPop) != null) {
            return scaleIn(tween(TILE_CLOSE_UNDER_MS, easing = easing), initialScale = HOME_SINK) +
                fadeIn(tween(TILE_CLOSE_UNDER_MS, easing = LinearOutSlowInEasing))
        }
        if (isTabSwitch(from, to)) {
            return fadeIn(tween(MeloMotion.Standard, delayMillis = TAB_FADE_OUT_MS, easing = LinearOutSlowInEasing)) +
                scaleIn(tween(MeloMotion.Standard, delayMillis = TAB_FADE_OUT_MS, easing = LinearOutSlowInEasing), initialScale = TAB_IN_SCALE)
        }
        val sign = direction(from, to, isPop)
        val slide = tween<androidx.compose.ui.unit.IntOffset>(MeloMotion.Emphasised, easing = easing)
        return if (isPop) {
            slideInHorizontally(slide) { -(detailDistancePx / 3) * -sign } +
                scaleIn(tween(MeloMotion.Emphasised, easing = easing), initialScale = UNDER_SCALE) +
                fadeIn(tween(MeloMotion.Fast, delayMillis = 30, easing = easing))
        } else {
            slideInHorizontally(slide) { detailDistancePx * sign } +
                fadeIn(tween(MeloMotion.Fast, delayMillis = 30, easing = easing))
        }
    }

    fun exit(from: String?, to: String?, isPop: Boolean = false): ExitTransition {
        if (reducedMotion || from == to || isWebPage(from, to)) return ExitTransition.None
        if (material) return materialExit(from, to, isPop)
        if (TileLaunch.opening(from, to, isPop) != null) {
            return fadeOut(tween(MeloMotion.Slow * 7 / 10, easing = FastOutLinearInEasing)) +
                scaleOut(tween(MeloMotion.Slow, easing = easing), targetScale = HOME_SINK)
        }
        TileLaunch.closing(from, to, isPop)?.let { tile ->
            return scaleOut(tween(MeloMotion.Emphasised, easing = easing), targetScale = TILE_START_SCALE, transformOrigin = tile) +
                fadeOut(tween(MeloMotion.Emphasised, easing = FastOutLinearInEasing))
        }
        if (isTabSwitch(from, to)) {
            return fadeOut(tween(TAB_FADE_OUT_MS, easing = FastOutLinearInEasing))
        }
        val sign = direction(from, to, isPop)
        val slide = tween<androidx.compose.ui.unit.IntOffset>(MeloMotion.Emphasised, easing = easing)
        return if (isPop) {
            slideOutHorizontally(slide) { detailDistancePx * -sign } +
                fadeOut(tween(MeloMotion.Fast, easing = easing))
        } else {
            slideOutHorizontally(slide) { -(detailDistancePx / 3) * sign } +
                scaleOut(tween(MeloMotion.Emphasised, easing = easing), targetScale = UNDER_SCALE) +
                fadeOut(tween(MeloMotion.Standard, easing = easing))
        }
    }

    // Material motion (https://m3.material.io/styles/motion/transitions/transition-patterns):
    // - between tabs, fade through: the old tab fades out over the first 90ms, the new one fades
    //   in and grows from 92% over the rest of the 300ms;
    // - a page pushed or popped, shared axis X: both pages travel 30dp along the axis, the old
    //   one fading out early, the new one fading in after it;
    // - a page opened from a Speed Dial tile, container transform: the page grows out of the
    //   tile on Material's emphasized curve while Home fades behind it, and shrinks back on pop.
    private fun materialEnter(from: String?, to: String?, isPop: Boolean): EnterTransition {
        TileLaunch.opening(from, to, isPop)?.let { tile ->
            return scaleIn(tween(MaterialMotion.Long2, easing = MaterialMotion.Emphasized), initialScale = TILE_START_SCALE, transformOrigin = tile) +
                fadeIn(tween(MaterialMotion.Short4, delayMillis = MaterialMotion.Short1, easing = LinearEasing))
        }
        if (TileLaunch.closing(from, to, isPop) != null) {
            return fadeIn(tween(MaterialMotion.Medium2, delayMillis = MaterialMotion.Short2, easing = LinearEasing))
        }
        if (isTabSwitch(from, to)) {
            return fadeIn(tween(FADE_THROUGH_IN_MS, delayMillis = FADE_THROUGH_OUT_MS, easing = LinearOutSlowInEasing)) +
                scaleIn(tween(FADE_THROUGH_IN_MS, delayMillis = FADE_THROUGH_OUT_MS, easing = LinearOutSlowInEasing), initialScale = FADE_THROUGH_SCALE)
        }
        val sign = direction(from, to, isPop)
        val travel = if (isPop) -sharedAxisDistancePx * sign else sharedAxisDistancePx * sign
        return slideInHorizontally(tween(MaterialMotion.Medium2, easing = MaterialMotion.Emphasized)) { travel } +
            fadeIn(tween(FADE_THROUGH_IN_MS, delayMillis = FADE_THROUGH_OUT_MS, easing = LinearOutSlowInEasing))
    }

    private fun materialExit(from: String?, to: String?, isPop: Boolean): ExitTransition {
        if (TileLaunch.opening(from, to, isPop) != null) {
            return fadeOut(tween(MaterialMotion.Short4, easing = LinearEasing))
        }
        TileLaunch.closing(from, to, isPop)?.let { tile ->
            return scaleOut(tween(MaterialMotion.Medium4, easing = MaterialMotion.EmphasizedAccelerate), targetScale = TILE_START_SCALE, transformOrigin = tile) +
                fadeOut(tween(MaterialMotion.Medium2, easing = LinearEasing))
        }
        if (isTabSwitch(from, to)) {
            return fadeOut(tween(FADE_THROUGH_OUT_MS, easing = FastOutLinearInEasing))
        }
        val sign = direction(from, to, isPop)
        val travel = if (isPop) sharedAxisDistancePx * sign else -sharedAxisDistancePx * sign
        return slideOutHorizontally(tween(MaterialMotion.Medium2, easing = MaterialMotion.Emphasized)) { travel } +
            fadeOut(tween(FADE_THROUGH_OUT_MS, easing = FastOutLinearInEasing))
    }

    private companion object {
        /** Material's fade through and shared axis: the outgoing page's fade. */
        const val FADE_THROUGH_OUT_MS = 90

        /** Material's fade through and shared axis: the incoming page's fade, after the outgoing one. */
        const val FADE_THROUGH_IN_MS = 210

        /** Material's fade through: how large the incoming page starts. */
        const val FADE_THROUGH_SCALE = 0.92f

        /** The out half of a tab's fade-through: quick, so the new tab is not kept waiting. */
        const val TAB_FADE_OUT_MS = 90

        /** How large a tab starts as it fades in. */
        const val TAB_IN_SCALE = 0.96f

        /** How far the page under a new one sinks back. */
        const val UNDER_SCALE = 0.96f

        /** How far Home sinks back as a tile's page grows over it. */
        const val HOME_SINK = 0.94f

        /** How large a tile's page starts, about a tile's size on a phone. */
        const val TILE_START_SCALE = 0.3f

        /** Home coming forward again as a tile's page shrinks back into its tile. */
        const val TILE_CLOSE_UNDER_MS = 270
    }
}
