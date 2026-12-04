package btm.m.auraplayer.sources

import btm.m.auraplayer.playback.RouteReason
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SourceNetworkTest {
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
}
