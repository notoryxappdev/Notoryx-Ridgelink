package app.ridgelink.core.transport

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

enum class TransportKind {
    BLE,
    USB,
    TCP,
    SAMPLE,
}

enum class TransportState {
    IDLE,
    CONNECTING,
    CONNECTED,
    DISCONNECTING,
    FAILED,
}

/**
 * Byte pipe to a radio. Upper layers send and receive whole PhoneAPI
 * protobufs; framing is the transport's job (none on BLE, 0x94/0xC3 on streams).
 */
interface RadioTransport {
    val kind: TransportKind
    val state: StateFlow<TransportState>
    val incoming: Flow<ByteArray>

    suspend fun connect()
    suspend fun disconnect()
    suspend fun write(payload: ByteArray)
}

interface RadioScanner {
    suspend fun start()
    suspend fun stop()
}
