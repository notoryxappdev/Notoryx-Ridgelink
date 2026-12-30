# Continuous integration and releases

GitHub Actions in this repository run tests on every push and pull request, and they can publish a pre-release when a version tag such as `v0.5.4` is pushed.

## Tests

The `CI` workflow runs:

- Android `./gradlew assembleDebug test`
- A second Android `assembleDebug` on a fresh runner
- A comparison that fails unless both APKs have the same signer certificate SHA-256 fingerprint
- Desktop `./gradlew :desktop:test`
- Web `node --test tests/protocol.test.mjs`

## Preview APK signing

Published Android previews use application id `app.ridgelink.debug`. Android refuses an update when the installed package and the new APK were signed with different certificates.

Earlier previews, through v0.5.2, used the default Android debug keystore. A GitHub-hosted runner usually has no `~/.android/debug.keystore`, so each release build generated a new debug key. The v0.5.1 APK signer SHA-256 was `4043b69b3ddad1d50a7def82f5595e5a04784a6bc4576ea306c847df6ca0c963`. The v0.5.2 APK signer SHA-256 was `d37753baf5f4f4255ffdc1ff534f8e77ed36b90e81458d03200876f4c1677171`. Those certificates do not match, which is why installing v0.5.2 over v0.5.1 failed with `INSTALL_FAILED_UPDATE_INCOMPATIBLE`.

From v0.5.3, debug and preview APKs sign with a stable preview key:

- The committed keystore is `preview/ridgelink-preview.keystore`.
- The alias, store password, and key password are the public value `ridgelink-preview`.
- The key is only for `app.ridgelink.debug`. It is not a secret and it is not a release key.
- The certificate SHA-256 fingerprint is `29925193c27083a87d602ccce6975aa78635b36b974c9ad165340c46ccf7f2ce`, also stored in `preview/FINGERPRINT.txt`.
- CI deletes any runner debug keystore, builds the preview APK twice, and checks that both fingerprints match this value.

An optional repository secret can replace the committed preview key. All four values are required together:

- `PREVIEW_KEYSTORE_BASE64` — base64 of the preview `.keystore` or `.jks`
- `PREVIEW_KEYSTORE_PASSWORD`
- `PREVIEW_KEY_ALIAS`
- `PREVIEW_KEY_PASSWORD`

If any of those secrets is missing, the build falls back to the committed preview key. Changing the preview key later forces another uninstall, because Android treats a new certificate as a different signer.

v0.5.3 still needs a one-time uninstall when updating from v0.5.2 or earlier, because those installed APKs were signed with older per-run debug certificates. Later preview versions signed with the same preview key update in place.

## Release publishing

The `Release` workflow runs when a tag matching `v*` is pushed. It builds:

- Android APK on Ubuntu
- Linux `.deb` and tarball on Ubuntu
- Windows `.msi` and `.exe` on `windows-latest`
- macOS `.dmg` on `macos-latest`

It then creates a pre-release on [Notoryx-Ridgelink-Releases](https://github.com/notoryxappdev/Notoryx-Ridgelink-Releases) with every artifact that was built and a `SHA256SUMS` file. If GitHub does not assign a hosted Mac runner, the other packages still publish and the notes say the DMG is missing. Release notes keep the Meshtastic® trademark statement and the non-affiliation statement.

When the Android release signing secrets are absent, the workflow builds `assembleDebug` and checks that the APK signer matches the preview fingerprint. When those secrets are present, it builds `assembleRelease` with the separate release key and does not use the preview key.

Publishing to the other repository needs a token. This repository does not contain a token.

### Secret you must add

Add a repository secret on **Notoryx-Ridgelink** (the build repo):

| Secret name | Value |
| --- | --- |
| `RELEASES_REPO_TOKEN` | A fine-grained personal access token |

Create the token at GitHub → Settings → Developer settings → Fine-grained tokens:

1. Resource owner: `notoryxappdev`
2. Repository access: only `Notoryx-Ridgelink-Releases`
3. Permissions: **Contents: Read and write**
4. Leave every other repository permission at No access

GitHub also grants the automatic metadata read permission that fine-grained tokens need. Do not grant Actions, Administration, or access to the build repo.

Until `RELEASES_REPO_TOKEN` is set, a version tag will build artifacts and then fail at the publish step with a message naming this secret.

## Optional release signing secrets

Release signing stays off until these secrets exist. The preview keystore is separate and is not used for `app.ridgelink`.

Android release signing, all four required together:

- `ANDROID_KEYSTORE_BASE64` — base64 of the `.jks` or `.keystore` file
- `RIDGELINK_KEYSTORE_PASSWORD`
- `RIDGELINK_KEY_ALIAS`
- `RIDGELINK_KEY_PASSWORD`

Windows, both required together:

- `WINDOWS_CERTIFICATE_BASE64` — base64 of a `.pfx` file
- `WINDOWS_CERTIFICATE_PASSWORD`

macOS, all three required together:

- `MACOS_CERTIFICATE_P12_BASE64` — base64 of a `.p12` file
- `MACOS_CERTIFICATE_PASSWORD`
- `MACOS_SIGNING_IDENTITY`

Local Android release signing can also use `keystore.properties` or the `RIDGELINK_KEYSTORE*` environment variables described in `keystore.properties.example`. Do not put the release keystore in `preview/`.

## Desktop packages

Desktop preview packages do not have the Android update-signing problem. The published Linux `.deb`, Windows `.msi` and `.exe`, and macOS `.dmg` are unsigned unless the matching certificate secrets are set. CI does not generate a desktop signing key for each run.

Windows upgrades use the stable `upgradeUuid` `8f3c2a11-6d4e-4b90-9c21-7a1e5d8b0f44` and the package name `Ridgelink`. Linux upgrades use the package name `ridgelink` and a higher package version. macOS uses bundle id `app.ridgelink.desktop`. Replacing an unsigned desktop preview with a newer unsigned preview does not depend on a per-build certificate.

If Windows or macOS signing secrets are added later, keep that certificate stable across releases. A changed desktop certificate can make the operating system treat the next package as a different publisher.
