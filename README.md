# Outlook Bridge (Android)

Android companion app for `dev.j3pf.outlookbridge` (`minSdk 26`, `targetSdk 35`).

## Release Signing Setup (macOS & Windows)

Release builds require a shared release keystore so APKs built on any machine (or published to GitHub Releases) carry the exact same signing certificate and can update existing installs in place.

1. Place the shared release keystore at `~/.android/outlook-bridge-release.jks` (on Windows: `%USERPROFILE%\.android\outlook-bridge-release.jks`). Never commit `.jks` or `.keystore` files to Git.
2. Copy [`keystore.properties.example`](keystore.properties.example) to `keystore.properties` (gitignored) and fill in the passwords/alias:
   ```properties
   storeFile=~/.android/outlook-bridge-release.jks
   storePassword=<password>
   keyAlias=outlook-bridge
   keyPassword=<password>
   ```
   Alternatively, set the environment variables `OUTLOOK_BRIDGE_STORE_FILE`, `OUTLOOK_BRIDGE_STORE_PASSWORD`, `OUTLOOK_BRIDGE_KEY_ALIAS`, and `OUTLOOK_BRIDGE_KEY_PASSWORD`.
3. Build and verify the signed release APK:
   ```bash
   ./gradlew assembleRelease
   ```
   The output is written to `app/build/outputs/apk/release/app-release.apk`.

### Migrating from a debug-signed install

Android rejects updating an installed app when the signing certificate changes (`INSTALL_FAILED_UPDATE_INCOMPATIBLE`). If your phone currently has a `debug` build installed (signed with a machine-local `debug.keystore`), you must uninstall it once before installing the release-signed `app-release.apk`. Subsequent `app-release.apk` updates built with the same release keystore will install in place without uninstalling.

## Verification Commands

```bash
./gradlew testDebugUnitTest
./gradlew assembleDebug
./gradlew assembleRelease
```
