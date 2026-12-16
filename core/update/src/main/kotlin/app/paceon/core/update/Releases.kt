package app.paceon.core.update

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** The GitHub repository whose releases Paceon updates from. Forks change this. */
const val UPDATE_REPOSITORY = "linux-pilot/paceon"

internal const val LATEST_RELEASE_URL = "https://api.github.com/repos/$UPDATE_REPOSITORY/releases/latest"

/** Release APKs are only taken from this repository's own release downloads. */
private const val DOWNLOAD_PREFIX = "https://github.com/$UPDATE_REPOSITORY/releases/download/"

/** A release newer than the installed app, with its APK. */
data class AvailableUpdate(
    val version: String,
    val notes: String,
    val pageUrl: String,
    val apkUrl: String,
    val sizeBytes: Long,
    /** Lowercase hex SHA-256 of the APK as GitHub reports it; null for releases from before GitHub kept digests. */
    val sha256: String?,
)

@Serializable
internal data class GitHubRelease(
    @SerialName("tag_name") val tagName: String,
    @SerialName("html_url") val htmlUrl: String,
    val body: String? = null,
    val draft: Boolean = false,
    val prerelease: Boolean = false,
    val assets: List<GitHubAsset> = emptyList(),
)

@Serializable
internal data class GitHubAsset(
    val name: String,
    val size: Long,
    @SerialName("browser_download_url") val downloadUrl: String,
    /** e.g. "sha256:621f…" */
    val digest: String? = null,
)

/** "v1.2.3" or "1.2.3" → [1, 2, 3]; a pre-release or build suffix ("-rc1", "+5") is ignored. Null if not a version. */
internal fun parseVersion(version: String): List<Int>? {
    val core = version.trim().removePrefix("v").removePrefix("V").substringBefore('-').substringBefore('+')
    if (core.isEmpty()) return null
    return core.split('.').map { it.toIntOrNull()?.takeIf { n -> n >= 0 } ?: return null }
}

/** True when [candidate] is a higher version than [current]; missing parts count as 0 (1.1 == 1.1.0). */
internal fun isNewer(candidate: String, current: String): Boolean {
    val a = parseVersion(candidate) ?: return false
    val b = parseVersion(current) ?: return false
    for (i in 0 until maxOf(a.size, b.size)) {
        val diff = a.getOrElse(i) { 0 } - b.getOrElse(i) { 0 }
        if (diff != 0) return diff > 0
    }
    return false
}

/** This release as an update for [currentVersion], or null when it is not newer, not final, or has no single APK. */
internal fun GitHubRelease.toUpdate(currentVersion: String): AvailableUpdate? {
    if (draft || prerelease || !isNewer(tagName, currentVersion)) return null
    val apk = assets.filter { it.name.endsWith(".apk", ignoreCase = true) }.singleOrNull() ?: return null
    if (!apk.downloadUrl.startsWith(DOWNLOAD_PREFIX) || apk.size <= 0) return null
    val sha256 = apk.digest?.takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:")?.lowercase()
        ?.takeIf { it.length == 64 && it.all { c -> c in '0'..'9' || c in 'a'..'f' } }
    return AvailableUpdate(
        version = tagName.removePrefix("v").removePrefix("V"),
        notes = body.orEmpty().trim(),
        pageUrl = htmlUrl,
        apkUrl = apk.downloadUrl,
        sizeBytes = apk.size,
        sha256 = sha256,
    )
}
