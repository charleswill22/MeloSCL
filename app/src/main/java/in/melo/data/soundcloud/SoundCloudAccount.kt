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
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.security.KeyStore
import java.text.Normalizer
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class SoundCloudAccountInfo(
    val id: Long,
    val username: String,
    val avatarUrl: String? = null,
    val permalinkUrl: String? = null,
    val subscriptionPlan: String? = null,
    val isGoPlus: Boolean = false,
)

data class SoundCloudSavedAccount(
    val id: String,
    val info: SoundCloudAccountInfo,
)

class SoundCloudAuthRequired(message: String) : IOException(message)

/**
 * Long-lived SoundCloud web `oauth_token` (`2-...`) storage encrypted with Android Keystore AES-GCM,
 * mirroring [in.melo.data.youtube.YouTubeAccount]. Talks directly to `api-v2.soundcloud.com` with no
 * external OAuth gateway dependency.
 */
object SoundCloudAccount {
    private var app: Context? = null
    private val mutableInfo = MutableStateFlow<SoundCloudAccountInfo?>(null)
    val info: StateFlow<SoundCloudAccountInfo?> = mutableInfo.asStateFlow()

    @Volatile
    private var token: String? = null
    @Volatile
    private var refreshToken: String? = null

    private val mutableAccounts = MutableStateFlow<List<SoundCloudSavedAccount>>(emptyList())
    val accounts: StateFlow<List<SoundCloudSavedAccount>> = mutableAccounts.asStateFlow()

    private val mutableActiveId = MutableStateFlow<String?>(null)
    val activeId: StateFlow<String?> = mutableActiveId.asStateFlow()

    private val vault = LinkedHashMap<String, String>()
    private val refreshVault = LinkedHashMap<String, String>()

    fun init(context: Context) {
        if (app != null) return
        app = context.applicationContext
        val loadedToken = runCatching { loadActiveToken() }.getOrNull()
        val loadedRefresh = runCatching { loadActiveRefreshToken() }.getOrNull()
        token = loadedToken
        refreshToken = loadedRefresh
        val activeInfo = loadedToken?.let { preferences?.getString(KEY_INFO, null) }?.let(::decodeInfo)
        mutableInfo.value = activeInfo
        val kept = runCatching { loadAccounts() }.getOrNull().orEmpty()
        synchronized(vault) {
            kept.forEach { (account, value, ref) ->
                vault[account.id] = value
                if (!ref.isNullOrBlank()) refreshVault[account.id] = ref
            }
            mutableAccounts.value = kept.map { it.first }
            if (loadedToken != null && activeInfo != null) {
                val id = activeInfo.id.toString()
                mutableActiveId.value = id
                if (refreshToken.isNullOrBlank()) refreshToken = refreshVault[id]
                if (id !in vault) {
                    vault[id] = loadedToken
                    if (!loadedRefresh.isNullOrBlank()) refreshVault[id] = loadedRefresh
                    mutableAccounts.value += SoundCloudSavedAccount(id, activeInfo)
                    runCatching { writeAccounts() }
                }
            }
        }
    }

    val signedIn: Boolean get() = !token.isNullOrBlank()
    val isGoPlus: Boolean get() = mutableInfo.value?.isGoPlus == true

    internal fun currentToken(): String? = token
    internal fun currentRefreshToken(): String? = refreshToken
    internal fun requireToken(): String = token ?: throw SoundCloudAuthRequired("Connect a SoundCloud account first.")

    /** Blocking: validates [rawToken] against `api-v2/me` and persists it (and optional [rawRefreshToken]) encrypted. */
    fun connectToken(rawToken: String, rawRefreshToken: String? = null): SoundCloudAccountInfo {
        val clean = normalizeOAuthToken(rawToken)
            ?: throw SoundCloudAuthRequired("Invalid SoundCloud oauth_token.")
        val cleanRefresh = rawRefreshToken?.trim()?.takeIf { it.isNotBlank() && it != "null" }
        val user = SoundCloudClient.fetchMe(clean)
        save(clean, user, cleanRefresh)
        return user
    }

    /** Updates the active account's access token (and rotated refresh token if returned) after an automatic OAuth refresh. */
    internal fun updateActiveTokens(newAccessToken: String, newRefreshToken: String?) {
        val cleanAccess = normalizeOAuthToken(newAccessToken) ?: return
        val account = mutableInfo.value ?: return
        val keptRefresh = newRefreshToken?.trim()?.takeIf { it.isNotBlank() && it != "null" } ?: refreshToken
        save(cleanAccess, account, keptRefresh)
    }

    fun switchTo(id: String): Boolean {
        val (tok, ref, account) = synchronized(vault) {
            val tok = vault[id] ?: return false
            val info = mutableAccounts.value.firstOrNull { it.id == id }?.info ?: return false
            Triple(tok, refreshVault[id], info)
        }
        if (mutableActiveId.value == id && token != null) return true
        save(tok, account, ref)
        return true
    }

    fun forget(id: String) {
        if (mutableActiveId.value == id) {
            clear()
            return
        }
        synchronized(vault) {
            vault.remove(id)
            refreshVault.remove(id)
            mutableAccounts.value = mutableAccounts.value.filterNot { it.id == id }
            runCatching { writeAccounts() }
        }
    }

    fun clear() {
        val currentId = mutableActiveId.value
        val next = synchronized(vault) {
            if (currentId != null) {
                vault.remove(currentId)
                refreshVault.remove(currentId)
            }
            val remaining = mutableAccounts.value.filterNot { it.id == currentId }
            mutableAccounts.value = remaining
            runCatching { writeAccounts() }
            remaining.firstOrNull()?.let { first -> vault[first.id]?.let { Triple(it, refreshVault[first.id], first.info) } }
        }
        if (next != null) {
            save(next.first, next.third, next.second)
        } else {
            token = null
            refreshToken = null
            mutableInfo.value = null
            mutableActiveId.value = null
            preferences?.edit { remove(KEY_TOKEN); remove(KEY_REFRESH_TOKEN); remove(KEY_INFO) }
        }
    }

    private fun save(oauthToken: String, account: SoundCloudAccountInfo, oauthRefreshToken: String?) {
        token = oauthToken
        refreshToken = oauthRefreshToken
        mutableInfo.value = account
        val id = account.id.toString()
        mutableActiveId.value = id
        val encrypted = encrypt(oauthToken.encodeToByteArray())
        val encryptedRefresh = oauthRefreshToken?.let { encrypt(it.encodeToByteArray()) }
        preferences?.edit {
            putString(KEY_TOKEN, Base64.encodeToString(encrypted, Base64.NO_WRAP))
            if (encryptedRefresh != null) {
                putString(KEY_REFRESH_TOKEN, Base64.encodeToString(encryptedRefresh, Base64.NO_WRAP))
            } else {
                remove(KEY_REFRESH_TOKEN)
            }
            putString(KEY_INFO, encodeInfo(account).toString())
        }
        synchronized(vault) {
            vault[id] = oauthToken
            if (!oauthRefreshToken.isNullOrBlank()) refreshVault[id] = oauthRefreshToken
            else refreshVault.remove(id)
            val updated = mutableAccounts.value.filterNot { it.id == id } + SoundCloudSavedAccount(id, account)
            mutableAccounts.value = updated
            runCatching { writeAccounts() }
        }
    }

    private fun loadActiveToken(): String? {
        val blob = preferences?.getString(KEY_TOKEN, null) ?: return null
        return decrypt(Base64.decode(blob, Base64.NO_WRAP))?.decodeToString()?.takeIf(String::isNotBlank)
    }

    private fun loadActiveRefreshToken(): String? {
        val blob = preferences?.getString(KEY_REFRESH_TOKEN, null) ?: return null
        return decrypt(Base64.decode(blob, Base64.NO_WRAP))?.decodeToString()?.takeIf(String::isNotBlank)
    }

    private fun writeAccounts() {
        val array = JSONArray()
        mutableAccounts.value.forEach { entry ->
            val tok = vault[entry.id] ?: return@forEach
            val obj = JSONObject()
                .put("id", entry.id)
                .put("token", tok)
                .put("info", encodeInfo(entry.info))
            refreshVault[entry.id]?.let { obj.put("refreshToken", it) }
            array.put(obj)
        }
        val encrypted = encrypt(array.toString().encodeToByteArray())
        preferences?.edit { putString(KEY_ACCOUNTS, Base64.encodeToString(encrypted, Base64.NO_WRAP)) }
    }

    private fun loadAccounts(): List<Triple<SoundCloudSavedAccount, String, String?>> {
        val blob = preferences?.getString(KEY_ACCOUNTS, null) ?: return emptyList()
        val raw = decrypt(Base64.decode(blob, Base64.NO_WRAP))?.decodeToString() ?: return emptyList()
        val array = JSONArray(raw)
        val result = ArrayList<Triple<SoundCloudSavedAccount, String, String?>>(array.length())
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val id = obj.optString("id").takeIf(String::isNotBlank) ?: continue
            val tok = obj.optString("token").takeIf(String::isNotBlank) ?: continue
            val ref = obj.optString("refreshToken").takeIf { it.isNotBlank() && it != "null" }
            val info = obj.optJSONObject("info")?.let(::decodeInfoObj) ?: continue
            result.add(Triple(SoundCloudSavedAccount(id, info), tok, ref))
        }
        return result
    }

    private fun encodeInfo(info: SoundCloudAccountInfo): JSONObject = JSONObject()
        .put("id", info.id)
        .put("username", info.username)
        .put("avatarUrl", info.avatarUrl ?: JSONObject.NULL)
        .put("permalinkUrl", info.permalinkUrl ?: JSONObject.NULL)
        .put("subscriptionPlan", info.subscriptionPlan ?: JSONObject.NULL)
        .put("isGoPlus", info.isGoPlus)

    private fun decodeInfo(raw: String): SoundCloudAccountInfo? =
        runCatching { decodeInfoObj(JSONObject(raw)) }.getOrNull()

    private fun decodeInfoObj(obj: JSONObject): SoundCloudAccountInfo? {
        val id = obj.optLong("id", -1L).takeIf { it > 0L } ?: return null
        val username = obj.optString("username").takeIf(String::isNotBlank) ?: return null
        return SoundCloudAccountInfo(
            id = id,
            username = username,
            avatarUrl = obj.optString("avatarUrl").takeIf { it.isNotBlank() && it != "null" },
            permalinkUrl = obj.optString("permalinkUrl").takeIf { it.isNotBlank() && it != "null" },
            subscriptionPlan = obj.optString("subscriptionPlan").takeIf { it.isNotBlank() && it != "null" },
            isGoPlus = obj.optBoolean("isGoPlus", false),
        )
    }

    private val preferences get() = app?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun secretKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(
                KeyGenParameterSpec.Builder(
                    KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build(),
            )
        }.generateKey()
    }

    private fun encrypt(clear: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(CIPHER)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        return cipher.iv + cipher.doFinal(clear)
    }

    private fun decrypt(blob: ByteArray): ByteArray? {
        if (blob.size <= IV_SIZE) return null
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val key = ks.getKey(KEY_ALIAS, null) as? SecretKey ?: return null
        return runCatching {
            val cipher = Cipher.getInstance(CIPHER)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, blob, 0, IV_SIZE))
            cipher.doFinal(blob, IV_SIZE, blob.size - IV_SIZE)
        }.getOrNull()
    }

    /** Extracts a SoundCloud `oauth_token` (`2-...`) from raw token, `OAuth ...` header, or cookie string. */
    fun normalizeOAuthToken(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val trimmed = raw.trim()
            .removePrefix("OAuth ")
            .removePrefix("oauth ")
            .removePrefix("Bearer ")
            .removePrefix("bearer ")
            .trim()
        TOKEN_REGEX.find(trimmed)?.let { return it.value }
        return trimmed.takeIf { it.length >= 16 && !it.any(Char::isWhitespace) && it != "undefined" && it != "null" }
    }

    /** Ported from MotlySCL `auth.rs::detect_go_plus_product`. */
    internal fun detectGoPlusProduct(prodId: String?, prodName: String?): Pair<Boolean, String?> {
        val idTrimmed = prodId.orEmpty().trim()
        val idLower = idTrimmed.lowercase()
        val nameTrimmed = prodName.orEmpty().trim()
        val nameLower = nameTrimmed.lowercase()

        if (idLower == "consumer-high-tier" || "high-tier" in idLower || "high_tier" in idLower) {
            val label = if (nameTrimmed.isNotEmpty() && nameTrimmed != idTrimmed) nameTrimmed else "SoundCloud Go+"
            return true to label
        }
        if (idLower == "consumer-mid-tier" || "mid-tier" in idLower || "mid_tier" in idLower) {
            val label = if (nameTrimmed.isNotEmpty() && nameTrimmed != idTrimmed) nameTrimmed else "SoundCloud Go"
            return false to label
        }
        val goPlus = "high" in idLower || "go+" in idLower || "go" in idLower || "pro" in idLower || "go+" in nameLower
        val label = nameTrimmed.ifEmpty { idTrimmed.ifEmpty { null } }
        return goPlus to label
    }

    internal fun parseMeUser(json: JSONObject): SoundCloudAccountInfo {
        val id = json.optLong("id", -1L).takeIf { it > 0L }
            ?: json.optString("urn").substringAfterLast(':').toLongOrNull()
            ?: throw SoundCloudAuthRequired("SoundCloud /me response missing user ID.")
        val rawUsername = json.optString("username").trim().ifEmpty { "User $id" }
        val username = Normalizer.normalize(rawUsername, Normalizer.Form.NFC)
        val planRaw = json.optString("plan").trim()
            .takeIf { it.isNotEmpty() && !it.equals("Free", ignoreCase = true) && it != "null" }
        var isGoPlus = planRaw?.lowercase()?.let { "go+" in it || "pro" in it || "high" in it || "next" in it } == true
        var planName: String? = planRaw

        fun inspectSubscription(sub: JSONObject?) {
            val prod = sub?.optJSONObject("product") ?: return
            val (gp, label) = detectGoPlusProduct(prod.optString("id"), prod.optString("name"))
            if (gp) {
                isGoPlus = true
                if (label != null) planName = label
            } else if (planName == null) {
                planName = label
            }
        }

        inspectSubscription(json.optJSONObject("consumer_subscription"))
        listOf("consumer_subscriptions", "subscriptions").forEach { key ->
            val arr = json.optJSONArray(key) ?: return@forEach
            for (i in 0 until arr.length()) inspectSubscription(arr.optJSONObject(i))
        }

        return SoundCloudAccountInfo(
            id = id,
            username = username,
            avatarUrl = SoundCloudUris.artworkUrl(json.optString("avatar_url"), large = false),
            permalinkUrl = json.optString("permalink_url").takeIf { it.isNotBlank() && it != "null" },
            subscriptionPlan = planName,
            isGoPlus = isGoPlus,
        )
    }

    private const val PREFS_NAME = "soundcloud_account"
    private const val KEY_ALIAS = "melo-soundcloud-account-v1"
    private const val KEY_TOKEN = "oauth_token_enc"
    private const val KEY_REFRESH_TOKEN = "oauth_refresh_token_enc"
    private const val KEY_INFO = "account_info"
    private const val KEY_ACCOUNTS = "saved_accounts_enc"
    private const val CIPHER = "AES/GCM/NoPadding"
    private const val IV_SIZE = 12
    private val TOKEN_REGEX = Regex("""2-\d+-\d+-[A-Za-z0-9_-]{8,}""")
}
