/*
 * Copyright (C) 2026 Melo Project
 *
 * Licensed under the GNU General Public License, version 3 or later.
 * You may obtain a copy of the License at
 *
 *      https://www.gnu.org/licenses/gpl-3.0.html
 */
package `in`.melo.sharedui.components

import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput

/**
 * A mouse's right button runs [onSecondaryClick]: on a tablet with a mouse or trackpad, the
 * same menu a long-press opens. Touch and the left button pass through untouched. Null does
 * nothing, so a caller can pass its optional long-press straight in.
 */
fun Modifier.secondaryClick(onSecondaryClick: (() -> Unit)?): Modifier =
    if (onSecondaryClick == null) this
    else pointerInput(onSecondaryClick) {
        awaitPointerEventScope {
            while (true) {
                // Seen before the click handlers below, so a right-click never also counts as a tap.
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.type == PointerEventType.Press && event.buttons.isSecondaryPressed) {
                    event.changes.forEach { it.consume() }
                    onSecondaryClick()
                }
            }
        }
    }
