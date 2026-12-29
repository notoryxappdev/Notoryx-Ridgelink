Ridgelink {{TAG}} preview

Preview builds for Android and desktop. The Android APK is signed with the public preview key for `app.ridgelink.debug` unless the Android release keystore secrets are set. Desktop packages are unsigned unless the matching certificate secrets are set.

Preview APK signer certificate SHA-256: `29925193c27083a87d602ccce6975aa78635b36b974c9ad165340c46ccf7f2ce`

Updating from v0.5.2 or earlier needs a one-time uninstall of Ridgelink, because those previews were signed with a different debug certificate on each build. Uninstalling removes local app data. Later versions signed with this preview key update in place.

This preview keeps the map redesign from v0.5.2 and fixes preview update signing so later APKs can install over this one.

Corresponding source: https://github.com/notoryxappdev/Notoryx-Ridgelink/tree/{{TAG}}

Compatible with [Meshtastic®](https://meshtastic.org) radios.

Meshtastic® is a registered trademark of Meshtastic LLC. Meshtastic software components are released under various licenses, see GitHub for details. No warranty is provided - use at your own risk.

This project is not affiliated with or endorsed by the Meshtastic project.
