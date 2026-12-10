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
import com.dokar.quickjs.QuickJsInterruptedException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference

internal object LxIpc {
    const val RUN = 1
    const val REQUEST = 2
    const val RESPONSE = 3
    const val CANCEL_REQUEST = 4
    const val RESULT = 5
    const val RESOLVE = 6
    const val CANCEL_OPERATION = 7
    const val SCRIPT = "script"
    const val METADATA = "metadata"
    const val PAYLOAD = "payload"
    const val ID = "id"
    const val OPERATION = "operation"
    const val TIMED_OUT = "timedOut"
}

internal fun Messenger.sendFrame(type: Int, id: String = "", payload: String = "", operation: String = "") {
    val value = payload.takeIf { it.toByteArray(Charsets.UTF_8).size <= MAX_RESULT_BYTES }
        ?: throw IOException("Source message is too large")
    send(Message.obtain(null, type).apply {
        data = Bundle().apply {
            putString(LxIpc.ID, id)
            putString(LxIpc.PAYLOAD, value)
            putString(LxIpc.OPERATION, operation)
        }
    })
}

class LxSandboxService : Service() {
    private class Operation(val id: String, val peer: Messenger) {
        lateinit var job: Job
        val responses = ConcurrentHashMap<String, CompletableDeferred<String>>()
    }

    private val worker = Executors.newSingleThreadExecutor { Thread(it, "OhMyMusic LX") }.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + worker)
    private val active = AtomicReference<Operation?>()
    private val inbox = Messenger(Handler(Looper.getMainLooper(), ::receive))
    @Volatile private var engine: LxEngine? = null
    @Volatile private var owner: Messenger? = null
    private var initialized: String? = null

    override fun onBind(intent: Intent): IBinder = inbox.binder

    private fun receive(message: Message): Boolean {
        val id = message.data.getString(LxIpc.OPERATION).orEmpty()
        val payload = message.data.getString(LxIpc.PAYLOAD)?.takeIf { it.isNotEmpty() }
        return when (message.what) {
            LxIpc.RUN, LxIpc.RESOLVE -> {
                val memory = message.data.getParcelable(LxIpc.SCRIPT, SharedMemory::class.java)
                val metadata = message.data.getString(LxIpc.METADATA)
                val peer = if (message.what == LxIpc.RUN) message.replyTo else owner
                if (peer == null || id.isBlank() || id.length > 24 || active.get() != null) {
                    memory?.close()
                    peer?.reportFailure(id, "Invalid sandbox request")
                } else {
                    val call = Operation(id, peer)
                    call.job = scope.launch(start = CoroutineStart.LAZY) { evaluate(call, memory, metadata, payload) }
                    active.set(call)
                    call.job.start()
                }
                true
            }
            LxIpc.RESPONSE -> {
                if (payload != null) active.get()?.takeIf { it.id == id }
                    ?.responses?.get(message.data.getString(LxIpc.ID).orEmpty())?.complete(payload)
                true
            }
            LxIpc.CANCEL_OPERATION -> {
                active.get()?.takeIf { it.id == id }?.let {
                    it.job.cancel()
                    engine?.interrupt()
                    it.responses.values.forEach { waiter -> waiter.cancel() }
                }
                true
            }
            else -> false
        }
    }

    private suspend fun evaluate(call: Operation, memory: SharedMemory?, metadata: String?, payload: String?) {
        var retire = false
        var result = JSONObject()
        try {
            if (memory != null) memory.use {
                check(engine == null && metadata != null) { "Invalid sandbox initialization" }
                if (it.size !in 1..MAX_SOURCE_BYTES) throw IOException("Invalid source size")
                val data = it.mapReadOnly()
                val script = try { ByteArray(data.remaining()).also(data::get).toString(Charsets.UTF_8) }
                finally { SharedMemory.unmap(data) }
                val bootstrap = assets.open("lx/runtime.js").bufferedReader().use { input -> input.readText() }
                val runtime = LxEngine(::sendHttp, ::cancelHttp)
                engine = runtime
                initialized = runtime.initialize(bootstrap, script, JSONObject(metadata))
                owner = call.peer
            }
            result = JSONObject(checkNotNull(initialized) { "Source sandbox is not initialized" })
            if (payload != null) result.put("url", checkNotNull(engine).resolve(payload))
        } catch (cancelled: CancellationException) {
            retire = true
            throw cancelled
        } catch (failure: Exception) {
            val interrupted = failure is QuickJsInterruptedException
            retire = initialized == null || interrupted
            result = JSONObject().put("error", sourceMessage(failure))
            if (interrupted) result.put(LxIpc.TIMED_OUT, true)
        } finally {
            if (!retire && engine != null) {
                try {
                    engine?.finishOperation()
                } catch (cancelled: CancellationException) {
                    closeEngine()
                    throw cancelled
                } catch (failure: Exception) {
                    retire = true
                    result = JSONObject().put("error", sourceMessage(failure))
                }
            }
            call.responses.keys.forEach(::cancelHttp)
            if (retire) closeEngine()
            active.compareAndSet(call, null)
        }
        result.put("initialized", initialized != null).put("retire", retire)
        call.peer.sendFrame(LxIpc.RESULT, payload = result.toString(), operation = call.id)
    }

    private suspend fun sendHttp(raw: String): String {
        val call = active.get() ?: throw IOException("Source request has ended")
        if (raw.length > MAX_RESULT_BYTES) throw IOException("Source request is too large")
        val id = JSONObject(raw).getString("id")
        require(id.length in 1..24)
        val response = CompletableDeferred<String>()
        if (call.responses.size >= 4 || call.responses.putIfAbsent(id, response) != null) throw IOException("Too many source requests")
        try {
            call.peer.sendFrame(LxIpc.REQUEST, id, raw, call.id)
            return withTimeout(LX_RESOLVE_TIMEOUT_MS + 1_000) { response.await() }
        } finally {
            call.responses.remove(id, response)
            if (!response.isCompleted || response.isCancelled) {
                runCatching { call.peer.sendFrame(LxIpc.CANCEL_REQUEST, id, operation = call.id) }
            }
        }
    }

    private fun cancelHttp(id: String) {
        val call = active.get() ?: return
        call.responses.remove(id)?.cancel()
        runCatching { call.peer.sendFrame(LxIpc.CANCEL_REQUEST, id, operation = call.id) }
    }

    private fun closeEngine() {
        engine?.close()
        engine = null
        initialized = null
        owner = null
    }

    private fun Messenger.reportFailure(operation: String, error: String) {
        runCatching {
            sendFrame(LxIpc.RESULT, payload = JSONObject().put("error", error).put("retire", true).toString(),
                operation = operation)
        }
    }

    override fun onDestroy() {
        active.get()?.let {
            it.job.cancel()
            it.responses.values.forEach { waiter -> waiter.cancel() }
        }
        engine?.interrupt()
        scope.launch { closeEngine() }.invokeOnCompletion {
            scope.cancel()
            worker.close()
        }
        super.onDestroy()
    }
}
