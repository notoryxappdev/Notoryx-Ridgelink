package app.ridgelink.core.transport

import app.ridgelink.core.protocol.StreamFramer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Raw byte pipe used by USB serial, TCP, and in-memory fakes.
 */
interface BytePipe {
    suspend fun open()
    suspend fun close()
    suspend fun write(bytes: ByteArray)
    fun startReader(onBytes: (ByteArray) -> Unit, onClosed: () -> Unit): Job
}

/**
 * Meshtastic stream transport: wake bytes plus 0x94 0xC3 framing.
 * USB serial and TCP both speak this framing; BLE does not.
 */
class StreamRadioTransport(
    private val pipe: BytePipe,
    override val kind: TransportKind,
    private val scope: CoroutineScope,
) : RadioTransport {
    private val _state = MutableStateFlow(TransportState.IDLE)
    override val state: StateFlow<TransportState> = _state.asStateFlow()
    private val incomingChannel = Channel<ByteArray>(Channel.UNLIMITED)
    override val incoming: Flow<ByteArray> = incomingChannel.receiveAsFlow()
    private val decoder = StreamFramer.Decoder()
    private var reader: Job? = null

    override suspend fun connect() {
        _state.value = TransportState.CONNECTING
        pipe.open()
        reader = pipe.startReader(
            onBytes = { chunk ->
                decoder.offer(chunk).frames.forEach { frame ->
                    incomingChannel.trySend(frame)
                }
            },
            onClosed = {
                if (_state.value == TransportState.CONNECTED) {
                    _state.value = TransportState.FAILED
                }
            },
        )
        pipe.write(StreamFramer.WAKE_BYTES)
        _state.value = TransportState.CONNECTED
    }

    override suspend fun disconnect() {
        _state.value = TransportState.DISCONNECTING
        reader?.cancel()
        pipe.close()
        _state.value = TransportState.IDLE
        incomingChannel.close()
    }

    override suspend fun write(payload: ByteArray) {
        pipe.write(StreamFramer.encode(payload))
    }
}

class TcpBytePipe(
    private val host: String,
    private val port: Int = 4403,
    private val scope: CoroutineScope,
    private val connectTimeoutMs: Int = 8_000,
) : BytePipe {
    private var socket: Socket? = null
    private var input: InputStream? = null
    private var output: OutputStream? = null

    override suspend fun open() {
        val next = Socket()
        next.connect(InetSocketAddress(host, port), connectTimeoutMs)
        next.tcpNoDelay = true
        socket = next
        input = next.getInputStream()
        output = next.getOutputStream()
    }

    override suspend fun close() {
        runCatching { socket?.close() }
        socket = null
        input = null
        output = null
    }

    override suspend fun write(bytes: ByteArray) {
        val out = output ?: error("TCP socket is closed")
        out.write(bytes)
        out.flush()
    }

    override fun startReader(onBytes: (ByteArray) -> Unit, onClosed: () -> Unit): Job =
        scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val stream = input ?: return@launch
            val buf = ByteArray(512)
            try {
                while (true) {
                    val n = stream.read(buf)
                    if (n < 0) break
                    if (n > 0) onBytes(buf.copyOf(n))
                }
            } catch (_: Exception) {
            } finally {
                onClosed()
            }
        }
}

/**
 * In-memory duplex pipe for USB/TCP tests. Bytes written on one side
 * appear on the other side's reader.
 */
class MemoryPipePair(private val scope: CoroutineScope) {
    private val aToB = Channel<ByteArray>(Channel.UNLIMITED)
    private val bToA = Channel<ByteArray>(Channel.UNLIMITED)

    val sideA: BytePipe = MemoryPipe(scope, outgoing = aToB, incoming = bToA)
    val sideB: BytePipe = MemoryPipe(scope, outgoing = bToA, incoming = aToB)
}

private class MemoryPipe(
    private val scope: CoroutineScope,
    private val outgoing: Channel<ByteArray>,
    private val incoming: Channel<ByteArray>,
) : BytePipe {
    @Volatile private var open = false
    private var reader: Job? = null

    override suspend fun open() {
        open = true
    }

    override suspend fun close() {
        open = false
        reader?.cancel()
        reader = null
    }

    override suspend fun write(bytes: ByteArray) {
        check(open) { "pipe is closed" }
        outgoing.send(bytes)
    }

    override fun startReader(onBytes: (ByteArray) -> Unit, onClosed: () -> Unit): Job {
        val job = scope.launch {
            try {
                for (chunk in incoming) {
                    if (!open) break
                    onBytes(chunk)
                }
            } finally {
                onClosed()
            }
        }
        reader = job
        return job
    }
}
