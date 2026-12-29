package app.ridgelink.core

import app.ridgelink.core.aprs.AprsCodec
import app.ridgelink.core.aprs.AprsLicense
import app.ridgelink.core.model.GeoPoint
import app.ridgelink.core.model.MeshNode
import app.ridgelink.core.model.RadioProtocol
import app.ridgelink.core.voice.ImaAdpcm
import app.ridgelink.core.voice.VoiceAssembler
import app.ridgelink.core.voice.VoiceFraming
import app.ridgelink.core.wardrive.WardriveSampler
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class Phase4CoreTest {
    @Test
    fun adpcmRoundTripKeepsWaveShape() {
        val pcm = ShortArray(64) { i -> ((i - 32) * 400).toShort() }
        val decoded = ImaAdpcm.decode(ImaAdpcm.encode(pcm))
        assertTrue(decoded.size >= pcm.size - 2)
        val err = pcm.indices.minOf { i -> abs(pcm[i] - decoded[i.coerceAtMost(decoded.lastIndex)].toInt()) }
        assertTrue(err < 4000)
    }

    @Test
    fun voiceFragmentsReassemble() {
        val payload = ByteArray(400) { it.toByte() }
        val frames = VoiceFraming.split(7, payload)
        assertTrue(frames.size >= 3)
        val assembler = VoiceAssembler()
        var joined: ByteArray? = null
        frames.forEach { frame ->
            joined = assembler.offer(VoiceFraming.parse(frame)!!)
        }
        assertNotNull(joined)
        assertEquals(payload.toList(), joined!!.toList())
    }

    @Test
    fun aprsPositionAndMessageRoundTrip() {
        val packet = AprsCodec.encodePosition("W7TH", GeoPoint(44.9537, -93.0900), "ridge")
        val parsed = AprsCodec.parseTnc2(packet.tnc2)
        assertNotNull(parsed)
        val position = AprsCodec.parsePosition(parsed!!)
        assertNotNull(position)
        assertEquals("W7TH", position!!.callsign)
        assertTrue(abs(position.point.latitude - 44.9537) < 0.01)
        val message = AprsCodec.encodeMessage("W7TH", "OVER", "copy")
        val parsedMsg = AprsCodec.parseMessage(AprsCodec.parseTnc2(message.tnc2)!!)
        assertEquals("OVER", parsedMsg?.to)
        assertEquals("copy", parsedMsg?.text)
    }

    @Test
    fun aprsTransmitRequiresLicenseAndCallsign() {
        assertFalse(AprsLicense().canTransmit)
        assertFalse(AprsLicense("W7TH", confirmedLicensed = false).canTransmit)
        assertTrue(AprsLicense("W7TH", confirmedLicensed = true).canTransmit)
        assertFalse(AprsLicense("not a call", confirmedLicensed = true).canTransmit)
    }

    @Test
    fun wardriveSnapshotAndCsvIncludeHeardNodes() {
        val nodes = listOf(
            MeshNode(1, "!1", "Local", "LOC", 1, null, null, 90, null, 0, GeoPoint(1.0, 2.0), isLocal = true),
            MeshNode(2, "!2", "Relay", "RLY", 1, 6.5f, -90, 70, null, 1, null, protocol = RadioProtocol.MESHTASTIC),
        )
        val points = WardriveSampler.snapshot("s1", GeoPoint(44.95, -93.09), nodes, 10) { "p-${it.nodeNum}" }
        assertEquals(1, points.size)
        assertEquals("Relay", points.single().nodeName)
        val csv = WardriveSampler.coverageCsv(points)
        assertTrue(csv.contains("Relay"))
        assertTrue(csv.startsWith("timestamp,lat,lon"))
    }
}
