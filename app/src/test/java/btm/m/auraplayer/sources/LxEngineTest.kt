package btm.m.auraplayer.sources

import btm.m.auraplayer.catalog.MusicPlatform
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.interfaces.RSAPublicKey
import java.util.Base64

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
                        info.musicInfo.songmid !== 123) throw new Error('bad music info');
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
                """{"source":"wy","action":"musicUrl","info":{"type":"128k","musicInfo":{"songmid":123}}}""",
            ))
            assertEquals("POST", called.single().getJSONObject("options").getString("method"))
        }
    }

    @Test fun httpCallbackReceivesTheFinalUrlAndOkForBothSuccessAndErrorStatus() = runBlocking {
        var status = 403
        LxEngine(request = {
            val response = Response.Builder()
                .request(Request.Builder().url("https://example.org/after-redirect").build())
                .protocol(Protocol.HTTP_1_1)
                .code(status)
                .message(if (status == 200) "OK" else "Forbidden")
                .body("""{"fixture":true}""".toResponseBody())
                .build()
            response.use { JSONObject().put("response", it.toLxHttpResponse(false)).toString() }
        }, abort = {}).use { engine ->
            engine.initialize(bootstrap(), """
                lx.on(lx.EVENT_NAMES.request, ({expectedStatus}) => new Promise((resolve, reject) => {
                    lx.request('https://example.org/before-redirect', (error, response, body) => {
                        if (error || response.statusCode !== expectedStatus ||
                            response.ok !== (expectedStatus === 200) ||
                            response.url !== 'https://example.org/after-redirect' || !body.fixture ||
                            response.body !== body) {
                            reject(error || new Error('Unexpected HTTP response'));
                            return;
                        }
                        resolve('https://example.org/' + response.statusCode + '.wav');
                    });
                }));
                lx.send(lx.EVENT_NAMES.inited, {sources:{wy:{type:'music',actions:['musicUrl'],qualitys:['128k']}}});
            """.trimIndent(), metadata)
            assertEquals("https://example.org/403.wav", engine.resolve("""{"expectedStatus":403}"""))
            engine.finishOperation()
            status = 200
            assertEquals("https://example.org/200.wav", engine.resolve("""{"expectedStatus":200}"""))
        }
    }

    @Test fun arrayBufferSlicesAndDesktopEncodingsPreserveByteSemantics() = runBlocking {
        LxEngine(request = { error("Unexpected network call") }, abort = {}).use { runtime ->
            val script = """
                const { on, send, utils, EVENT_NAMES } = globalThis.lx;
                on(EVENT_NAMES.request, async () => {
                    const { from, bufToString } = utils.buffer;
                    const raw = new Uint8Array([4, 9, 13, 7]);
                    const slice = from(raw.buffer, 1, 2);
                    if (bufToString(slice, 'hex') !== '090d') throw new Error('ArrayBuffer bounds');
                    slice[0] = 42;
                    if (raw[1] !== 42) throw new Error('ArrayBuffer view');

                    const words = new Uint16Array([0x1ff, 0x1234]);
                    if (bufToString(from(words), 'hex') !== 'ff34') throw new Error('element width');
                    if (bufToString(from([251, 255]), 'base64url') !== '-_8') throw new Error('base64url encode');
                    if (bufToString(from('-_8', 'base64url'), 'hex') !== 'fbff') throw new Error('base64url decode');
                    if (bufToString(from('A洛', 'ucs-2'), 'hex') !== '41001b6d') throw new Error('UTF-16LE encode');
                    if (bufToString(from([65, 0, 27, 109, 99]), 'utf-16le') !== 'A洛') throw new Error('UTF-16LE decode');
                    if (bufToString(from('ÿ', 'ascii'), 'hex') !== 'ff') throw new Error('ASCII encode');
                    if (bufToString(from([255]), 'ascii').charCodeAt(0) !== 127) throw new Error('ASCII decode');
                    if (bufToString(from('😀', 'latin1'), 'hex') !== '3d00') throw new Error('Latin-1 code units');
                    return 'https://example.com/sine.wav';
                });
                send(EVENT_NAMES.inited, {sources: {wy:{type:'music',actions:['musicUrl'],qualitys:['128k']}}});
            """.trimIndent()
            runtime.initialize(bootstrap(), script, metadata)
            assertEquals("https://example.com/sine.wav", runtime.resolve("{}"))
        }
    }

    @Test fun mobileBinaryPreservesByteObjectsAndChecksBufferLimits() = runBlocking {
        LxEngine(request = { error("Unexpected network call") }, abort = {}).use { runtime ->
            val script = """
                const { on, send, utils, EVENT_NAMES } = globalThis.lx;
                on(EVENT_NAMES.request, async () => {
                    const { from, bufToString } = utils.buffer;
                    const data = new Uint8Array([255, 0, 128]);
                    if (lx.env !== 'mobile' || bufToString(data, 'binary') !== data) throw new Error('mobile binary contract');
                    if (bufToString(data, 'latin1').charCodeAt(0) !== 255) throw new Error('Latin-1 contract');

                    function rejectOversize(action) {
                        try { action(); }
                        catch (error) {
                            if (error instanceof TypeError) return;
                            throw error;
                        }
                        throw new Error('oversized buffer was accepted');
                    }
                    const tooLarge = new ArrayBuffer(131073);
                    if (from(tooLarge, 1, 131072).length !== 131072) throw new Error('buffer size boundary');
                    rejectOversize(() => from(tooLarge));
                    rejectOversize(() => from(new Array(131073)));
                    rejectOversize(() => bufToString(new Uint8Array(tooLarge), 'binary'));
                    rejectOversize(() => from('a'.repeat(65537), 'ucs2'));
                    return 'https://example.com/sine.wav';
                });
                send(EVENT_NAMES.inited, {sources: {wy:{type:'music',actions:['musicUrl'],qualitys:['128k']}}});
            """.trimIndent()
            runtime.initialize(bootstrap(), script, metadata)
            assertEquals("https://example.com/sine.wav", runtime.resolve("{}"))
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
                    if (utils.crypto.md5('洛雪🎵') !== 'b65dc51d2f71b054e0ea5a75b8038f0e') throw new Error('UTF-8 md5 mismatch');
                    if (utils.crypto.randomBytes(16).length !== 16) throw new Error('random length mismatch');
                    const key = utils.buffer.from('00000000000000000000000000000000', 'hex');
                    const encrypted = utils.crypto.aesEncrypt('test', 'aes-128-cbc', key, key);
                    if (utils.buffer.bufToString(encrypted, 'hex') !== 'a9313268ef30a1d8ffb00161ce2a5977') {
                        throw new Error('unexpected AES-CBC output');
                    }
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

    @Test fun successiveOperationsRetainScriptStateAndResetTheRequestQuota() = runBlocking {
        val reply = """{"response":{"statusCode":200,"statusMessage":"OK","headers":{},"content":"{\"ok\":true}"}}"""
        LxEngine({ reply }, {}).use { engine ->
            engine.initialize(bootstrap(), """
                let requests = 0;
                lx.on(lx.EVENT_NAMES.request, async () => {
                    requests++;
                    for (let i = 0; i < 13; i++) {
                        await new Promise((resolve, reject) => {
                            lx.request("https://example.org/test", (error, response, body) => {
                                if (error || !body.ok) reject(error || Error("bad reply"));
                                else resolve();
                            });
                        });
                    }
                    return "https://example.org/track" + requests;
                });
                lx.send(lx.EVENT_NAMES.inited, { sources: { wy: { type: "music", actions: ["musicUrl"], qualitys: ["128k"] } } });
            """.trimIndent(), JSONObject())
            repeat(2) { index ->
                assertEquals("https://example.org/track${index + 1}", engine.resolve("{}"))
                engine.finishOperation()
            }
        }
    }

    @Test fun mobileAesEcbMatchesTheNistVectorWithoutAddingPadding() = runBlocking {
        LxEngine({ error("Unexpected HTTP") }, {}).use { engine ->
            engine.initialize(bootstrap(), """
                lx.on(lx.EVENT_NAMES.request, async () => {
                    const { aesEncrypt } = lx.utils.crypto;
                    const { from, bufToString } = lx.utils.buffer;
                    const key = from("2b7e151628aed2a6abf7158809cf4f3c", "hex");
                    const input = from("6bc1bee22e409f96e93d7e117393172a", "hex");
                    const encrypted = aesEncrypt(input, "aes-128-ecb", key);
                    let rejected = false;
                    try { aesEncrypt(input.slice(1), "aes-128-ecb", key); } catch { rejected = true; }
                    if (!rejected) throw Error("unaligned input accepted");
                    return "https://example.org/" + bufToString(encrypted, "hex");
                });
                lx.send(lx.EVENT_NAMES.inited, { sources: { wy: { type: "music", actions: ["musicUrl"], qualitys: ["128k"] } } });
            """.trimIndent(), JSONObject())
            assertEquals("https://example.org/3ad77bb40d7a3660a89ecaf32466ef97", engine.resolve("{}"))
        }
    }

    @Test fun hungHttpIsCancelledWithoutReturningAPlaybackUrl() = runBlocking {
        LxEngine({ awaitCancellation() }, {}).use { engine ->
            engine.initialize(bootstrap(), """
                lx.on(lx.EVENT_NAMES.request, () => new Promise(resolve => lx.request("https://example.org/wait", resolve)));
                lx.send(lx.EVENT_NAMES.inited, { sources: { wy: { type: "music", actions: ["musicUrl"], qualitys: ["128k"] } } });
            """.trimIndent(), JSONObject())
            assertNull(withTimeoutOrNull(100) { engine.resolve("{}") })
        }
    }

    @Test fun binaryCallbackPreservesBytesAndRsaUsesRawLeftPaddedInput() = runBlocking {
        val key = KeyPairGenerator.getInstance("RSA").apply { initialize(1024) }
            .generateKeyPair().public as RSAPublicKey
        val expected = BigInteger("1080ff", 16).modPow(key.publicExponent, key.modulus)
            .toString(16).padStart(256, '0')
        val request = JSONObject().put("publicKey", Base64.getEncoder().encodeToString(key.encoded))
        val response = """{"response":{"statusCode":200,"headers":{},"content":"EID/","binary":true}}"""
        LxEngine({ response }, {}).use { engine ->
            engine.initialize(bootstrap(), """
                const { on, request, send, utils, EVENT_NAMES } = lx;
                on(EVENT_NAMES.request, ({publicKey}) => new Promise((resolve, reject) => {
                    request('https://example.org/audio', {binary: true}, (error, response, body) => {
                        if (error || response.statusCode !== 200 || response.body !== body ||
                            utils.buffer.bufToString(body, 'hex') !== '1080ff') {
                            reject(error || new Error('Unexpected binary callback'));
                            return;
                        }
                        try {
                            const encrypted = utils.crypto.rsaEncrypt(body, publicKey);
                            resolve('https://example.org/' + utils.buffer.bufToString(encrypted, 'hex'));
                        } catch (failure) {
                            reject(failure);
                        }
                    });
                }));
                send(EVENT_NAMES.inited, {sources:{wy:{type:'music',actions:['musicUrl'],qualitys:['128k']}}});
            """.trimIndent(), metadata)
            assertEquals("https://example.org/$expected", engine.resolve(request.toString()))
        }
    }

    @Test fun callbackCanCompleteAfterThePreviousElevenSecondRelayDeadline() = runBlocking {
        val url = "https://example.org/slow.mp3"
        LxEngine(request = {
            delay(11_250)
            """{"response":{"statusCode":200,"headers":{},"content":"$url"}}"""
        }, abort = {}).use { engine ->
            engine.initialize(bootstrap(), """
                const { on, request, send, EVENT_NAMES } = lx;
                on(EVENT_NAMES.request, () => new Promise((resolve, reject) => {
                    request('https://example.org/slow', (error, response, body) => {
                        if (error) reject(error);
                        else resolve(body);
                    });
                }));
                send(EVENT_NAMES.inited, {sources:{wy:{type:'music',actions:['musicUrl'],qualitys:['128k']}}});
            """.trimIndent(), metadata)
            assertEquals(url, withTimeout(LX_RESOLVE_TIMEOUT_MS) { engine.resolve("{}") })
        }
    }

    @Test fun takeLinkCancellationInterruptsBusyJavascript() = runBlocking {
        LxEngine({ error("Unexpected HTTP") }, {}).use { engine ->
            engine.initialize(bootstrap(), """
                lx.on(lx.EVENT_NAMES.request, async () => { while (true) {} });
                lx.send(lx.EVENT_NAMES.inited, {sources:{wy:{type:'music',actions:['musicUrl'],qualitys:['128k']}}});
            """.trimIndent(), metadata)
            val started = System.nanoTime()
            assertNull(withTimeoutOrNull(250) { engine.resolve("{}") })
            assertTrue((System.nanoTime() - started) / 1_000_000 < 5_000)
        }
    }

    @Test fun binaryBodyAndFormDataAreEncodedBeforeHostDispatch() = runBlocking {
        val calls = mutableListOf<JSONObject>()
        val reply = """{"response":{"statusCode":200,"statusMessage":"OK","headers":{},"content":"{\"url\":\"https://example.org/ok.wav\"}","binary":false}}"""
        LxEngine(request = { raw -> calls += JSONObject(raw); reply }, abort = {}).use { engine ->
            engine.initialize(bootstrap(), """
                lx.on(lx.EVENT_NAMES.request, () => new Promise((resolve, reject) => {
                    lx.request('https://example.org/upload', {
                        method: 'POST',
                        body: new Uint8Array([1, 2, 3]),
                        formData: {
                            file: {filename: 'a.bin', contentType: 'application/octet-stream', data: new Uint8Array([4, 5])},
                            note: 'ok'
                        }
                    }, (error, response, body) => {
                        if (error || response.statusCode !== 200) reject(error || new Error('bad response'));
                        else resolve(body.url);
                    });
                }));
                lx.send(lx.EVENT_NAMES.inited, {sources:{wy:{type:'music',actions:['musicUrl'],qualitys:['128k']}}});
            """.trimIndent(), metadata)
            assertEquals("https://example.org/ok.wav", engine.resolve("{}"))
        }
        val options = calls.single().getJSONObject("options")
        val body = options.getJSONObject("body")
        assertTrue(body.getBoolean("__ohmyBinary"))
        assertEquals("AQID", body.getString("data"))
        val form = options.getJSONObject("formData")
        val file = form.getJSONObject("file")
        assertEquals("a.bin", file.getString("filename"))
        assertEquals("application/octet-stream", file.getString("contentType"))
        assertTrue(file.getBoolean("__ohmyBinary"))
        assertEquals("BAU=", file.getString("data"))
        assertEquals("ok", form.getString("note"))
    }

    @Test fun cancellingARequestCallsHostAbortAndDropsTheCallback() = runBlocking {
        val calls = mutableListOf<JSONObject>()
        val aborted = mutableListOf<String>()
        val reply = """{"response":{"statusCode":200,"headers":{},"content":"{\"url\":\"https://example.org/ok.wav\"}"}}"""
        LxEngine(request = { raw -> calls += JSONObject(raw); reply }, abort = { aborted += it }).use { engine ->
            engine.initialize(bootstrap(), """
                lx.on(lx.EVENT_NAMES.request, () => new Promise(resolve => {
                    const cancel = lx.request('https://example.org/cancelled',
                        () => resolve('https://example.org/wrong.wav'));
                    cancel();
                    resolve('https://example.org/right.wav');
                }));
                lx.send(lx.EVENT_NAMES.inited, {sources:{wy:{type:'music',actions:['musicUrl'],qualitys:['128k']}}});
            """.trimIndent(), metadata)
            assertEquals("https://example.org/right.wav", engine.resolve("{}"))
        }
        assertEquals(calls.single().getString("id"), aborted.single())
    }

}
