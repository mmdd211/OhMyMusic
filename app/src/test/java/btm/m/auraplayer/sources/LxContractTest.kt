package btm.m.auraplayer.sources

import btm.m.auraplayer.catalog.MusicPlatform
import btm.m.auraplayer.catalog.Recording
import btm.m.auraplayer.catalog.TrackRef
import btm.m.auraplayer.playback.StreamQuality
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.net.InetAddress

class LxContractTest {
    @Test fun sourceMetadataAndQualitySelection() {
        val source = LxScript.read((
            "/**\n * @name Synthetic catalog\n * @author Test\n * @version 1.2.3\n */\nvoid 0"
        ).toByteArray(), "fallback")
        assertEquals("Synthetic catalog", source.metadata.name)
        assertEquals("Test", source.metadata.author)
        assertEquals(64, source.sha256.length)
        val capability = LxCapabilities.fromJson(JSONObject(
            """{"wy":{"type":"music","actions":["musicUrl"],"qualitys":["flac","128k"]}}""",
        ))
        assertEquals(LxQuality.FLAC, capability.select(MusicPlatform.NETEASE, StreamQuality.HIRES, false))
        assertNull(capability.select(MusicPlatform.NETEASE, StreamQuality.HIRES, true))
        assertNull(capability.select(MusicPlatform.QQ, StreamQuality.STANDARD, false))
    }

    @Test fun aFullLowerTierCanSwitchWithoutRequestingAnUnconfirmedHigherTier() {
        val requested = StreamQuality.LOSSLESS
        val confirmed = lxQualityCeiling(requested, StreamQuality.STANDARD)
        assertEquals(StreamQuality.STANDARD, confirmed)
        val choices = LxCapabilities(mapOf(MusicPlatform.NETEASE to setOf(LxQuality.STANDARD, LxQuality.FLAC)))
        assertEquals(LxQuality.STANDARD, choices.select(MusicPlatform.NETEASE, requireNotNull(confirmed), false))
        val losslessOnly = LxCapabilities(mapOf(MusicPlatform.NETEASE to setOf(LxQuality.FLAC)))
        assertNull(losslessOnly.select(MusicPlatform.NETEASE, confirmed, false))
        assertNull(lxQualityCeiling(requested, null))
        assertEquals(StreamQuality.STANDARD, lxQualityCeiling(StreamQuality.STANDARD, StreamQuality.HIRES))
    }

    @Test fun independentPlaybackUsesRequestedQualityWithoutCheckingTheOriginalPlatform() {
        val source = LxSource("test", LxMetadata("Synthetic", "", "1", "", ""), "a".repeat(64), null,
            independentPlayback = true)
        assertEquals(StreamQuality.LOSSLESS, source.playbackQuality(StreamQuality.LOSSLESS) {
            error("An independent source must not call the original platform")
        })
    }

    @Test fun independentPlaybackMustBeExplicitlyConfirmedAndSurvivesReload() {
        val source = LxSource("test", LxMetadata("Synthetic", "", "1", "", ""), "a".repeat(64), null)
        val legacyJson = source.toJson().also { it.remove("independentPlayback") }
        val legacy = LxSource.fromJson(legacyJson)
        assertFalse(legacy.independentPlayback)
        assertNull(legacy.playbackQuality(StreamQuality.LOSSLESS) { null })
        assertEquals(StreamQuality.STANDARD, legacy.playbackQuality(StreamQuality.LOSSLESS) { StreamQuality.STANDARD })

        val confirmed = LxSource.fromJson(source.copy(independentPlayback = true).toJson())
        assertTrue(confirmed.independentPlayback)
        val revoked = LxSource.fromJson(confirmed.copy(independentPlayback = false).toJson())
        assertNull(revoked.playbackQuality(StreamQuality.STANDARD) { null })
    }

    @Test fun qqMetaKeepsRawMidAndNumericIdSeparate() {
        val track = LxTrack(
            Recording(TrackRef(MusicPlatform.QQ, "00abc"), "Generated", "Test", "Demo", 145_000),
            qqSongId = 19, qqMediaMid = "00def", qqAlbumMid = "00album",
        )
        val info = track.request(LxQuality.FLAC).getJSONObject("info").getJSONObject("musicInfo")
        assertEquals("00abc", info.getString("songmid"))
        assertEquals("02:25", info.getString("interval"))
        assertEquals(19L, info.getLong("songId"))
        assertEquals("00def", info.getJSONObject("meta").getString("strMediaMid"))
    }

    @Test fun privateGrantAllowsOnlyExactOriginAndAddress() {
        val address = InetAddress.getByAddress(byteArrayOf(10, 7, 0, 5))
        val loopback = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
        val permission = SourceNetworkPermission(privateHttps = PrivateSourceOrigin("media.test", 8443,
            setOf(address.hostAddress.orEmpty(), loopback.hostAddress.orEmpty())))
        assertFalse(allowedAddress("media.test", address, SourceNetworkPermission()))
        assertFalse(allowedAddress("another.test", address, permission))
        assertTrue(allowedAddress("media.test", address, permission))
        assertFalse(allowedAddress("media.test", loopback, permission))
        assertThrows(java.io.IOException::class.java) {
            SourceNetwork({ true }).checkedUrl("https://media.test:9443/sample", permission)
        }
        assertThrows(java.io.IOException::class.java) {
            SourceNetwork({ true }).checkedUrl("http://media.test/sample", SourceNetworkPermission())
        }
    }
}
