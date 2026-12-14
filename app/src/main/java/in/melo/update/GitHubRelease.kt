/*
 * Copyright (C) 2026 Melo Project
 *
 * Licensed under the GNU General Public License, version 3 or later.
 * You may obtain a copy of the License at
 *
 *      https://www.gnu.org/licenses/gpl-3.0.html
 */
package `in`.melo.update

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject
import `in`.melo.BuildConfig

internal data class GitHubRelease(
    val tag: String,
    val notes: String,
    val page: String,
    val apk: ReleaseApk?,
) {
    companion object {
        val REPOSITORY = BuildConfig.UPDATE_REPOSITORY
        val LATEST_PAGE = "https://github.com/$REPOSITORY/releases"
        val API = "https://api.github.com/repos/$REPOSITORY/releases"
        val RAW_MANIFEST = "https://raw.githubusercontent.com/$REPOSITORY/main/update.json"
        private val TV_PREFIXES = listOf("Melo-TV-", "MeloSCL-TV-")
        private val ISLAND_PREFIXES = listOf("Melo-Island-", "MeloSCL-Island-")

        fun parse(
            json: String,
            repository: String = REPOSITORY,
            tv: Boolean = BuildConfig.IS_TV,
            island: Boolean = BuildConfig.IS_ISLAND,
            includePrereleases: Boolean = true,
        ): GitHubRelease? {
            if (repository.isBlank()) return null
            return parseObject(JSONObject(json), repository, tv, island, includePrereleases)
        }

        fun parseList(
            json: String,
            repository: String = REPOSITORY,
            tv: Boolean = BuildConfig.IS_TV,
            island: Boolean = BuildConfig.IS_ISLAND,
            includePrereleases: Boolean = true,
        ): GitHubRelease? {
            if (repository.isBlank()) return null
            val array = JSONArray(json)
            var best: Pair<Version, GitHubRelease>? = null
            for (index in 0 until array.length()) {
                val obj = array.optJSONObject(index) ?: continue
                val parsed = parseObject(obj, repository, tv, island, includePrereleases) ?: continue
                val version = Version.parse(parsed.tag) ?: continue
                if (best == null || version > best.first) {
                    best = version to parsed
                }
            }
            return best?.second
        }

        private fun parseObject(
            root: JSONObject,
            repository: String,
            tv: Boolean,
            island: Boolean,
            includePrereleases: Boolean,
        ): GitHubRelease? {
            if (root.optBoolean("draft")) return null
            if (!includePrereleases && root.optBoolean("prerelease")) return null
            val tag = root.optString("tag_name")
            val version = Version.parse(tag) ?: return null
            if (!includePrereleases && version.isPrerelease) return null
            val page = root.optString("html_url").takeIf { isRepositoryUrl(it, "/releases/tag/", repository) }
                ?: "https://github.com/$repository/releases/latest"
            val assets = root.optJSONArray("assets")
            val apks = (0 until (assets?.length() ?: 0)).mapNotNull { index ->
                val asset = assets!!.getJSONObject(index)
                val name = asset.optString("name")
                val url = asset.optString("browser_download_url")
                if (!name.endsWith(".apk", ignoreCase = true) || !isRepositoryUrl(url, "/releases/download/", repository)) return@mapNotNull null
                if (asset.optString("state", "uploaded") != "uploaded") return@mapNotNull null
                val digest = asset.optString("digest").takeUnless { it.isBlank() || it == "null" }
                if (digest != null && !digest.matches(Regex("sha256:[0-9a-fA-F]{64}"))) return@mapNotNull null
                ReleaseApk(name, url, asset.optLong("size", -1), digest?.substringAfter(':')?.lowercase())
            }
            // Never guess between split builds, alternative signing keys or architectures.
            // The TV and island apps take only their own APK; the phone app never takes either of theirs.
            val expectedNames = when {
                tv -> listOf("MeloSCL-TV-v$version.apk", "Melo-TV-v$version.apk")
                island -> listOf("MeloSCL-Island-v$version.apk", "Melo-Island-v$version.apk")
                else -> listOf("MeloSCL-v$version.apk", "Melo-v$version.apk")
            }
            val apk = expectedNames.firstNotNullOfOrNull { expected ->
                apks.singleOrNull { it.name.equals(expected, ignoreCase = true) }
            } ?: if (tv || island) null else apks.filterNot { asset ->
                TV_PREFIXES.any { prefix -> asset.name.startsWith(prefix, ignoreCase = true) } ||
                    ISLAND_PREFIXES.any { prefix -> asset.name.startsWith(prefix, ignoreCase = true) }
            }.singleOrNull()
            return GitHubRelease(tag, root.optString("body").takeUnless { it == "null" }.orEmpty(), page, apk)
        }

        private fun isRepositoryUrl(value: String, suffix: String, repository: String): Boolean {
            val url = value.toHttpUrlOrNull() ?: return false
            return url.scheme == "https" && url.host == "github.com" && url.port == 443 &&
                url.username.isEmpty() && url.password.isEmpty() &&
                url.encodedPath.startsWith("/$repository$suffix", ignoreCase = true)
        }
    }
}

internal data class ReleaseApk(val name: String, val url: String, val bytes: Long, val sha256: String?)

/** Numeric release tags with optional semver prerelease suffix (e.g. `1.4.2-beta.1`). */
internal class Version private constructor(
    private val parts: List<Long>,
    private val preRelease: String?,
) : Comparable<Version> {
    val isPrerelease: Boolean get() = preRelease != null

    override fun compareTo(other: Version): Int {
        for (index in 0 until maxOf(parts.size, other.parts.size)) {
            val comparison = (parts.getOrNull(index) ?: 0).compareTo(other.parts.getOrNull(index) ?: 0)
            if (comparison != 0) return comparison
        }
        if (preRelease == null && other.preRelease == null) return 0
        if (preRelease == null) return 1
        if (other.preRelease == null) return -1
        val left = preRelease.split('.', '-')
        val right = other.preRelease.split('.', '-')
        for (index in 0 until maxOf(left.size, right.size)) {
            val a = left.getOrNull(index) ?: return -1
            val b = right.getOrNull(index) ?: return 1
            val aNum = a.toLongOrNull()
            val bNum = b.toLongOrNull()
            val cmp = when {
                aNum != null && bNum != null -> aNum.compareTo(bNum)
                aNum != null -> -1
                bNum != null -> 1
                else -> a.compareTo(b, ignoreCase = true)
            }
            if (cmp != 0) return cmp
        }
        return 0
    }

    override fun toString(): String =
        if (preRelease == null) parts.joinToString(".")
        else "${parts.joinToString(".")}-$preRelease"

    companion object {
        private val PRERELEASE_REGEX = Regex("[A-Za-z0-9]+([.-][A-Za-z0-9]+)*")

        fun parse(value: String): Version? {
            val normalized = value.trim().removePrefix("v").removePrefix("V")
            if (normalized.isEmpty()) return null
            val dash = normalized.indexOf('-')
            val core = if (dash >= 0) normalized.substring(0, dash) else normalized
            val pre = if (dash >= 0) normalized.substring(dash + 1) else null
            if (!core.matches(Regex("[0-9]+(\\.[0-9]+)*"))) return null
            if (pre != null && !pre.matches(PRERELEASE_REGEX)) return null
            val parts = core.split('.').map { it.toLongOrNull() ?: return null }
            return Version(parts, pre)
        }
    }
}
