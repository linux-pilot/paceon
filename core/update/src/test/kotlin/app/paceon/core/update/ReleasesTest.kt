package app.paceon.core.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReleasesTest {
    private val sha = "621f6c86e1e815eb7ae6916d0686de46c36d76e7f4f55f2a88ad5c85eb3cb212"

    private fun release(
        tag: String = "v1.1.0",
        assets: List<GitHubAsset> = listOf(apk()),
        prerelease: Boolean = false,
        draft: Boolean = false,
    ) = GitHubRelease(tag, "https://github.com/$UPDATE_REPOSITORY/releases/tag/$tag", "Notes", draft, prerelease, assets)

    private fun apk(
        name: String = "paceon-1.1.0.apk",
        url: String = "https://github.com/$UPDATE_REPOSITORY/releases/download/v1.1.0/$name",
        digest: String? = "sha256:$sha",
    ) = GitHubAsset(name, 1000, url, digest)

    @Test
    fun versionsCompareNumerically() {
        assertTrue(isNewer("v1.1.0", "1.0.0"))
        assertTrue(isNewer("1.10.0", "1.9.9"))
        assertTrue(isNewer("2", "1.99"))
        assertFalse(isNewer("v1.0.0", "1.0.0"))
        assertFalse(isNewer("1.0", "1.0.0"))
        assertFalse(isNewer("0.9.0", "1.0.0"))
        assertFalse(isNewer("1.1.0-rc1", "1.1.0"))
        assertFalse(isNewer("latest", "1.0.0"))
        assertFalse(isNewer("1.1.0", "dev"))
        assertNull(parseVersion("1..0"))
        assertEquals(listOf(1, 2, 3), parseVersion("V1.2.3+45"))
    }

    @Test
    fun newerReleaseWithOneApkIsAnUpdate() {
        val update = release().toUpdate("1.0.0")!!
        assertEquals("1.1.0", update.version)
        assertEquals(sha, update.sha256)
        assertEquals(1000L, update.sizeBytes)
        assertEquals("Notes", update.notes)
    }

    @Test
    fun releasesThatAreNotUpdates() {
        assertNull(release().toUpdate("1.1.0"))
        assertNull(release(prerelease = true).toUpdate("1.0.0"))
        assertNull(release(draft = true).toUpdate("1.0.0"))
        assertNull(release(assets = emptyList()).toUpdate("1.0.0"))
        // Two APKs: which one is meant is unclear.
        assertNull(release(assets = listOf(apk(), apk(name = "paceon-1.1.0-debug.apk"))).toUpdate("1.0.0"))
        // Only this repository's own release downloads.
        assertNull(release(assets = listOf(apk(url = "https://example.com/paceon.apk"))).toUpdate("1.0.0"))
        assertNull(release(assets = listOf(apk(url = "https://github.com/someone/fork/releases/download/v1.1.0/p.apk"))).toUpdate("1.0.0"))
    }

    @Test
    fun missingOrMalformedDigestIsIgnoredNotTrusted() {
        assertNull(release(assets = listOf(apk(digest = null))).toUpdate("1.0.0")!!.sha256)
        assertNull(release(assets = listOf(apk(digest = "md5:abc"))).toUpdate("1.0.0")!!.sha256)
        assertNull(release(assets = listOf(apk(digest = "sha256:xyz"))).toUpdate("1.0.0")!!.sha256)
    }
}
