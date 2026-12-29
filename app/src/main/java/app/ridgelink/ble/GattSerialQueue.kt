package app.ridgelink.ble

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Runs one GATT operation at a time. The caller starts the operation and waits
 * for its callback before [run] returns, so the next command cannot overlap.
 */
class GattSerialQueue {
    private val mutex = Mutex()

    suspend fun <T> run(block: suspend () -> T): T = mutex.withLock { block() }
}
