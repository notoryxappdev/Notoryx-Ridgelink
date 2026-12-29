package app.ridgelink.core.aprs

import app.ridgelink.core.model.GeoPoint
import kotlin.math.abs

data class AprsPacket(
    val source: String,
    val destination: String = "APRS",
    val path: String = "TCPIP*",
    val payload: String,
) {
    val tnc2: String get() = "$source>$destination,$path:$payload"
}

data class AprsPosition(
    val callsign: String,
    val point: GeoPoint,
    val comment: String,
    val raw: String,
)

data class AprsMessage(
    val from: String,
    val to: String,
    val text: String,
    val raw: String,
)

object AprsCodec {
    private val POSITION = Regex("""([=@/!])(\d{2})(\d{2}\.\d{2})([NS])([\\/])(\d{3})(\d{2}\.\d{2})([EW])(.)(.*)?""")
    private val MESSAGE = Regex(""":([A-Z0-9\- ]{9}):(.*?)(?:\{([A-Z0-9]+))?$""")

    fun parseTnc2(line: String): AprsPacket? {
        val trimmed = line.trim()
        val gt = trimmed.indexOf('>')
        val colon = trimmed.indexOf(':')
        if (gt <= 0 || colon <= gt) return null
        val source = trimmed.substring(0, gt)
        val destPath = trimmed.substring(gt + 1, colon)
        val dest = destPath.substringBefore(',')
        val path = destPath.substringAfter(',', "TCPIP*")
        return AprsPacket(source, dest, path, trimmed.substring(colon + 1))
    }

    fun parsePosition(packet: AprsPacket): AprsPosition? {
        val match = POSITION.find(packet.payload) ?: return null
        val lat = dms(match.groupValues[2].toInt(), match.groupValues[3].toDouble(), match.groupValues[4] == "S")
        val lon = dms(match.groupValues[6].toInt(), match.groupValues[7].toDouble(), match.groupValues[8] == "W")
        return AprsPosition(packet.source, GeoPoint(lat, lon), match.groupValues[10].orEmpty(), packet.tnc2)
    }

    fun parseMessage(packet: AprsPacket): AprsMessage? {
        val match = MESSAGE.matchEntire(packet.payload) ?: return null
        return AprsMessage(packet.source, match.groupValues[1].trim(), match.groupValues[2], packet.tnc2)
    }

    fun encodePosition(callsign: String, point: GeoPoint, comment: String = "Ridgelink"): AprsPacket {
        val payload = "=${formatLat(point.latitude)}/${formatLon(point.longitude)}-$comment"
        return AprsPacket(normalizeCall(callsign), payload = payload)
    }

    fun encodeMessage(from: String, to: String, text: String): AprsPacket {
        val addressee = to.uppercase().padEnd(9, ' ').take(9)
        return AprsPacket(normalizeCall(from), payload = ":$addressee:$text")
    }

    fun looksLikeAprs(text: String): Boolean {
        val packet = parseTnc2(text) ?: return text.startsWith("=") || text.startsWith("!") || text.startsWith(":")
        return parsePosition(packet) != null || parseMessage(packet) != null
    }

    private fun dms(degrees: Int, minutes: Double, negative: Boolean): Double {
        val value = degrees + minutes / 60.0
        return if (negative) -value else value
    }

    private fun formatLat(lat: Double): String {
        val hemi = if (lat < 0) "S" else "N"
        val absLat = abs(lat)
        val deg = absLat.toInt()
        val min = (absLat - deg) * 60.0
        return "%02d%05.2f%s".format(deg, min, hemi)
    }

    private fun formatLon(lon: Double): String {
        val hemi = if (lon < 0) "W" else "E"
        val absLon = abs(lon)
        val deg = absLon.toInt()
        val min = (absLon - deg) * 60.0
        return "%03d%05.2f%s".format(deg, min, hemi)
    }

    fun normalizeCall(callsign: String): String = callsign.trim().uppercase()
}

data class AprsLicense(
    val callsign: String = "",
    val confirmedLicensed: Boolean = false,
) {
    val canTransmit: Boolean
        get() = confirmedLicensed && CALLSIGN.matches(callsign.trim().uppercase())

    companion object {
        val CALLSIGN = Regex("^[A-Z0-9]{1,3}[0-9][A-Z0-9]{1,3}(-[0-9]{1,2})?$")
        const val GATE_TEXT =
            "APRS transmit is limited to licensed amateur radio operators. Enter your callsign and confirm that you hold a valid amateur radio license before Ridgelink will send any APRS packet. Receive and map display do not require a license."
    }
}
