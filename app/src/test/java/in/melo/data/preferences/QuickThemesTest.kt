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
import org.junit.Assert.assertNull
import org.junit.Test

class QuickThemesTest {
    @Test fun aNewInstallIsInTheMeloTheme() {
        assertEquals(QuickTheme.MELO, QuickThemes.matching(AppSettings()))
    }

    @Test fun eachThemeIsRecognisedOnceApplied() {
        for (theme in QuickTheme.entries) {
            assertEquals(theme, QuickThemes.matching(QuickThemes.apply(AppSettings(), theme)))
        }
    }

    @Test fun noTwoThemesAreTheSame() {
        val all = QuickTheme.entries.map(QuickThemes::values)
        assertEquals(all.size, all.toSet().size)
    }

    @Test fun changingOneOfItsSettingsLeavesTheTheme() {
        val apple = QuickThemes.apply(AppSettings(), QuickTheme.APPLE)
        assertNull(QuickThemes.matching(apple.copy(surfaceStyle = "frost")))
    }

    @Test fun applyingAThemeLeavesEverythingElseAlone() {
        val before = AppSettings(compactLists = true, homeDialRows = 3)
        val after = QuickThemes.apply(before, QuickTheme.GOOGLE)
        assertEquals(true, after.compactLists)
        assertEquals(3, after.homeDialRows)
    }

    @Test fun theGoogleThemeSurvivesSavingAndReloading() {
        val google = QuickThemes.apply(AppSettings(), QuickTheme.GOOGLE)
        val restored = AppSettings.fromJson(JSONObject(google.toJson().toString()))
        assertEquals(AppSettings.DESIGN_MATERIAL, restored.designSystem)
        assertEquals(AppSettings.THEME_SYSTEM, restored.themeMode)
        assertEquals(QuickTheme.GOOGLE, QuickThemes.matching(restored))
    }

    @Test fun theVibrantThemeSurvivesSavingAndReloading() {
        val vibrant = AppSettings(themeMode = AppSettings.THEME_VIBRANT)
        val restored = AppSettings.fromJson(JSONObject(vibrant.toJson().toString()))
        assertEquals(AppSettings.THEME_VIBRANT, restored.themeMode)
    }

    @Test fun onlyTheGoogleThemeTurnsOnMaterialDesign() {
        assertEquals(AppSettings.DESIGN_MATERIAL, QuickThemes.apply(AppSettings(), QuickTheme.GOOGLE).designSystem)
        assertEquals(AppSettings.DESIGN_MELO, QuickThemes.apply(AppSettings(), QuickTheme.MELO).designSystem)
        assertEquals(AppSettings.DESIGN_MELO, QuickThemes.apply(AppSettings(), QuickTheme.APPLE).designSystem)
    }

    @Test fun leavingGoogleForMeloOrAppleTurnsMaterialDesignOffAgain() {
        val google = QuickThemes.apply(AppSettings(), QuickTheme.GOOGLE)
        for (theme in listOf(QuickTheme.MELO, QuickTheme.APPLE)) {
            val back = QuickThemes.apply(google, theme)
            assertEquals(AppSettings.DESIGN_MELO, back.designSystem)
            assertEquals(theme, QuickThemes.matching(back))
        }
    }

    @Test fun anUnknownDesignSystemFallsBackToMelo() {
        val json = AppSettings().toJson().put("designSystem", "metro")
        assertEquals(AppSettings.DESIGN_MELO, AppSettings.fromJson(json).designSystem)
    }

    @Test fun aBackupFromBeforeTheDesignSystemIsInMelo() {
        val json = AppSettings().toJson().apply { remove("designSystem") }
        assertEquals(AppSettings.DESIGN_MELO, AppSettings.fromJson(json).designSystem)
    }

    @Test fun keysRoundTrip() {
        for (theme in QuickTheme.entries) assertEquals(theme, QuickTheme.of(theme.key))
        assertNull(QuickTheme.of("custom"))
    }

    @Test fun theNeoBrutalismThemeTurnsOnTheBrutalDesign() {
        val brutal = QuickThemes.apply(AppSettings(), QuickTheme.NEO_BRUTALISM)
        assertEquals(AppSettings.DESIGN_BRUTAL, brutal.designSystem)
        assertEquals(AppSettings.THEME_LIGHT, brutal.themeMode)
        assertEquals(false, brutal.ambientBackground)
        assertEquals(QuickTheme.NEO_BRUTALISM, QuickThemes.matching(brutal))
    }

    @Test fun theNeoBrutalismThemeSurvivesSavingAndReloading() {
        val brutal = QuickThemes.apply(AppSettings(), QuickTheme.NEO_BRUTALISM)
        val restored = AppSettings.fromJson(JSONObject(brutal.toJson().toString()))
        assertEquals(AppSettings.DESIGN_BRUTAL, restored.designSystem)
        assertEquals(QuickTheme.NEO_BRUTALISM, QuickThemes.matching(restored))
    }

    @Test fun neoBrutalismInDarkIsKeptToo() {
        // Changing the light/dark setting keeps the design, and the Quick theme still names it.
        val dark = QuickThemes.apply(AppSettings(), QuickTheme.NEO_BRUTALISM).copy(themeMode = AppSettings.THEME_DARK)
        val restored = AppSettings.fromJson(JSONObject(dark.toJson().toString()))
        assertEquals(AppSettings.DESIGN_BRUTAL, restored.designSystem)
        assertEquals(AppSettings.THEME_DARK, restored.themeMode)
        assertEquals(QuickTheme.NEO_BRUTALISM, QuickThemes.matching(restored))
    }

    @Test fun theThemeModeNeverLeavesAQuickTheme() {
        val modes = listOf(AppSettings.THEME_SYSTEM, AppSettings.THEME_LIGHT, AppSettings.THEME_DARK, AppSettings.THEME_VIBRANT)
        for (theme in QuickTheme.entries) {
            for (mode in modes) {
                assertEquals("$theme $mode", theme, QuickThemes.matching(QuickThemes.apply(AppSettings(), theme).copy(themeMode = mode)))
            }
        }
    }

    @Test fun themesStayDistinctWithoutTheThemeMode() {
        val all = QuickTheme.entries.map { QuickThemes.values(it).copy(themeMode = "") }
        assertEquals(all.size, all.toSet().size)
    }

    @Test fun leavingNeoBrutalismRestoresEachThemesOwnDesign() {
        val brutal = QuickThemes.apply(AppSettings(), QuickTheme.NEO_BRUTALISM)
        val expected = mapOf(
            QuickTheme.MELO to AppSettings.DESIGN_MELO,
            QuickTheme.APPLE to AppSettings.DESIGN_MELO,
            QuickTheme.GOOGLE to AppSettings.DESIGN_MATERIAL,
        )
        for ((theme, design) in expected) {
            val back = QuickThemes.apply(brutal, theme)
            assertEquals(design, back.designSystem)
            assertEquals(theme, QuickThemes.matching(back))
        }
    }

    @Test fun theOtherThemesAreUnchangedByNeoBrutalism() {
        assertEquals(AppSettings.DESIGN_MELO, QuickThemes.apply(AppSettings(), QuickTheme.MELO).designSystem)
        assertEquals(AppSettings.DESIGN_MELO, QuickThemes.apply(AppSettings(), QuickTheme.APPLE).designSystem)
        assertEquals(AppSettings.DESIGN_MATERIAL, QuickThemes.apply(AppSettings(), QuickTheme.GOOGLE).designSystem)
    }
}
