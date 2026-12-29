package app.ridgelink.core

import app.ridgelink.core.debug.DebugLog
import app.ridgelink.core.debug.DebugMeta
import java.nio.file.Files
import java.util.zip.ZipFile
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DebugLogTest {
    @Test
    fun exportRedactsFramesUnlessAskedAndNeverMarksUpload() {
        val dir = Files.createTempDirectory("ridgelink-debug").toFile()
        val log = DebugLog(dir, maxBytes = 8_000)
        log.event("Connecting MESHTASTIC over TCP")
        log.frame("MESHTASTIC", "out", "TCP", "hello mesh".toByteArray())
        val redacted = dir.resolve("redacted.zip")
        log.exportZip(
            target = redacted,
            meta = sampleMeta(),
            includeMessageText = false,
            redact = { _, _ -> "[redacted]".toByteArray() },
        )
        ZipFile(redacted).use { zip ->
            val meta = zip.getInputStream(zip.getEntry("meta.txt")).bufferedReader().readText()
            val frames = zip.getInputStream(zip.getEntry("frames.log")).bufferedReader().readText()
            assertTrue(meta.contains("appVersion=0.5.0"))
            assertTrue(meta.contains("uploaded=false"))
            assertTrue(meta.contains("includeMessageText=false"))
            assertTrue(frames.contains("[redacted]".toByteArray().joinToString("") { "%02x".format(it) }))
            assertFalse(frames.contains("hello mesh".toByteArray().joinToString("") { "%02x".format(it) }))
        }

        val plain = dir.resolve("plain.zip")
        log.exportZip(
            target = plain,
            meta = sampleMeta(),
            includeMessageText = true,
            redact = { _, payload -> payload },
        )
        ZipFile(plain).use { zip ->
            val frames = zip.getInputStream(zip.getEntry("frames.log")).bufferedReader().readText()
            assertTrue(frames.contains("hello mesh".toByteArray().joinToString("") { "%02x".format(it) }))
        }
    }

    @Test
    fun rollingLogDropsOldestLinesWhenOverLimit() {
        val dir = Files.createTempDirectory("ridgelink-roll").toFile()
        val log = DebugLog(dir, maxBytes = 200)
        repeat(40) { index -> log.event("event-$index-xxxxxxxxxxxxxxxxxxxx") }
        val text = log.eventText()
        assertTrue(text.contains("event-39"))
        assertFalse(text.contains("event-0-"))
    }

    private fun sampleMeta() = DebugMeta(
        appVersion = "0.5.0",
        osName = "Linux",
        osVersion = "test",
        deviceModel = "jvm",
        radioModel = "HELTEC_V3",
        radioFirmware = "2.6.11",
        radioLink = "TCP",
    )
}
