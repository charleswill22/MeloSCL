/*
 * Copyright (C) 2026 Melo Project
 *
 * Licensed under the GNU General Public License, version 3 or later.
 * You may obtain a copy of the License at
 *
 *      https://www.gnu.org/licenses/gpl-3.0.html
 */
package `in`.melo.together

import android.content.Intent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder

/** A room to join: its code, and the server it lives on when that is not this device's own. */
data class RoomInvite(val code: String, val server: String? = null)

/**
 * Room links, in and out.
 *
 * Melo has no web domain of its own, so a room's web link is its server's own invite page,
 * `https://<server>/invite/<CODE>`, which opens `melo://together/<CODE>?server=<server>` in the app.
 * A pasted link of either shape, or a bare code, reads back here.
 */
object TogetherInvite {

    const val SCHEME = "melo"
    const val HOST = "together"
    const val CODE_LENGTH = 6
    private const val EXTRA_CONSUMED = "in.melo.together.inviteConsumed"

    private val mutablePending = MutableStateFlow<RoomInvite?>(null)
    /** An invite that opened the app, waiting for the Together screen to offer it. */
    val pending: StateFlow<RoomInvite?> = mutablePending.asStateFlow()

    /** Takes an invite from a launch or a new intent; true when the intent carried one. */
    fun consume(intent: Intent?): Boolean {
        if (intent == null || intent.getBooleanExtra(EXTRA_CONSUMED, false)) return false
        val invite = when (intent.action) {
            Intent.ACTION_VIEW, android.nfc.NfcAdapter.ACTION_NDEF_DISCOVERED -> parse(intent.dataString)
            else -> null
        } ?: return false
        intent.putExtra(EXTRA_CONSUMED, true)
        mutablePending.value = invite
        return true
    }

    /** Offers [invite] as if a link had opened it (a tap read in the app, say). */
    fun offer(invite: RoomInvite) {
        mutablePending.value = invite
    }

    fun handled() {
        mutablePending.value = null
    }

    /**
     * Reads `melo://together/<CODE>?server=…`, `https://<server>/invite/<CODE>` or a bare code,
     * forgiving spaces, dashes and lower case.
     */
    fun parse(value: String?): RoomInvite? {
        val text = value?.trim()?.takeIf(String::isNotEmpty) ?: return null
        cleanCode(text)?.let { return RoomInvite(it) }
        val uri = runCatching { URI(text) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase() ?: return null
        val server = queryParam(uri.rawQuery, "server")?.let(::sanitizeServer)
        if (scheme == SCHEME && uri.host?.lowercase() == HOST) {
            val candidate = uri.path.orEmpty().trim('/').takeIf(String::isNotBlank)
                ?: queryParam(uri.rawQuery, "code") ?: return null
            return cleanCode(candidate)?.let { RoomInvite(it, server) }
        }
        if (scheme == "https" || scheme == "http") {
            val match = INVITE_PATH.matchEntire(uri.path.orEmpty()) ?: return null
            val origin = sanitizeServer("$scheme://${uri.rawAuthority}") ?: return null
            return RoomInvite(match.groupValues[1].uppercase(), server ?: origin)
        }
        return null
    }

    /** The web link for a room on [server]: the server's own invite page. */
    fun webUrl(code: String, server: String): String = "${server.trimEnd('/')}/invite/${code.uppercase()}"

    /** The in-app link, as an NFC tap or a QR code carries it. */
    fun appUrl(code: String, server: String): String =
        "$SCHEME://$HOST/${code.uppercase()}?server=${URLEncoder.encode(server.trimEnd('/'), "UTF-8")}"

    private fun cleanCode(raw: String): String? {
        if (raw.length > CODE_LENGTH + 4) return null
        val cleaned = raw.filter(Char::isLetterOrDigit).uppercase()
        return cleaned.takeIf { it.length == CODE_LENGTH && raw.all { c -> c.isLetterOrDigit() || c == ' ' || c == '-' } }
    }

    private fun queryParam(query: String?, name: String): String? {
        if (query.isNullOrBlank()) return null
        return query.split('&').asSequence()
            .map { it.split('=', limit = 2) }
            .firstOrNull { it.isNotEmpty() && it[0].equals(name, ignoreCase = true) }
            ?.getOrNull(1)
            ?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrDefault(it) }
    }

    /** An http(s) origin with a host and nothing after it, or null. */
    fun sanitizeServer(raw: String?): String? {
        val trimmed = raw?.trim()?.trimEnd('/')?.takeIf(String::isNotBlank) ?: return null
        val withScheme = if (trimmed.startsWith("http://", true) || trimmed.startsWith("https://", true)) trimmed
        else "https://$trimmed"
        val uri = runCatching { URI(withScheme) }.getOrNull() ?: return null
        if (uri.host.isNullOrBlank() || !uri.rawPath.isNullOrEmpty() || uri.rawQuery != null || uri.rawFragment != null) return null
        return "${uri.scheme.lowercase()}://${uri.rawAuthority}"
    }

    private val INVITE_PATH = Regex("""/invite/([A-Za-z0-9]{$CODE_LENGTH})/?""")
}
