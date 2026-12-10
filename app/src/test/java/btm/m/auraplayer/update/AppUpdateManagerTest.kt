// SPDX-License-Identifier: AGPL-3.0-or-later
package btm.m.auraplayer.update

import org.json.JSONException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test

class AppUpdateManagerTest {
    @Test
    fun rejectsAnUnexpectedFeedObject() {
        assertThrows(JSONException::class.java) {
            parseGitHubReleases("""{"VersionCode":1000039,"VersionName":"1.0.0"}""")
        }
    }

    @Test
    fun formatApkSizeAndStripMarkdownFormatCleanly() {
        assertEquals("16.1 MB", AppUpdateManager.formatApkSize(16849863L))
        assertEquals("512 KB", AppUpdateManager.formatApkSize(512 * 1024L))
        assertEquals("500 B", AppUpdateManager.formatApkSize(500L))

        val stripped = AppUpdateManager.stripMarkdown("## Title\n- **Bold** item [link](https://example.com)")
        assertFalse(stripped.contains("##"))
        assertFalse(stripped.contains("**"))
        assertEquals("Title\nBold item link", stripped)
    }
}
