package app.ridgelink.desktop

import java.awt.image.BufferedImage
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import javax.imageio.ImageIO
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.tan

data class TileId(val z: Int, val x: Int, val y: Int)

object OsmTiles {
    const val ATTRIBUTION = "© OpenStreetMap contributors"
    const val COPYRIGHT_URL = "https://www.openstreetmap.org/copyright"
    private const val TILE = 256

    fun tileUrl(tile: TileId): String = "https://tile.openstreetmap.org/${tile.z}/${tile.x}/${tile.y}.png"

    fun lonToTileX(lon: Double, zoom: Int): Double = (lon + 180.0) / 360.0 * (1 shl zoom)

    fun latToTileY(lat: Double, zoom: Int): Double {
        val rad = Math.toRadians(lat.coerceIn(-85.0511, 85.0511))
        return (1.0 - ln(tan(rad) + 1.0 / cos(rad)) / PI) / 2.0 * (1 shl zoom)
    }

    fun load(tile: TileId, cacheDir: File = File(System.getProperty("user.home"), ".ridgelink/tiles")): BufferedImage? {
        cacheDir.mkdirs()
        val file = File(cacheDir, "${tile.z}_${tile.x}_${tile.y}.png")
        if (file.exists() && file.length() > 0) {
            return runCatching { ImageIO.read(file) }.getOrNull()
        }
        val connection = (URL(tileUrl(tile)).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8_000
            readTimeout = 8_000
            setRequestProperty("User-Agent", DESKTOP_USER_AGENT)
            instanceFollowRedirects = true
        }
        return runCatching {
            connection.inputStream.use { input ->
                val bytes = input.readBytes()
                file.writeBytes(bytes)
                ImageIO.read(file)
            }
        }.getOrNull()
    }

    fun project(lat: Double, lon: Double, zoom: Int, originX: Double, originY: Double): Pair<Int, Int> {
        val x = ((lonToTileX(lon, zoom) - originX) * TILE).toInt()
        val y = ((latToTileY(lat, zoom) - originY) * TILE).toInt()
        return x to y
    }
}
