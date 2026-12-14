/*
 * Copyright (C) 2026 Melo Project
 *
 * Licensed under the GNU General Public License, version 3 or later.
 * You may obtain a copy of the License at
 *
 *      https://www.gnu.org/licenses/gpl-3.0.html
 */
package `in`.melo.widget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/** Melo's widget cover is cached under its own key; Google's gets its own, so a switch redraws it. */
class WidgetDesignTest {
    @Test fun meloKeepsItsCacheKeyAndGoogleGetsItsOwn() {
        assertEquals("", WidgetDesign.keySuffix(material = false))
        assertNotEquals(WidgetDesign.keySuffix(material = false), WidgetDesign.keySuffix(material = true))
    }
}
