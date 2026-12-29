package app.ridgelink

import android.app.Application
import app.ridgelink.core.debug.DebugLog
import app.ridgelink.data.RidgelinkDatabase
import app.ridgelink.field.FieldController
import app.ridgelink.firmware.FirmwareController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.osmdroid.config.Configuration

class RidgelinkApp : Application() {
    lateinit var database: RidgelinkDatabase
        private set
    lateinit var radio: RadioController
        private set
    lateinit var firmware: FirmwareController
        private set
    lateinit var field: FieldController
        private set
    lateinit var debugLog: DebugLog
        private set
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onCreate() {
        super.onCreate()
        val osm = Configuration.getInstance()
        osm.userAgentValue = "Ridgelink/0.5.1 (+https://github.com/notoryxappdev/Notoryx-Ridgelink)"
        RadioLinkService.ensureChannels(this)
        osm.osmdroidBasePath = filesDir
        osm.osmdroidTileCache = cacheDir.resolve("osmdroid")
        // Honour tile cache headers; keep a local cache so repeat views do not refetch.
        osm.expirationExtendedDuration = 7L * 24 * 60 * 60 * 1000
        database = RidgelinkDatabase.create(this)
        debugLog = DebugLog(filesDir.resolve("debug-log"))
        debugLog.event("Ridgelink started")
        radio = RadioController(this, database, appScope, debugLog)
        firmware = FirmwareController(this, radio, appScope)
        field = FieldController(this, database, radio, appScope)
        radio.onBinary = { from, payload -> field.onBinary(from, payload) }
    }
}
