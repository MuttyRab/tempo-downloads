# Startup freeze repair

Unreleased. Based on the supplied 1.5.43 (75) source. The version number is unchanged and must be raised before a release.

## Cause

`SQLiteOpenHelper.getWritableDatabase()` locks the helper, which here is `PodStore`. Every writer therefore needs two locks: `PodStore` and the database connection.

- `mergeFeed`, `progress` and the other writers take `PodStore`, then the connection.
- `replaceOfflineStatus` opened its transaction (connection), then called `offlineStatus`, which called `getWritableDatabase()` again (`PodStore`) for each row.

If another writer took `PodStore` between those steps, both threads waited forever. SQLite's connection wait has no timeout. The main thread then stopped at its next library read, and Android kept the splash screen because no first frame arrived. Ending the process released both locks, so a force stop fixed it.

`replaceOfflineStatus` runs whenever Media3's download index finishes loading. With a saved current episode, that is during launch, beside the feed refresh. It needs at least one row in the download index. It can also happen in a background process before the app is opened. The code is the same in 1.5.42 and 1.5.43.

The repair writes those rows through the transaction's own database handle. Nothing else in the recovery hotfix, schema, settings, downloads or playback code changed.

## Is this what happened on the Qin?

The defect is proven and gives the reported symptom. That it caused that particular freeze is likely but not proven, because no log from the phone exists. If a build without this repair freezes again, do not force stop it first. Capture `adb logcat -d -s SQLiteConnectionPool`. This message, naming `tempo.db`, confirms it:

    The connection pool for database '.../tempo.db' has been unable to grant a connection to thread ...

## Checks

Host tests run the real Android framework database code for Android 11 and 14.

| Check | Without repair | With repair |
|---|---|---|
| `StartupDeadlockTest`, forced interleaving, Android 11 and 14 | 4 of 4 deadlock (same on 1.5.42) | 4 of 4 pass |
| Real feed refresh beside real download index startup, nothing forced (host, temporary probe) | 2 of 40 deadlock | 0 of 32 |
| `StartupDeadlockDeviceTest`, Android 14 emulator | No first frame in 91 s, connection warnings logged | First frame drawn |

The 0 of 32 result alone would be weak evidence at that failure rate. The forced tests carry the proof.

Full host suite: 156 tests, 153 passed, 1 optional skip, 2 failures. Both failures are `ResponsivenessTest#rapidTabsKeepWindowAndIgnoreOldResults` on Android 11 and 14. They fail at the same line in the unmodified 1.5.43 source. Release lint: 0 errors, 53 warnings. R8 minification passed.

Android 14 software emulator, 480 by 640, 360 dpi, 200% font, debug build with the repair:

- Launches with 12 shows, 300 episodes, a saved current episode and a retained queue: cold, return from background, after background process death, no network, and with feed servers that accept and then stall. All drew. No crash, ANR or connection warning was logged. Those launches had no default network. One cold launch with Wi-Fi connected was also checked by screenshot.
- Passed individually: `ContinuityDeviceTest` staleSocket, networkReturn, pauseDuringOutage, timerDuringOutage and offline. `CellularDeviceTest#transport`. `LocalEpisodesDeviceTest`. `PlaybackDeviceTest` upgradedLengthlessMp3 (seek and skip) and b_downloadCompletes. `OfflineRestartDeviceTest`. `BackgroundDeviceTest#serviceRecreation`.
- `networkReturn` first failed because the emulator does not rejoin Wi-Fi by itself. It passed once a host script reconnected it.
- `b_downloadCompletes` and `serviceRecreation` time out on an empty profile, because the app does not start its playback service without a saved episode. They pass when run after another playback test without clearing data.

The aosp_atd image disables drawing. Run `adb shell setprop debug.hwui.drawing_enabled 1` before taking screenshots. Without KVM, also set `ro.hw_timeout_multiplier` to 20 as root and restart the framework, or `system_server` restarts repeatedly.

Not tested: the physical Qin F21 Pro or DumberOS, a running Android 11 system (the API 30 emulator kept crashing without KVM, so Android 11 is covered by host tests only), a release-signed build, and an in-place upgrade.

## Before a release

1. Raise `versionCode` above 75.
2. Build with the original key in `signing/`. The certificate SHA-256 must be `8063ea3ff4c899d381e1017551a521843d7d56ee08c8b73dca3e8b6eb8e6ddae`. An APK signed with any other key cannot update an existing installation, and uninstalling to get around that deletes local data.
3. Repeat the signed upgrade and data preservation check from 1.5.42 and 1.5.43.
