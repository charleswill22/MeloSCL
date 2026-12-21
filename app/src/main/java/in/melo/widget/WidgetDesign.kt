/*
 * Copyright (C) 2026 Melo Project
 *
 * Licensed under the GNU General Public License, version 3 or later.
 * You may obtain a copy of the License at
 *
 *      https://www.gnu.org/licenses/gpl-3.0.html
 */
package `in`.melo.widget

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.widget.RemoteViews
import `in`.melo.R
import `in`.melo.data.preferences.AppSettings
import `in`.melo.data.preferences.SettingsStore

/**
 * The home screen widgets follow the app's design. Under Google (Material 3) the play button is a
 * filled disc in the wallpaper's accent (Material You, from Android 12) and the corners follow the
 * launcher's own widget radius; under Melo nothing changes.
 *
 * A widget is drawn by the launcher from RemoteViews, so this changes what RemoteViews can reach:
 * button backgrounds, glyph tints and the radius baked into the cover.
 */
internal object WidgetDesign {
    /** Read from the saved settings, since a widget can be drawn while no screen of the app is up. */
    fun material(context: Context): Boolean = runCatching {
        SettingsStore.get(context).settings.value.designSystem == AppSettings.DESIGN_MATERIAL
    }.getOrDefault(false)

    /**
     * Tints a glyph on the tonal disc. The disc's own colour is picked by the launcher in its
     * light or dark mode, so the glyph gives it both colours from Android 12 and lets the launcher
     * choose; before that it follows the system's dark mode at the time of drawing.
     */
    fun tintOnContainer(context: Context, views: RemoteViews, viewId: Int) {
        val light = onContainer(context, night = false)
        val dark = onContainer(context, night = true)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            views.setColorInt(viewId, "setColorFilter", light, dark)
        } else {
            views.setInt(viewId, "setColorFilter", if (systemNight()) dark else light)
        }
    }

    /** The glyph colour on the play button's tonal disc, in light or dark mode. */
    private fun onContainer(context: Context, night: Boolean): Int {
        val config = Configuration(context.resources.configuration)
        config.uiMode = nightUiMode(config.uiMode, night)
        return context.createConfigurationContext(config).getColor(R.color.widget_material_on_container)
    }

    /** [uiMode] with its night bits set to [night], the rest kept. */
    internal fun nightUiMode(uiMode: Int, night: Boolean): Int =
        (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
            if (night) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO

    /** The system's dark mode, not the app's own choice, since the launcher draws the widget. */
    private fun systemNight(): Boolean =
        (Resources.getSystem().configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    /** The launcher's widget corner radius where Android reports one (12 and later). */
    fun cornerRadiusPx(context: Context, meloRadiusPx: Float, material: Boolean): Float {
        if (!material || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return meloRadiusPx
        return runCatching {
            context.resources.getDimension(android.R.dimen.system_app_widget_background_radius)
        }.getOrDefault(meloRadiusPx)
    }

    /** Part of the art cache key, so a design switch redraws the cover with the other corners. */
    fun keySuffix(material: Boolean): String = if (material) "#m3" else ""

    @Volatile private var lastDesign: String? = null

    /** Redraws the widgets once the app's design has changed (and once per process start). */
    fun onDesignChanged(context: Context, design: String) {
        if (lastDesign == design) return
        lastDesign = design
        MediaWidget.refresh(context)
    }
}
