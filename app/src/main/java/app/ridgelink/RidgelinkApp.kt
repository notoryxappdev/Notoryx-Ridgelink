package app.ridgelink

import android.app.Application
import app.ridgelink.core.debug.DebugLog
import app.ridgelink.data.RidgelinkDatabase
import app.ridgelink.field.FieldController
import app.ridgelink.firmware.FirmwareController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okhttp3.OkHttpClient
import org.maplibre.android.MapLibre
import org.maplibre.android.module.http.HttpRequestUtil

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
        MapLibre.getInstance(this)
        HttpRequestUtil.setOkHttpClient(
            OkHttpClient.Builder()
                .addInterceptor { chain ->
                    val request = chain.request().newBuilder()
                        .header("User-Agent", MAP_USER_AGENT)
                        .build()
                    chain.proceed(request)
                }
                .build(),
        )
        RadioLinkService.ensureChannels(this)
        database = RidgelinkDatabase.create(this)
        debugLog = DebugLog(filesDir.resolve("debug-log"))
        debugLog.event("Ridgelink started")
        radio = RadioController(this, database, appScope, debugLog)
        firmware = FirmwareController(this, radio, appScope)
        field = FieldController(this, database, radio, appScope)
        radio.onBinary = { from, payload -> field.onBinary(from, payload) }
    }

    companion object {
        const val MAP_USER_AGENT = "Ridgelink/0.5.3 (+https://github.com/notoryxappdev/Notoryx-Ridgelink)"
    }
}
