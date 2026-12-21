/*
 *
 *  ******************************************************************
 *  *  * Copyright (C) 2022
 *  *  * KizzyRPC.kt is part of Kizzy
 *  *  *  and can not be copied and/or distributed without the express
 *  *  * permission of yzziK(Vaibhav)
 *  *  *****************************************************************
 *
 *
 */

package com.my.kizzy.rpc

import com.my.kizzy.gateway.DiscordWebSocket
import com.my.kizzy.gateway.entities.presence.Activity
import com.my.kizzy.gateway.entities.presence.Assets
import com.my.kizzy.gateway.entities.presence.Metadata
import com.my.kizzy.gateway.entities.presence.Presence
import com.my.kizzy.gateway.entities.presence.Timestamps
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Modified by Zion Huang
 */
open class KizzyRPC(
    private val token: String,
    os: String = "Android",
    browser: String = "Discord Android",
    device: String = "Generic Android Device",
    private val userAgent: String = "Discord-Android/314013;RNA",
    private val superPropertiesBase64: String? = null,
) {
    private val discordWebSocket = DiscordWebSocket(token, os, browser, device)
    private val discordApiClient = discordHttpClient()

    /** Whether Discord refused the token; the socket has stopped for good. */
    val authRejected: StateFlow<Boolean> get() = discordWebSocket.authRejected

    fun closeRPC() {
        discordWebSocket.close()
        discordApiClient.close()
    }

    /**
     * Tells the gateway that the network changed under it: connects if nothing
     * is connected, cuts short a reconnect backoff that climbed while offline,
     * and checks within seconds that a connection which survived the change
     * still reaches Discord.
     */
    fun wakeUp() {
        discordWebSocket.probe()
    }

    /**
     * Clears the card by publishing a presence with no activities.
     *
     * Routed through the socket's own clear rather than sent as a plain presence
     * so that it becomes the payload a later reconnect replays: otherwise the
     * last *song* stays queued, and a socket that dropped while paused comes
     * back advertising a track that stopped minutes ago.
     */
    open suspend fun close() {
        discordWebSocket.clearActivity()
    }

    /** Shows [status] with no card up, as while paused. */
    suspend fun setStatus(status: String) {
        discordWebSocket.clearActivity(status)
    }

    suspend fun setActivity(
        name: String,
        state: String?,
        stateUrl: String? = null,
        details: String?,
        detailsUrl: String? = null,
        largeImage: RpcImage?,
        smallImage: RpcImage?,
        largeText: String? = null,
        smallText: String? = null,
        buttons: List<Pair<String, String>>? = null,
        startTime: Long? = null,
        endTime: Long? = null,
        type: Type = Type.LISTENING,
        statusDisplayType: StatusDisplayType = StatusDisplayType.NAME,
        streamUrl: String? = null,
        applicationId: String? = null,
        status: String? = "online",
        since: Long? = null,
    ) {
        // Kicked off before the artwork is mirrored below, so a handshake the
        // push is going to need anyway overlaps the round trip to Discord's CDN
        // instead of queueing behind it. A no-op when a session is already up.
        discordWebSocket.connect()
        discordWebSocket.retryNow()

        val resolveExternal: suspend (String) -> String? = { image ->
            if (applicationId.isNullOrBlank()) {
                null
            } else {
                fetchExternalAsset(
                    client = discordApiClient,
                    applicationId = applicationId,
                    token = token,
                    imageUrl = image,
                    userAgent = userAgent,
                    superPropertiesBase64 = superPropertiesBase64,
                )
            }
        }

        val presence = buildPresence(
            name = name,
            state = state,
            stateUrl = stateUrl,
            details = details,
            detailsUrl = detailsUrl,
            largeImage = largeImage?.resolveImage(resolveExternal),
            smallImage = smallImage?.resolveImage(resolveExternal),
            largeText = largeText,
            smallText = smallText,
            buttons = buttons,
            startTime = startTime,
            endTime = endTime,
            type = type,
            statusDisplayType = statusDisplayType,
            streamUrl = streamUrl,
            applicationId = applicationId,
            status = status,
            since = since,
        )
        discordWebSocket.sendActivity(presence)
    }

    enum class Type(val value: Int) {
        PLAYING(0),
        STREAMING(1),
        LISTENING(2),
        WATCHING(3),
        COMPETING(5),
    }

    enum class StatusDisplayType(val value: Int) {
        NAME(0),
        STATE(1),
        DETAILS(2),
    }

    companion object {
        /**
         * The presence for one activity, every field inside Discord's limits
         * (see [PresenceLimits]). Pure, so what goes on the wire can be tested.
         */
        fun buildPresence(
            name: String,
            state: String?,
            stateUrl: String? = null,
            details: String?,
            detailsUrl: String? = null,
            largeImage: String?,
            smallImage: String?,
            largeText: String? = null,
            smallText: String? = null,
            buttons: List<Pair<String, String>>? = null,
            startTime: Long? = null,
            endTime: Long? = null,
            type: Type = Type.LISTENING,
            statusDisplayType: StatusDisplayType = StatusDisplayType.NAME,
            streamUrl: String? = null,
            applicationId: String? = null,
            status: String? = "online",
            since: Long? = null,
        ): Presence {
            val validButtons = PresenceLimits.buttons(buttons)
            // An end before the start is a card Discord refuses; drop the end, keep the elapsed time.
            val end = endTime?.takeIf { startTime == null || it > startTime }
            return Presence(
                activities = listOf(
                    Activity(
                        name = PresenceLimits.text(name, min = 1) ?: "Music",
                        state = PresenceLimits.text(state),
                        stateUrl = PresenceLimits.url(stateUrl),
                        details = PresenceLimits.text(details),
                        detailsUrl = PresenceLimits.url(detailsUrl),
                        type = type.value,
                        statusDisplayType = statusDisplayType.value,
                        timestamps = if (startTime == null && end == null) null else Timestamps(startTime, end),
                        assets = Assets(
                            largeImage = largeImage,
                            smallImage = smallImage,
                            // Hover text means nothing without the image it describes.
                            largeText = PresenceLimits.text(largeText).takeIf { largeImage != null },
                            smallText = PresenceLimits.text(smallText).takeIf { smallImage != null },
                        ),
                        buttons = validButtons?.map { it.first },
                        metadata = validButtons?.let { list -> Metadata(buttonUrls = list.map { it.second }) },
                        applicationId = applicationId.takeIf { validButtons != null },
                        url = PresenceLimits.url(streamUrl, PresenceLimits.BUTTON_URL_MAX),
                    ),
                ),
                // Discord takes the status from an active session over an away one, and marks
                // this session away so the phone keeps its notifications. Do not disturb mutes
                // them anyway, so with it this session is active and its status shows.
                afk = status != "dnd",
                since = since,
                status = status ?: "online",
            )
        }

        suspend fun getUserInfo(
            token: String,
            userAgent: String = "Discord-Android/314013;RNA",
            superPropertiesBase64: String? = null,
        ): Result<UserInfo> = try {
            // Closed on every path: an error used to leave the client, and its
            // connection pool, behind for the life of the process.
            discordHttpClient().use { client ->
                val response = client.get("https://discord.com/api/v9/users/@me") {
                    header("Authorization", token)
                    header("User-Agent", userAgent)
                    if (superPropertiesBase64 != null) {
                        header("X-Super-Properties", superPropertiesBase64)
                    }
                }
                if (!response.status.isSuccess()) error("Discord answered ${response.status.value}")
                // kotlinx rather than org.json: this module is shared with the
                // desktop, which has no Android JSON on its classpath.
                val json = Json { ignoreUnknownKeys = true }
                    .parseToJsonElement(response.bodyAsText()).jsonObject
                fun field(name: String): String? =
                    json[name]?.jsonPrimitive?.contentOrNull?.takeIf { it != "null" }
                val id = field("id") ?: error("Discord returned no user id")
                val username = field("username") ?: error("Discord returned no username")
                val name = field("global_name") ?: username
                val avatarHash = field("avatar").orEmpty()
                val avatar = if (avatarHash.isNotEmpty()) {
                    "https://cdn.discordapp.com/avatars/$id/$avatarHash.png"
                } else {
                    null
                }
                Result.success(UserInfo(id, username, name, avatar))
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}

/**
 * An HTTP client with timeouts. Ktor's default has none, so one stalled request
 * to Discord's API held up the presence push waiting on it until the next track
 * change cancelled it.
 */
internal fun discordHttpClient(): HttpClient = HttpClient {
    install(HttpTimeout) {
        connectTimeoutMillis = 10_000
        requestTimeoutMillis = 15_000
        socketTimeoutMillis = 15_000
    }
}
