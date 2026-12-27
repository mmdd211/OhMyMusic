// SPDX-License-Identifier: AGPL-3.0-or-later
package btm.m.auraplayer.update

import android.app.DownloadManager
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Environment
import android.os.SystemClock
import btm.m.auraplayer.BuildConfig
import org.json.JSONArray
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.security.MessageDigest
import java.util.Locale

private const val REPOSITORY_URL = "https://github.com/mmdd211/OhMyMusic"
private const val RELEASES_API = "https://api.github.com/repos/mmdd211/OhMyMusic/releases?per_page=100"
private val releaseTag = Regex("""v?(\d+)\.(\d+)\.(\d+)(?:-[0-9A-Za-z-]+(?:\.[0-9A-Za-z-]+)*)?""")
private val sha256Digest = Regex("sha256:([a-fA-F0-9]{64})")
private val releaseVersionCode = Regex("""<!--\s*OhMyMusic-versionCode:\s*(\d+)\s*-->""")

internal data class ReleaseVersion(val major: Int, val minor: Int, val patch: Int) : Comparable<ReleaseVersion> {
    override fun compareTo(other: ReleaseVersion): Int =
        compareValuesBy(this, other, ReleaseVersion::major, ReleaseVersion::minor, ReleaseVersion::patch)

    override fun toString(): String = "$major.$minor.$patch"

    companion object {
        fun parse(tag: String): ReleaseVersion? {
            val parts = releaseTag.matchEntire(tag)?.groupValues ?: return null
            return ReleaseVersion(
                parts[1].toIntOrNull() ?: return null,
                parts[2].toIntOrNull() ?: return null,
                parts[3].toIntOrNull() ?: return null,
            )
        }
    }
}

internal data class UpdateInfo(
    val version: ReleaseVersion,
    val releaseNotes: String,
    val apkName: String,
    val apkUrl: String,
    val apkSize: Long,
    val sha256: String?,
    val prerelease: Boolean,
    val versionCode: Long?,
) {
    val versionName: String get() = version.toString()

    fun isNewerThan(installed: String, installedVersionCode: Long? = null): Boolean {
        val installedVersion = ReleaseVersion.parse(installed) ?: return false
        return version > installedVersion ||
            (version == installedVersion && versionCode != null && installedVersionCode != null &&
                versionCode > installedVersionCode)
    }
}

internal fun parseGitHubReleases(raw: String): UpdateInfo? {
    val releases = JSONArray(raw)
    var latest: UpdateInfo? = null
    for (index in 0 until releases.length()) {
        val release = releases.optJSONObject(index) ?: continue
        if (release.optBoolean("draft")) continue
        val tag = release.optString("tag_name")
        val version = ReleaseVersion.parse(tag) ?: continue
        val name = "OhMyMusic-$version-arm64.apk"
        val url = "$REPOSITORY_URL/releases/download/$tag/$name"
        val assets = release.optJSONArray("assets") ?: continue
        for (assetIndex in 0 until assets.length()) {
            val asset = assets.optJSONObject(assetIndex) ?: continue
            val size = asset.optLong("size")
            if (asset.optString("name") != name || asset.optString("state") != "uploaded" ||
                asset.optString("browser_download_url") != url || size <= 0
            ) continue
            val digest = asset.optString("digest").takeUnless { asset.isNull("digest") }.orEmpty()
            val sha256 = sha256Digest.matchEntire(digest)?.groupValues?.get(1)
            if (digest.isNotEmpty() && sha256 == null) continue
            val rawReleaseNotes = if (release.isNull("body")) "" else release.optString("body")
            val versionCode = releaseVersionCode.find(rawReleaseNotes)?.groupValues?.get(1)?.toLongOrNull()
            val releaseNotes = rawReleaseNotes.replace(releaseVersionCode, "").trimEnd()
            val candidate = UpdateInfo(
                version,
                releaseNotes,
                name,
                url,
                size,
                sha256,
                release.optBoolean("prerelease"),
                versionCode,
            )
            val previous = latest
            if (previous == null || candidate.version > previous.version ||
                (candidate.version == previous.version &&
                    (previous.prerelease && !candidate.prerelease ||
                        previous.prerelease == candidate.prerelease &&
                        candidate.versionCode != null &&
                        (previous.versionCode == null || candidate.versionCode > previous.versionCode)))
            ) latest = candidate
            break
        }
    }
    return latest
}

internal object AppUpdateManager {
    var startupUpdateChecked: Boolean = false
    var startupUpdatePending: UpdateInfo? = null
    private var cachedAt: Long? = null
    private var cachedUpdate: UpdateInfo? = null
    private val downloadLock = Any()

    @Synchronized
    fun fetchUpdateInfo(force: Boolean = false): UpdateInfo? {
        val now = SystemClock.elapsedRealtime()
        if (!force && cachedAt?.let { now - it < 300_000 } == true) return cachedUpdate
        val connection = (URI(RELEASES_API).toURL().openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 15_000
            instanceFollowRedirects = false
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "OhMyMusic/${BuildConfig.VERSION_NAME}")
        }
        val latest = try {
            check(connection.responseCode == 200) { "GitHub releases HTTP ${connection.responseCode}" }
            connection.inputStream.bufferedReader().use { parseGitHubReleases(it.readText()) }
        } finally {
            connection.disconnect()
        }
        cachedUpdate = latest
        cachedAt = SystemClock.elapsedRealtime()
        return latest
    }

    fun findDownload(manager: DownloadManager, info: UpdateInfo): Long? =
        manager.query(DownloadManager.Query())?.use { cursor ->
            while (cursor.moveToNext()) {
                if (cursor.getString(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_URI)) == info.apkUrl &&
                    cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)) != DownloadManager.STATUS_FAILED
                ) return@use cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_ID))
            }
            null
        }

    fun cancelActiveDownloads(context: Context) {
        val manager = context.getSystemService(DownloadManager::class.java) ?: return
        val active = DownloadManager.STATUS_PENDING or DownloadManager.STATUS_RUNNING or DownloadManager.STATUS_PAUSED
        val ids = manager.query(DownloadManager.Query().setFilterByStatus(active))?.use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    if (cursor.getString(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_URI))
                            ?.startsWith("$REPOSITORY_URL/releases/download/") == true
                    ) add(cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_ID)))
                }
            }
        }.orEmpty()
        if (ids.isNotEmpty()) manager.remove(*ids.toLongArray())
    }

    fun startDownload(context: Context, manager: DownloadManager, info: UpdateInfo, description: String): Long = synchronized(downloadLock) {
        findDownload(manager, info)?.let { return@synchronized it }
        val file = apkFile(context, info) ?: error("Update download directory is unavailable")
        check(!file.exists() || file.delete()) { "Could not replace the previous download" }
        manager.enqueue(DownloadManager.Request(Uri.parse(info.apkUrl)).apply {
            setTitle("OhMyMusic ${info.versionName}")
            setDescription(description)
            setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            setDestinationInExternalFilesDir(context, Environment.DIRECTORY_DOWNLOADS, info.apkName)
            setMimeType("application/vnd.android.package-archive")
        })
    }

    @Suppress("DEPRECATION")
    fun verifyDownloadedApk(context: Context, info: UpdateInfo): Boolean = runCatching {
        val file = apkFile(context, info) ?: return@runCatching false
        if (!file.isFile || file.length() != info.apkSize) return@runCatching false
        if (info.sha256 != null) {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val size = input.read(buffer)
                    if (size == -1) break
                    digest.update(buffer, 0, size)
                }
            }
            if (!digest.digest().joinToString("") { "%02x".format(it) }.equals(info.sha256, ignoreCase = true)) {
                return@runCatching false
            }
        }
        val manager = context.packageManager
        val flags = PackageManager.GET_SIGNING_CERTIFICATES
        val archive = manager.getPackageArchiveInfo(file.absolutePath, flags) ?: return@runCatching false
        val installed = manager.getPackageInfo(context.packageName, flags)
        val apkSigners = archive.signingInfo?.apkContentsSigners.orEmpty().toSet()
        val installedSigners = installed.signingInfo?.apkContentsSigners.orEmpty().toSet()
        archive.packageName == context.packageName &&
            ReleaseVersion.parse(archive.versionName.orEmpty()) == info.version &&
            archive.longVersionCode > installed.longVersionCode &&
            apkSigners.isNotEmpty() && apkSigners == installedSigners
    }.getOrDefault(false)

    private fun apkFile(context: Context, info: UpdateInfo): File? =
        context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)?.let { File(it, info.apkName) }

    fun stripMarkdown(value: String): String = value
        .replace(Regex("^\\s{0,3}#{1,6}\\s*", RegexOption.MULTILINE), "")
        .replace(Regex("[*_~`]+"), "")
        .replace(Regex("!\\[([^]]*)]\\([^)]*\\)"), "$1")
        .replace(Regex("\\[([^]]+)]\\([^)]*\\)"), "$1")
        .replace(Regex("^\\s*[-+*]\\s+", RegexOption.MULTILINE), "")
        .replace(Regex("^\\s*\\d+[.)]\\s+", RegexOption.MULTILINE), "")

    fun formatApkSize(bytes: Long): String = when {
        bytes >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / (1024f * 1024f))
        bytes >= 1024L -> String.format(Locale.US, "%.0f KB", bytes / 1024f)
        else -> "$bytes B"
    }
}
