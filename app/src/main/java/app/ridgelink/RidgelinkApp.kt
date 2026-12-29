package app.ridgelink

import android.app.Application
import app.ridgelink.data.RidgelinkDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.osmdroid.config.Configuration

class RidgelinkApp : Application() {
    lateinit var database: RidgelinkDatabase
        private set
    lateinit var radio: RadioController
        private set
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onCreate() {
        super.onCreate()
        Configuration.getInstance().userAgentValue = packageName
        Configuration.getInstance().osmdroidBasePath = filesDir
        Configuration.getInstance().osmdroidTileCache = cacheDir.resolve("osmdroid")
        database = RidgelinkDatabase.create(this)
        radio = RadioController(this, database, appScope)
    }
}
