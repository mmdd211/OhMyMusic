package btm.m.auraplayer.sources

import btm.m.auraplayer.playback.RouteReason
import okhttp3.CookieJar
import okhttp3.Dns
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.net.Proxy
import java.util.Base64

class SourceNetworkTest {
    @Test fun scriptHttpDefaultsToThirteenSecondsAndHonorsBoundedOverrides() {
        assertEquals(13_000L, lxHttpTimeoutMillis(JSONObject()))
        assertEquals(18_000L, lxHttpTimeoutMillis(JSONObject().put("timeout", 18_000)))
        assertEquals(20_000L, lxHttpTimeoutMillis(JSONObject().put("timeout", Long.MAX_VALUE)))
        assertEquals(1L, lxHttpTimeoutMillis(JSONObject().put("timeout", 0)))
    }

    @Test fun scriptAcceptDefaultsToJsonAndCanBeOverriddenWithoutAddingCredentials() {
        val network = SourceNetwork({ true })
        val approved = SourceNetworkPermission(publicHttp = true)
        val address = "http://catalog.example.org/track"
        val defaults = network.scriptRequest(address, JSONObject(), approved)
        assertEquals("application/json", defaults.header("Accept"))
        val options = JSONObject().put("headers", JSONObject()
            .put("accept", "application/octet-stream")
            .put("Authorization", "fixture")
            .put("Cookie", "fixture=1"))
        val override = network.scriptRequest(address, options, approved)
        assertEquals("application/octet-stream", override.header("Accept"))
        assertNull(override.header("Authorization"))
        assertNull(override.header("Cookie"))
    }

    @Test fun cleartextApprovalIsPerSourceForBothInitialAndReturnedAddresses() {
        val network = SourceNetwork({ true })
        val address = "http://media.example.org/track"
        val approved = SourceNetworkPermission(publicHttp = true)
        assertEquals(address, network.checkedUrl(address, approved).toString())
        val rejected = assertThrows(SourcePolicyException::class.java) {
            network.checkedUrl(address, SourceNetworkPermission())
        }
        assertEquals(RouteReason.HTTPS_REQUIRED, rejected.reason)
        assertFalse(rejected.redirect)
    }

    @Test fun controlledRedirectsUsePerSourcePolicyAndStripCrossOriginCredentials() {
        val sandbox = SourceNetwork({ true })
        val seen = mutableListOf<Request>()
        val fakeEndpoint = Interceptor { chain ->
            val request = chain.request()
            seen += request
            val isStart = request.url.encodedPath == "/first"
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(if (isStart) 302 else 200)
                .message(if (isStart) "Found" else "OK").body("test".toResponseBody())
                .apply { if (isStart) header("Location", "http://media.example.org/track") }
                .build()
        }
        fun client(permission: SourceNetworkPermission) = OkHttpClient.Builder()
            .addInterceptor(sandbox.redirectPolicy(permission))
            .addInterceptor(fakeEndpoint)
            .build()
        val start = Request.Builder().url("https://catalog.example.org/first")
            .header("Authorization", "fixture").header("Cookie", "fixture=1").header("Referer", "https://catalog.example.org/").build()
        val rejected = assertThrows(SourcePolicyException::class.java) {
            client(SourceNetworkPermission()).newCall(start).execute().close()
        }
        assertTrue(rejected.redirect)
        assertEquals(RouteReason.HTTPS_REQUIRED, rejected.reason)
        assertEquals(1, seen.size)

        seen.clear()
        client(SourceNetworkPermission(publicHttp = true)).newCall(start).execute().use {
            assertEquals(200, it.code)
        }
        assertEquals(2, seen.size)
        val redirect = seen.last()
        assertNull(redirect.header("Cookie"))
        assertNull(redirect.header("Authorization"))
        assertNull(redirect.header("Referer"))
    }

    @Test fun scriptRequestSupportsJsonFormAndBinaryMultipartBodies() {
        val network = SourceNetwork({ true })
        val permission = SourceNetworkPermission(publicHttp = true)
        val url = "https://upload.example.org/items"
        fun bodyBytes(request: Request): ByteArray {
            val buffer = Buffer()
            requireNotNull(request.body).writeTo(buffer)
            return buffer.readByteArray()
        }

        val json = network.scriptRequest(url, JSONObject().put("method", "POST")
            .put("body", JSONObject().put("id", 7)), permission)
        assertEquals("application/json", json.body?.contentType().toString())
        assertEquals("""{"id":7}""", bodyBytes(json).toString(Charsets.UTF_8))

        val form = network.scriptRequest(url, JSONObject().put("method", "POST")
            .put("form", JSONObject().put("a", "1").put("b", "two")), permission)
        assertEquals("application/x-www-form-urlencoded", form.body?.contentType().toString())
        assertEquals("a=1&b=two", bodyBytes(form).toString(Charsets.UTF_8))

        val raw = byteArrayOf(0, 1, 2, 3, 4)
        val encoded = Base64.getEncoder().encodeToString(raw)
        val binary = network.scriptRequest(url, JSONObject().put("method", "POST")
            .put("body", JSONObject().put("__ohmyBinary", true).put("data", encoded)), permission)
        assertEquals("application/octet-stream", binary.body?.contentType().toString())
        assertTrue(raw.contentEquals(bodyBytes(binary)))

        val multipart = network.scriptRequest(url, JSONObject().put("method", "POST")
            .put("formData", JSONObject()
                .put("file", JSONObject().put("filename", "a.bin")
                    .put("contentType", "application/octet-stream")
                    .put("__ohmyBinary", true).put("data", encoded))
                .put("note", "ok")), permission)
        val multipartBytes = bodyBytes(multipart)
        val multipartText = multipartBytes.toString(Charsets.ISO_8859_1)
        assertTrue(multipart.body?.contentType().toString().startsWith("multipart/form-data; boundary="))
        assertTrue(multipartText.contains("filename=\"a.bin\""))
        assertTrue(multipartText.contains("Content-Type: application/octet-stream"))
        assertTrue(multipartText.contains(raw.toString(Charsets.ISO_8859_1)))
    }

    @Test fun scriptRequestBodyRejectsOversizePayloadsAndExcessiveFields() {
        val network = SourceNetwork({ true })
        val permission = SourceNetworkPermission()
        val url = "https://upload.example.org/items"
        val oversized = Base64.getEncoder().encodeToString(ByteArray(131_073))

        val bodyError = assertThrows(IOException::class.java) {
            network.scriptRequest(url, JSONObject().put("method", "POST")
                .put("body", JSONObject().put("__ohmyBinary", true).put("data", oversized)), permission)
        }
        assertEquals("HTTP request body is too large", bodyError.message)

        val multipartError = assertThrows(IOException::class.java) {
            network.scriptRequest(url, JSONObject().put("method", "POST")
                .put("formData", JSONObject().put("file", JSONObject().put("filename", "large.bin")
                    .put("__ohmyBinary", true).put("data", oversized))), permission)
        }
        assertEquals("HTTP request body is too large", multipartError.message)

        val tooMany = JSONObject()
        repeat(65) { tooMany.put("field$it", "value") }
        val fieldsError = assertThrows(IOException::class.java) {
            network.scriptRequest(url, JSONObject().put("method", "POST").put("form", tooMany), permission)
        }
        assertTrue(fieldsError.message.orEmpty().contains("Too many HTTP form fields"))

        val invalidBase64 = assertThrows(IOException::class.java) {
            network.scriptRequest(url, JSONObject().put("method", "POST")
                .put("body", JSONObject().put("__ohmyBinary", true).put("data", "%%%")), permission)
        }
        assertEquals("Invalid base64 request body", invalidBase64.message)
    }

    @Test fun cloudDisableAndCredentialedUrlsAreRejectedBeforeNetwork() {
        val offline = SourceNetwork({ false })
        val disabled = assertThrows(SourcePolicyException::class.java) {
            offline.checkedUrl("https://catalog.example.org/track", SourceNetworkPermission())
        }
        assertEquals(RouteReason.CLOUD_DISABLED, disabled.reason)

        val credentials = assertThrows(SourcePolicyException::class.java) {
            SourceNetwork({ true }).checkedUrl("https://user:secret@catalog.example.org/track",
                SourceNetworkPermission())
        }
        assertEquals(RouteReason.URL_CREDENTIALS, credentials.reason)
    }

    @Test fun sandboxClientNeverSharesCookieJarOrSystemProxy() {
        val client = SourceNetwork({ true }).client(SourceNetworkPermission())
        assertEquals(CookieJar.NO_COOKIES, client.cookieJar)
        assertEquals(Proxy.NO_PROXY, client.proxy)
        assertFalse(client.followRedirects)
        assertFalse(client.followSslRedirects)
        assertFalse(client.retryOnConnectionFailure)
    }

    @Test fun dnsAndRedirectsBlockPrivateTargetsAndCrossOriginBodies() {
        val loopback = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
        val blockedDns = object : Dns {
            override fun lookup(hostname: String): List<InetAddress> = listOf(loopback)
        }
        val dnsError = assertThrows(SourcePolicyException::class.java) {
            SourceNetwork({ true }, blockedDns).client(SourceNetworkPermission()).dns.lookup("example.org")
        }
        assertEquals(RouteReason.ADDRESS_BLOCKED, dnsError.reason)

        val sandbox = SourceNetwork({ true })
        val privateTarget = Interceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(302).message("Found")
                .header("Location", "https://127.0.0.1/private").body("".toResponseBody()).build()
        }
        val redirectClient = OkHttpClient.Builder()
            .addInterceptor(sandbox.redirectPolicy(SourceNetworkPermission()))
            .addInterceptor(privateTarget)
            .build()
        val redirectError = assertThrows(SourcePolicyException::class.java) {
            redirectClient.newCall(Request.Builder().url("https://catalog.example.org/start").build()).execute().close()
        }
        assertEquals(RouteReason.ADDRESS_BLOCKED, redirectError.reason)
        assertTrue(redirectError.redirect)

        val seen = mutableListOf<Request>()
        val crossOrigin = Interceptor { chain ->
            val request = chain.request()
            seen += request
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(if (request.url.encodedPath == "/start") 307 else 200)
                .message(if (request.url.encodedPath == "/start") "Found" else "OK")
                .apply {
                    if (request.url.encodedPath == "/start") header("Location", "https://other.example.org/end")
                }
                .body("ok".toResponseBody()).build()
        }
        val bodyClient = OkHttpClient.Builder()
            .addInterceptor(sandbox.redirectPolicy(SourceNetworkPermission()))
            .addInterceptor(crossOrigin)
            .build()
        val start = Request.Builder().url("https://catalog.example.org/start")
            .post("payload".toRequestBody()).build()
        val bodyError = assertThrows(SourcePolicyException::class.java) {
            bodyClient.newCall(start).execute().close()
        }
        assertEquals(RouteReason.REDIRECT_BODY, bodyError.reason)
        assertTrue(bodyError.redirect)
        assertEquals(1, seen.size)
    }

    @Test fun binaryResponsesAreBase64EncodedForTheScriptRuntime() {
        val payload = byteArrayOf(0, 1, 2, 127, 255.toByte())
        val response = Response.Builder()
            .request(Request.Builder().url("https://example.org/audio").build())
            .protocol(Protocol.HTTP_1_1).code(200).message("OK")
            .body(payload.toResponseBody("application/octet-stream".toMediaType()))
            .build()
        val result = response.use { it.toLxHttpResponse(true) }
        assertTrue(result.getBoolean("binary"))
        assertEquals(Base64.getEncoder().encodeToString(payload), result.getString("content"))
        assertEquals("https://example.org/audio", result.getString("url"))
    }
}
