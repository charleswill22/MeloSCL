/*
 * Copyright (C) 2026 Melo Project
 *
 * Licensed under the GNU General Public License, version 3 or later.
 * You may obtain a copy of the License at
 *
 *      https://www.gnu.org/licenses/gpl-3.0.html
 */
package `in`.melo.sharedui.adaptive

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** The widest a run of reading text gets, such as lyrics. */
val ReadingMaxWidth = 640.dp

/** The widest a settings page's rows get. */
val SettingsPageMaxWidth = 720.dp

/** The widest a detail page's play row gets, gutters included. */
val PlayRowMaxWidth = 600.dp

/** The most of the window's height a detail page's header picture or cover takes. */
const val ArtMaxScreenShare = 0.6f

/** The narrowest a page of a sideways track shelf gets before a wide window shows one more. */
val ShelfPageMinWidth = 320.dp

/**
 * How many cells at least [minCell] wide fit across [available], [gap] apart, kept within
 * [atLeast] and [atMost]. A phone gets the count it always had; a wider window gets more
 * cells rather than bigger ones.
 */
fun columns(available: Dp, minCell: Dp, gap: Dp, atLeast: Int = 1, atMost: Int = Int.MAX_VALUE): Int =
    ((available + gap) / (minCell + gap)).toInt().coerceIn(atLeast, maxOf(atLeast, atMost))

/**
 * The width of one page in a sideways track shelf: a single page on a phone, side by side
 * pages where there's room, always leaving [peek] of the next in view.
 */
fun shelfPageWidth(available: Dp, gap: Dp, peek: Dp): Dp {
    val room = available - peek
    val pages = columns(room, ShelfPageMinWidth, gap)
    return ((room - gap * (pages - 1)) / pages).coerceAtLeast(160.dp)
}

/** The side player's share of a wide window, before [SidePaneMinWidth] and [SidePaneMaxWidth]. */
const val SidePaneShare = 0.4f
val SidePaneMinWidth = 360.dp
val SidePaneMaxWidth = 520.dp

/** The narrowest the pages may get beside the side player. */
val PagesLaneMinWidth = 440.dp

/**
 * How wide the side player is in [layout], or null where it doesn't fit: the player keeps a
 * phone's width or a little more, and the pages beside it never get narrower than a phone.
 * Only an expanded window gets one; a phone on its side is too short for it.
 */
fun sidePaneWidth(layout: WindowLayout): Dp? {
    if (layout.widthClass != WidthClass.Expanded || layout.isShortAndWide) return null
    val pane = (layout.width * SidePaneShare).coerceIn(SidePaneMinWidth, SidePaneMaxWidth)
    return pane.takeIf { layout.width - pane >= PagesLaneMinWidth }
}

/** Fills the width up to [max], then stays centred at [max]. */
fun Modifier.readableWidth(max: Dp): Modifier =
    fillMaxWidth().wrapContentWidth().widthIn(max = max).fillMaxWidth()

/**
 * [items] in rows of equal cells, as many to a row as fit at [minCell] wide (between
 * [atLeast] and [atMost]). A short last row keeps its cells the width of the others.
 */
@Composable
fun <T> AdaptiveGrid(
    items: List<T>,
    minCell: Dp,
    gap: Dp,
    rowGap: Dp,
    modifier: Modifier = Modifier,
    atLeast: Int = 1,
    atMost: Int = Int.MAX_VALUE,
    cell: @Composable (item: T, modifier: Modifier) -> Unit,
) {
    BoxWithConstraints(modifier) {
        val perRow = columns(maxWidth, minCell, gap, atLeast, atMost)
        Column(verticalArrangement = Arrangement.spacedBy(rowGap)) {
            items.chunked(perRow).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                    row.forEach { item -> cell(item, Modifier.weight(1f)) }
                    repeat(perRow - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}
