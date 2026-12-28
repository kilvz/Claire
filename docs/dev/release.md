# Release

## Steps

The mechanical steps are completed by `tools/release/release.py`. Every step is checked and stopped if an error occurs (only the standard library is used, git, gh and Android SDK are required):

1. `python3 tools/release/release.py prepare [X]`: Confirm that main is clean and consistent with the remote end, add 1 to `versionCode`, change `versionName` to a new version (default patch number plus 1), submit `release: bump version to X (versionCode N)` (only locally), run `./gradlew :app:assembleRelease` (automatically run `signReleaseApks` after the package is released), and then check the package names, version numbers and release key certificates of the two packages. Under `app/build/outputs/apk/release/`, you get:
- `Claire-vX.apk`: full architecture package;
- `Claire-vX-arm64.apk`: A small package with only the arm64-v8a native library.
When compilation fails, fix it and run `./gradlew :app:assembleRelease` and `release.py verify`. Do not rerun `prepare` (the version number will be added once).
2. `python3 tools/release/release.py changes` lists the submissions after the last tag, and writes the update description in the same way as the previous version: new features, optimization, and repairs, and writes the changes that users can feel.
3. `python3 tools/release/release.py publish

The script comes with a test: `python3 -m unittest discover -s tools/release`.

The update check in the application reads the latest GitHub release, and only accepts attachments with the same package name, higher version, and matching signatures. For details, see `about/ApkUpdater.kt`.

## sign

### Two keys

- **Old certificate**: Versions 0.1.54 and earlier were signed with the debugging certificate of a development machine (`CN=Android Debug`, SHA-256 `11d82266…3fa8`).
- **Release Key**: Starting from 0.1.55, new packages are signed with the release key (`CN=Claire, O=wangzan101`, SHA-256 `83a8dbc6…27d2`).

Signing uses APK Signing v3 key rotation. The `app/signing/mika.lineage` in the repository is a rekey proof: signed with the old certificate, declaring that its successor is the publishing key. This file only contains the certificate and signature, no private key, and can be made public.

When `signReleaseApks` signs the package, he hands the two signers and the key exchange certificate to `apksigner sign`, and sets `--rotation-min-sdk-version 28`. In this way, mobile phones with the old version (minSdk 29, all recognized as v3) can be directly overwritten and upgraded. The signature history recorded by the system is "Old Certificate → Release Key".

Every future version must be signed like this: with proof of key replacement, both keys must be used.

### Native configuration

The two keys and passwords are not stored in the warehouse, but are only placed on the computer where the version is released:

```properties
# ~/.gradle/gradle.properties
mikaReleaseStoreFile=/Users/<you>/.mika-signing/mika-release.p12
mikaReleaseStorePassword=<Release keystore password>
mikaReleaseKeyAlias=mika-release
mikaOldStoreFile=/Users/<you>/.mika-signing/mika-old-debug.keystore
```

The keystore for the old certificate is the Android debug keystore (password `android`, alias `androiddebugkey`). I copied a copy here to `~/.mika-signing/`, which does not depend on `~/.android/debug.keystore` still being there.

If any item is missing, `signReleaseApks` will be skipped, leaving only `*-unsigned.apk`. Contributors and CI builds are not affected.

### Backup

The two keystores under `~/.mika-signing/`, plus the password for publishing the keystore, must be saved at least two copies elsewhere, such as a password manager, encrypted network disk, or offline storage. As long as any one of them is lost, future new versions cannot be overwritten and installed. Users can only uninstall and reinstall, and the data will be lost.

### Change to another computer

1. Copy the two keystores to the new computer.
2. Write `~/.gradle/gradle.properties` according to the above format.
3. Run `./gradlew :app:assembleRelease` once.
4. Check with `apksigner verify --print-certs`: the output certificate should be the publishing key (`83a8dbc6…`).

### Verify

- **Signature**: `apksigner verify -v --print-certs <package>`, you should see that the v3 verification is passed and the certificate is the publishing key.
- **Override Upgrade**: On an emulator with an older version of `adb install -r <package>`, the installation should be successful, but `firstInstallTime` remains unchanged. There should be both old and new certificates in `dumpsys package com.wangzan101.mika` and `past signatures`.

### One-time impact after key change

Note Claire's certificate fingerprint when the mobile assistant (`HelperProcess`) starts. When upgrading for the first time after changing the key, the old assistant that is still running will find that the fingerprints do not match and exit on its own. This is the same as usual after Claire is updated: Claire will restart the assistant with the new fingerprint; if it cannot be launched, just press the boot button to restart it.
