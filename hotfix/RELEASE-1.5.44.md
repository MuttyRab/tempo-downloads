# Tempo 1.5.44 (76) release steps

Status: not signed, not published. The unsigned APK cannot be installed and is not an update.

- Source commit: `5450a68a42093888dfeaaf01288cece2a00e34c4`
- Unsigned APK SHA-256: `34b86d3c5a695838b17744f95ee3a84417a0000ac43a4985be62174d3e4ae01d`
- Required signer certificate SHA-256: `8063ea3ff4c899d381e1017551a521843d7d56ee08c8b73dca3e8b6eb8e6ddae` (same as 1.5.42 and 1.5.43)

The release key is held only by the original build environment. This repository has no signing workflow. Do not create a new key. An APK signed with another key cannot update existing installs.

## 1. Rebuild the unsigned APK (optional)

Use a fresh clone at the source commit with JDK 21, Android SDK 35 and no `signing/` folder. The commit ID is embedded in the APK, so other commits give a different hash. Two separate clones produced identical files.

```bash
git checkout 5450a68a42093888dfeaaf01288cece2a00e34c4
./gradlew --no-build-cache :app:assembleRelease
sha256sum app/build/outputs/apk/release/app-release-unsigned.apk
```

## 2. Sign, only where the original key already exists

`apksigner` asks for the password. Do not put it on the command line. These scheme settings match 1.5.42, which has a v2 signature only.

```bash
apksigner sign --ks signing/tempo.p12 --ks-type PKCS12 --ks-key-alias tempo \
  --v1-signing-enabled false --v2-signing-enabled true --v3-signing-enabled false \
  --out Tempo-1.5.44.apk app-release-unsigned.apk
```

## 3. Verify the signature and contents

The first command must print exactly the required certificate above. The second must print nothing.

```bash
apksigner verify --print-certs Tempo-1.5.44.apk | grep 'certificate SHA-256'
diff <(unzip -v app-release-unsigned.apk | awk '{print $7,$8}' | sort) <(unzip -v Tempo-1.5.44.apk | awk '{print $7,$8}' | sort)
```

## 4. Signed upgrade on a disposable emulator

Run this once from signed 1.5.42 and once from signed 1.5.43 (SHA-256 `7c7b92f09bcf7f27364ba95e4eff310bd1bda04d9dab8382dd728c57ae7ec4cf`). Before upgrading, add a followed show, a completed download, an imported and renamed MP3, saved progress, a queue, a bookmark and a 1.25× speed. Record `firstInstallTime` and the file hashes.

```bash
adb install Tempo-previous.apk
```

```bash
adb install -r Tempo-1.5.44.apk
```

```bash
adb shell dumpsys package app.tempo.podcasts | grep -E 'versionCode|firstInstallTime'
```

Pass only if all of these hold:

- `versionCode` is 76 and `firstInstallTime` is unchanged.
- Every seeded item and file hash is unchanged.
- Cold launch, relaunch after `adb shell am kill app.tempo.podcasts`, and offline launch all show the library.
- `adb logcat -d -s SQLiteConnectionPool` shows no `unable to grant a connection` message for `tempo.db`.
- A stalled stream recovers with the screen off, a seek past the buffer plays, and pause stays paused.

Then try it on the Qin F21 Pro before publishing or merging.
