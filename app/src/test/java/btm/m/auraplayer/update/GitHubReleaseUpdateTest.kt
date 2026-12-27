// SPDX-License-Identifier: AGPL-3.0-or-later
package btm.m.auraplayer.update

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GitHubReleaseUpdateTest {
    @Test
    fun findsPublishedPrereleaseForOlderClientOnly() {
        val release = release("1.0.2", prerelease = true)
        val older = release("1.0.1-preview.1", prerelease = true)
        val latest = checkNotNull(parseGitHubReleases(JSONArray(listOf(older, release)).toString()))

        assertEquals("1.0.2", latest.versionName)
        assertEquals("OhMyMusic-1.0.2-arm64.apk", latest.apkName)
        assertEquals("已在安卓17验证成功。", latest.releaseNotes)
        assertEquals(HASH, latest.sha256)
        assertNull(latest.versionCode)
        assertTrue(latest.prerelease)
        assertTrue(latest.isNewerThan("1.0.1"))
        assertFalse(latest.isNewerThan("1.0.2"))
        assertFalse(latest.isNewerThan("1.0.3"))
    }

    @Test
    fun comparesNumericVersionsAndPrefersStableForAnEqualVersion() {
        val releases = JSONArray(listOf(release("1.0.10-preview.2", true), release("v1.0.10"), release("1.0.9")))
        val latest = checkNotNull(parseGitHubReleases(releases.toString()))

        assertEquals("1.0.10", latest.versionName)
        assertFalse(latest.prerelease)
        assertTrue(latest.apkUrl.contains("/v1.0.10/"))
    }

    @Test
    fun ignoresDraftsInvalidTagsAndForeignOrIncompleteAssets() {
        val draft = release("9.0.0").put("draft", true)
        val foreign = release("8.0.0").also {
            it.getJSONArray("assets").getJSONObject(0).put("browser_download_url", "https://github.com/other/project/app.apk")
        }
        val incomplete = release("7.0.0").also {
            it.getJSONArray("assets").getJSONObject(0).put("state", "starter")
        }
        val badDigest = release("6.0.0").also {
            it.getJSONArray("assets").getJSONObject(0).put("digest", "sha256:bad")
        }
        val unsupported = JSONObject().put("tag_name", "nightly")
        val invalid = listOf(draft, foreign, incomplete, badDigest, unsupported)

        assertNull(parseGitHubReleases(JSONArray(invalid).toString()))
        assertEquals("1.0.2", parseGitHubReleases(JSONArray(invalid + release("1.0.2")).toString())?.versionName)
    }

    @Test
    fun detectsHigherBuildForTheSameVersionName() {
        val latest = checkNotNull(parseGitHubReleases(JSONArray(listOf(
            release("1.0.3", prerelease = true, versionCode = 1030042),
        )).toString()))

        assertEquals(1030042L, latest.versionCode)
        assertFalse(latest.releaseNotes.contains("OhMyMusic-versionCode"))
        assertTrue(latest.isNewerThan("1.0.3", 1030041L))
        assertFalse(latest.isNewerThan("1.0.3", 1030042L))
        assertFalse(latest.isNewerThan("1.0.3"))
    }

    @Test
    fun selectsTheNewestBuildWhenSameVersionReleasesHaveDifferentBuildCodes() {
        val releases = JSONArray(listOf(
            release("1.0.3", prerelease = true),
            release("1.0.3", prerelease = true, versionCode = 1030042),
        ))

        assertEquals(1030042L, parseGitHubReleases(releases.toString())?.versionCode)
    }

    private fun release(tag: String, prerelease: Boolean = false, versionCode: Long? = null): JSONObject {
        val version = tag.removePrefix("v").substringBefore('-')
        val name = "OhMyMusic-$version-arm64.apk"
        val releaseNotes = buildString {
            append("已在安卓17验证成功。")
            versionCode?.let { append("\n<!-- OhMyMusic-versionCode: $it -->") }
        }
        val asset = JSONObject()
            .put("name", name)
            .put("state", "uploaded")
            .put("browser_download_url", "https://github.com/mmdd211/OhMyMusic/releases/download/$tag/$name")
            .put("size", 15352398)
            .put("digest", "sha256:$HASH")
        return JSONObject().put("tag_name", tag).put("prerelease", prerelease)
            .put("body", releaseNotes).put("assets", JSONArray().put(asset))
    }

    companion object {
        private const val HASH = "f81d423d47013ffc92f356408c9da77b01ac4c9350692758177a6a97bc6d51ba"
    }
}
