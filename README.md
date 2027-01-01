# Ridgelink

Ridgelink is an original mesh-radio client for [Meshtastic®](https://meshtastic.org) LoRa radios and MeshCore companion radios. The Android app is the full client. A Compose Multiplatform desktop client and a static Chromium web client share the same protocol work.

Phase 5 talks to Meshtastic® radios over Bluetooth LE, USB serial, and TCP port 4403, using the public PhoneAPI and the published [`meshtastic/protobufs`](https://github.com/meshtastic/protobufs) definitions. MeshCore companion radios connect over BLE and USB using the public companion protocol. Both radios can stay connected so selected channels can be bridged.

Meshtastic® is a registered trademark of Meshtastic LLC. Meshtastic software components are released under various licenses, see GitHub for details. No warranty is provided - use at your own risk.

This project is not affiliated with or endorsed by the Meshtastic project.

## Screenshots

Compose preview renders of the map and other screens with sample-mesh data. The live Android Map tab uses MapLibre Native with OpenFreeMap dark and light styles, and falls back to OpenStreetMap raster tiles.

| Chats | Nodes |
| --- | --- |
| ![Chats](docs/screenshots/chats.png) | ![Nodes](docs/screenshots/nodes.png) |

| Map | Radio |
| --- | --- |
| ![Map](docs/screenshots/map.png) | ![Radio](docs/screenshots/radio.png) |

## Features (Phase 5)

- Scan for Meshtastic® radios over Bluetooth LE (service `6ba1b218-15a8-461f-9fa8-5dcae273eafd`)
- Scan for MeshCore companion radios over Bluetooth LE (UART service `6E400001-B5A3-F393-E0A9-E50E24DCCA9E`)
- USB serial connections for both radio families
- Meshtastic® Wi-Fi/TCP connections on port 4403
- Runtime permission prompts for Bluetooth, notifications, and USB host access
- Connect, handshake, and reconnect after a dropped link
- Foreground service that keeps the radio link alive, plus new-message notifications
- Node list with name, last heard, SNR, battery, hops, and local-node marker
- Channel chats and direct messages, with Room persistence, unread counts, and delivery receipts
- Delivery retry after a NAK, up to three attempts
- Traceroute with a results view of the toward and back hops
- Map of nodes that share a position, with type and network markers, clustering, filters, and one map attribution
- Meshtastic® config editor: owner, device role, GPS mode, power saving, network, display, Bluetooth, LoRa, MQTT, telemetry, and channels with PSK
- Channel QR codes and `meshtastic.org/e/` share/import links
- MeshCore contacts, direct messages, channels, and adverts in the same chats, nodes, and map screens
- About and legal screen with the trademark notice and open-source licenses
- Sample mesh and sample MeshCore modes so the screens can be explored without hardware
- Dual-radio connections: Meshtastic® and MeshCore can stay connected at the same time
- Channel bridge with pair picker, sender-name prefix, duplicate protection, loop protection, and a bridge status screen
- Firmware update for supported boards: Meshtastic® BLE OTA when the board supports it, USB esptool-style flashing for ESP32, and UF2 guidance for nRF52/RP2040
- Board detection from radio metadata, downloads from official [`meshtastic/firmware`](https://github.com/meshtastic/firmware/releases) GitHub releases, and a confirmation warning before flashing
- Reticulum identity, sample and TCP interfaces, and LXMF messaging
- Short voice notes over LoRa using IMA ADPCM fragments on the Meshtastic® private app port
- Wardriving logs of heard nodes with GPS, plus coverage points on the map
- APRS receive and map display, with a license and callsign gate before any APRS transmit
- Desktop client with chats, nodes, map, radio settings, bridge, and firmware
- Desktop USB serial and TCP connections, plus Bluetooth LE on Linux when BlueZ and an adapter are present
- Static web client for chats and radio settings using Web Serial and Web Bluetooth in Chromium browsers
- Send debug log on Android and desktop: a rolling local log of connection events and raw radio frames, with message text redacted by default, exported as a zip from About. Nothing is uploaded automatically

## Architecture

| Module | Role |
| --- | --- |
| `:core` | Domain models, stream framing (`0x94 0xC3`), transport interfaces, public BLE UUIDs, channel bridge, firmware catalog and flash framing |
| `:protocol-meshtastic` | Vendored Meshtastic® protobufs, PhoneAPI codec, session/handshake, sample radio, channel share URLs, BLE OTA reboot request |
| `:protocol-meshcore` | MeshCore companion codec, session, USB framing, sample companion |
| `:protocol-reticulum` | Original Reticulum packet/HDLC codec, identity, LXMF packing, sample peer, TCP interface |
| `:app` | Compose UI, BLE/USB/TCP transports, Room database, foreground service, notifications, bridge UI, firmware download and flash flows, field tools |
| `:desktop` | Compose Multiplatform desktop client sharing `:core` and the protocol modules |
| `web/` | Static Chromium client for chats and radio settings. Not published. |

USB serial and TCP reuse `StreamFramer` for Meshtastic®. MeshCore USB uses the public `<` / `>` length-prefixed companion framing.

## Requirements

- JDK 17
- Android SDK platform 35 and build-tools 35
- A phone with Bluetooth LE (sample modes work without a radio)
- For the desktop client: a JDK 17 desktop session
- For the web client: Node 22 for tests, and Chrome or Edge to open the static files

## Build

```bash
./gradlew assembleDebug
./gradlew test
./gradlew :desktop:run
./gradlew :desktop:createDistributable
cd web && node --test tests/protocol.test.mjs
```

The debug APK is written to:

```text
app/build/outputs/apk/debug/app-debug.apk
```

Desktop packages:

```bash
./gradlew :desktop:packageDeb
./gradlew :desktop:packageMsi
./gradlew :desktop:packageExe
./gradlew :desktop:packageDmg
```

`packageDeb` runs on Linux. `packageMsi` and `packageExe` need a Windows runner. `packageDmg` needs a macOS runner. Preview desktop packages are unsigned.

The web client lives in `web/` as static files. It is not published. Hosting it later needs a static HTTPS host, because Web Serial and Web Bluetooth require a secure context, plus a Chromium browser. No backend or secrets are required.

The debug build uses application id `app.ridgelink.debug`. Debug and preview APKs sign with the public preview key in `preview/ridgelink-preview.keystore`. That key is only for the debug application id. Its certificate SHA-256 fingerprint is `29925193c27083a87d602ccce6975aa78635b36b974c9ad165340c46ccf7f2ce`.

Release signing is optional and separate. Copy `keystore.properties.example` to `keystore.properties` (gitignored) or set `RIDGELINK_KEYSTORE`, `RIDGELINK_KEYSTORE_PASSWORD`, `RIDGELINK_KEY_ALIAS`, and `RIDGELINK_KEY_PASSWORD`. Without those values, `assembleRelease` stays unsigned. Do not use the preview keystore for a release build.

GitHub Actions run Android, desktop, and web tests on every push and pull request. A `v*` tag builds the APK, Linux, Windows, and macOS packages and can publish a pre-release to the releases repository. Publishing needs the `RELEASES_REPO_TOKEN` secret. See [docs/CI.md](docs/CI.md) for the secret name, the minimal fine-grained token permissions, and the optional signing secrets.

## Install the APK

Preview builds are published at [Notoryx-Ridgelink-Releases](https://github.com/notoryxappdev/Notoryx-Ridgelink-Releases/releases). Corresponding source is in [Notoryx-Ridgelink](https://github.com/notoryxappdev/Notoryx-Ridgelink).

1. Download the latest preview APK, or install a local debug build with `adb install -r app/build/outputs/apk/debug/app-debug.apk`. Updating from v0.5.2 or earlier needs a one-time uninstall first. Later preview APKs signed with the public preview key update in place.
2. Allow installs from the file manager or browser if Android asks.
3. Open **Ridgelink**.
4. Grant Bluetooth and notification permissions.
5. Tap **Scan BLE** and choose a radio, connect over USB or TCP, or tap **Sample mesh** / **Sample MeshCore**.

On a Meshtastic® radio, Bluetooth must be enabled. If the radio shows a PIN, complete pairing when Android asks.

## Protocol notes

Meshtastic® BLE uses one protobuf per GATT operation:

- Write `ToRadio` to `f75c76d2-129e-4dad-a1dd-7866124401e7`
- Read `FromRadio` from `2c55e69e-4993-11ed-b878-0242ac120002` until the read is empty
- Treat `FromNum` (`ed9da18c-a800-4f66-a670-aa7547e34453`) notifies as a wake signal, then drain

USB and TCP add the 4-byte stream header implemented in `StreamFramer`. TCP uses port 4403.

MeshCore BLE uses the Nordic UART service. The phone writes companion frames to `6E400002-B5A3-F393-E0A9-E50E24DCCA9E` and receives frames on `6E400003-B5A3-F393-E0A9-E50E24DCCA9E`.

## Map tiles

The Android Map tab loads OpenFreeMap vector styles: `https://tiles.openfreemap.org/styles/dark` in dark theme and `https://tiles.openfreemap.org/styles/liberty` in light theme. OpenFreeMap needs no API key, allows commercial use, and requires attribution. The map shows one line: `OpenFreeMap © OpenMapTiles Data from OpenStreetMap`. Requests send a Ridgelink User-Agent. Ridgelink does not offer offline map packs. See the [OpenFreeMap terms](https://openfreemap.org/tos/).

If the vector style cannot load, the Android map falls back to OpenStreetMap Standard tiles from `https://tile.openstreetmap.org/{z}/{x}/{y}.png` and shows `© OpenStreetMap contributors` once. The desktop map uses those raster tiles, darkened when the system theme is dark, with the same single OpenStreetMap attribution. The public OSM tile service is donation-funded and best-effort. See the [OSM tile usage policy](https://operations.osmfoundation.org/policies/tiles/).

## Roadmap

**Phase 3 — bridging and firmware**
- Bridge selected channels between Meshtastic® and MeshCore
- Firmware download and install for supported boards

**Phase 4 — field tools**
- Reticulum / LXMF
- Voice notes over LoRa
- Wardriving and coverage logs
- APRS for licensed operators

**Phase 5 — other clients** (this release)
- Desktop (Compose) client sharing `:core` and the protocol modules
- Static web client for chats and radio settings, not published as a hosted site

<!-- disclaimer:start -->
## Disclaimer

### Radio use and FCC rules

Ridgelink is software that controls a radio. It doesn't certify a transmitter, grant a license or decide whether a setting is legal. You are responsible for what your radio transmits. Before you transmit, check your exact radio, antenna, firmware, settings and region against the manufacturer's instructions and the rules that apply to you. A region, a preset or a channel name in the app, or a frequency such as 915 MHz, is not proof of compliance.

- **United States, license-free use (FCC Part 15):** check the equipment authorization for your device and follow its conditions on antenna, power, installation and RF exposure. Being inside 902–928 MHz doesn't make every radio, antenna, power level, bandwidth or operating mode legal. Part 15 devices must not cause harmful interference and must accept any they receive. If the FCC tells you to stop because of harmful interference, stop until it is fixed.
- **Amateur radio (FCC Part 97):** if you operate under amateur rules instead, you need the right license and must follow the rules on bands, station identification and permitted traffic. Messages encoded to obscure their meaning are restricted, so don't assume that mesh encryption is allowed on amateur bands.
- **Outside the United States:** follow your own regulator. Frequencies, power, antenna limits, permitted modes and duty-cycle limits differ, so don't copy settings from another country without checking.
- **Bridging:** linking two meshes makes your radios repeat other people's messages on another network. Only bridge channels you have permission to bridge, and watch your airtime.

Official references: [FCC equipment authorization search](https://apps.fcc.gov/oetcf/eas/reports/GenericSearch.cfm), [47 CFR § 15.5 (Part 15 conditions)](https://www.ecfr.gov/current/title-47/section-15.5), [§ 15.203 (antennas)](https://www.ecfr.gov/current/title-47/section-15.203), [§ 15.247 (spread-spectrum and digitally modulated devices)](https://www.ecfr.gov/current/title-47/section-15.247) and [§ 97.113 (prohibited amateur transmissions)](https://www.ecfr.gov/current/title-47/section-97.113). This is general information, not legal advice or a ruling on your equipment.

### Privacy and limits

- **Off-grid doesn't mean anonymous.** Public channels, node names, adverts and shared positions can be seen by anyone in range, and online too if a node that hears them passes them on. Before you share an export, log or screenshot, take out private messages, node IDs, addresses, locations and keys.
- **Your data.** Chats and nodes are stored on your device. Online maps contact outside services, which see your IP address. A bridged message leaves the protection of the network it came from.
- **Preview software.** Expect bugs, and test with your own radios before you rely on it.
- **Not for emergencies or life safety.** Delivery and range are never guaranteed. Carry another way to call for help, such as a phone, a satellite messenger or a locator beacon.
<!-- disclaimer:end -->

## License

Ridgelink application code is licensed under the **GNU General Public License v3.0 or later**. See [LICENSE](LICENSE).

Vendored Meshtastic® protobuf definitions remain under GPL-3.0 as published in [`meshtastic/protobufs`](https://github.com/meshtastic/protobufs). Other libraries and map data are listed in [THIRD_PARTY_NOTICES](THIRD_PARTY_NOTICES).

Ridgelink is not affiliated with MeshCore.

Ridgelink is not affiliated with the Reticulum project.

Meshtastic® is a registered trademark of Meshtastic LLC. Meshtastic software components are released under various licenses, see GitHub for details. No warranty is provided - use at your own risk.

This project is not affiliated with or endorsed by the Meshtastic project.
