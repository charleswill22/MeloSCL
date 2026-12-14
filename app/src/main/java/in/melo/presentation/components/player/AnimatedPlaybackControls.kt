/*
 * Copyright (C) 2026 Melo Project
 *
 * Licensed under the GNU General Public License, version 3 or later.
 * You may obtain a copy of the License at
 *
 *      https://www.gnu.org/licenses/gpl-3.0.html
 */
package `in`.melo.presentation.components.player

import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Box
import `in`.melo.ui.glass.pressShade
import `in`.melo.ui.glass.pressSink
import `in`.melo.ui.glass.rememberPressDent
import `in`.melo.presentation.icons.MeloIcons
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import `in`.melo.R
import `in`.melo.presentation.components.LocalMaterialTheme
import `in`.melo.presentation.components.MeloFilledIconButton
import `in`.melo.presentation.components.BufferingGlyph
import `in`.melo.ui.theme.brutalBox
import androidx.compose.foundation.clickable

/** Fixed controls preserve touch targets during rapid skips and respect reduced motion. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
/**
 * True while this phone listens in someone else's Melo Together room: skipping, seeking, shuffle and
 * repeat are the host's, so they are drawn faded.
 */
val LocalHostHoldsControls = androidx.compose.runtime.compositionLocalOf { false }

/** How faded a control only the host can use is drawn. */
internal const val HOST_ONLY_ALPHA = 0.38f

@Composable
fun AnimatedPlaybackControls(
    isPlayingProvider: () -> Boolean,
    isBufferingProvider: () -> Boolean = { false },
    onPrevious: () -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = 90.dp,
    colorPlayPause: Color = LocalMaterialTheme.current.primary,
    tintPlayPauseIcon: Color = LocalMaterialTheme.current.onPrimary,
    playPauseIconSize: Dp = 36.dp,
    iconSize: Dp = 32.dp,
) {
    val buffering = isBufferingProvider()
    val playing = isPlayingProvider() && !buffering
    val bufferingDescription = stringResource(R.string.melo_preparing)
    val haptics = `in`.melo.presentation.utils.rememberHaptics()
    fun feedback(haptic: `in`.melo.presentation.utils.Haptic, action: () -> Unit) {
        haptics.play(haptic)
        action()
    }
    val skipAlpha = if (LocalHostHoldsControls.current) HOST_ONLY_ALPHA else 1f
    if (`in`.melo.ui.theme.isMaterialDesign()) {
        MaterialPlaybackControls(
            playing = playing,
            showPause = if (buffering) isPlayingProvider() else playing,
            buffering = buffering,
            bufferingDescription = bufferingDescription,
            onPrevious = { feedback(`in`.melo.presentation.utils.Haptic.SkipPrevious, onPrevious) },
            onPlayPause = { feedback(if (playing) `in`.melo.presentation.utils.Haptic.Pause else `in`.melo.presentation.utils.Haptic.Resume, onPlayPause) },
            onNext = { feedback(`in`.melo.presentation.utils.Haptic.SkipNext, onNext) },
            modifier = modifier,
            height = height,
            colorPlayPause = colorPlayPause,
            tintPlayPauseIcon = tintPlayPauseIcon,
            playPauseIconSize = playPauseIconSize,
            iconSize = iconSize,
            skipAlpha = skipAlpha,
        )
        return
    }
    if (`in`.melo.ui.theme.isBrutalDesign()) {
        BrutalPlaybackControls(
            showPause = if (buffering) isPlayingProvider() else playing,
            buffering = buffering,
            bufferingDescription = bufferingDescription,
            onPrevious = { feedback(`in`.melo.presentation.utils.Haptic.SkipPrevious, onPrevious) },
            onPlayPause = { feedback(if (playing) `in`.melo.presentation.utils.Haptic.Pause else `in`.melo.presentation.utils.Haptic.Resume, onPlayPause) },
            onNext = { feedback(`in`.melo.presentation.utils.Haptic.SkipNext, onNext) },
            modifier = modifier,
            height = height,
            colorPlayPause = colorPlayPause,
            tintPlayPauseIcon = tintPlayPauseIcon,
            playPauseIconSize = playPauseIconSize,
            iconSize = iconSize,
            skipAlpha = skipAlpha,
        )
        return
    }
    Row(modifier.fillMaxWidth().heightIn(min = height),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically) {
        val previousDent = rememberPressDent()
        `in`.melo.presentation.components.MeloRowIconButton(onClick = { feedback(`in`.melo.presentation.utils.Haptic.SkipPrevious, onPrevious) }, modifier = Modifier.size(64.dp).pressSink(previousDent).graphicsLayer { alpha = skipAlpha },
            interactionSource = previousDent.interactions) {
            Icon(MeloIcons.Rewind, stringResource(R.string.melo_previous),
                Modifier.size(iconSize), tint = LocalMaterialTheme.current.onSurface)
        }
        // Sinks under the finger and its light turns over, like a pushed-in dish.
        val playDent = rememberPressDent()
        MeloFilledIconButton(onClick = { feedback(if (playing) `in`.melo.presentation.utils.Haptic.Pause else `in`.melo.presentation.utils.Haptic.Resume, onPlayPause) },
            modifier = Modifier.size(height.coerceIn(64.dp, 80.dp)).pressSink(playDent),
            interactionSource = playDent.interactions, pressMotion = false,
            shape = CircleShape, colors = IconButtonDefaults.filledIconButtonColors(
                containerColor = colorPlayPause, contentColor = tintPlayPauseIcon)) {
          Box(Modifier.fillMaxSize().pressShade(playDent), contentAlignment = Alignment.Center) {
            // While waiting, the glyph shows what is about to happen: the song is on its way.
            val showPause = if (buffering) isPlayingProvider() else playing
            BufferingGlyph(
                buffering = buffering,
                color = tintPlayPauseIcon,
                ringSize = height.coerceIn(64.dp, 80.dp) - 14.dp,
                bufferingDescription = bufferingDescription,
            ) {
                Icon(if (showPause) MeloIcons.Pause else MeloIcons.PlayArrow,
                    if (buffering) null else stringResource(if (showPause) R.string.melo_pause else R.string.common_play),
                    Modifier.size(playPauseIconSize))
            }
          }
        }
        val nextDent = rememberPressDent()
        `in`.melo.presentation.components.MeloRowIconButton(onClick = { feedback(`in`.melo.presentation.utils.Haptic.SkipNext, onNext) }, modifier = Modifier.size(64.dp).pressSink(nextDent).graphicsLayer { alpha = skipAlpha },
            interactionSource = nextDent.interactions) {
            Icon(MeloIcons.FastForward, stringResource(R.string.melo_next),
                Modifier.size(iconSize), tint = LocalMaterialTheme.current.onSurface)
        }
    }
}

/**
 * The Google theme's transport, after Material 3 Expressive's media controls: tonal skip buttons
 * either side of a large play button that morphs with the state, a circle while paused that
 * widens into a rounded rectangle while playing. Every button is well over 48dp.
 */
@Composable
private fun MaterialPlaybackControls(
    playing: Boolean,
    showPause: Boolean,
    buffering: Boolean,
    bufferingDescription: String,
    onPrevious: () -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    modifier: Modifier,
    height: Dp,
    colorPlayPause: Color,
    tintPlayPauseIcon: Color,
    playPauseIconSize: Dp,
    iconSize: Dp,
    skipAlpha: Float,
) {
    val playHeight = height.coerceIn(64.dp, 80.dp)
    val spatial = androidx.compose.animation.core.spring<Dp>(
        dampingRatio = `in`.melo.ui.theme.MeloMotion.BounceDamping,
        stiffness = `in`.melo.ui.theme.MeloMotion.BounceStiffness,
    )
    val playWidth by androidx.compose.animation.core.animateDpAsState(
        if (showPause) playHeight * 1.5f else playHeight, spatial, label = "playWidth",
    )
    val playCorner by androidx.compose.animation.core.animateDpAsState(
        if (showPause) `in`.melo.ui.theme.MaterialShapeScale.ExtraLarge else playHeight / 2, spatial, label = "playCorner",
    )
    // The player's own scheme, drawn from the album art, not the app's.
    val scheme = LocalMaterialTheme.current
    val skipColors = IconButtonDefaults.filledTonalIconButtonColors(
        containerColor = scheme.secondaryContainer,
        contentColor = scheme.onSecondaryContainer,
    )
    val skipShape = androidx.compose.foundation.shape.RoundedCornerShape(`in`.melo.ui.theme.MaterialShapeScale.LargeIncreased)
    Row(
        modifier.fillMaxWidth().heightIn(min = height),
        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        androidx.compose.material3.FilledTonalIconButton(
            onClick = onPrevious,
            modifier = Modifier.size(64.dp).graphicsLayer { alpha = skipAlpha },
            shape = skipShape,
            colors = skipColors,
        ) {
            Icon(MeloIcons.SkipPrevious, stringResource(R.string.melo_previous), Modifier.size(iconSize))
        }
        androidx.compose.material3.FilledIconButton(
            onClick = onPlayPause,
            modifier = Modifier.height(playHeight).width(playWidth),
            shape = androidx.compose.foundation.shape.RoundedCornerShape(playCorner),
            colors = IconButtonDefaults.filledIconButtonColors(
                containerColor = colorPlayPause,
                contentColor = tintPlayPauseIcon,
            ),
        ) {
            if (buffering) {
                `in`.melo.presentation.components.MaterialLoadingIndicator(
                    Modifier.size(playPauseIconSize + 8.dp)
                        .semantics { contentDescription = bufferingDescription },
                )
            } else {
                Icon(
                    if (showPause) MeloIcons.Pause else MeloIcons.PlayArrow,
                    stringResource(if (showPause) R.string.melo_pause else R.string.common_play),
                    Modifier.size(playPauseIconSize),
                )
            }
        }
        androidx.compose.material3.FilledTonalIconButton(
            onClick = onNext,
            modifier = Modifier.size(64.dp).graphicsLayer { alpha = skipAlpha },
            shape = skipShape,
            colors = skipColors,
        ) {
            Icon(MeloIcons.SkipNext, stringResource(R.string.melo_next), Modifier.size(iconSize))
        }
    }
}

/**
 * Neo-Brutalism's transport, like the keys of a physical player: a large round play button in the
 * accent colour, outlined in ink on a hard shadow, that sinks into its shadow under the finger;
 * bold ink skip glyphs either side. Every button keeps a target of at least 64dp.
 */
@Composable
private fun BrutalPlaybackControls(
    showPause: Boolean,
    buffering: Boolean,
    bufferingDescription: String,
    onPrevious: () -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    modifier: Modifier,
    height: Dp,
    colorPlayPause: Color,
    tintPlayPauseIcon: Color,
    playPauseIconSize: Dp,
    iconSize: Dp,
    skipAlpha: Float,
) {
    val playSize = height.coerceIn(64.dp, 80.dp)
    val ink = LocalMaterialTheme.current.onSurface
    Row(
        modifier.fillMaxWidth().heightIn(min = height),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val previousPress = androidx.compose.runtime.remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
        `in`.melo.presentation.components.MeloRowIconButton(
            onClick = onPrevious,
            modifier = Modifier.size(64.dp).graphicsLayer { alpha = skipAlpha },
            interactionSource = previousPress,
        ) {
            Icon(MeloIcons.SkipPrevious, stringResource(R.string.melo_previous), Modifier.size(iconSize + 6.dp), tint = ink)
        }
        val playPress = androidx.compose.runtime.remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
        Box(
            Modifier
                .size(playSize)
                .brutalBox(CircleShape, fill = colorPlayPause, shadow = `in`.melo.ui.theme.BrutalTokens.ShadowLarge, interactionSource = playPress)
                .clickable(
                    interactionSource = playPress,
                    indication = null,
                    role = androidx.compose.ui.semantics.Role.Button,
                    onClick = onPlayPause,
                ),
            contentAlignment = Alignment.Center,
        ) {
            BufferingGlyph(
                buffering = buffering,
                color = tintPlayPauseIcon,
                ringSize = playSize - 14.dp,
                bufferingDescription = bufferingDescription,
            ) {
                Icon(
                    if (showPause) MeloIcons.Pause else MeloIcons.PlayArrow,
                    if (buffering) null else stringResource(if (showPause) R.string.melo_pause else R.string.common_play),
                    Modifier.size(playPauseIconSize),
                    tint = tintPlayPauseIcon,
                )
            }
        }
        val nextPress = androidx.compose.runtime.remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
        `in`.melo.presentation.components.MeloRowIconButton(
            onClick = onNext,
            modifier = Modifier.size(64.dp).graphicsLayer { alpha = skipAlpha },
            interactionSource = nextPress,
        ) {
            Icon(MeloIcons.SkipNext, stringResource(R.string.melo_next), Modifier.size(iconSize + 6.dp), tint = ink)
        }
    }
}
