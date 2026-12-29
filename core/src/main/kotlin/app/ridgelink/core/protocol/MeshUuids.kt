package app.ridgelink.core.protocol

/**
 * Public Meshtastic BLE GATT identifiers from firmware BluetoothCommon.h
 * and the Meshtastic client API documentation.
 */
object MeshUuids {
    const val SERVICE = "6ba1b218-15a8-461f-9fa8-5dcae273eafd"
    const val TORADIO = "f75c76d2-129e-4dad-a1dd-7866124401e7"
    const val FROMRADIO = "2c55e69e-4993-11ed-b878-0242ac120002"
    const val FROMNUM = "ed9da18c-a800-4f66-a670-aa7547e34453"
    const val LOGRADIO = "5a3d6e49-06e6-4423-9944-e9de8cdf9547"
    const val LEGACY_LOGRADIO = "6c6fd238-78fa-436b-aacf-15c5be1ef2e2"
    const val REQUESTED_MTU = 512
}

/** Public MeshCore companion BLE UART identifiers. */
object MeshCoreUuids {
    const val SERVICE = "6E400001-B5A3-F393-E0A9-E50E24DCCA9E"
    const val RX = "6E400002-B5A3-F393-E0A9-E50E24DCCA9E"
    const val TX = "6E400003-B5A3-F393-E0A9-E50E24DCCA9E"
}

/** Meshtastic® Wi-Fi/TCP PhoneAPI port. */
const val MESHTASTIC_TCP_PORT = 4403
