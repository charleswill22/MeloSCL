package com.my.kizzy.rpc

import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

@Serializable
private data class ExternalAssetResponse(
    val url: String? = null,
    @SerialName("external_asset_path")
    val externalAssetPath: String? = null,
)

private val assetJson = Json { ignoreUnknownKeys = true }

/** The request body, built by the JSON encoder so a quote or backslash in a URL can't break it. */
internal fun externalAssetRequestBody(imageUrl: String): String =
    JsonObject(mapOf("urls" to JsonArray(listOf(JsonPrimitive(imageUrl))))).toString()

/**
 * Has Discord mirror [imageUrl] onto its CDN for [applicationId] and returns the
 * `mp:` asset key, or null when it would not (a refused or rate-limited request
 * included). A cancellation is passed on, not reported as a failure: swallowing
 * it let a push the player had already replaced run on to its end.
 */
suspend fun fetchExternalAsset(
    client: HttpClient,
    applicationId: String,
    token: String,
    imageUrl: String,
    userAgent: String? = null,
    superPropertiesBase64: String? = null,
): String? {
    if (imageUrl.startsWith("mp:")) return imageUrl
    val api = "https://discord.com/api/v9/applications/$applicationId/external-assets"
    return try {
        val response = client.post(api) {
            header("Authorization", token)
            header("User-Agent", userAgent ?: "Discord-Android/314013;RNA")
            if (superPropertiesBase64 != null) header("X-Super-Properties", superPropertiesBase64)
            header("Content-Type", "application/json")
            setBody(externalAssetRequestBody(imageUrl))
        }
        if (!response.status.isSuccess()) return null
        val list = assetJson.decodeFromString<List<ExternalAssetResponse>>(response.bodyAsText())
        list.firstOrNull()?.externalAssetPath?.takeIf { it.isNotBlank() }?.let { "mp:$it" }
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (_: Exception) {
        null
    }
}
