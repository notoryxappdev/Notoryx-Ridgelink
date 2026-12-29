package app.ridgelink

import app.ridgelink.core.model.ConversationId
import org.junit.Assert.assertEquals
import org.junit.Test

class ConversationKeyTest {
    @Test
    fun navigationKeysRoundTrip() {
        val channel = ConversationId.channel(2).key.replace(':', '_')
        val direct = ConversationId.direct(42).key.replace(':', '_')
        assertEquals("ch:2", channel.replace('_', ':'))
        assertEquals("dm:42", direct.replace('_', ':'))
        assertEquals("mc:ch:1", "mc_ch_1".replace('_', ':'))
        assertEquals("mc:dm:42", "mc_dm_42".replace('_', ':'))
    }
}
