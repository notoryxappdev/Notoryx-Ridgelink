package app.ridgelink.core

import app.ridgelink.core.model.ConversationId
import app.ridgelink.core.model.nodeIdHex
import kotlin.test.Test
import kotlin.test.assertEquals

class ModelsTest {
    @Test
    fun nodeIdHexIsEightLowercaseDigits() {
        assertEquals("!a1b2c3d4", nodeIdHex(0xA1B2C3D4))
        assertEquals("!0000002a", nodeIdHex(42))
    }

    @Test
    fun conversationKeysAreStable() {
        assertEquals("ch:0", ConversationId.channel(0).key)
        assertEquals("dm:42", ConversationId.direct(42).key)
        assertEquals("mc:ch:1", ConversationId.meshCoreChannel(1).key)
        assertEquals("mc:dm:42", ConversationId.meshCoreDirect(42).key)
    }
}
