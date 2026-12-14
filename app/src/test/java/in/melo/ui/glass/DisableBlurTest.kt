/*
 * Copyright (C) 2026 Melo Project
 *
 * Licensed under the GNU General Public License, version 3 or later.
 * You may obtain a copy of the License at
 *
 *      https://www.gnu.org/licenses/gpl-3.0.html
 */
package `in`.melo.ui.glass

import org.junit.Assert.assertEquals
import org.junit.Test

class DisableBlurTest {
    @Test fun disableBlurTurnsOffGlassAndFrostBlur() {
        val off = MeloSurfaceOptions(blur = 18f, blurOff = true)
        assertEquals(0f, off.blurDp(frost = false), 0f)
        assertEquals(0f, off.blurDp(frost = true), 0f)
    }

    @Test fun withBlurOnGlassUsesTheSliderAndFrostItsOwnVeil() {
        val on = MeloSurfaceOptions(blur = 18f)
        assertEquals(18f, on.blurDp(frost = false), 0f)
        assertEquals(FROST_BLUR_DP, on.blurDp(frost = true), 0f)
    }
}
