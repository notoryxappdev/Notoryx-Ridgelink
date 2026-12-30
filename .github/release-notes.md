Ridgelink {{TAG}} preview

Preview builds for Android and desktop. The Android APK is signed with the public preview key for `app.ridgelink.debug` unless the Android release keystore secrets are set. Desktop packages are unsigned unless the matching certificate secrets are set.

Preview APK signer certificate SHA-256: `29925193c27083a87d602ccce6975aa78635b36b974c9ad165340c46ccf7f2ce`

This preview updates in place over v0.5.3. Updating from v0.5.2 or earlier still needs a one-time uninstall, because those older previews used a different debug certificate.

The Android map now draws node markers, clusters, cluster counts, and labels on OpenFreeMap dark and Liberty styles. Marker circles stay visible even if a label font fails to load. The map also fits the camera to the visible nodes when it first opens.

Corresponding source: https://github.com/notoryxappdev/Notoryx-Ridgelink/tree/{{TAG}}

Compatible with [Meshtastic®](https://meshtastic.org) radios.

Meshtastic® is a registered trademark of Meshtastic LLC. Meshtastic software components are released under various licenses, see GitHub for details. No warranty is provided - use at your own risk.

This project is not affiliated with or endorsed by the Meshtastic project.
