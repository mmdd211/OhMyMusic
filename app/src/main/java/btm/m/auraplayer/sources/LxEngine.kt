package btm.m.auraplayer.sources

import com.dokar.quickjs.QuickJs
import com.dokar.quickjs.binding.AsyncFunctionBinding
import com.dokar.quickjs.binding.FunctionBinding
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.interfaces.RSAPublicKey
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.DeflaterOutputStream
import java.util.zip.InflaterInputStream
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

private const val LX_INITIALIZE_TIMEOUT_MS = 10_000L

internal class LxEngine(
    private val request: suspend (String) -> String,
    private val abort: (String) -> Unit,
) : AutoCloseable {
    private val js = QuickJs.create(jobDispatcher = Dispatchers.IO)
    private val timers = ConcurrentHashMap<String, CompletableDeferred<Unit>>()
    private val tools = LxTools()

    init {
        js.memoryLimit = 32L * 1024 * 1024
        js.maxStackSize = 256L * 1024
        js.evaluationTimeoutMillis = LX_INITIALIZE_TIMEOUT_MS
        js.defineBinding("__ohmy_host_http", AsyncFunctionBinding { args -> request(args.single() as String) })
        js.defineBinding("__ohmy_host_abort", FunctionBinding { args ->
            abort(args.single() as String)
            false
        })
        js.defineBinding("__ohmy_host_delay", AsyncFunctionBinding { args ->
            val id = args[0] as String
            val duration = (args[1] as Number).toLong().coerceIn(0, 10_000)
            val timer = CompletableDeferred<Unit>()
            check(timers.size < 32) { "Source timer limit reached" }
            if (timers.putIfAbsent(id, timer) != null) error("Duplicate source timer")
            try { withTimeoutOrNull(duration) { timer.await() } }
            finally { timers.remove(id, timer) }
            true
        })
        js.defineBinding("__ohmy_host_cancel_timer", FunctionBinding { args ->
            timers[args.single() as String]?.complete(Unit) == true
        })
        js.defineBinding("__ohmy_host_crypto", FunctionBinding { args -> tools.run(args.single() as String) })
    }

    suspend fun initialize(bootstrap: String, script: String, metadata: JSONObject): String {
        val info = JSONObject(metadata.toString()).put("rawScript", script)
        js.evaluate<Any?>("globalThis.__ohmy_script_info = JSON.parse(" + JSONObject.quote(info.toString()) + "); void 0")
        js.evaluate<Any?>(bootstrap)
        js.evaluate<Any?>(script + "\n;void 0")
        return js.evaluate<String>("__ohmy_initialize()")
    }

    suspend fun resolve(payload: String): String {
        // QuickJS-KT 1.1.0 counts time suspended in host calls against this deadline.
        js.evaluationTimeoutMillis = LX_RESOLVE_TIMEOUT_MS
        return try {
            js.evaluate("await __ohmy_resolve(" + JSONObject.quote(payload) + ")")
        } finally {
            js.evaluationTimeoutMillis = LX_INITIALIZE_TIMEOUT_MS
        }
    }

    suspend fun finishOperation() {
        js.evaluate<Any?>("__ohmy_finish_operation(); void 0")
    }

    fun interrupt() = js.interruptEvaluation()

    override fun close() {
        timers.values.forEach { it.cancel() }
        js.close()
    }
}

private class LxTools {
    private val encoder = Base64.getEncoder()
    private val decoder = Base64.getDecoder()
    private val secureRandom = SecureRandom()
    private val aesMode = Regex("aes-(128|192|256)-(cbc|ecb)")
    private val sizeLimit = 131_072

    fun run(payload: String): String {
        require(payload.length <= MAX_RESULT_BYTES) { "Source utility input too large" }
        val args = JSONObject(payload)
        return when (args.getString("tool")) {
            "utf8Encode" -> encode(args.getString("input").toByteArray(Charsets.UTF_8))
            "utf8Decode" -> decode(args, "input").toString(Charsets.UTF_8)
            "md5" -> MessageDigest.getInstance("MD5").digest(args.getString("input").toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it.toInt() and 255) }
            "random" -> {
                val length = args.getInt("size")
                require(length in 0..65_536)
                encode(ByteArray(length).also(secureRandom::nextBytes))
            }
            "aes" -> encode(aes(args))
            "rsa" -> encode(rsa(args))
            "inflate" -> encode(InflaterInputStream(ByteArrayInputStream(decode(args, "input"))).use { it.readLimited(sizeLimit) })
            "deflate" -> {
                val result = ByteArrayOutputStream()
                DeflaterOutputStream(result).use { it.write(decode(args, "input")) }
                encode(result.toByteArray())
            }
            else -> error("Unknown source utility")
        }
    }

    private fun aes(args: JSONObject): ByteArray {
        val match = aesMode.matchEntire(args.getString("mode")) ?: error("Unsupported AES mode")
        val mode = match.groupValues[2].uppercase(java.util.Locale.ROOT)
        val keyBytes = decode(args, "key")
        require(keyBytes.size * 8 == match.groupValues[1].toInt())
        val key = SecretKeySpec(keyBytes, "AES")
        val padding = if (mode == "ECB" && keyBytes.size == 16) "NoPadding" else "PKCS5Padding"
        val cipher = Cipher.getInstance("AES/$mode/$padding")
        if (mode == "CBC") cipher.init(Cipher.ENCRYPT_MODE, key, IvParameterSpec(decode(args, "iv")))
        else cipher.init(Cipher.ENCRYPT_MODE, key)
        return cipher.doFinal(decode(args, "input"))
    }

    private fun rsa(args: JSONObject): ByteArray {
        val public = args.getString("key").replace("-----BEGIN PUBLIC KEY-----", "")
            .replace("-----END PUBLIC KEY-----", "").replace(Regex("\\s+"), "")
        require(public.length <= 4096)
        val key = KeyFactory.getInstance("RSA")
            .generatePublic(X509EncodedKeySpec(decoder.decode(public))) as RSAPublicKey
        val length = (key.modulus.bitLength() + 7) / 8
        require(length in 128..512)
        val input = decode(args, "input")
        require(input.size <= length)
        val padded = ByteArray(length)
        input.copyInto(padded, length - input.size)
        return Cipher.getInstance("RSA/ECB/NoPadding").run {
            init(Cipher.ENCRYPT_MODE, key)
            doFinal(padded)
        }
    }

    private fun encode(bytes: ByteArray): String {
        require(bytes.size <= sizeLimit) { "Source utility output too large" }
        return encoder.encodeToString(bytes)
    }

    private fun decode(args: JSONObject, field: String): ByteArray {
        val bytes = decoder.decode(args.getString(field))
        require(bytes.size <= sizeLimit) { "Source utility input too large" }
        return bytes
    }
}
