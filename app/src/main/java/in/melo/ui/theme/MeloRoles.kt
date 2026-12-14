/*
 * Copyright (C) 2026 Melo Project
 *
 * Licensed under the GNU General Public License, version 3 or later.
 * You may obtain a copy of the License at
 *
 *      https://www.gnu.org/licenses/gpl-3.0.html
 */
package `in`.melo.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance

/**
 * Green for what is on, live or added (a Together room, a device online, "add" in a list).
 * Melo and Apple keep iOS's system green; Google, which has no green role, takes its primary;
 * Neo-Brutalism its lime.
 */
val meloPositiveColor: Color
    @Composable @ReadOnlyComposable
    get() = when {
        isMaterialDesign() -> MaterialTheme.colorScheme.primary
        isBrutalDesign() -> BrutalPalette.Lime
        MaterialTheme.colorScheme.background.luminance() > 0.5f -> Color(0xFF34C759)
        else -> Color(0xFF30D158)
    }

/**
 * Red for what removes or ends something. Melo and Apple keep iOS's system red, a touch deeper
 * on light pages; Google and Neo-Brutalism take their own error colour.
 */
val meloDestructiveColor: Color
    @Composable @ReadOnlyComposable
    get() = when {
        isMaterialDesign() || isBrutalDesign() -> MaterialTheme.colorScheme.error
        MaterialTheme.colorScheme.background.luminance() > 0.5f -> Color(0xFFFF3B30)
        else -> Color(0xFFFF453A)
    }

/** What sits on [meloPositiveColor] or [meloDestructiveColor] as a fill: ink on Neo-Brutalism's bright ones. */
val meloOnStatusColor: Color
    @Composable @ReadOnlyComposable
    get() = when {
        isMaterialDesign() -> MaterialTheme.colorScheme.onPrimary
        isBrutalDesign() -> BrutalPalette.Ink
        else -> Color.White
    }
