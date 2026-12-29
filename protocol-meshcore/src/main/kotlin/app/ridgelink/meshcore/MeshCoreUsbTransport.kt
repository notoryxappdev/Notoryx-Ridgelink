package app.ridgelink.meshcore

import app.ridgelink.core.transport.BytePipe
import app.ridgelink.core.transport.RadioTransport
import app.ridgelink.core.transport.TransportKind
import app.ridgelink.core.transport.TransportState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow

/**
 * MeshCore USB/serial framing: host writes `<` + LE length + payload,
 * node writes `>` + LE length + payload. BLE carries raw companion frames.
 */
class MeshCoreUsbTransport(
    private val pipe: BytePipe,
    private val scope: CoroutineScope,
    override val kind: TransportKind = TransportKind.USB,
) : RadioTransport {
    private val _state = MutableStateFlow(TransportState.IDLE)
    override val state: StateFlow<TransportState> = _state.asStateFlow()
    private val incomingChannel = Channel<ByteArray>(Channel.UNLIMITED)
    override val incoming: Flow<ByteArray> = incomingChannel.receiveAsFlow()
    private val decoder = MeshCoreUsbFramer.Decoder(MeshCoreUsbFramer.NODE_TO_HOST)
    private var reader: Job? = null

    override suspend fun connect() {
        _state.value = TransportState.CONNECTING
        pipe.open()
        reader = pipe.startReader(
            onBytes = { chunk ->
                decoder.offer(chunk).forEach { incomingChannel.trySend(it) }
            },
            onClosed = {
                if (_state.value == TransportState.CONNECTED) _state.value = TransportState.FAILED
            },
        )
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
        pipe.write(MeshCoreUsbFramer.encodeHost(payload))
    }
}
