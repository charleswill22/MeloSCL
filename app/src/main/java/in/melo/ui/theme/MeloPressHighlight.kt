/*
 * Copyright (C) 2026 Melo Project
 *
 * Licensed under the GNU General Public License, version 3 or later.
 * You may obtain a copy of the License at
 *
 *      https://www.gnu.org/licenses/gpl-3.0.html
 */
package `in`.melo.ui.theme

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import kotlinx.coroutines.launch

/**
 * What a tap shows on a row or a button: the whole of it washed a little lighter (darker in
 * the light theme) while pressed, faded in quickly and out softly, so even a quick tap shows.
 *
 * It stands in for Android's ripple everywhere [androidx.compose.foundation.LocalIndication]
 * is read: from Android 12 the ripple sparkles, a scatter of grain across the row, which no
 * other surface in Melo does. With animations removed the wash cuts in and out.
 */
class MeloPressHighlight(
    private val color: Color,
    private val reducedMotion: Boolean = false,
) : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode =
        PressHighlightNode(interactionSource, color, reducedMotion)

    override fun equals(other: Any?): Boolean =
        other is MeloPressHighlight && other.color == color && other.reducedMotion == reducedMotion

    override fun hashCode(): Int = 31 * color.hashCode() + reducedMotion.hashCode()
}

private class PressHighlightNode(
    private val source: InteractionSource,
    private val color: Color,
    private val reducedMotion: Boolean,
) : Modifier.Node(), DrawModifierNode {
    private val shown = Animatable(0f)

    override fun onAttach() {
        coroutineScope.launch {
            var held = 0
            source.interactions.collect { interaction ->
                when (interaction) {
                    is PressInteraction.Press -> {
                        held++
                        launch {
                            if (reducedMotion) shown.snapTo(1f)
                            else shown.animateTo(1f, tween(MeloMotion.PressInMillis, easing = MeloMotion.Easing))
                        }
                    }
                    is PressInteraction.Release, is PressInteraction.Cancel -> {
                        held = (held - 1).coerceAtLeast(0)
                        if (held == 0) {
                            launch {
                                if (reducedMotion) {
                                    shown.snapTo(0f)
                                } else {
                                    // A quick tap still shows before it goes.
                                    if (shown.value < 1f) {
                                        shown.animateTo(1f, tween(MeloMotion.PressInMillis, easing = MeloMotion.Easing))
                                    }
                                    shown.animateTo(0f, tween(MeloMotion.PressOutMillis, easing = MeloMotion.Easing))
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    override fun ContentDrawScope.draw() {
        drawContent()
        val alpha = shown.value * PRESS_ALPHA
        if (alpha > 0f) drawRect(color.copy(alpha = alpha))
    }
}

/** How strong the wash is at its height. */
private const val PRESS_ALPHA = 0.10f
