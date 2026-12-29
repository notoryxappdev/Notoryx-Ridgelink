package app.ridgelink.meshtastic

import app.ridgelink.core.model.ChannelRole
import app.ridgelink.core.model.MeshChannel
import org.meshtastic.proto.AppOnlyProtos
import org.meshtastic.proto.ChannelProtos
import org.meshtastic.proto.ConfigProtos
import java.util.Base64

/**
 * Public Meshtastic® channel share URLs: https://meshtastic.org/e/# plus a
 * URL-safe Base64 ChannelSet protobuf, padding stripped.
 */
object ChannelShare {
    fun encode(
        channels: List<MeshChannel>,
        lora: ConfigProtos.Config.LoRaConfig,
    ): String {
        val set = AppOnlyProtos.ChannelSet.newBuilder()
        channels
            .filter { it.role == ChannelRole.PRIMARY || it.role == ChannelRole.SECONDARY }
            .sortedBy { it.index }
            .forEach { channel ->
                set.addSettings(
                    ChannelProtos.ChannelSettings.newBuilder()
                        .setName(channel.name)
                        .setPsk(com.google.protobuf.ByteString.copyFrom(channel.psk))
                        .setUplinkEnabled(channel.uplinkEnabled)
                        .setDownlinkEnabled(channel.downlinkEnabled)
                        .build(),
                )
            }
        set.loraConfig = lora
        val encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(set.build().toByteArray())
        return "https://meshtastic.org/e/#$encoded"
    }

    fun decode(url: String): DecodedChannelSet {
        val fragment = url.substringAfter("/#", missingDelimiterValue = url.substringAfter("#", url))
            .substringBefore("&")
            .trim()
        require(fragment.isNotBlank()) { "Channel URL is missing the encoded settings" }
        val padded = fragment + "=".repeat((4 - fragment.length % 4) % 4)
        val bytes = Base64.getUrlDecoder().decode(padded)
        val set = AppOnlyProtos.ChannelSet.parseFrom(bytes)
        val channels = set.settingsList.mapIndexed { index, settings ->
            MeshChannel(
                index = index,
                name = settings.name,
                role = if (index == 0) ChannelRole.PRIMARY else ChannelRole.SECONDARY,
                psk = settings.psk.toByteArray(),
                uplinkEnabled = settings.uplinkEnabled,
                downlinkEnabled = settings.downlinkEnabled,
            )
        }
        return DecodedChannelSet(channels, set.loraConfig)
    }
}

data class DecodedChannelSet(
    val channels: List<MeshChannel>,
    val lora: ConfigProtos.Config.LoRaConfig,
)
