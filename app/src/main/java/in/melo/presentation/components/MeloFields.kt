/*
 * Copyright (C) 2026 Melo Project
 *
 * Licensed under the GNU General Public License, version 3 or later.
 * You may obtain a copy of the License at
 *
 *      https://www.gnu.org/licenses/gpl-3.0.html
 */
package `in`.melo.presentation.components

import `in`.melo.ui.theme.brutalSurface
import androidx.compose.foundation.layout.Box
import `in`.melo.ui.glass.meloLightGlass
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.background
import `in`.melo.ui.theme.MeloLayout
import `in`.melo.ui.theme.label
import `in`.melo.ui.theme.secondaryLabel

/**
 * The Liquid Glass pill behind the search fields on Search and Settings. Under Material 3 it is
 * the search bar's own container: a full pill in the scheme's high surface container.
 */
@Composable
fun searchFieldSurface(): Modifier =
    if (`in`.melo.ui.theme.isMaterialDesign()) Modifier.background(
        androidx.compose.material3.MaterialTheme.colorScheme.surfaceContainerHigh,
        androidx.compose.foundation.shape.CircleShape,
    )
    else Modifier.meloLightGlass(MeloLayout.PillShape, carriesText = true)

/**
 * How tall the search pill is. Its row is padded out to a full touch target by its caller.
 * Material 3's search bar is 56dp tall.
 */
val SearchFieldHeight get() = when {
    `in`.melo.ui.theme.MeloDesign.material -> 56.dp
    `in`.melo.ui.theme.MeloDesign.brutal -> 44.dp
    else -> 40.dp
}

/**
 * What a page shows in place of its content when there is none to show: nothing found,
 * nothing saved yet, offline, a failed load. A quiet glyph, a short title, a line saying
 * why, and at most one way out ([action]), centred on the page.
 */
@Composable
fun MeloMessageState(
    title: String,
    modifier: Modifier = Modifier,
    message: String? = null,
    icon: ImageVector? = null,
    action: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    // Neo-Brutalism: the glyph sits on a yellow sticker and the way out is an outlined yellow key.
    val brutal = `in`.melo.ui.theme.isBrutalDesign()
    Column(
        modifier.fillMaxWidth().padding(horizontal = MeloLayout.Space8, vertical = MeloLayout.Space8),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(MeloLayout.Space2),
    ) {
        if (icon != null && brutal) Box(
            Modifier
                .padding(bottom = MeloLayout.Space3)
                .size(BrutalMessageTile)
                .brutalSurface(
                    androidx.compose.foundation.shape.RoundedCornerShape(`in`.melo.ui.theme.BrutalTokens.CornerLarge),
                    colors.primaryContainer,
                    colors.outline,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, Modifier.size(MessageIconSize - 8.dp), tint = colors.onPrimaryContainer)
        } else if (icon != null) Icon(
            icon, null, Modifier.padding(bottom = MeloLayout.Space2).size(MessageIconSize), tint = colors.secondaryLabel,
        )
        Text(
            title, Modifier.widthIn(max = MessageMaxWidth), style = MaterialTheme.typography.titleLarge,
            color = colors.label, textAlign = TextAlign.Center,
        )
        if (message != null) Text(
            message, Modifier.widthIn(max = MessageMaxWidth), style = MaterialTheme.typography.bodyMedium,
            color = colors.secondaryLabel, textAlign = TextAlign.Center,
        )
        if (action != null && onAction != null) TextButton(
            onClick = onAction,
            modifier = if (brutal) Modifier
                .padding(top = MeloLayout.Space2)
                .brutalSurface(androidx.compose.foundation.shape.CircleShape, colors.primaryContainer, colors.outline)
            else Modifier,
        ) {
            Text(
                action, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold,
                color = if (brutal) colors.onPrimaryContainer else colors.primary,
            )
        }
    }
}

private val MessageIconSize = 48.dp
private val BrutalMessageTile = 76.dp
private val MessageMaxWidth = 320.dp
