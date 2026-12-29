package app.ridgelink.core

import app.ridgelink.core.firmware.BleOtaProtocol
import app.ridgelink.core.firmware.BoardCatalog
import app.ridgelink.core.firmware.EspFlashProtocol
import app.ridgelink.core.firmware.EspSlip
import app.ridgelink.core.firmware.FirmwareFamily
import app.ridgelink.core.firmware.FirmwareManifestParser
import app.ridgelink.core.firmware.UpdateMethod
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class FirmwareCatalogTest {
    @Test
    fun detectsHeltecV3AndChoosesBleOtaWhenAvailable() {
        val board = BoardCatalog.detect("HELTEC_V3")
        assertNotNull(board)
        assertEquals("heltec-v3", board.boardId)
        assertEquals(UpdateMethod.BLE_OTA, BoardCatalog.method(board, bleOtaAvailable = true, usbAvailable = true))
        assertEquals(UpdateMethod.USB_ESPTOOL, BoardCatalog.method(board, bleOtaAvailable = false, usbAvailable = true))
        val ota = BoardCatalog.preferredAsset(
            "heltec-v3",
            listOf("firmware-heltec-v3-2.7.26.factory.bin", "firmware-heltec-v3-2.7.26.bin"),
            board.family,
            UpdateMethod.BLE_OTA,
        )
        assertEquals("firmware-heltec-v3-2.7.26.bin", ota?.fileName)
    }

    @Test
    fun nrf52UsesUf2Guidance() {
        val board = BoardCatalog.detect("RAK4631")
        assertNotNull(board)
        assertEquals(FirmwareFamily.NRF52, board.family)
        assertEquals(UpdateMethod.UF2_GUIDANCE, BoardCatalog.method(board, bleOtaAvailable = false, usbAvailable = true))
        val asset = BoardCatalog.preferredAsset(
            "rak4631",
            listOf("firmware-rak4631-2.7.26.uf2", "firmware-rak4631-2.7.26.hex"),
            board.family,
        )
        assertEquals("firmware-rak4631-2.7.26.uf2", asset?.fileName)
        val exact = BoardCatalog.preferredAsset(
            "rak4631",
            listOf(
                "firmware-rak4631_eink-2.7.26.uf2",
                "firmware-rak4631-2.7.26.uf2",
                "firmware-rak4631_eth_gw-2.7.26.uf2",
            ),
            board.family,
        )
        assertEquals("firmware-rak4631-2.7.26.uf2", exact?.fileName)
    }

    @Test
    fun parsesOfficialReleaseAssetNames() {
        val json = """
            {"tag_name":"v2.7.26.54e0d8d","assets":[
              {"name":"firmware-2.7.26.54e0d8d.json","browser_download_url":"https://example/firmware.json"},
              {"name":"firmware-esp32s3-2.7.26.54e0d8d.zip","browser_download_url":"https://example/esp32s3.zip"}
            ]}
        """.trimIndent()
        val release = FirmwareManifestParser.parseRelease(json)
        assertEquals("2.7.26.54e0d8d", release.version)
        assertEquals("https://example/esp32s3.zip", release.zipUrls["esp32s3"])
        val targets = FirmwareManifestParser.parseTargets("""{"targets":[{"board":"heltec-v3","platform":"esp32s3"}]}""")
        assertEquals("heltec-v3" to "esp32s3", targets.single())
    }

    @Test
    fun slipAndFlashPacketsRoundTrip() {
        val sync = EspFlashProtocol.sync()
        val decoded = EspSlip.Decoder().offer(sync)
        assertEquals(1, decoded.size)
        assertEquals(EspFlashProtocol.SYNC, decoded[0][1].toInt() and 0xFF)
        val escaped = EspSlip.encode(byteArrayOf(0xC0.toByte(), 0xDB.toByte(), 0x11))
        assertContentEquals(byteArrayOf(0xC0.toByte(), 0xDB.toByte(), 0xDC.toByte(), 0xDB.toByte(), 0xDD.toByte(), 0x11, 0xC0.toByte()), escaped)
        val begin = EspSlip.Decoder().offer(EspFlashProtocol.flashBegin(1024)).single()
        assertEquals(EspFlashProtocol.FLASH_BEGIN, begin[1].toInt() and 0xFF)
        assertTrue(BleOtaProtocol.startCommand(12, "ab").decodeToString().startsWith("OTA 12 ab"))
    }
}
