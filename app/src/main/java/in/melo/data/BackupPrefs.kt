/*
 * Copyright (C) 2026 Melo Project
 *
 * Licensed under the GNU General Public License, version 3 or later.
 * You may obtain a copy of the License at
 *
 *      https://www.gnu.org/licenses/gpl-3.0.html
 */
package `in`.melo.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * Small preference stores in a backup, each value with its type so it comes back as the same type.
 * The layout is the equalizer's: `{ "key": { "type": "Boolean", "value": "true" } }`.
 */
internal object BackupPrefs {
    fun encode(values: Map<String, Any?>): JSONObject = JSONObject().apply {
        values.forEach { (key, value) ->
            val entry = when (value) {
                is Boolean -> "Boolean" to value.toString()
                is Int -> "Integer" to value.toString()
                is Long -> "Long" to value.toString()
                is Float -> "Float" to value.toString()
                is String -> "String" to value
                is Set<*> -> "StringSet" to JSONArray(value.filterIsInstance<String>().sorted()).toString()
                else -> null
            } ?: return@forEach
            put(key, JSONObject().put("type", entry.first).put("value", entry.second))
        }
    }

    /** The values in [json]; an entry of an unknown type, or one that does not read, is left out. */
    fun decode(json: JSONObject): Map<String, Any> = buildMap {
        json.keys().forEach { key ->
            val entry = json.optJSONObject(key) ?: return@forEach
            val value = entry.optString("value")
            val decoded: Any? = runCatching {
                when (entry.optString("type")) {
                    "Boolean" -> value.toBooleanStrict()
                    "Integer" -> value.toInt()
                    "Long" -> value.toLong()
                    "Float" -> value.toFloat()
                    "String" -> value
                    "StringSet" -> JSONArray(value).let { list -> (0 until list.length()).map(list::getString).toSet() }
                    else -> null
                }
            }.getOrNull()
            if (decoded != null) put(key, decoded)
        }
    }

    /**
     * The parts of the app's "ui_settings" store that are the listener's own choices: songs rated down,
     * each playlist's sort and each song's lyrics timing. Caches such as measured quality stay out.
     */
    fun isUiChoice(key: String): Boolean =
        key == "disliked_tracks" || key.startsWith("playlist_sort_") || key.startsWith("lyrics_offset_")
}
