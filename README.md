# Ridgelink

Ridgelink is an original Android mesh-radio client for Meshtastic LoRa radios. It is inspired by the feature set and calm field-app feel of [Highbridge](https://github.com/Kabifff/Highbridge), but every line of application code in this repository was written fresh. Highbridge source was not copied.

Phase 1 talks to Meshtastic radios over Bluetooth LE, using the public Meshtastic PhoneAPI and the official [`meshtastic/protobufs`](https://github.com/meshtastic/protobufs) definitions.

## Screenshots

Compose preview renders of the Phase 1 screens with sample-mesh data. The live Map tab uses osmdroid OpenStreetMap tiles on a device.

| Chats | Nodes |
| --- | --- |
| ![Chats](docs/screenshots/chats.png) | ![Nodes](docs/screenshots/nodes.png) |

| Map | Radio |
| --- | --- |
| ![Map](docs/screenshots/map.png) | ![Radio](docs/screenshots/radio.png) |

## Features (Phase 1)

- Scan for Meshtastic radios over Bluetooth LE (service `6ba1b218-15a8-461f-9fa8-5dcae273eafd`)
- Runtime permission prompts for Android 12+ (`BLUETOOTH_SCAN` / `BLUETOOTH_CONNECT`) and location on older Android
- Connect, handshake (`want_config_id` 69420 / 69421), drain `FromRadio`, and reconnect after a dropped link
- Node list with name, last heard, SNR, battery, hops, and local-node marker
- Channel chats and direct messages, with Room persistence
- OpenStreetMap map (osmdroid, no API key) of nodes that share a position
- Radio settings: owner long/short name, region, modem preset, hop limit, channel names
- Sample mesh mode so the screens can be explored without hardware
- Clean modules so later phases can add MeshCore, bridging, firmware update, Reticulum, voice, wardriving, APRS, and desktop/web clients

## Architecture

| Module | Role |
| --- | --- |
| `:core` | Domain models, stream framing (`0x94 0xC3`), transport interfaces, public BLE UUIDs |
| `:protocol-meshtastic` | Vendored Meshtastic protobufs, PhoneAPI codec, session/handshake, sample radio |
| `:app` | Compose UI, BLE scanner/GATT transport, Room database |

Later transports (USB serial, TCP port 4403) reuse `StreamFramer` and `RadioTransport`. MeshCore and Reticulum can sit beside `MeshtasticSession` behind the same connection and chat surfaces.

## Requirements

- JDK 17
- Android SDK platform 35 and build-tools 35
- A phone with Bluetooth LE (sample mesh works without a radio)

## Build

```bash
./gradlew assembleDebug
./gradlew test
```

The debug APK is written to:

```text
app/build/outputs/apk/debug/app-debug.apk
```

The debug build uses application id `app.ridgelink.debug`.

Release signing is optional. Copy `keystore.properties.example` to `keystore.properties` (gitignored) or set `RIDGELINK_KEYSTORE`, `RIDGELINK_KEYSTORE_PASSWORD`, `RIDGELINK_KEY_ALIAS`, and `RIDGELINK_KEY_PASSWORD`. Without those values, `assembleRelease` stays unsigned. Preview APKs published so far are debug-signed.

## Install the APK

Preview builds are published at [Notoryx-Ridgelink-Releases](https://github.com/notoryxappdev/Notoryx-Ridgelink-Releases/releases).

1. Download `Ridgelink-v0.1.0.apk` from the latest preview release, or install a local debug build with `adb install -r app/build/outputs/apk/debug/app-debug.apk`.
2. Allow installs from the file manager or browser if Android asks.
3. Open **Ridgelink**.
4. Grant Bluetooth permissions.
5. Tap **Scan BLE** and choose a Meshtastic radio, or tap **Sample mesh** to load demo nodes, chats, and positions.

On the radio, Bluetooth must be enabled. If the radio shows a PIN, complete pairing when Android asks.

## Protocol notes

BLE uses one protobuf per GATT operation:

- Write `ToRadio` to `f75c76d2-129e-4dad-a1dd-7866124401e7`
- Read `FromRadio` from `2c55e69e-4993-11ed-b878-0242ac120002` until the read is empty
- Treat `FromNum` (`ed9da18c-a800-4f66-a670-aa7547e34453`) notifies as a wake signal, then drain

USB and TCP will add the 4-byte stream header already implemented in `StreamFramer`.

## Roadmap

**Phase 2 — more Meshtastic links and radio admin**
- USB serial and Wi-Fi/TCP (`:4403`) transports
- Delivery receipts in the chat UI, traceroute, telemetry history
- Full config editor (device, position, power, network, display, Bluetooth, modules)
- Channel QR / `meshtastic.org/e/` join links

**Phase 3 — MeshCore**
- MeshCore companion protocol over BLE and USB
- Contacts, channels, and settings alongside Meshtastic

**Phase 4 — bridging and firmware**
- Bridge selected channels between connected networks
- Firmware download and install for supported boards

**Phase 5 — field tools**
- Reticulum / LXMF
- Voice notes over LoRa
- Wardriving and coverage logs
- APRS for licensed operators

**Phase 6 — other clients**
- Desktop (Compose) and web clients sharing `:core` and `:protocol-meshtastic`

## License

Ridgelink application code is licensed under the **GNU General Public License v3.0 or later**. See [LICENSE](LICENSE).

Vendored Meshtastic protobuf definitions remain under GPL-3.0 as published by the Meshtastic project. osmdroid is Apache-2.0.

Ridgelink is not affiliated with Meshtastic, MeshCore, or Highbridge.
