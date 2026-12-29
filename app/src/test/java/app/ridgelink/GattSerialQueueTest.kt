package app.ridgelink

import app.ridgelink.ble.GattSerialQueue
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class GattSerialQueueTest {
    @Test
    fun secondOperationWaitsUntilTheFirstCallbackFinishes() = runBlocking {
        val queue = GattSerialQueue()
        val order = mutableListOf<String>()
        val first = async {
            queue.run {
                order += "descriptor-start"
                delay(40)
                order += "descriptor-callback"
            }
        }
        val second = async {
            queue.run {
                order += "read-start"
                order += "read-callback"
            }
        }
        first.await()
        second.await()
        assertEquals(
            listOf("descriptor-start", "descriptor-callback", "read-start", "read-callback"),
            order,
        )
    }
}
