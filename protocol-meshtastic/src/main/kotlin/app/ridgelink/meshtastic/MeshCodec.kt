package app.ridgelink.meshtastic

import com.google.protobuf.ByteString
import org.meshtastic.proto.AdminProtos
import org.meshtastic.proto.ChannelProtos
import org.meshtastic.proto.ConfigProtos
import org.meshtastic.proto.MeshProtos
import org.meshtastic.proto.Portnums
import org.meshtastic.proto.TelemetryProtos

/**
 * Encode and decode Meshtastic® PhoneAPI envelopes and common payloads.
 * Uses the public meshtastic/protobufs definitions.
 */
object MeshCodec {
    const val CONFIG_NONCE: Int = 69420
    const val NODE_INFO_NONCE: Int = 69421
    const val BROADCAST: Int = 0xFFFFFFFF.toInt()

    fun encodeToRadio(message: MeshProtos.ToRadio): ByteArray = message.toByteArray()

    fun decodeToRadio(bytes: ByteArray): MeshProtos.ToRadio = MeshProtos.ToRadio.parseFrom(bytes)

    fun encodeFromRadio(message: MeshProtos.FromRadio): ByteArray = message.toByteArray()

    fun decodeFromRadio(bytes: ByteArray): MeshProtos.FromRadio = MeshProtos.FromRadio.parseFrom(bytes)

    fun wantConfig(nonce: Int): MeshProtos.ToRadio =
        MeshProtos.ToRadio.newBuilder().setWantConfigId(nonce).build()

    fun heartbeat(nonce: Int = 1): MeshProtos.ToRadio =
        MeshProtos.ToRadio.newBuilder()
            .setHeartbeat(MeshProtos.Heartbeat.newBuilder().setNonce(nonce).build())
            .build()

    fun disconnect(): MeshProtos.ToRadio =
        MeshProtos.ToRadio.newBuilder().setDisconnect(true).build()

    fun textPacket(
        from: Int,
        to: Int,
        channel: Int,
        text: String,
        packetId: Int,
        hopLimit: Int = 3,
        wantAck: Boolean = true,
    ): MeshProtos.ToRadio {
        val data = MeshProtos.Data.newBuilder()
            .setPortnum(Portnums.PortNum.TEXT_MESSAGE_APP)
            .setPayload(ByteString.copyFromUtf8(text))
            .build()
        val packet = MeshProtos.MeshPacket.newBuilder()
            .setFrom(from)
            .setTo(to)
            .setChannel(channel)
            .setDecoded(data)
            .setId(packetId)
            .setHopLimit(hopLimit)
            .setWantAck(wantAck)
            .setPriority(MeshProtos.MeshPacket.Priority.RELIABLE)
            .build()
        return MeshProtos.ToRadio.newBuilder().setPacket(packet).build()
    }

    fun binaryPacket(
        from: Int,
        to: Int,
        channel: Int,
        payload: ByteArray,
        packetId: Int,
        hopLimit: Int = 3,
    ): MeshProtos.ToRadio {
        val data = MeshProtos.Data.newBuilder()
            .setPortnum(Portnums.PortNum.PRIVATE_APP)
            .setPayload(ByteString.copyFrom(payload))
            .build()
        val packet = MeshProtos.MeshPacket.newBuilder()
            .setFrom(from)
            .setTo(to)
            .setChannel(channel)
            .setDecoded(data)
            .setId(packetId)
            .setHopLimit(hopLimit)
            .setWantAck(false)
            .build()
        return MeshProtos.ToRadio.newBuilder().setPacket(packet).build()
    }

    fun adminPacket(
        from: Int,
        to: Int,
        packetId: Int,
        admin: AdminProtos.AdminMessage,
        wantResponse: Boolean = false,
    ): MeshProtos.ToRadio {
        val data = MeshProtos.Data.newBuilder()
            .setPortnum(Portnums.PortNum.ADMIN_APP)
            .setPayload(admin.toByteString())
            .setWantResponse(wantResponse)
            .build()
        val packet = MeshProtos.MeshPacket.newBuilder()
            .setFrom(from)
            .setTo(to)
            .setDecoded(data)
            .setId(packetId)
            .setWantAck(true)
            .setHopLimit(3)
            .setPriority(MeshProtos.MeshPacket.Priority.RELIABLE)
            .build()
        return MeshProtos.ToRadio.newBuilder().setPacket(packet).build()
    }

    fun getOwnerRequest(sessionPasskey: ByteArray = ByteArray(0)): AdminProtos.AdminMessage {
        val builder = AdminProtos.AdminMessage.newBuilder().setGetOwnerRequest(true)
        if (sessionPasskey.isNotEmpty()) {
            builder.sessionPasskey = ByteString.copyFrom(sessionPasskey)
        }
        return builder.build()
    }

    fun setOwner(longName: String, shortName: String, sessionPasskey: ByteArray): AdminProtos.AdminMessage {
        val user = MeshProtos.User.newBuilder()
            .setLongName(longName)
            .setShortName(shortName)
            .build()
        val builder = AdminProtos.AdminMessage.newBuilder().setSetOwner(user)
        if (sessionPasskey.isNotEmpty()) {
            builder.sessionPasskey = ByteString.copyFrom(sessionPasskey)
        }
        return builder.build()
    }

    fun setLoRaConfig(
        current: ConfigProtos.Config.LoRaConfig,
        region: ConfigProtos.Config.LoRaConfig.RegionCode,
        preset: ConfigProtos.Config.LoRaConfig.ModemPreset,
        hopLimit: Int,
        sessionPasskey: ByteArray,
    ): AdminProtos.AdminMessage {
        val lora = current.toBuilder()
            .setUsePreset(true)
            .setRegion(region)
            .setModemPreset(preset)
            .setHopLimit(hopLimit)
            .build()
        val config = ConfigProtos.Config.newBuilder().setLora(lora).build()
        val builder = AdminProtos.AdminMessage.newBuilder().setSetConfig(config)
        if (sessionPasskey.isNotEmpty()) {
            builder.sessionPasskey = ByteString.copyFrom(sessionPasskey)
        }
        return builder.build()
    }

    fun traceroutePacket(
        from: Int,
        to: Int,
        packetId: Int,
        hopLimit: Int = 3,
    ): MeshProtos.ToRadio {
        val data = MeshProtos.Data.newBuilder()
            .setPortnum(Portnums.PortNum.TRACEROUTE_APP)
            .setPayload(MeshProtos.RouteDiscovery.getDefaultInstance().toByteString())
            .setWantResponse(true)
            .build()
        val packet = MeshProtos.MeshPacket.newBuilder()
            .setFrom(from)
            .setTo(to)
            .setDecoded(data)
            .setId(packetId)
            .setHopLimit(hopLimit)
            .setWantAck(true)
            .setPriority(MeshProtos.MeshPacket.Priority.RELIABLE)
            .build()
        return MeshProtos.ToRadio.newBuilder().setPacket(packet).build()
    }

    fun getConfigRequest(type: AdminProtos.AdminMessage.ConfigType, sessionPasskey: ByteArray): AdminProtos.AdminMessage {
        val builder = AdminProtos.AdminMessage.newBuilder().setGetConfigRequest(type)
        if (sessionPasskey.isNotEmpty()) builder.sessionPasskey = ByteString.copyFrom(sessionPasskey)
        return builder.build()
    }

    fun getModuleConfigRequest(
        type: AdminProtos.AdminMessage.ModuleConfigType,
        sessionPasskey: ByteArray,
    ): AdminProtos.AdminMessage {
        val builder = AdminProtos.AdminMessage.newBuilder().setGetModuleConfigRequest(type)
        if (sessionPasskey.isNotEmpty()) builder.sessionPasskey = ByteString.copyFrom(sessionPasskey)
        return builder.build()
    }

    fun setConfig(config: ConfigProtos.Config, sessionPasskey: ByteArray): AdminProtos.AdminMessage {
        val builder = AdminProtos.AdminMessage.newBuilder().setSetConfig(config)
        if (sessionPasskey.isNotEmpty()) builder.sessionPasskey = ByteString.copyFrom(sessionPasskey)
        return builder.build()
    }

    fun setModuleConfig(
        config: org.meshtastic.proto.ModuleConfigProtos.ModuleConfig,
        sessionPasskey: ByteArray,
    ): AdminProtos.AdminMessage {
        val builder = AdminProtos.AdminMessage.newBuilder().setSetModuleConfig(config)
        if (sessionPasskey.isNotEmpty()) builder.sessionPasskey = ByteString.copyFrom(sessionPasskey)
        return builder.build()
    }

    fun rebootOta(sha256: ByteArray, sessionPasskey: ByteArray): AdminProtos.AdminMessage {
        val event = AdminProtos.AdminMessage.OTAEvent.newBuilder()
            .setRebootOtaMode(AdminProtos.OTAMode.OTA_BLE)
            .setOtaHash(ByteString.copyFrom(sha256))
            .build()
        val builder = AdminProtos.AdminMessage.newBuilder().setOtaRequest(event)
        if (sessionPasskey.isNotEmpty()) builder.sessionPasskey = ByteString.copyFrom(sessionPasskey)
        return builder.build()
    }

    fun setChannel(
        channel: ChannelProtos.Channel,
        sessionPasskey: ByteArray,
    ): AdminProtos.AdminMessage {
        val builder = AdminProtos.AdminMessage.newBuilder().setSetChannel(channel)
        if (sessionPasskey.isNotEmpty()) {
            builder.sessionPasskey = ByteString.copyFrom(sessionPasskey)
        }
        return builder.build()
    }

    fun decodeAdmin(payload: ByteString): AdminProtos.AdminMessage =
        AdminProtos.AdminMessage.parseFrom(payload)

    fun decodeUser(payload: ByteString): MeshProtos.User =
        MeshProtos.User.parseFrom(payload)

    fun decodePosition(payload: ByteString): MeshProtos.Position =
        MeshProtos.Position.parseFrom(payload)

    fun decodeTelemetry(payload: ByteString): TelemetryProtos.Telemetry =
        TelemetryProtos.Telemetry.parseFrom(payload)

    fun utf8(payload: ByteString): String = payload.toStringUtf8()
}
