/*
 *
 *  ******************************************************************
 *  *  * Copyright (C) 2022
 *  *  * RpcImage.kt is part of Kizzy
 *  *  *  and can not be copied and/or distributed without the express
 *  *  * permission of yzziK(Vaibhav)
 *  *  *****************************************************************
 *
 *
 */

package com.my.kizzy.rpc

/**
 * Modified by Zion Huang
 */
sealed class RpcImage {
    abstract suspend fun resolveImage(resolveExternalImage: suspend (String) -> String?): String?

    class DiscordImage(val image: String) : RpcImage() {
        override suspend fun resolveImage(resolveExternalImage: suspend (String) -> String?): String {
            return if (image.startsWith("http")) image else "mp:$image"
        }
    }

    /**
     * An outside picture, shown once Discord has mirrored it.
     *
     * Nothing is sent when the mirror fails: a raw http URL in `large_image` is
     * not something Discord draws, and the card showed a broken "?" tile every
     * time the mirror request failed. With no image the card shows the
     * application's icon instead.
     */
    class ExternalImage internal constructor(
        val image: String,
        private val fallbackDiscordAsset: String?,
        private val cache: ArtworkCache,
    ) : RpcImage() {
        constructor(image: String, fallbackDiscordAsset: String? = null) :
            this(image, fallbackDiscordAsset, ArtworkCache.shared)

        override suspend fun resolveImage(resolveExternalImage: suspend (String) -> String?): String? {
            val asset = cache.getOrFetch(image) { resolveExternalImage(image) }
            return when {
                asset != null -> if (asset.startsWith("http") || asset.startsWith("mp:")) asset else "mp:$asset"
                else -> fallbackDiscordAsset?.let { if (it.startsWith("http")) it else "mp:$it" }
            }
        }
    }
}
