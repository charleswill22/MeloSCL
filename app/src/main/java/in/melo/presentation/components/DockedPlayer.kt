/*
 * Copyright (C) 2026 Melo Project
 *
 * Licensed under the GNU General Public License, version 3 or later.
 * You may obtain a copy of the License at
 *
 *      https://www.gnu.org/licenses/gpl-3.0.html
 */
package `in`.melo.presentation.components

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf

/**
 * The player shown in the side pane of a wide window rather than as a sheet: it never
 * collapses, and its collapse button grows it over the pages ([fullScreen]) and back.
 */
@Immutable
class DockedPlayer(val fullScreen: Boolean, val toggleFullScreen: () -> Unit)

/** The side pane the player is in, or null for the sheet. */
val LocalDockedPlayer = compositionLocalOf<DockedPlayer?> { null }
