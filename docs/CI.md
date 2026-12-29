# Continuous integration and releases

GitHub Actions in this repository run tests on every push and pull request, and they can publish a pre-release when a version tag such as `v0.5.1` is pushed.

## Tests

The `CI` workflow runs:

- Android `./gradlew assembleDebug test`
- Desktop `./gradlew :desktop:test`
- Web `node --test tests/protocol.test.mjs`

## Release publishing

The `Release` workflow runs when a tag matching `v*` is pushed. It builds:

- Android APK on Ubuntu
- Linux `.deb` and tarball on Ubuntu
- Windows `.msi` and `.exe` on `windows-latest`
- macOS `.dmg` on `macos-latest`

It then creates a pre-release on [Notoryx-Ridgelink-Releases](https://github.com/notoryxappdev/Notoryx-Ridgelink-Releases) with every artifact that was built and a `SHA256SUMS` file. If GitHub does not assign a hosted Mac runner, the other packages still publish and the notes say the DMG is missing. Release notes keep the Meshtastic® trademark statement and the non-affiliation statement.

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

## Optional signing secrets

Signing stays off until these secrets exist. Preview builds remain unsigned or debug-signed without them.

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

Local Android signing can also use `keystore.properties` or the `RIDGELINK_KEYSTORE*` environment variables described in `keystore.properties.example`.
