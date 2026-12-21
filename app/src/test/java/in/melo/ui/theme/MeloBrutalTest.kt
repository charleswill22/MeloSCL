/*
 * Copyright (C) 2026 Melo Project
 *
 * Licensed under the GNU General Public License, version 3 or later.
 * You may obtain a copy of the License at
 *
 *      https://www.gnu.org/licenses/gpl-3.0.html
 */
package `in`.melo.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import `in`.melo.data.preferences.AppSettings
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Neo-Brutalism design: its key, its corner scale, its light and dark schemes (read at a
 * comfortable contrast), and that switching to it and back leaves Melo's own tokens as they were.
 */
class MeloBrutalTest {
    @After fun backToMelo() {
        MeloDesign.active = MeloDesign.MELO
    }

    @Test fun theBrutalKeyRoundTrips() {
        assertSame(MeloDesign.BRUTAL, MeloDesign.of(AppSettings.DESIGN_BRUTAL))
        assertSame(MeloDesign.BRUTAL, MeloDesign.of(MeloDesign.BRUTAL.key))
    }

    @Test fun onlyBrutalTurnsOnBrutal() {
        MeloDesign.active = MeloDesign.BRUTAL
        assertTrue(MeloDesign.brutal)
        assertFalse(MeloDesign.material)
        MeloDesign.active = MeloDesign.MATERIAL
        assertFalse(MeloDesign.brutal)
        MeloDesign.active = MeloDesign.MELO
        assertFalse(MeloDesign.brutal)
    }

    @Test fun cornersSnapToTheBrutalScale() {
        assertEquals(0.dp, BrutalTokens.snap(2.dp))
        assertEquals(6.dp, BrutalTokens.snap(8.dp))
        assertEquals(10.dp, BrutalTokens.snap(12.dp))
        assertEquals(16.dp, BrutalTokens.snap(14.dp))
        assertEquals(16.dp, BrutalTokens.snap(26.dp))
        assertEquals(16.dp, BrutalTokens.snap(40.dp))
    }

    @Test fun roundThingsStayRound() {
        assertEquals(RoundedCornerShape(percent = 50), BrutalTokens.shape(BrutalTokens.RoundFrom))
        assertEquals(RoundedCornerShape(percent = 50), BrutalTokens.shape(100.dp))
        assertEquals(RoundedCornerShape(10.dp), BrutalTokens.shape(12.dp))
    }

    @Test fun meloCornersFollowTheBrutalScaleWhileItIsOn() {
        MeloDesign.active = MeloDesign.BRUTAL
        assertEquals(16.dp, meloCorner(18.dp))
        assertEquals(10.dp, meloCorner(10.dp))
        assertEquals(BrutalTokens.snap(26.dp), MeloLayout.CornerMenu)
    }

    @Test fun brutalKeepsMelosMotionAndFont() {
        MeloDesign.active = MeloDesign.MELO
        val melo = listOf(MeloMotion.Fast, MeloMotion.Standard, MeloMotion.Emphasised, MeloMotion.Slow, MeloSans)
        MeloDesign.active = MeloDesign.BRUTAL
        assertEquals(melo, listOf(MeloMotion.Fast, MeloMotion.Standard, MeloMotion.Emphasised, MeloMotion.Slow, MeloSans))
    }

    @Test fun switchingBackToMeloRestoresEveryToken() {
        MeloDesign.active = MeloDesign.MELO
        val before = listOf(MeloLayout.CornerCard, MeloLayout.CornerMenu, MeloLayout.CornerSheet, MeloLayout.ArtworkShape, meloCorner(18.dp))
        MeloDesign.active = MeloDesign.BRUTAL
        MeloDesign.active = MeloDesign.MELO
        val after = listOf(MeloLayout.CornerCard, MeloLayout.CornerMenu, MeloLayout.CornerSheet, MeloLayout.ArtworkShape, meloCorner(18.dp))
        assertEquals(before, after)
    }

    @Test fun lightIsPaperAndDarkIsNight() {
        assertTrue(brutalColorScheme(dark = false).background.luminance() > 0.5f)
        assertTrue(brutalColorScheme(dark = true).background.luminance() < 0.5f)
        // The ink is the outline, so borders and shadows read on either page.
        assertEquals(brutalColorScheme(dark = false).onSurface, brutalColorScheme(dark = false).outline)
        assertEquals(brutalColorScheme(dark = true).onSurface, brutalColorScheme(dark = true).outline)
    }

    @Test fun wordsReadOnEverySurfaceInLightAndDark() {
        for (dark in listOf(false, true)) {
            val s = brutalColorScheme(dark)
            val pairs = mapOf(
                "onBackground" to (s.onBackground to s.background),
                "onSurface" to (s.onSurface to s.surface),
                "onSurfaceVariant" to (s.onSurfaceVariant to s.surface),
                "onSurfaceContainer" to (s.onSurface to s.surfaceContainer),
                "onPrimary" to (s.onPrimary to s.primary),
                "onPrimaryContainer" to (s.onPrimaryContainer to s.primaryContainer),
                "onSecondaryContainer" to (s.onSecondaryContainer to s.secondaryContainer),
                "onTertiaryContainer" to (s.onTertiaryContainer to s.tertiaryContainer),
                "onError" to (s.onError to s.error),
                "primaryOnPage" to (s.primary to s.background),
            )
            for ((name, pair) in pairs) {
                val ratio = contrast(pair.first, pair.second)
                assertTrue("$name in ${if (dark) "dark" else "light"}: $ratio", ratio >= 4.5f)
            }
        }
    }

    @Test fun thePlayerIsPaperAndTheMiniPlayerIsYellowWithInk() {
        for (dark in listOf(false, true)) {
            val player = brutalPlayerScheme(dark)
            assertEquals(brutalColorScheme(dark).background, player.primaryContainer)
            assertTrue(contrast(player.onPrimaryContainer, player.primaryContainer) >= 4.5f)
            assertTrue(contrast(player.tertiaryFixedDim, player.onTertiaryFixed) >= 4.5f)
        }
        val mini = brutalMiniPlayerScheme()
        assertEquals(BrutalPalette.Yellow, mini.surface)
        assertTrue(contrast(mini.onSurface, mini.surface) >= 4.5f)
        assertTrue(contrast(mini.onSurfaceVariant, mini.surface) >= 4.5f)
    }

    @Test fun inkIsChosenForTheFillUnderIt() {
        assertEquals(BrutalPalette.Ink, brutalContentOn(BrutalPalette.Yellow))
        assertEquals(BrutalPalette.Ink, brutalContentOn(Color.Transparent))
        assertEquals(BrutalPalette.NightInk, brutalContentOn(BrutalPalette.NightRaised))
    }

    private fun contrast(a: Color, b: Color): Float {
        val la = a.luminance()
        val lb = b.luminance()
        return (maxOf(la, lb) + 0.05f) / (minOf(la, lb) + 0.05f)
    }
}
