package app.ridgelink.core.debug

import app.ridgelink.core.model.RadioProtocol
import app.ridgelink.core.transport.RadioTransport
import app.ridgelink.core.transport.TransportKind
import app.ridgelink.core.transport.TransportState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.onEach

class LoggingRadioTransport(
    private val inner: RadioTransport,
    private val protocol: RadioProtocol,
    private val log: DebugLog,
) : RadioTransport {
    override val kind: TransportKind = inner.kind
    override val state: StateFlow<TransportState> = inner.state
    override val incoming: Flow<ByteArray> = inner.incoming.onEach { payload ->
        log.frame(protocol.name, "in", inner.kind.name, payload)
    }

    override suspend fun connect() {
        log.event("Connecting ${protocol.name} over ${inner.kind}")
        try {
            inner.connect()
            log.event("Connected ${protocol.name} over ${inner.kind}")
        } catch (error: Throwable) {
            log.event("Connect failed ${protocol.name}: ${error.message ?: error::class.java.simpleName}")
            throw error
        }
    }

    override suspend fun disconnect() {
        log.event("Disconnecting ${protocol.name} over ${inner.kind}")
        inner.disconnect()
        log.event("Disconnected ${protocol.name}")
    }

    override suspend fun write(payload: ByteArray) {
        log.frame(protocol.name, "out", inner.kind.name, payload)
        inner.write(payload)
    }
}
