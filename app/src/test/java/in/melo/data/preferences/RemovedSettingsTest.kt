/*
 * Copyright (C) 2026 Melo Project
 *
 * Licensed under the GNU General Public License, version 3 or later.
 * You may obtain a copy of the License at
 *
 *      https://www.gnu.org/licenses/gpl-3.0.html
 */
package `in`.melo.data.preferences

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** Settings that were taken out: what an older install or backup saved still loads, and is not written again. */
class RemovedSettingsTest {
    @Test fun anOldFullScreenDetailCoverKeyStillLoads() {
        val old = AppSettings().toJson().put("fullScreenDetailCover", true)
        assertEquals(AppSettings(), AppSettings.fromJson(JSONObject(old.toString())))
    }

    @Test fun theFullScreenDetailCoverKeyIsNoLongerSaved() {
        assertFalse(AppSettings().toJson().has("fullScreenDetailCover"))
    }

    @Test fun theScrollbarSwitchIsGoneAndAnOldValueStillLoads() {
        assertFalse(AppSettings().toJson().has("showScrollbar"))
        assertEquals(AppSettings(), AppSettings.fromJson(JSONObject().put("showScrollbar", true)))
    }
}
