package btm.m.auraplayer.sources

import btm.m.auraplayer.catalog.CatalogUnavailableException

import btm.m.auraplayer.playback.RouteReason
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.CookieJar
import okhttp3.Dns
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.Proxy
import java.util.Base64
import java.util.Locale
import java.util.concurrent.TimeUnit

private const val LX_HTTP_DEFAULT_TIMEOUT_MS = 13_000L
private const val MAX_HTTP_BODY_BYTES = 131_072
private const val MAX_FORM_FIELDS = 64

internal fun lxHttpTimeoutMillis(options: JSONObject): Long =
    options.optLong("timeout", LX_HTTP_DEFAULT_TIMEOUT_MS).coerceIn(1, LX_RESOLVE_TIMEOUT_MS)

internal data class PrivateSourceOrigin(val host: String, val port: Int, val addresses: Set<String>)

internal data class SourceNetworkPermission(
    val publicHttp: Boolean = false,
    val privateHttps: PrivateSourceOrigin? = null,
)

internal class SourcePolicyException(
    val reason: RouteReason,
    message: String,
    val redirect: Boolean = false,
) : IOException(message)

internal class SourceNetwork(
    private val online: () -> Boolean,
    private val systemDns: Dns = Dns.SYSTEM,
) {
    suspend fun import(url: String, permission: SourceNetworkPermission): ByteArray {
        val https = permission.copy(publicHttp = false)
        val address = checkedUrl(url, https)
        return client(https).newCall(Request.Builder().url(address).get().build()).withResponse(15_000) {
            if (!it.isSuccessful) throw IOException("Source download returned HTTP ${it.code}")
            it.body?.byteStream()?.use { stream -> stream.readLimited(MAX_SOURCE_BYTES) }
                ?: throw IOException("Empty source download")
        }
    }

    suspend fun catalogJson(url: HttpUrl): JSONObject {
        val permission = SourceNetworkPermission()
        val address = checkedUrl(url.toString(), permission)
        val request = Request.Builder().url(address)
            .header("Accept", "application/json")
            .header("User-Agent", "OhMyMusic (recording catalog)")
            .build()
        return client(permission).newCall(request).withResponse(4_000) { response ->
            if (response.code in setOf(401, 403, 451)) throw CatalogUnavailableException()
            if (!response.isSuccessful) throw IOException("Catalog returned HTTP ${response.code}")
            val body = response.body ?: throw IOException("Empty catalog response")
            val bytes = body.byteStream().use { it.readLimited(524_288) }
            JSONObject(bytes.toString(body.contentType()?.charset(Charsets.UTF_8) ?: Charsets.UTF_8))
        }
    }

    suspend fun request(
        rawUrl: String,
        options: JSONObject,
        permission: SourceNetworkPermission,
    ): JSONObject {
        val request = scriptRequest(rawUrl, options, permission)
        val timeout = lxHttpTimeoutMillis(options)
        val scriptClient = client(permission).newBuilder()
            .readTimeout(timeout, TimeUnit.MILLISECONDS)
            .writeTimeout(timeout, TimeUnit.MILLISECONDS)
            .build()
        return scriptClient.newCall(request).withResponse(timeout) {
            it.toLxHttpResponse(options.optBoolean("binary"))
        }
    }

    internal fun scriptRequest(
        rawUrl: String,
        options: JSONObject,
        permission: SourceNetworkPermission,
    ): Request {
        val url = checkedUrl(rawUrl, permission)
        val method = options.optString("method", "GET").uppercase(Locale.ROOT)
        if (method !in supportedMethods) throw IOException("Unsupported request method")
        val req = Request.Builder().url(url).header("Accept", "application/json")
        val headers = options.optJSONObject("headers")
        headers?.keys()?.forEach { name ->
            if (name.lowercase(Locale.ROOT) !in transportHeaders &&
                (url.isHttps || name.lowercase(Locale.ROOT) !in secretHeaders)
            ) req.header(name, headers.getString(name))
        }
        val body = requestBody(options, headers?.optString("Content-Type"))
        req.method(method, when (method) {
            "GET", "HEAD" -> null
            "POST", "PUT", "PATCH" -> body ?: ByteArray(0).toRequestBody()
            else -> body
        })
        return req.build()
    }

    fun checkedUrl(raw: String, permission: SourceNetworkPermission): HttpUrl {
        if (!online()) throw SourcePolicyException(RouteReason.CLOUD_DISABLED, "Cloud functions are disabled")
        val url = raw.takeIf { it.length <= MAX_LINK_LENGTH }?.toHttpUrlOrNull()
            ?: throw SourcePolicyException(RouteReason.INVALID_URL, "Expected an HTTP or HTTPS URL")
        if (url.username.isNotEmpty() || url.password.isNotEmpty()) throw SourcePolicyException(RouteReason.URL_CREDENTIALS, "Credentials in URLs are unsupported")
        if (!url.isHttps && !permission.publicHttp) throw SourcePolicyException(RouteReason.HTTPS_REQUIRED, "This source requires HTTPS")
        val host = url.host.trimEnd('.')
        if (host == "localhost" || host.endsWith(".localhost")) throw SourcePolicyException(RouteReason.ADDRESS_BLOCKED, "Localhost is blocked")
        val allowed = permission.privateHttps
        if (allowed != null && host == allowed.host &&
            (!url.isHttps || url.port != allowed.port)
        ) throw SourcePolicyException(RouteReason.ADDRESS_BLOCKED, "Address is outside the granted HTTPS origin")
        if (isAddressLiteral(host)) {
            val address = InetAddress.getByName(host)
            if (!allowedAddress(host, address, permission)) throw SourcePolicyException(RouteReason.ADDRESS_BLOCKED, "Connection address is blocked")
        }
        return url
    }

    fun client(permission: SourceNetworkPermission): OkHttpClient =
        OkHttpClient.Builder()
            .proxy(Proxy.NO_PROXY)
            .cookieJar(CookieJar.NO_COOKIES)
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .dns(object : Dns {
                override fun lookup(hostname: String): List<InetAddress> {
                    val host = hostname.trimEnd('.')
                    val answers = systemDns.lookup(host).filter { allowedAddress(host, it, permission) }
                    if (answers.isEmpty()) throw SourcePolicyException(RouteReason.ADDRESS_BLOCKED, "DNS did not resolve to a permitted address")
                    return answers
                }
            })
            .addInterceptor(redirectPolicy(permission))
            .addNetworkInterceptor { chain ->
                val request = chain.request()
                val address = chain.connection()?.route()?.socketAddress?.address
                    ?: throw SourcePolicyException(RouteReason.ADDRESS_BLOCKED, "Connection address is unavailable")
                if (!allowedAddress(request.url.host.trimEnd('.'), address, permission)) {
                    throw SourcePolicyException(RouteReason.ADDRESS_BLOCKED, "Connection address is blocked")
                }
                chain.proceed(request)
            }
            .build()

    internal fun redirectPolicy(permission: SourceNetworkPermission): Interceptor = Interceptor { chain ->
        var request = chain.request()
        var redirects = 0
        while (true) {
            val response = try {
                checkedUrl(request.url.toString(), permission)
                chain.proceed(request)
            } catch (blocked: SourcePolicyException) {
                if (redirects == 0) throw blocked
                throw SourcePolicyException(blocked.reason, blocked.message.orEmpty(), redirect = true)
            }
            val location = response.header("Location")
            if (response.code !in redirectCodes || location == null) return@Interceptor response
            response.close()
            if (++redirects > 4) throw SourcePolicyException(RouteReason.REDIRECT_LIMIT, "Too many HTTP redirects", redirect = true)
            val destination = request.url.resolve(location) ?: throw SourcePolicyException(RouteReason.INVALID_REDIRECT, "Invalid HTTP redirect", redirect = true)
            val sameOrigin = destination.scheme == request.url.scheme &&
                destination.host == request.url.host && destination.port == request.url.port
            val next = request.newBuilder().url(destination)
            if (response.code == 303 || (response.code in 301..302 && request.method == "POST")) {
                if (request.method != "HEAD") next.get()
                next.removeHeader("Content-Type")
            } else if (!sameOrigin && request.body != null) {
                throw SourcePolicyException(RouteReason.REDIRECT_BODY, "A request body cannot be redirected to another origin", redirect = true)
            }
            if (!sameOrigin) {
                secretHeaders.forEach { next.removeHeader(it) }
                next.removeHeader("Referer")
            }
            request = next.build()
        }
        @Suppress("UNREACHABLE_CODE")
        error("HTTP redirect loop exited unexpectedly")
    }

    private fun requestBody(options: JSONObject, contentType: String?): RequestBody? {
        val json = options.opt("body")
        if (json != null && json != JSONObject.NULL) {
            val bytes = if (json is JSONObject && json.optBoolean("__ohmyBinary")) {
                decodeBodyBytes(json.getString("data"))
            } else {
                (if (json is String) json else json.toString()).toByteArray(Charsets.UTF_8)
            }
            if (bytes.size > MAX_HTTP_BODY_BYTES) throw IOException("HTTP request body is too large")
            val type = contentType?.toMediaTypeOrNull() ?: when {
                json is JSONObject && json.optBoolean("__ohmyBinary") -> "application/octet-stream".toMediaTypeOrNull()
                json is String -> "text/plain".toMediaTypeOrNull()
                else -> "application/json".toMediaTypeOrNull()
            }
            return bytes.toRequestBody(type)
        }
        options.optJSONObject("form")?.let { form ->
            if (form.length() > MAX_FORM_FIELDS) throw IOException("Too many HTTP form fields")
            val body = FormBody.Builder().apply {
                form.keys().forEach { add(it, form.get(it).toString()) }
            }.build()
            checkBodySize(body)
            return body
        }
        options.optJSONObject("formData")?.let { form ->
            if (form.length() > MAX_FORM_FIELDS) throw IOException("Too many HTTP form fields")
            val body = MultipartBody.Builder().setType(MultipartBody.FORM).apply {
                form.keys().forEach { name ->
                    val part = form.get(name)
                    if (part is JSONObject) {
                        val filename = part.optString("filename").ifBlank { null }
                        val bytes = if (part.optBoolean("__ohmyBinary")) {
                            decodeBodyBytes(part.getString("data"))
                        } else {
                            part.optString("data").toByteArray(Charsets.UTF_8)
                        }
                        if (bytes.size > MAX_HTTP_BODY_BYTES) throw IOException("HTTP request part is too large")
                        val content = bytes.toRequestBody(part.optString("contentType").toMediaTypeOrNull())
                        addFormDataPart(name, filename, content)
                    } else {
                        val value = part.toString()
                        if (value.toByteArray(Charsets.UTF_8).size > MAX_HTTP_BODY_BYTES) {
                            throw IOException("HTTP request part is too large")
                        }
                        addFormDataPart(name, value)
                    }
                }
            }.build()
            if (body.size == 0) return null
            checkBodySize(body)
            return body
        }
        return null
    }

    private fun decodeBodyBytes(data: String): ByteArray {
        if (data.length > ((MAX_HTTP_BODY_BYTES + 2) / 3) * 4 + 4) {
            throw IOException("HTTP request body is too large")
        }
        val bytes = runCatching { Base64.getDecoder().decode(data) }
            .getOrElse { throw IOException("Invalid base64 request body", it) }
        if (bytes.size > MAX_HTTP_BODY_BYTES) throw IOException("HTTP request body is too large")
        return bytes
    }

    private fun checkBodySize(body: RequestBody) {
        if (body.contentLength() > MAX_HTTP_BODY_BYTES) throw IOException("HTTP request body is too large")
    }

    private suspend fun <T> Call.withResponse(timeoutMs: Long, block: (Response) -> T): T =
        suspendCancellableCoroutine { continuation ->
            timeout().timeout(timeoutMs, TimeUnit.MILLISECONDS)
            continuation.invokeOnCancellation { cancel() }
            enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) { continuation.resumeWith(Result.failure(e)) }
                override fun onResponse(call: Call, response: Response) {
                    continuation.resumeWith(runCatching { response.use(block) })
                }
            })
        }

    private companion object {
        val redirectCodes = setOf(301, 302, 303, 307, 308)
        val secretHeaders = setOf("cookie", "authorization", "proxy-authorization")
        val transportHeaders = setOf("host", "connection", "content-length", "transfer-encoding", "upgrade", "proxy-authorization")
        val supportedMethods = setOf("GET", "HEAD", "POST", "PUT", "PATCH", "DELETE", "OPTIONS")
    }
}

internal fun Response.toLxHttpResponse(binary: Boolean): JSONObject {
    val bodyBytes = body?.byteStream()?.use { it.readLimited(131_072) } ?: ByteArray(0)
    val content = if (binary) {
        java.util.Base64.getEncoder().encodeToString(bodyBytes)
    } else {
        bodyBytes.toString(body?.contentType()?.charset(Charsets.UTF_8) ?: Charsets.UTF_8)
    }
    val headerData = JSONObject()
    headers.names().forEach { name -> headerData.put(name.lowercase(Locale.ROOT), header(name)) }
    return JSONObject().put("statusCode", code).put("statusMessage", message)
        .put("headers", headerData).put("content", content).put("binary", binary)
        .put("url", request.url.toString()).put("ok", isSuccessful)
}

internal fun InputStream.readLimited(limit: Int): ByteArray {
    val bytes = ByteArrayOutputStream()
    val buffer = ByteArray(8_192)
    while (true) {
        val count = read(buffer)
        if (count == -1) break
        if (bytes.size() + count > limit) throw IOException("Data exceeds the size limit")
        bytes.write(buffer, 0, count)
    }
    return bytes.toByteArray()
}

internal fun allowedAddress(host: String, address: InetAddress, permission: SourceNetworkPermission): Boolean {
    if (address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress || address.isMulticastAddress) {
        return false
    }
    if (address.isSiteLocalAddress || isIpv6UniqueLocal(address)) {
        val rule = permission.privateHttps
        return rule != null && rule.host == host && address.hostAddress?.let(rule.addresses::contains) == true
    }
    val bytes = address.address.map { it.toInt() and 255 }
    if (address is Inet4Address) {
        val (first, second, third) = bytes
        return first in 1..223 && first !in setOf(10, 127) &&
            !(first == 100 && second in 64..127) &&
            !(first == 169 && second == 254) &&
            !(first == 172 && second in 16..31) &&
            !(first == 192 && second == 168) &&
            !(first == 192 && second == 0 && third in setOf(0, 2)) &&
            !(first == 198 && second in setOf(18, 19)) &&
            !(first == 198 && second == 51 && third == 100) &&
            !(first == 203 && second == 0 && third == 113)
    }
    return address is Inet6Address && bytes[0] in 0x20..0x3f &&
        !(bytes[0] == 0x20 && bytes[1] == 2) &&
        !(bytes[0] == 0x20 && bytes[1] == 1 && bytes[2] == 0x0d && bytes[3] == 0xb8)
}

private fun isIpv6UniqueLocal(address: InetAddress): Boolean =
    address is Inet6Address && (address.address[0].toInt() and 0xfe) == 0xfc

private fun isAddressLiteral(host: String): Boolean =
    host.contains(':') || host.isNotEmpty() && host.all { it == '.' || it in '0'..'9' }
