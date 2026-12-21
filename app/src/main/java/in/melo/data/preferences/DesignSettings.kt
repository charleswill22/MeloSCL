/*
 * Copyright (C) 2026 Melo Project
 *
 * Licensed under the GNU General Public License, version 3 or later.
 * You may obtain a copy of the License at
 *
 *      https://www.gnu.org/licenses/gpl-3.0.html
 */
package `in`.melo.data.preferences

/**
 * Appearance settings that only mean something in Melo's own design (Melo and Apple), and so are
 * not shown while the Google theme's Material 3 design is on. Neo-Brutalism hides the ones about
 * glass, the colour wash and tile styles, since it is solid paper throughout. Hiding one only takes its row off the
 * page and out of settings search: its saved value is kept, so going back to Melo or Apple brings
 * it back as it was.
 */
enum class DesignOnlySetting {
    /** Glass, Frost or Solid: Material 3 has its own tonal surfaces. */
    APP_STYLE,

    /** Glass transparency, blur, saturation and tint. */
    GLASS_OPTIONS,

    /** The colour wash behind the pages. */
    AMBIENT_BACKGROUND,

    /** Folding the mini player into the tab bar. */
    FOLD_MINI_PLAYER,

    /** Plain, Edge or Glass Speed Dial tiles. */
    DIAL_TILE_STYLE,
}

object DesignSettings {
    private fun material(designSystem: String) = designSystem == AppSettings.DESIGN_MATERIAL
    private fun brutal(designSystem: String) = designSystem == AppSettings.DESIGN_BRUTAL

    /** Settings Neo-Brutalism keeps: its tab bar is a bordered block the mini player can fold into. */
    private val brutalKeeps = setOf(DesignOnlySetting.FOLD_MINI_PLAYER)

    /** Whether [setting]'s row is shown under [designSystem]. */
    fun shows(setting: DesignOnlySetting, designSystem: String): Boolean = when {
        material(designSystem) -> false
        brutal(designSystem) -> setting in brutalKeeps
        else -> true
    }

    /**
     * Whether the player's own colour settings show: the album-art player theme, its palette, and
     * the blurred artwork backdrop. Neo-Brutalism keeps the player on its own paper and yellow
     * bar, so it hides them (their saved values are kept, as for every hidden row).
     */
    fun showsPlayerColours(designSystem: String): Boolean = !brutal(designSystem)

    /**
     * The progress bar styles offered: Glow is Melo's own, so Material keeps Wavy and Flat.
     * Neo-Brutalism draws one seek bar of its own (a chunky outlined track), so it offers only
     * Flat and the row is not shown.
     */
    fun progressStyles(designSystem: String): List<String> = when {
        brutal(designSystem) -> listOf(AppSettings.PROGRESS_PLAIN)
        material(designSystem) -> listOf(AppSettings.PROGRESS_PLAIN, AppSettings.PROGRESS_WAVE)
        else -> listOf(AppSettings.PROGRESS_PLAIN, AppSettings.PROGRESS_GLOW, AppSettings.PROGRESS_WAVE)
    }

    /** The progress style shown as chosen: a saved Glow reads as Flat under Material, and is kept. */
    fun shownProgressStyle(saved: String, designSystem: String): String =
        if (saved in progressStyles(designSystem)) saved else AppSettings.PROGRESS_PLAIN

    /**
     * The Theme choices offered. Neo-Brutalism keeps its own paper and accents, so Vibrant there
     * would only be Dark under another name: it offers System, Light and Dark.
     */
    fun themeModes(designSystem: String): List<String> =
        if (brutal(designSystem)) listOf(AppSettings.THEME_SYSTEM, AppSettings.THEME_LIGHT, AppSettings.THEME_DARK)
        else listOf(AppSettings.THEME_SYSTEM, AppSettings.THEME_LIGHT, AppSettings.THEME_DARK, AppSettings.THEME_VIBRANT)

    /**
     * The Theme shown as chosen: a saved Vibrant reads as Dark under Neo-Brutalism, which is what
     * it draws, and is kept. A value no design knows is returned as it is, so nothing is marked.
     */
    fun shownThemeMode(saved: String, designSystem: String): String =
        if (saved == AppSettings.THEME_VIBRANT && saved !in themeModes(designSystem)) AppSettings.THEME_DARK else saved

    /** The Speed Dial tile style drawn: always plain under Material and Neo-Brutalism, whatever is saved. */
    fun drawnDialTileStyle(saved: String, designSystem: String): String =
        if (material(designSystem) || brutal(designSystem)) AppSettings.DIAL_TILE_STYLE_PLAIN else saved
}
