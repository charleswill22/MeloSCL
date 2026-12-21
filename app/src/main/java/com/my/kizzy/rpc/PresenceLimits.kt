/*
 * Copyright (C) 2026 Melo Project
 *
 * Licensed under the GNU General Public License, version 3 or later.
 * You may obtain a copy of the License at
 *
 *      https://www.gnu.org/licenses/gpl-3.0.html
 */
package com.my.kizzy.rpc

/**
 * Discord's limits on an activity's fields.
 *
 * Discord does not trim a field that breaks them: it drops the whole activity,
 * so one 129-character title, a one-letter song name or a custom button whose
 * `{song_name}` made it 33 characters long left the profile showing nothing.
 * Every text goes through [text] and every button through [buttons] before it
 * is sent.
 */
object PresenceLimits {
    const val TEXT_MAX = 128
    const val TEXT_MIN = 2
    const val BUTTON_LABEL_MAX = 32
    const val BUTTON_URL_MAX = 512
    const val FIELD_URL_MAX = 256
    const val MAX_BUTTONS = 2

    private const val ELLIPSIS = '…'

    /**
     * A blank that is not whitespace, so Discord does not strip it: it brings a
     * one-character title ("7", "X") up to the two characters Discord requires.
     */
    private const val PAD = '⠀'

    private val CONTROL = Regex("[\\p{Cc}\\u2028\\u2029]")
    private val SPACES = Regex("\\s+")

    /**
     * [value] as Discord will take it: control characters and line breaks
     * replaced by spaces, runs of spaces collapsed, trimmed, cut to [max] with an
     * ellipsis — never through the middle of a surrogate pair, which would send
     * half an emoji — and padded to [min]. Null for a blank value, so an empty
     * artist sends no state line instead of an invalid empty one.
     */
    fun text(value: String?, max: Int = TEXT_MAX, min: Int = TEXT_MIN): String? {
        if (value == null) return null
        val clean = value.replace(CONTROL, " ").replace(SPACES, " ").trim()
        if (clean.isEmpty()) return null
        val cut = truncate(clean, max)
        return if (cut.length < min) cut.padEnd(min, PAD) else cut
    }

    /** At most [max] UTF-16 units, the last of them an ellipsis when anything was cut. */
    internal fun truncate(value: String, max: Int): String {
        if (value.length <= max) return value
        var end = max - 1
        if (end > 0 && Character.isHighSurrogate(value[end - 1])) end--
        return value.substring(0, end).trimEnd() + ELLIPSIS
    }

    /** An http(s) URL Discord will accept for a field of [max] characters, or null. */
    fun url(value: String?, max: Int = FIELD_URL_MAX): String? {
        val url = value?.trim() ?: return null
        if (url.length > max) return null
        if (!url.startsWith("https://") && !url.startsWith("http://")) return null
        return url
    }

    /**
     * Up to two buttons with labels of at most 32 characters and valid URLs. A
     * button that cannot be made valid is left out rather than sent: the labels
     * and the URLs travel as two parallel lists, and one bad entry fails both.
     */
    fun buttons(buttons: List<Pair<String, String>>?): List<Pair<String, String>>? = buttons.orEmpty()
        .mapNotNull { (label, url) ->
            val l = text(label, max = BUTTON_LABEL_MAX, min = 1) ?: return@mapNotNull null
            val u = url(url, max = BUTTON_URL_MAX) ?: return@mapNotNull null
            l to u
        }
        .take(MAX_BUTTONS)
        .ifEmpty { null }
}
