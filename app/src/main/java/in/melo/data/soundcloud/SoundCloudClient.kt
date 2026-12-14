/*
 * Copyright (C) 2026 Melo Project
 *
 * Licensed under the GNU General Public License, version 3 or later.
 * You may obtain a copy of the License at
 *
 *      https://www.gnu.org/licenses/gpl-3.0.html
 */
package `in`.melo.data.soundcloud

import android.content.Context
import androidx.core.content.edit
import `in`.melo.data.NetworkMonitor
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

class SoundCloudFailure(message: String, val httpCode: Int = 0) : IOException(message)

/**
 * Direct SoundCloud API v2 HTTP client ported from MotlySCL (`desktop/src/api/{mod.rs, auth.rs}`).
 * Authenticates directly via the long-lived web `oauth_token` (`Authorization: OAuth 2-...`)
 * plus automatic public `client_id` scraping and coalesced refresh on 401/403.
 */
object SoundCloudClient {
    const val BASE_URL = "https://soundcloud.com"
    const val MOBILE_BASE_URL = "https://m.soundcloud.com"
    const val SECURE_OAUTH_TOKEN_URL = "https://secure.soundcloud.com/oauth/token"
    const val API_V2 = "https://api-v2.soundcloud.com"
    const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    const val MOBILE_USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

    private const val PREFS_NAME = "soundcloud_client"
    private const val KEY_CLIENT_ID = "client_id"
    private const val KEY_MOBILE_CLIENT_ID = "mobile_client_id"
    private const val KEY_PREFER_MOBILE = "prefer_mobile_client"
    private const val CLIENT_ID_MIN_REFRESH_MS = 30_000L

    internal data class ClientProfile(
        val clientId: String,
        val appVersion: String? = null,
        val isMobile: Boolean = false,
    )

    private var app: Context? = null
    @Volatile
    private var cachedClientId: String? = null
    @Volatile
    private var cachedAppVersion: String? = null
    @Volatile
    private var cachedMobileClientId: String? = null
    @Volatile
    private var cachedMobileAppVersion: String? = null
    @Volatile
    private var preferMobileClient: Boolean = false
    @Volatile
    private var lastRefreshAtMs: Long = 0L
    @Volatile
    private var lastMobileRefreshAtMs: Long = 0L
    private val refreshLock = Any()
    private val tokenRefreshLock = Any()

    internal val http: OkHttpClient = OkHttpClient.Builder()
        .addInterceptor { chain ->
            if (!NetworkMonitor.online.value) throw IOException("No connection")
            val orig = chain.request()
            val builder = orig.newBuilder()
            if (orig.header("User-Agent") == null) builder.header("User-Agent", USER_AGENT)
            if (orig.header("Accept") == null) builder.header("Accept", "application/json, text/javascript, */*; q=0.01")
            if (orig.header("Origin") == null) builder.header("Origin", BASE_URL)
            if (orig.header("Referer") == null) builder.header("Referer", "$BASE_URL/")
            chain.proceed(builder.build())
        }
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .callTimeout(35, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    /** Media / CDN client without Origin/Referer headers, used for streaming & downloads. */
    internal val mediaHttp: OkHttpClient = OkHttpClient.Builder()
        .addInterceptor { chain ->
            if (!NetworkMonitor.online.value) throw IOException("No connection")
            val req = chain.request().newBuilder()
                .header("User-Agent", USER_AGENT)
                .header("Accept", "*/*")
                .build()
            chain.proceed(req)
        }
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    fun init(context: Context) {
        if (app != null) return
        app = context.applicationContext
        val prefs = app?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        cachedClientId = prefs?.getString(KEY_CLIENT_ID, null)?.takeIf(String::isNotBlank)
        cachedMobileClientId = prefs?.getString(KEY_MOBILE_CLIENT_ID, null)?.takeIf(String::isNotBlank)
        preferMobileClient = prefs?.getBoolean(KEY_PREFER_MOBILE, false) ?: false
    }

    fun currentClientId(): String? =
        if (preferMobileClient) cachedMobileClientId ?: cachedClientId else cachedClientId ?: cachedMobileClientId

    fun getOrFetchClientId(): String =
        if (preferMobileClient) {
            cachedMobileClientId ?: runCatching { coalescedRefreshMobileClientId(null) }.getOrNull()
                ?: cachedClientId ?: coalescedRefreshClientId(null)
        } else {
            cachedClientId ?: coalescedRefreshClientId(null)
        }

    fun rememberPreferredClientId(clientId: String, isMobile: Boolean) {
        val clean = clientId.trim()
        if (clean.length !in 16..64) return
        synchronized(refreshLock) {
            if (isMobile) {
                cachedMobileClientId = clean
                preferMobileClient = true
            } else {
                cachedClientId = clean
                preferMobileClient = false
            }
            app?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)?.edit {
                putString(if (isMobile) KEY_MOBILE_CLIENT_ID else KEY_CLIENT_ID, clean)
                putBoolean(KEY_PREFER_MOBILE, isMobile)
            }
        }
    }

    private fun setPreferMobile(mobile: Boolean) {
        if (preferMobileClient == mobile) return
        preferMobileClient = mobile
        app?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)?.edit {
            putBoolean(KEY_PREFER_MOBILE, mobile)
        }
    }

    fun coalescedRefreshClientId(failedId: String?): String = synchronized(refreshLock) {
        val current = cachedClientId
        val now = System.currentTimeMillis()
        if (current != null && (now - lastRefreshAtMs < CLIENT_ID_MIN_REFRESH_MS || (failedId != null && failedId != current))) {
            return current
        }
        val (fresh, version) = scrapeClientId()
        cachedClientId = fresh
        if (!version.isNullOrBlank()) cachedAppVersion = version
        lastRefreshAtMs = System.currentTimeMillis()
        app?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)?.edit {
            putString(KEY_CLIENT_ID, fresh)
        }
        fresh
    }

    fun coalescedRefreshMobileClientId(failedId: String?): String = synchronized(refreshLock) {
        val current = cachedMobileClientId
        val now = System.currentTimeMillis()
        if (current != null && (now - lastMobileRefreshAtMs < CLIENT_ID_MIN_REFRESH_MS || (failedId != null && failedId != current))) {
            return current
        }
        val (fresh, version) = scrapeMobileClientId()
        cachedMobileClientId = fresh
        if (!version.isNullOrBlank()) cachedMobileAppVersion = version
        lastMobileRefreshAtMs = System.currentTimeMillis()
        app?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)?.edit {
            putString(KEY_MOBILE_CLIENT_ID, fresh)
        }
        fresh
    }

    /** Pulls SoundCloud's public web `client_id` from `window.__sc_hydration` HTML. */
    fun extractClientIdFromHydration(html: String): String? =
        HYDRATION_CID_REGEX.find(html)?.groupValues?.getOrNull(1)?.takeIf(String::isNotBlank)

    /** Pulls SoundCloud's desktop `app_version` from `window.__sc_version`. */
    fun extractDesktopAppVersion(html: String): String? =
        DESKTOP_VERSION_REGEX.find(html)?.groupValues?.getOrNull(1)?.takeIf(String::isNotBlank)

    /** Pulls SoundCloud's mobile web `clientId` from `m.soundcloud.com` `__NEXT_DATA__`. */
    fun extractMobileClientId(html: String): String? =
        MOBILE_CID_REGEX.find(html)?.groupValues?.getOrNull(1)?.takeIf(String::isNotBlank)

    /** Pulls SoundCloud's mobile web `buildVersion` from `m.soundcloud.com` `__NEXT_DATA__`. */
    fun extractMobileBuildVersion(html: String): String? =
        MOBILE_VERSION_REGEX.find(html)?.groupValues?.getOrNull(1)?.takeIf(String::isNotBlank)

    /** Fallback: extracts `client_id:"..."` from a SoundCloud JS asset bundle. */
    fun extractClientIdFromJs(js: String): String? =
        JS_CID_REGEX.find(js)?.groupValues?.getOrNull(1)?.takeIf(String::isNotBlank)

    internal fun extractAssetScriptUrls(html: String): List<String> =
        ASSET_SCRIPT_REGEX.findAll(html).map { it.groupValues[1] }.toList()

    private fun scrapeClientId(): Pair<String, String?> {
        val html = http.newCall(Request.Builder().url(BASE_URL).get().build()).execute().use { resp ->
            if (!resp.isSuccessful) throw SoundCloudFailure("Failed to reach soundcloud.com (HTTP ${resp.code})", resp.code)
            resp.body.string()
        }
        val version = extractDesktopAppVersion(html)
        extractClientIdFromHydration(html)?.let { return it to version }

        val candidates = extractAssetScriptUrls(html).asReversed().take(6)
        for (scriptUrl in candidates) {
            val cid = runCatching {
                http.newCall(Request.Builder().url(scriptUrl).get().build()).execute().use { resp ->
                    if (!resp.isSuccessful) return@use null
                    extractClientIdFromJs(resp.body.string())
                }
            }.getOrNull()
            if (cid != null) return cid to version
        }
        throw SoundCloudFailure("Could not extract SoundCloud client_id from homepage")
    }

    private fun scrapeMobileClientId(): Pair<String, String?> {
        val req = Request.Builder()
            .url(MOBILE_BASE_URL)
            .header("User-Agent", MOBILE_USER_AGENT)
            .header("Origin", MOBILE_BASE_URL)
            .header("Referer", "$MOBILE_BASE_URL/")
            .get()
            .build()
        val html = http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw SoundCloudFailure("Failed to reach m.soundcloud.com (HTTP ${resp.code})", resp.code)
            resp.body.string()
        }
        val cid = extractMobileClientId(html)
            ?: throw SoundCloudFailure("Could not extract SoundCloud mobile client_id")
        return cid to extractMobileBuildVersion(html)
    }

    fun appendClientId(url: String, clientId: String): String {
        if ("client_id=" in url) return url
        val sep = if ('?' in url) '&' else '?'
        return "$url${sep}client_id=$clientId"
    }

    internal fun appendClientParams(url: String, profile: ClientProfile): String {
        var out = appendClientId(url, profile.clientId)
        val ver = profile.appVersion?.takeIf(String::isNotBlank)
        if (ver != null && "app_version=" !in out) {
            out += if ('?' in out) "&app_version=$ver" else "?app_version=$ver"
        }
        if ("app_locale=" !in out) {
            out += if ('?' in out) "&app_locale=en" else "?app_locale=en"
        }
        return out
    }

    /** Verifies a direct `oauth_token` against `api-v2/me`. */
    fun fetchMe(oauthToken: String): SoundCloudAccountInfo {
        val body = requestWithToken(method = "GET", urlWithoutCid = "$API_V2/me", oauthToken = oauthToken)
        return SoundCloudAccount.parseMeUser(JSONObject(body))
    }

    fun apiGet(urlWithoutCid: String, authenticated: Boolean = true): String {
        val tok = if (authenticated) SoundCloudAccount.currentToken() else null
        return requestWithToken("GET", urlWithoutCid, tok)
    }

    fun apiPutEmpty(urlWithoutCid: String): String {
        val tok = SoundCloudAccount.requireToken()
        return requestWithToken("PUT_EMPTY", urlWithoutCid, tok, null)
    }

    fun apiPut(urlWithoutCid: String, bodyJson: String = "{}"): String {
        val tok = SoundCloudAccount.requireToken()
        return requestWithToken("PUT", urlWithoutCid, tok, bodyJson)
    }

    fun apiPost(urlWithoutCid: String, bodyJson: String): String {
        val tok = SoundCloudAccount.requireToken()
        return requestWithToken("POST", urlWithoutCid, tok, bodyJson)
    }

    fun apiDelete(urlWithoutCid: String): String {
        val tok = SoundCloudAccount.requireToken()
        return requestWithToken("DELETE", urlWithoutCid, tok)
    }

    private fun primaryProfile(): ClientProfile {
        return if (preferMobileClient) {
            val cid = cachedMobileClientId ?: runCatching { coalescedRefreshMobileClientId(null) }.getOrNull()
            if (cid != null) ClientProfile(cid, cachedMobileAppVersion, isMobile = true)
            else ClientProfile(cachedClientId ?: coalescedRefreshClientId(null), cachedAppVersion, isMobile = false)
        } else {
            ClientProfile(cachedClientId ?: coalescedRefreshClientId(null), cachedAppVersion, isMobile = false)
        }
    }

    private fun alternateProfile(current: ClientProfile): ClientProfile? {
        return if (current.isMobile) {
            val cid = runCatching { cachedClientId ?: coalescedRefreshClientId(null) }.getOrNull() ?: return null
            if (cid == current.clientId) return null
            ClientProfile(cid, cachedAppVersion, isMobile = false)
        } else {
            val cid = runCatching { cachedMobileClientId ?: coalescedRefreshMobileClientId(null) }.getOrNull() ?: return null
            if (cid == current.clientId) return null
            ClientProfile(cid, cachedMobileAppVersion, isMobile = true)
        }
    }

    private fun executeOnce(
        method: String,
        urlWithoutCid: String,
        oauthToken: String?,
        bodyJson: String?,
        profile: ClientProfile,
    ): Pair<Int, String> {
        val url = appendClientParams(urlWithoutCid, profile)
        val builder = Request.Builder().url(url)
        if (profile.isMobile) {
            builder.header("User-Agent", MOBILE_USER_AGENT)
            builder.header("Origin", MOBILE_BASE_URL)
            builder.header("Referer", "$MOBILE_BASE_URL/")
        }
        if (!oauthToken.isNullOrBlank()) {
            builder.header("Authorization", "OAuth $oauthToken")
        }
        when (method) {
            "GET" -> builder.get()
            "DELETE" -> builder.delete()
            "PUT_EMPTY" -> builder.put(ByteArray(0).toRequestBody(null, 0, 0))
            "PUT" -> builder.put((bodyJson ?: "{}").toRequestBody(JSON_MEDIA_TYPE))
            "POST" -> builder.post((bodyJson ?: "{}").toRequestBody(JSON_MEDIA_TYPE))
            else -> builder.method(method, bodyJson?.toRequestBody(JSON_MEDIA_TYPE))
        }
        return http.newCall(builder.build()).execute().use { resp ->
            val body = runCatching { resp.body.string() }.getOrDefault("")
            resp.code to body
        }
    }

    private fun requestWithToken(
        method: String,
        urlWithoutCid: String,
        oauthToken: String?,
        bodyJson: String? = null,
    ): String {
        val primary = primaryProfile()
        var (code, body) = executeOnce(method, urlWithoutCid, oauthToken, bodyJson, primary)
        if (code in 200..299) return body

        if (code == 401 || code == 403) {
            // Try the opposite web client_id (m.soundcloud.com vs soundcloud.com), since write
            // endpoints on api-v2 reject a client_id that does not match the oauth_token's issuer.
            val alt = alternateProfile(primary)
            if (alt != null) {
                val (altCode, altBody) = executeOnce(method, urlWithoutCid, oauthToken, bodyJson, alt)
                if (altCode in 200..299) {
                    setPreferMobile(alt.isMobile)
                    return altBody
                }
                code = altCode
                body = altBody
            }

            // Refresh the primary client_id once in case SoundCloud rotated it.
            val refreshedCid = runCatching {
                if (primary.isMobile) coalescedRefreshMobileClientId(primary.clientId)
                else coalescedRefreshClientId(primary.clientId)
            }.getOrNull()
            if (refreshedCid != null && refreshedCid != primary.clientId) {
                val refreshedProfile = ClientProfile(
                    clientId = refreshedCid,
                    appVersion = if (primary.isMobile) cachedMobileAppVersion else cachedAppVersion,
                    isMobile = primary.isMobile,
                )
                val (retryCode, retryBody) = executeOnce(method, urlWithoutCid, oauthToken, bodyJson, refreshedProfile)
                if (retryCode in 200..299) return retryBody
                code = retryCode
                body = retryBody
            }
        }

        if (code == 401 && !oauthToken.isNullOrBlank()) {
            // Try silent OAuth 2.1 refresh using the stored `oauth_refresh_token` before signing out.
            val refreshedToken = refreshOAuthToken(oauthToken)
            if (!refreshedToken.isNullOrBlank()) {
                val (retryCode, retryBody) = executeOnce(method, urlWithoutCid, refreshedToken, bodyJson, primaryProfile())
                if (retryCode in 200..299) return retryBody
                code = retryCode
                body = retryBody
            }
        }

        if (code == 401 && !oauthToken.isNullOrBlank()) {
            throw SoundCloudAuthRequired("SoundCloud session expired (HTTP 401).")
        }
        val snippet = body.trim().replace(Regex("\\s+"), " ").take(120)
        val detail = if (snippet.isNotEmpty()) " ($snippet)" else ""
        throw SoundCloudFailure("SoundCloud API HTTP $code on $urlWithoutCid$detail", code)
    }

    /**
     * Exchanges the stored `oauth_refresh_token` at `secure.soundcloud.com/oauth/token`
     * for a fresh `access_token` + rotated `refresh_token`, coalesced across concurrent 401s.
     */
    internal fun refreshOAuthToken(failedAccessToken: String): String? = synchronized(tokenRefreshLock) {
        val current = SoundCloudAccount.currentToken()
        if (!current.isNullOrBlank() && current != failedAccessToken) {
            return current
        }
        val refreshTok = SoundCloudAccount.currentRefreshToken() ?: return null
        val clientIds = buildList {
            runCatching { cachedMobileClientId ?: coalescedRefreshMobileClientId(null) }.getOrNull()?.let(::add)
            runCatching { cachedClientId ?: coalescedRefreshClientId(null) }.getOrNull()?.let { if (it !in this) add(it) }
        }
        for (cid in clientIds) {
            val form = FormBody.Builder()
                .add("client_id", cid)
                .add("grant_type", "refresh_token")
                .add("refresh_token", refreshTok)
                .build()
            val req = Request.Builder()
                .url(SECURE_OAUTH_TOKEN_URL)
                .header("User-Agent", MOBILE_USER_AGENT)
                .header("Accept", "application/json")
                .header("Origin", MOBILE_BASE_URL)
                .header("Referer", "$MOBILE_BASE_URL/")
                .post(form)
                .build()
            val parsed = runCatching {
                http.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use null
                    parseRefreshTokenResponse(resp.body.string())
                }
            }.getOrNull()
            if (parsed != null) {
                SoundCloudAccount.updateActiveTokens(parsed.first, parsed.second)
                return parsed.first
            }
        }
        null
    }

    internal fun parseRefreshTokenResponse(json: String): Pair<String, String?>? = runCatching {
        val obj = JSONObject(json)
        val access = SoundCloudAccount.normalizeOAuthToken(obj.optString("access_token")) ?: return null
        val refresh = obj.optString("refresh_token").takeIf { it.isNotBlank() && it != "null" }
        access to refresh
    }.getOrNull()

    private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

    private val HYDRATION_CID_REGEX = Regex(
        """"hydratable"[ \t\r\n]*:[ \t\r\n]*"apiClient"[ \t\r\n]*,[ \t\r\n]*"data"[ \t\r\n]*:[ \t\r\n]*\{[ \t\r\n]*"id"[ \t\r\n]*:[ \t\r\n]*"([^"]+)"""",
    )
    private val DESKTOP_VERSION_REGEX = Regex("""window\.__sc_version[ \t]*=[ \t]*"([^"]+)"""")
    private val MOBILE_CID_REGEX = Regex(""""clientId"[ \t\r\n]*:[ \t\r\n]*"([a-zA-Z0-9]{20,48})"""")
    private val MOBILE_VERSION_REGEX = Regex(""""buildVersion"[ \t\r\n]*:[ \t\r\n]*"([^"]+)"""")
    private val ASSET_SCRIPT_REGEX = Regex("""src="(https://a-v2\.sndcdn\.com/assets/[^"]+\.js)"""")
    private val JS_CID_REGEX = Regex("""client_id[ \t\r\n]*:[ \t\r\n]*["']([a-zA-Z0-9]{24,40})["']""")
}
