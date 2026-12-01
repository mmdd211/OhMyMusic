package btm.m.auraplayer.sources

import btm.m.auraplayer.catalog.MusicPlatform
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class LxEngineTest {
    private fun bootstrap(): String = sequenceOf(
        File("src/main/assets/lx/runtime.js"),
        File("app/src/main/assets/lx/runtime.js"),
    ).first { it.isFile }.readText()

    private val metadata = LxMetadata("Generated fixture", "OhMyMusic", "1", "", "").toJson()

    @Test fun mobileEventsAndRequestCallbackResolveSyntheticTrack() = runBlocking {
        val called = mutableListOf<JSONObject>()
        LxEngine(request = { raw ->
            called += JSONObject(raw)
            """{"response":{"statusCode":200,"statusMessage":"OK","headers":{},"content":"{\"url\":\"https://example.com/sine.wav\"}","binary":false}}"""
        }, abort = {}).use { runtime ->
            val script = """
                const { on, send, request, EVENT_NAMES } = globalThis.lx;
                if (lx.env !== 'mobile' || lx.version !== '2.0.0') throw new Error('bad environment');
                on(EVENT_NAMES.request, ({source, action, info}) => new Promise((resolve, reject) => {
                    if (source !== 'wy' || action !== 'musicUrl' || info.type !== '128k' ||
                        info.musicInfo.meta.songId !== 123) throw new Error('bad music info');
                    request('https://example.com/catalog', {method: 'POST', body: {id: 123}},
                        (error, response, body) => {
                            if (error || response.statusCode !== 200) reject(error || new Error('bad response'));
                            else resolve(body.url);
                        });
                }));
                send(EVENT_NAMES.inited, {sources: {wy:{type:'music',actions:['musicUrl'],qualitys:['128k']}}});
            """.trimIndent()
            val capabilities = LxCapabilities.fromJson(JSONObject(runtime.initialize(bootstrap(), script, metadata)).getJSONObject("sources"))
            assertEquals(setOf(LxQuality.STANDARD), capabilities.qualities[MusicPlatform.NETEASE])
            assertEquals("https://example.com/sine.wav", runtime.resolve(
                """{"source":"wy","action":"musicUrl","info":{"type":"128k","musicInfo":{"meta":{"songId":123}}}}""",
            ))
            assertEquals("POST", called.single().getJSONObject("options").getString("method"))
        }
    }

    @Test fun utilityAndTimerCompatibilityShareSameSandbox() = runBlocking {
        LxEngine(request = { error("Unexpected network call") }, abort = {}).use { runtime ->
            val script = """
                const { on, send, utils, EVENT_NAMES } = globalThis.lx;
                on(EVENT_NAMES.request, async () => {
                    const original = utils.buffer.from('洛雪', 'utf8');
                    const inflated = await utils.zlib.inflate(await utils.zlib.deflate(original));
                    if (utils.buffer.bufToString(inflated) !== '洛雪') throw new Error('buffer mismatch');
                    if (utils.crypto.md5('abc') !== '900150983cd24fb0d6963f7d28e17f72') throw new Error('md5 mismatch');
                    if (utils.crypto.randomBytes(16).length !== 16) throw new Error('random length mismatch');
                    const key = utils.buffer.from('00000000000000000000000000000000', 'hex');
                    const encrypted = utils.crypto.aesEncrypt('test', 'aes-128-cbc', key, key);
                    if (encrypted.length !== 16) throw new Error('unexpected AES output');
                    let hit = false;
                    clearTimeout(setTimeout(() => { hit = true; }, 1));
                    await new Promise(resolve => setTimeout(resolve, 5));
                    if (hit) throw new Error('timer was not cancelled');
                    return 'https://example.com/sine.wav';
                });
                send(EVENT_NAMES.inited, {sources: {tx:{type:'music',actions:['musicUrl'],qualitys:['flac']}}});
                send(EVENT_NAMES.updateAlert, {log:'Fixture update',updateUrl:'https://example.com/source.js'});
            """.trimIndent()
            val initialized = JSONObject(runtime.initialize(bootstrap(), script, metadata))
            assertEquals("Fixture update", initialized.getJSONObject("update").getString("log"))
            assertEquals("https://example.com/sine.wav", runtime.resolve("{}"))
        }
    }
}
