/*
 * Copyright (C) 2026 Melo Project
 *
 * Licensed under the GNU General Public License, version 3 or later.
 * You may obtain a copy of the License at
 *
 *      https://www.gnu.org/licenses/gpl-3.0.html
 */
package `in`.melo.presentation.components.scoped

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import `in`.melo.ui.theme.BrutalPagePlayerContrast
import `in`.melo.ui.theme.BrutalPalette
import `in`.melo.ui.theme.brutalAlbumPlayerScheme
import `in`.melo.ui.theme.brutalModeInk
import `in`.melo.ui.theme.brutalPlayerScheme
import `in`.melo.ui.theme.brutalReadablePage
import `in`.melo.ui.theme.contrastRatio
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Neo-Brutalism player page takes its colour from the cover, as the other designs do, and
 * keeps the theme's ink readable on it; with no cover it falls back to the theme's own paper.
 */
class BrutalPlayerSchemeTest {
    private val warmLight = lightColorScheme(primaryContainer = Color(0xFFFFDAD2), onPrimaryContainer = Color(0xFF3B0905))
    private val warmDark = darkColorScheme(primaryContainer = Color(0xFF4A2019), onPrimaryContainer = Color(0xFFFFDAD2))
    private val paleCover = lightColorScheme(primaryContainer = Color(0xFFFEF8E8))

    @Test fun theCoverColoursThePage() {
        val scheme = brutalPlayerTargetScheme(
            isAlbumArtTheme = true, hasAlbumArt = true,
            currentSongActiveScheme = warmDark, lastAlbumScheme = null, isDarkTheme = true,
        )
        assertEquals(Color(0xFF4A2019), scheme.primaryContainer)
        assertEquals(BrutalPalette.NightInk, scheme.onPrimaryContainer)
    }

    @Test fun aLightPageByDayGetsBlackInk() {
        val scheme = brutalAlbumPlayerScheme(warmLight, dark = false)
        assertEquals(Color(0xFFFFDAD2), scheme.primaryContainer)
        assertEquals(BrutalPalette.Ink, scheme.onPrimaryContainer)
        assertEquals(BrutalPalette.Ink, scheme.outline)
        assertEquals(BrutalPalette.Ink, scheme.onSurface)
    }

    @Test fun aWhiteCoverStillGivesADarkPageAtNight() {
        val scheme = brutalAlbumPlayerScheme(paleCover, dark = true)
        assertTrue(scheme.primaryContainer.luminance() < 0.1f)
        assertEquals(BrutalPalette.NightInk, scheme.onPrimaryContainer)
        assertEquals(BrutalPalette.NightInk, scheme.outline)
        assertTrue(contrastRatio(BrutalPalette.NightInk, scheme.primaryContainer) >= BrutalPagePlayerContrast)
    }

    @Test fun aBlackCoverStillGivesALightPageByDay() {
        val scheme = brutalAlbumPlayerScheme(darkColorScheme(primaryContainer = Color(0xFF101010)), dark = false)
        assertTrue(scheme.primaryContainer.luminance() > 0.3f)
        assertEquals(BrutalPalette.Ink, scheme.onPrimaryContainer)
    }

    @Test fun theLastCoverStaysWhileTheNextLoads() {
        val scheme = brutalPlayerTargetScheme(
            isAlbumArtTheme = true, hasAlbumArt = true,
            currentSongActiveScheme = null, lastAlbumScheme = warmLight, isDarkTheme = false,
        )
        assertEquals(Color(0xFFFFDAD2), scheme.primaryContainer)
    }

    @Test fun noCoverOrAnotherPlayerThemeKeepsThePaper() {
        for ((albumTheme, art) in listOf(false to true, true to false)) {
            val scheme = brutalPlayerTargetScheme(
                isAlbumArtTheme = albumTheme, hasAlbumArt = art,
                currentSongActiveScheme = warmLight, lastAlbumScheme = null, isDarkTheme = false,
            )
            assertEquals(brutalPlayerScheme(false).primaryContainer, scheme.primaryContainer)
        }
        val night = brutalPlayerTargetScheme(false, true, warmDark, null, isDarkTheme = true)
        assertEquals(BrutalPalette.NightPaper, night.primaryContainer)
    }

    @Test fun everyPageKeepsTheInkReadableInBothModes() {
        val pages = (0..20).map { Color(it / 20f, it / 20f, it / 20f) } +
            listOf(Color(0xFF475270), Color(0xFF7A6A5A), Color(0xFFFEF8E8), Color(0xFF3F7F3F), Color(0xFFB04A3A))
        for (dark in listOf(false, true)) for (page in pages) {
            val readable = brutalReadablePage(page, dark)
            assertTrue("$page dark=$dark", contrastRatio(brutalModeInk(dark), readable) >= BrutalPagePlayerContrast)
        }
    }

    @Test fun aCoverThatAlreadyReadsKeepsItsExactColour() {
        assertEquals(Color(0xFFFFDAD2), brutalReadablePage(Color(0xFFFFDAD2), dark = false))
        assertEquals(Color(0xFF4A2019), brutalReadablePage(Color(0xFF4A2019), dark = true))
    }
}
