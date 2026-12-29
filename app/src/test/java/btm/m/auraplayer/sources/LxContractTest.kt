package btm.m.auraplayer.sources

import btm.m.auraplayer.catalog.MusicPlatform
import btm.m.auraplayer.catalog.Recording
import btm.m.auraplayer.catalog.TrackRef
import btm.m.auraplayer.playback.StreamQuality
import btm.m.auraplayer.data.neteaseLxQualitySizes
import btm.m.auraplayer.data.qqLxQualitySizes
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

    @Test fun qqMobilePayloadKeepsRawMidAndNumericIdSeparate() {
        val track = LxTrack(
            Recording(TrackRef(MusicPlatform.QQ, "00abc"), "Generated", "Test", "Demo", 145_000),
            qqSongId = 19, qqMediaMid = "00def", qqAlbumMid = "00album",
            qualitySizes = qqLxQualitySizes(JSONObject("""{"size_128mp3":1024,"size_flac":1048576}""")),
        )
        val info = track.request(LxQuality.FLAC).getJSONObject("info").getJSONObject("musicInfo")
        assertEquals("00abc", info.getString("songmid"))
        assertEquals("02:25", info.getString("interval"))
        assertEquals(19L, info.getLong("songId"))
        assertEquals("00def", info.getString("strMediaMid"))
        assertEquals("00album", info.getString("albumId"))
        assertEquals("00album", info.getString("albumMid"))
        assertEquals("1.00 MiB", info.getJSONObject("_types").getJSONObject("flac").getString("size"))
        assertEquals("128k", info.getJSONArray("types").getJSONObject(0).getString("type"))
        assertFalse(info.has("meta"))
        assertFalse(info.has("id"))
        assertThrows(IllegalArgumentException::class.java) {
            track.copy(qqMediaMid = "").request(LxQuality.FLAC)
        }
    }

    @Test fun neteaseUsesNumericIdsAndTheMobileFields() {
        val sizes = neteaseLxQualitySizes(
            JSONObject("""{"l":{"size":1024},"h":{"size":1048576}}"""),
            JSONObject("""{"maxbr":320000}"""),
        )
        val track = LxTrack(
            Recording(TrackRef(MusicPlatform.NETEASE, "5000000001"), "Generated", "Test / Other", "Demo", 0),
            albumId = "52", qualitySizes = sizes, picture = "https://p1.music.126.net/example.jpg",
        )
        val info = track.request(LxQuality.HIGH).getJSONObject("info").getJSONObject("musicInfo")
        assertTrue(info.get("songmid") is Number)
        assertEquals(5000000001L, info.getLong("songmid"))
        assertTrue(info.get("albumId") is Number)
        assertEquals("Test、Other", info.getString("singer"))
        assertEquals("--/--", info.getString("interval"))
        assertEquals("1.00 KiB", info.getJSONObject("_types").getJSONObject("128k").getString("size"))
        assertEquals("https://p1.music.126.net/example.jpg", info.getString("img"))
        assertFalse(info.has("meta"))
        assertNull(qqLxQualitySizes(JSONObject()))
    }

    @Test fun requestedQualityHonorsTrackInventoryAndTheHigherCeiling() {
        val track = LxTrack(
            Recording(TrackRef(MusicPlatform.NETEASE, "23"), "Track", "Artist", "Album", 120_000),
            qualitySizes = mapOf("128k" to 1024L, "320k" to 2048L),
        )
        val source = LxCapabilities(mapOf(MusicPlatform.NETEASE to setOf(LxQuality.STANDARD, LxQuality.HIGH, LxQuality.FLAC)))
        assertEquals(LxQuality.HIGH, track.selectQuality(source, StreamQuality.LOSSLESS, strict = false))
        assertEquals(LxQuality.STANDARD, track.selectQuality(source, StreamQuality.HIGHER, strict = false))
        assertNull(track.selectQuality(source, StreamQuality.HIGHER, strict = true))
        assertNull(track.copy(qualitySizes = null).selectQuality(source, StreamQuality.STANDARD, strict = false))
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

    @Test fun permissionAndIndependentConfirmationSurviveOnlyTheSameScript() {
        val permission = SourceNetworkPermission(
            publicHttp = true,
            privateHttps = PrivateSourceOrigin("media.test", 8443, setOf("10.7.0.5")),
        )
        val confirmed = LxSource(
            id = "test",
            metadata = LxMetadata("Synthetic", "Test", "1", "", ""),
            sha256 = "a".repeat(64),
            remoteUrl = "https://example.org/source.js",
            enabled = true,
            permission = permission,
            capabilities = LxCapabilities(mapOf(MusicPlatform.NETEASE to setOf(LxQuality.STANDARD))),
            independentPlayback = true,
        )
        val restored = LxSource.fromJson(confirmed.toJson())
        assertEquals(confirmed, restored)
        assertEquals(permission, restored.permission)
        assertTrue(carriedIndependentPlayback(confirmed, confirmed.sha256))
        assertFalse(carriedIndependentPlayback(confirmed, "b".repeat(64)))
        assertFalse(carriedIndependentPlayback(confirmed.copy(independentPlayback = false), confirmed.sha256))
    }
}
