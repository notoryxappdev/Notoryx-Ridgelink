package app.ridgelink.core.firmware

enum class FirmwareFamily {
    ESP32,
    NRF52,
    RP2040,
    OTHER,
}

enum class UpdateMethod {
    BLE_OTA,
    USB_ESPTOOL,
    UF2_GUIDANCE,
    UNSUPPORTED,
}

data class BoardTarget(
    val hardwareModel: String,
    val boardId: String,
    val platform: String,
    val family: FirmwareFamily,
    val bleOta: Boolean,
)

data class FirmwareRelease(
    val tag: String,
    val version: String,
    val manifestUrl: String?,
    val zipUrls: Map<String, String>,
)

data class FirmwareAsset(
    val boardId: String,
    val fileName: String,
    val kind: String,
)

object BoardCatalog {
    private val boards = listOf(
        BoardTarget("HELTEC_V3", "heltec-v3", "esp32s3", FirmwareFamily.ESP32, bleOta = true),
        BoardTarget("HELTEC_WSL_V3", "heltec-wsl-v3", "esp32s3", FirmwareFamily.ESP32, bleOta = true),
        BoardTarget("HELTEC_V2", "heltec-v2", "esp32", FirmwareFamily.ESP32, bleOta = true),
        BoardTarget("TBEAM", "tbeam", "esp32", FirmwareFamily.ESP32, bleOta = true),
        BoardTarget("TBEAM_V0P7", "tbeam", "esp32", FirmwareFamily.ESP32, bleOta = true),
        BoardTarget("LILYGO_TBEAM_S3_CORE", "tbeam-s3-core", "esp32s3", FirmwareFamily.ESP32, bleOta = true),
        BoardTarget("TBEAM_1_WATT", "t-beam-1w", "esp32s3", FirmwareFamily.ESP32, bleOta = true),
        BoardTarget("TDECK", "t-deck", "esp32s3", FirmwareFamily.ESP32, bleOta = true),
        BoardTarget("RAK4631", "rak4631", "nrf52840", FirmwareFamily.NRF52, bleOta = false),
        BoardTarget("RAK11200", "rak11200", "esp32", FirmwareFamily.ESP32, bleOta = true),
        BoardTarget("T_ECHO", "t-echo", "nrf52840", FirmwareFamily.NRF52, bleOta = false),
        BoardTarget("HELTEC_MESH_NODE_T114", "heltec-mesh-node-t114", "nrf52840", FirmwareFamily.NRF52, bleOta = false),
        BoardTarget("NANO_G2_ULTRA", "nano-g2-ultra", "nrf52840", FirmwareFamily.NRF52, bleOta = false),
        BoardTarget("RP2040_LORA", "rp2040-lora", "rp2040", FirmwareFamily.RP2040, bleOta = false),
        BoardTarget("RPI_PICO", "pico", "rp2040", FirmwareFamily.RP2040, bleOta = false),
        BoardTarget("STATION_G2", "station-g2", "esp32s3", FirmwareFamily.ESP32, bleOta = true),
    )

    fun detect(hardwareModel: String?, deviceName: String? = null): BoardTarget? {
        val model = hardwareModel?.uppercase().orEmpty()
        boards.firstOrNull { it.hardwareModel == model }?.let { return it }
        val haystack = listOfNotNull(hardwareModel, deviceName).joinToString(" ").lowercase()
        return boards.firstOrNull { haystack.contains(it.boardId) || haystack.contains(it.hardwareModel.lowercase()) }
    }

    fun method(board: BoardTarget, bleOtaAvailable: Boolean, usbAvailable: Boolean): UpdateMethod = when {
        board.bleOta && bleOtaAvailable -> UpdateMethod.BLE_OTA
        board.family == FirmwareFamily.ESP32 && usbAvailable -> UpdateMethod.USB_ESPTOOL
        board.family == FirmwareFamily.NRF52 || board.family == FirmwareFamily.RP2040 -> UpdateMethod.UF2_GUIDANCE
        board.family == FirmwareFamily.ESP32 -> UpdateMethod.USB_ESPTOOL
        else -> UpdateMethod.UNSUPPORTED
    }

    fun zipName(platform: String, version: String): String = "firmware-$platform-$version.zip"

    fun preferredAsset(
        boardId: String,
        names: List<String>,
        family: FirmwareFamily,
        method: UpdateMethod? = null,
    ): FirmwareAsset? {
        val matches = names.filter { it.contains(boardId, ignoreCase = true) }
        val exact = matches.filter { name ->
            val lower = name.lowercase()
            val id = boardId.lowercase()
            lower.contains("firmware-$id-") || lower.startsWith("$id-") || lower.contains("/$id-")
        }
        val pool = exact.ifEmpty { matches }
        val chosen = when {
            method == UpdateMethod.BLE_OTA ->
                pool.firstOrNull { it.endsWith(".bin") && !it.endsWith(".factory.bin") && !it.contains("bleota") }
            family == FirmwareFamily.ESP32 -> pool.firstOrNull { it.endsWith(".factory.bin") }
                ?: pool.firstOrNull { it.endsWith(".bin") && !it.contains("ota") && !it.contains("bleota") }
            family == FirmwareFamily.NRF52 || family == FirmwareFamily.RP2040 -> pool.firstOrNull { it.endsWith(".uf2") }
            else -> null
        } ?: return null
        val kind = when {
            chosen.endsWith(".uf2") -> "uf2"
            chosen.endsWith(".factory.bin") -> "factory"
            else -> "app"
        }
        return FirmwareAsset(boardId, chosen, kind)
    }
}

object FirmwareManifestParser {
    fun parseRelease(json: String): FirmwareRelease {
        val tag = stringField(json, "tag_name") ?: error("Release is missing tag_name")
        val version = tag.removePrefix("v")
        val assets = ASSET.findAll(json).map { it.groupValues[1] to it.groupValues[2] }.toList()
        val manifest = assets.firstOrNull { it.first.startsWith("firmware-") && it.first.endsWith(".json") }?.second
        val zips = assets.filter { it.first.startsWith("firmware-") && it.first.endsWith(".zip") && !it.first.startsWith("firmware-debug") }
            .associate { asset ->
                val platform = asset.first.removePrefix("firmware-").removeSuffix("-$version.zip")
                platform to asset.second
            }
        return FirmwareRelease(tag, version, manifest, zips)
    }

    fun parseTargets(json: String): List<Pair<String, String>> =
        TARGET.findAll(json).map { it.groupValues[1] to it.groupValues[2] }.toList()

    private fun stringField(json: String, name: String): String? =
        Regex("\"$name\"\\s*:\\s*\"([^\"]+)\"").find(json)?.groupValues?.get(1)

    private val ASSET = Regex("\"name\"\\s*:\\s*\"([^\"]+)\"[\\s\\S]*?\"browser_download_url\"\\s*:\\s*\"([^\"]+)\"")
    private val TARGET = Regex("\"board\"\\s*:\\s*\"([^\"]+)\"\\s*,\\s*\"platform\"\\s*:\\s*\"([^\"]+)\"")
}
