package btm.m.auraplayer.sources

import android.app.Service
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.SharedMemory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

internal object LxIpc {
    const val RUN = 1
    const val REQUEST = 2
    const val RESPONSE = 3
    const val CANCEL_REQUEST = 4
    const val RESULT = 5
    const val SCRIPT = "script"
    const val METADATA = "metadata"
    const val PAYLOAD = "payload"
    const val ID = "id"
}

internal fun Messenger.sendFrame(type: Int, id: String = "", payload: String = "") {
    val value = payload.takeIf { it.toByteArray(Charsets.UTF_8).size <= MAX_RESULT_BYTES }
        ?: throw IOException("Source message is too large")
    send(Message.obtain(null, type).apply {
        data = Bundle().apply {
            putString(LxIpc.ID, id)
            putString(LxIpc.PAYLOAD, value)
        }
    })
}

class LxSandboxService : Service() {
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "OhMyMusic LX") }.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + worker)
    private val responses = ConcurrentHashMap<String, CompletableDeferred<String>>()
    private val inbox = Messenger(Handler(Looper.getMainLooper(), ::receive))
    private var started = false

    override fun onBind(intent: Intent): IBinder = inbox.binder

    private fun receive(message: Message): Boolean = when (message.what) {
        LxIpc.RUN -> {
            val peer = message.replyTo
            val memory = message.data.getParcelable(LxIpc.SCRIPT, SharedMemory::class.java)
            val metadata = message.data.getString(LxIpc.METADATA)
            val payload = message.data.getString(LxIpc.PAYLOAD)
            if (started || peer == null || memory == null || metadata == null) {
                memory?.close()
                peer?.reportFailure("Invalid sandbox request")
            } else {
                started = true
                scope.launch { evaluate(peer, memory, metadata, payload) }
            }
            true
        }
        LxIpc.RESPONSE -> {
            val id = message.data.getString(LxIpc.ID).orEmpty()
            val payload = message.data.getString(LxIpc.PAYLOAD).orEmpty()
            responses[id]?.complete(payload)
            true
        }
        else -> false
    }

    private suspend fun evaluate(peer: Messenger, memory: SharedMemory, metadata: String, payload: String?) {
        try {
            val script = memory.use {
                if (it.size !in 1..MAX_SOURCE_BYTES) throw IOException("Invalid source size")
                val data = it.mapReadOnly()
                try { ByteArray(data.remaining()).also(data::get).toString(Charsets.UTF_8) }
                finally { SharedMemory.unmap(data) }
            }
            val bootstrap = assets.open("lx/runtime.js").bufferedReader().use { it.readText() }
            val result = LxEngine(
                request = { request -> sendHttp(peer, request) },
                abort = { id ->
                    responses.remove(id)?.cancel()
                    runCatching { peer.sendFrame(LxIpc.CANCEL_REQUEST, id) }
                },
            ).use { engine ->
                val initialized = JSONObject(engine.initialize(bootstrap, script, JSONObject(metadata)))
                if (payload != null) initialized.put("url", engine.resolve(payload))
                initialized
            }
            peer.sendFrame(LxIpc.RESULT, payload = result.toString())
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            peer.reportFailure(sourceMessage(failure))
        }
    }

    private suspend fun sendHttp(peer: Messenger, raw: String): String {
        if (raw.length > MAX_RESULT_BYTES) throw IOException("Source request is too large")
        val id = JSONObject(raw).getString("id")
        require(id.length in 1..24)
        val response = CompletableDeferred<String>()
        if (responses.size >= 4 || responses.putIfAbsent(id, response) != null) throw IOException("Too many source requests")
        try {
            peer.sendFrame(LxIpc.REQUEST, id, raw)
            return withTimeout(11_000) { response.await() }
        } finally {
            responses.remove(id, response)
            if (!response.isCompleted || response.isCancelled) {
                runCatching { peer.sendFrame(LxIpc.CANCEL_REQUEST, id) }
            }
        }
    }

    private fun Messenger.reportFailure(error: String) {
        runCatching { sendFrame(LxIpc.RESULT, payload = JSONObject().put("error", error).toString()) }
    }

    override fun onDestroy() {
        scope.cancel()
        responses.values.forEach { it.cancel() }
        worker.close()
        super.onDestroy()
    }
}
