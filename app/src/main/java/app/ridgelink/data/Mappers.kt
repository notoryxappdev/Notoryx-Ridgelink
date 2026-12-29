package app.ridgelink.data

import app.ridgelink.core.model.ChannelRole
import app.ridgelink.core.model.ChatMessage
import app.ridgelink.core.model.ConversationId
import app.ridgelink.core.model.ConversationKind
import app.ridgelink.core.model.GeoPoint
import app.ridgelink.core.model.MeshChannel
import app.ridgelink.core.model.MeshNode
import app.ridgelink.core.model.MessageStatus
import app.ridgelink.core.model.NodeKind
import app.ridgelink.core.model.RadioProtocol

fun MeshNode.toEntity() = NodeEntity(
    protocol = protocol.name,
    nodeNum = nodeNum,
    userId = userId,
    longName = longName,
    shortName = shortName,
    lastHeardEpochSec = lastHeardEpochSec,
    snr = snr,
    rssi = rssi,
    batteryPercent = batteryPercent,
    voltage = voltage,
    hopsAway = hopsAway,
    latitude = position?.latitude,
    longitude = position?.longitude,
    altitudeMeters = position?.altitudeMeters,
    viaMqtt = viaMqtt,
    isFavorite = isFavorite,
    isLocal = isLocal,
    hardwareModel = hardwareModel,
    kind = kind.name,
)

fun NodeEntity.toModel() = MeshNode(
    nodeNum = nodeNum,
    userId = userId,
    longName = longName,
    shortName = shortName,
    lastHeardEpochSec = lastHeardEpochSec,
    snr = snr,
    rssi = rssi,
    batteryPercent = batteryPercent,
    voltage = voltage,
    hopsAway = hopsAway,
    position = if (latitude != null && longitude != null) GeoPoint(latitude, longitude, altitudeMeters) else null,
    viaMqtt = viaMqtt,
    isFavorite = isFavorite,
    isLocal = isLocal,
    hardwareModel = hardwareModel,
    protocol = runCatching { RadioProtocol.valueOf(protocol) }.getOrDefault(RadioProtocol.MESHTASTIC),
    kind = runCatching { NodeKind.valueOf(kind) }.getOrDefault(NodeKind.COMPANION),
)

fun MeshChannel.toEntity(protocol: RadioProtocol = RadioProtocol.MESHTASTIC) = ChannelEntity(
    protocol = protocol.name,
    index = index,
    name = name,
    role = role.name,
    psk = psk,
    uplinkEnabled = uplinkEnabled,
    downlinkEnabled = downlinkEnabled,
)

fun ChannelEntity.toModel() = MeshChannel(
    index = index,
    name = name,
    role = runCatching { ChannelRole.valueOf(role) }.getOrDefault(ChannelRole.DISABLED),
    psk = psk,
    uplinkEnabled = uplinkEnabled,
    downlinkEnabled = downlinkEnabled,
    protocol = runCatching { RadioProtocol.valueOf(protocol) }.getOrDefault(RadioProtocol.MESHTASTIC),
)

fun ChatMessage.toEntity() = MessageEntity(
    id = id,
    conversationKey = conversation.key,
    conversationKind = conversation.kind.name,
    fromNode = fromNode,
    toNode = toNode,
    channelIndex = channelIndex,
    text = text,
    timestampEpochMs = timestampEpochMs,
    outgoing = outgoing,
    status = status.name,
    snr = snr,
    packetId = packetId,
    retryCount = retryCount,
    protocol = protocol.name,
)

fun MessageEntity.toModel() = ChatMessage(
    id = id,
    conversation = ConversationId(
        kind = runCatching { ConversationKind.valueOf(conversationKind) }.getOrDefault(ConversationKind.CHANNEL),
        key = conversationKey,
    ),
    fromNode = fromNode,
    toNode = toNode,
    channelIndex = channelIndex,
    text = text,
    timestampEpochMs = timestampEpochMs,
    outgoing = outgoing,
    status = runCatching { MessageStatus.valueOf(status) }.getOrDefault(MessageStatus.RECEIVED),
    snr = snr,
    packetId = packetId,
    retryCount = retryCount,
    protocol = runCatching { RadioProtocol.valueOf(protocol) }.getOrDefault(RadioProtocol.MESHTASTIC),
)
