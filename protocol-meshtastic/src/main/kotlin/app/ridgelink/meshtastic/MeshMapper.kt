package app.ridgelink.meshtastic

import app.ridgelink.core.model.ChannelRole
import app.ridgelink.core.model.GeoPoint
import app.ridgelink.core.model.MeshChannel
import app.ridgelink.core.model.MeshNode
import app.ridgelink.core.model.nodeIdHex
import app.ridgelink.core.model.nodeKindFromMeshtasticRole
import org.meshtastic.proto.ChannelProtos
import org.meshtastic.proto.ConfigProtos
import org.meshtastic.proto.MeshProtos

object MeshMapper {
    fun nodeFromInfo(info: MeshProtos.NodeInfo, localNodeNum: Long?): MeshNode {
        val user = if (info.hasUser()) info.user else null
        val position = if (info.hasPosition()) positionOf(info.position) else null
        val metrics = if (info.hasDeviceMetrics()) info.deviceMetrics else null
        val battery = metrics?.takeIf { it.hasBatteryLevel() }?.batteryLevel
        val voltage = metrics?.takeIf { it.hasVoltage() }?.voltage
        val hops = if (info.hasHopsAway()) info.hopsAway else null
        val lastHeard = info.lastHeard.takeIf { it != 0 }?.toLong()?.and(0xFFFF_FFFFL)
        return MeshNode(
            nodeNum = info.num.toLong() and 0xFFFF_FFFFL,
            userId = visibleText(user?.id).ifBlank { nodeIdHex(info.num.toLong() and 0xFFFF_FFFFL) },
            longName = visibleText(user?.longName),
            shortName = visibleText(user?.shortName),
            lastHeardEpochSec = lastHeard,
            snr = info.snr.takeIf { it != 0f },
            rssi = null,
            batteryPercent = battery,
            voltage = voltage,
            hopsAway = hops,
            position = position,
            viaMqtt = info.viaMqtt,
            isFavorite = info.isFavorite,
            isLocal = localNodeNum != null && (info.num.toLong() and 0xFFFF_FFFFL) == localNodeNum,
            hardwareModel = user?.hwModel?.name,
            kind = nodeKindFromMeshtasticRole(user?.role?.name),
        )
    }

    fun positionOf(position: MeshProtos.Position): GeoPoint? {
        if (!position.hasLatitudeI() || !position.hasLongitudeI()) return null
        val lat = position.latitudeI / 1e7
        val lon = position.longitudeI / 1e7
        if (lat == 0.0 && lon == 0.0) return null
        return GeoPoint(
            latitude = lat,
            longitude = lon,
            altitudeMeters = position.altitude.takeIf { it != 0 },
        )
    }

    fun channelOf(channel: ChannelProtos.Channel): MeshChannel {
        val settings = if (channel.hasSettings()) channel.settings else null
        return MeshChannel(
            index = channel.index,
            name = visibleText(settings?.name),
            role = when (channel.role) {
                ChannelProtos.Channel.Role.PRIMARY -> ChannelRole.PRIMARY
                ChannelProtos.Channel.Role.SECONDARY -> ChannelRole.SECONDARY
                else -> ChannelRole.DISABLED
            },
            psk = settings?.psk?.toByteArray() ?: ByteArray(0),
            uplinkEnabled = settings?.uplinkEnabled ?: false,
            downlinkEnabled = settings?.downlinkEnabled ?: false,
        )
    }

    fun regionName(code: ConfigProtos.Config.LoRaConfig.RegionCode): String = code.name

    fun presetName(preset: ConfigProtos.Config.LoRaConfig.ModemPreset): String = preset.name

    fun parseRegion(name: String): ConfigProtos.Config.LoRaConfig.RegionCode =
        ConfigProtos.Config.LoRaConfig.RegionCode.entries.firstOrNull { it.name == name }
            ?: ConfigProtos.Config.LoRaConfig.RegionCode.UNSET

    fun parsePreset(name: String): ConfigProtos.Config.LoRaConfig.ModemPreset =
        ConfigProtos.Config.LoRaConfig.ModemPreset.entries.firstOrNull { it.name == name }
            ?: ConfigProtos.Config.LoRaConfig.ModemPreset.LONG_FAST

    fun unsigned(value: Int): Long = value.toLong() and 0xFFFF_FFFFL

    /** Meshtastic® protobuf strings are length-delimited, but still stop at a NUL if one is present. */
    fun visibleText(value: String?): String = value.orEmpty().substringBefore('\u0000').trim()
}
