# Tempo Android

**This branch is unreleased work.** It is Tempo 1.5.44 (76), the 1.5.43 recovery hotfix plus a startup-freeze repair. No APK has been signed from it. See the [release steps](hotfix/RELEASE-1.5.44.md), [startup repair](hotfix/startup-freeze.md) and [recovery hotfix](hotfix/README.md) notes.

The published APK is still [signed Tempo 1.5.42](https://raw.githubusercontent.com/MuttyRab/tempo-downloads/main/Tempo-1.5.42.apk), without either repair. Its SHA-256 is `6d5ba6f0ee2d2d1e389c0a3b42b21191f7406536f2ade09c543c06d6da39a211`. Install updates over your existing signed Tempo installation. Do not uninstall first.

This repository contains the Android project, resources, build scripts, and tests. Private signing materials and captures are excluded.

See [playback results](verification/results.md), [reproduction steps](verification/README.md) and [raw samples](verification/measurements.txt). Release signing assets are excluded.

## Historical release notes

# Tempo 1.5.16 background AirPods reconnect — December 3, 2026

With **Settings → Playback → AirPods on Play** enabled, Play starts audio immediately and tries to reconnect the paired AirPods in the background. If the connection succeeds, Android can move the audio to the earbuds. If it fails, audio continues on the current output.

---

# Tempo 1.5.15 headset skip precedence — December 3, 2026

An explicit Android media skip takes precedence over unfinished headset taps. This prevents a skip from also starting or pausing an episode or jumping a second time when Android sends both kinds of input.

---

# Tempo 1.5.14 repeated reconnects — December 2, 2026

After an episode has started, repeated automatic reconnects target 20 seconds of audio at your selected playback speed before resuming. The first reconnect still targets 12 seconds. The extra reserve gives playback more room when a weak connection keeps dropping. Normal starts keep the fast startup threshold.

---

# Tempo 1.5.13 AirPods on Play — November 29, 2026

Pair your AirPods in Android first. In Tempo, turn on **Settings → Playback → AirPods on Play** and allow Nearby devices if Android asks. Keep “AirPods” in the device’s Bluetooth name. When you tap Play in Tempo, it uses a ready AirPods media route or asks Android to reconnect to a single matching paired device. The episode begins when Tempo detects the route. If the headset is out of range or the Android build rejects the request, use **Bluetooth settings** and return to Tempo once connected. **Play on current output** bypasses the check for that tap.

The reconnect request is best effort because it uses an Android Bluetooth implementation API that varies by firmware. Tempo uses Android’s regular media routing and offers system settings when the route is unavailable. The setting applies to taps inside Tempo, including Play all and the mini-player. Cancel keeps Up Next intact.

---

# Tempo 1.5.12 stale-history barrier — November 29, 2026

Tempo now invalidates RSS, discovery, topic-search and recommendation work that began before **Delete listening history**. A delayed publisher or catalog response cannot finish afterward and recreate a browsed feed or personalized recommendation. Public cached discovery sections remain available; followed shows and explicit library choices remain unchanged.

A real delayed-RSS regression test deletes history while the response is in flight, then releases it and verifies that neither its show nor episode is written. 113 host checks passed, one optional check skipped, release lint had zero errors and 51 warnings, and the signed versionCode 44 APK retained the original certificate. No playback buffer, cache, download or network-priority setting changed.

---

# Tempo 1.5.11 private history reset — November 29, 2026

Tempo now has one interruption-safe **Delete listening history** action under Library & appearance. It clears Tempo-owned progress, played history, bookmarks, recent in-app searches, current/recovery state, browsing-only feed records, recommendations and last-played artwork color while keeping aggregate hours listened. Followed shows, downloads, stars, archives, playlists, queue and settings remain. An epoch rejects stale saved UI state, and an unfinished reset resumes before playback recovery on the next app launch.

112 host checks passed, one optional check skipped, release lint had zero errors, and the signed versionCode 43 APK retained the original certificate. No Android emulator or physical device ran in this release pass; F21/DumberOS process-death behavior remains unverified.

---

# Tempo 1.5.10 pause-safe completion — November 23, 2026

1.5.10 / code 42 prevents a late end-of-episode callback from undoing Pause and consuming the next queued episode. Completion now requires both retained playback intent and the player playWhenReady flag. This also protects paused seek/skip boundaries. Normal active completion still marks the first episode played and starts the queued episode. Explicit skip-ending and sleep handling continue through their existing paths.

The new regression failed against 1.5.9: after a session Pause followed by the terminal callback, the current episode changed from the first fixture to the queued fixture and playback resumed. The active-completion control case already passed. After the fix, both cases pass, checking current episode, pause intent, played state and queue membership.

110 host checks passed; 1 optional check skipped. Release lint: zero errors and 50 warnings. Full checks retain the recovery, bandwidth priority, headset commands, playlist next/last actions, search editing, migration and narrow/large-font design coverage. The 1.5.9 gradients, 80dp tabs, larger icons, clean player time row, theme icons, cache reuse and mobile preload defaults are preserved. No database schema, settings defaults, buffer thresholds or network priority rules changed.

Android 14 emulator upgraded the original-key signed APK from code 41 to code 42 while preserving firstInstallTime. PASS PlaybackPathDeviceTest#pauseWinsOverLateCompletionAndActivePlaybackStillAdvances. The new debug instrumentation decodes native 128 kbps MP3 audio, pauses through MediaController, replays a terminal callback at the service boundary, verifies that pause and the queue survive, resumes explicitly, then replays active completion and verifies native playback of the next queued episode. Those terminal events are deliberately replayed; this is not proof of every real decoder/network timing or physical AirPods behavior. Debug instrumentation exercises the same source; the signed release upgrade is checked separately. Physical Qin F21 Pro/DumberOS, Unihertz, AirPods and cellular reception remain unverified. No zero-buffering or full Pocket Casts parity claim is made. The earlier native compositor-capture limitation and failed audio-clock criteria remain in the retained history.

---

# Tempo 1.5.9 larger tabs and shared gradient — November 23, 2026

**Latest user design direction:** keep the artwork-derived palette, restore a clearly visible gradient throughout the app, make bottom tabs substantially larger, use consistent surfaces and controls, and remove the buffering countdown below the player progress bar. This supersedes the earlier very-neutral page backgrounds. Preserve all audio priority and recovery repairs.

1.5.9 / code 41 uses a shared three-stop artwork-colored gradient across all screens, matching tonal cards, a bordered gradient mini-player, matching selected states and dialog widgets. Static native gradients add no blur, animation, image decoding or network work. Dominant-color sampling and playback-first artwork transfers stay bounded as in 1.5.8. Bottom tabs have an 80dp minimum height, 36dp icon area (about 31dp drawn glyphs), stronger 14/15sp bold labels and a full-tab selected surface. The old large-font 11sp label reduction is removed. At 240dp and maximum font scale a native condensed bold face preserves the larger text without ellipsis. Very short windows with enlarged text hide only the secondary mini-player show-name line; its accessible label retains both episode and show names.

The player time row contains only elapsed and remaining time. The numerical buffered-ahead counter and normal-state status text are removed. Brief connection/error feedback is placed by the episode metadata when needed. Playback recovery, seeking, buffer sizing and foreground network priority are unchanged. Original PlaybackService, AudioEngine, PlaybackPriority and PodcastLoadControl files remain byte-identical to 1.5.8.

108 host checks passed; 1 optional check skipped. Release lint: zero errors and 50 warnings. Tests enforce 80dp tabs, larger glyphs, no label ellipsis at 240/280/320dp and 1/1.3/1.5/2 font scales, readable contrast across 360 light/dark artwork hue/saturation combinations, a shared gradient across major screens, and a two-label player time row without a countdown. The first UI pass caught large-font tab clipping; the corrected labels retain their size and fit. Host-rendered warm/cool palettes, light/dark modes and tiny-phone layouts were inspected. Earlier build/check processes hit memory limits; validation now uses one worker and isolated bounded test JVMs with the same pinned tool versions.

Android 14 emulator upgraded the signed APK from code 40 to code 41 while preserving firstInstallTime. NOT PASSED ArtworkThemeDeviceTest. PASS PlaybackPathDeviceTest#failedControllerCanRetryThroughTheNormalPlayAction. The native artwork UI scenario stopped at its first screenshot: UiAutomation.takeScreenshot returned null in the software emulator. Initial cached artwork color, 80dp tab height, 36dp icon area and gradient assertions passed before that capture. Native editing-deferral and palette-recreation assertions were not reached. Fix or replace compositor capture before repeating that UI scenario; host renders and palette checks passed. Debug instrumentation exercises the same source; the signed release update is checked separately. Physical Qin F21 Pro/DumberOS, Unihertz, AirPods and real cellular reception remain unverified. No zero-buffering or complete Pocket Casts parity claim is made. Historical failed audio-clock criteria remain unchanged in retained verification history.

---

# Tempo 1.5.8

Validation for this release: 107 host checks passed; one optional check skipped. Release lint has zero errors and 50 warnings. Signature matches the original release identity. Native Android validation was blocked by a 180-second timeout installing the existing 1.5.7 baseline, before candidate or instrumentation checks ran. Physical Qin F21 Pro/DumberOS, Unihertz and AirPods behavior remains unverified.

A native Android RSS podcast player focused on fast startup, bounded preloading, resilient streaming, offline playback and small phones with physical keypads. The UI is Android Views, not a website or a WebView. Android 8.0+; compact layouts cover Qin F21 Pro/DumberOS and Unihertz Atom/Atom L on Android 11.

## Latest update

1.5.8 restores the earlier Pods presentation: compact bold heading, rounded folder/episode toolbar, one-tap artwork grid/list switch, and bold show captions with the earlier fallback cover treatment. Layout and ordering options remain in the top menu and on a long press of the layout switch. Saved grid/list, folders and ordering preferences are retained.

The whole app now takes a restrained palette from the current or last-played episode artwork. A background worker samples at most 576 pixels from the already-decoded image; it performs no HTTP requests, image decoding, feed lookups or audio-cache operations. It keeps only the latest pending sample. It stores one color plus an artwork-URL hash locally for the next launch, ignores stale artwork completions, and uses muted neutral surfaces with the artwork hue for playback fills, selection, focus, switches and native dialogs. Missing artwork retains the last usable color. Both themes enforce 4.5:1 text contrast. Palette changes wait during editing, scrolling, seeking and dialogs. This explicitly supersedes the older fixed teal design direction.

Play all now uses a font-scaled, vertically centered white play glyph on a contrast-checked artwork-colored fill. It respects Android high-contrast text; the app does not disable that system accessibility setting. At the smallest width with the largest fonts the label remains accessible without an extra icon competing for space.

1.5.7 saves a pending episode ID when Android recreates the Activity before the controller is connected. It restores the latest saved episode data and reasserts audio priority while reconnecting. Deleted episodes do not produce a dangling request. The playback repairs are preserved; 1.5.8 replaces the temporary fixed teal palette at the user’s request.

The 1.5.6 repair replaces white and graphite primary controls with teal in both themes. A failed or cancelled controller connection no longer prevents subsequent Play taps from connecting. Audio loading keeps exclusive network priority even with a buffered reserve; background transfers resume when audio loading stops with enough reserve. The compact player keeps its status visible beside the time labels.

Android controllers using next/previous media-item commands now use the configured time skips, matching the headset media keys. Controller availability updates retain those mappings as the episode loads or is cleared.

Cancelling preloading also cancels work waiting in the background queue. A fresh preload request can still run afterward.

Turning off mobile-data preloading cancels an active preload on a metered network immediately.

Selecting the current episode after playback stops resumes the loaded position, even when the episode list still has older progress.

Now Playing centers a larger square cover on tall screens and uses a compact thumbnail beside the title on smaller phones. A static neutral gradient and matching mini-player follow the shared artwork palette. The player continues to use Tempo's artwork cache and playback-aware downloader.

Shows, Playlists, Discover and Profile organize the app. Playlists include New Releases (unfinished episodes from the last14days), In Progress, Starred, and custom manual/smart lists. Smart rules combine followed shows, date, played/in-progress state, duration, stars and completed downloads. Play-all can save the current queue before replacing it. Archive/unarchive, an Archived filter, configurable queue/archive/star swipes and six-second Undo support everyday listening. Pull down to check all followed RSS feeds; foreground conditional checks run every minute by default (configurable/off).

Settings use grouped native rows and matching light/dark dialogs. Artwork loads through a bounded, deduplicated memory/disk cache. Every auxiliary HTTP request remains cancellable through body consumption; RSS, artwork and public discovery pause whenever audio needs data. The current episode cover gets an auxiliary transfer slot when it needs the network, and a second slot can continue feed or catalog work. Playback notifications never start independent artwork downloads. The audio network client does not wait for auxiliary request slots.

Discover offers public fyyd selections, open-source gPodder community favorites, topic browsing, follow/hide/share, an offline catalog cache and local topic recommendations based on actual listening/followed shows. Only broad public topic queries leave the phone. Private feeds and listening events are never uploaded. Apple provides search and a topic fallback when fyyd is unavailable. Personalization has an off switch. This is local topic ranking, not a hosted AI recommendation service.


The four bottom tabs are larger and bold, the library has an artwork grid/list, and the mini player includes artwork and direct Up Next access. Episodes have explicit play controls and separate detail pages. The compact player groups Effects, Sleep, Notes and Queue beside a three-button transport. Followed shows open directly onto a first page of 60 lightweight episode records on the F21, with notes loaded on demand.

**Profile → Search your episodes** searches the saved library offline. **Discover → Search → Search options** switches between podcasts and saved episodes and optionally includes show notes. Local searches use a separate background reader so feed/network jobs cannot hold them up. Query, cursor and paging position are preserved.

**Profile → Background playback** shows Android battery restrictions, opens the relevant settings, and provides a copyable local playback report. Playback restores saved play intent after service recreation, keeps intentional pauses, reacts to network recovery and ignores late callbacks after shutdown. The actual F21/DumberOS firmware remains unverified.

On a show, open the episode filter menu to switch between newest and oldest first. Use **Next page** after the last visible episode and **Previous page** near the top of later pages. Filtering and show search start a new page sequence. Sorting is saved for each show.

**Settings → Downloads & data → Auto-download storage budget** limits automatic scheduling against estimated offline use and outstanding download sizes. A limited budget skips new automatic requests with unknown sizes. Manual downloads are available separately, and existing offline episodes stay saved when the budget changes.

**Settings → Downloads & data → Played auto-downloads** can remove old played automatic copies after 7, 14, or 30 days. The default is Keep all. Manual saves, starred episodes, Up Next, and the current episode are protected.

Open a followed show's menu and turn on **Autoqueue new episodes** to append new discoveries to Up Next after the initial feed sync. Automatic additions are limited to five per refresh and stop at 100 queued episodes. Removing an episode from Up Next stays effective through later refreshes.

See `FEATURE_AUDIT.md` for implemented/partial/pending features and `VERIFICATION.md` for actual checks. This is not a claim of full Pocket Casts feature parity.

Playlist rows have a dedicated Up Next button with **Play Next** and **Play Last**. These actions stay in the same order if the episode is already queued, with **Remove from queue** below them. Long-press the play button in an episode list to open the same choices. Shows has a direct podcast search button. While editing search, the toolbar, refresh notice and bottom controls make room for the search field and Clear. On Android 11 and newer, Tempo also checks the visible window when a keyboard shrinks it without reporting itself as visible.

Headset next/previous commands use the configured forward/back seek times. Play/pause gestures use the original input timestamps, so delayed delivery cannot merge separate presses. A single press toggles playback, a double press seeks ahead and a triple press seeks back. An explicit playback command takes precedence over a pending headset gesture.

## Playback design

- Media3 ExoPlayer in a MediaSessionService, with background/lock-screen/Bluetooth controls, audio focus and headphone disconnect handling.
- The initial playback target is 700 ms. After a stall Tempo targets 5 seconds of audio before resuming. The load window remains 60–300 seconds with a 12 MiB allocation target. Retries reuse the current position and back off until playback stabilizes.
- Reusable HTTP connection pool, automatic redirects, transient retry, bounded exponential recovery and persisted playback position. When Android validates an internet connection again, Tempo can bring a pending playback retry forward once per interruption.
- A 512 MiB LRU streaming cache. Tempo prepares up to four beginnings of up to 4 MiB each by default on Wi-Fi and mobile data. Preloading is configurable, capped at half the cache budget, runs serially, reuses cached ranges, and pauses when playback needs bandwidth.
- Persistent offline downloads use a separate non-evicting cache and a resumable Media3 DownloadManager. One download at a time. Existing streamed/preloaded chunks are reused when saving a full download, and background downloads pause when playback needs bandwidth. Wi-Fi-only downloads by default. Check available storage before adding a download.
- A cached beginning makes startup easier. A complete offline download is the reliable way to play without a working connection. No player can promise zero buffering when the source is unavailable or sustained bandwidth is insufficient.
- After repeated stalls, Tempo waits for more audio before resuming. The time spent waiting for data does not count as steady playback.

## Features

Direct RSS and Atom feeds; Apple directory search; Pocket Casts OPML followed-show import/export; shows and folders; local per-show and global offline episode search; unplayed/latest lists; progress/history; stars; queue ordering; play next; offline downloads; automatic per-show downloads; per-show speed and opening/ending skips; 0.5×–3× speed; silence skipping; optional device voice boost; sleep timers; bookmarks; publisher-supplied chapters and transcripts; share links; listening statistics; light/dark/system themes; JSON library backup/merge restore; data/cache controls; playback diagnostics; native touch/D-pad/keypad operation.

OPML transfers followed feeds, not Pocket Casts listening history or downloads. DRM-protected/private paid services requiring proprietary sign-in, cloud synchronization, Chromecast, Android Auto browsing, automatic transcription and smart-speaker integrations are not implemented. Publisher chapter/transcript metadata is used when available; content is not fabricated. Direct HTTP(S) private feed URLs are supported, including subscription tokens in their URLs. No analytics/account/backend is used.

## Qin F21 Pro controls

| Key | Action |
| --- | --- |
| D-pad / Center | Move focus / activate control |
| 1 / 2 / 3 | Listen / Shows / Queue |
| 4 / 5 / 6 | Rewind 15 seconds / Play-pause / Forward 30 seconds |
| 0 | Now playing |
| * / # | Speed / Sleep timer |
| Menu / Back | More actions / Previous screen |

Shortcuts are suppressed while editing text. Important transport controls stay outside the scrollable player details on short displays. Large text and landscape require device verification.

## Build

On a fresh managed Linux workspace with Java 21 available, `python3 scripts/bootstrap_toolchain.py` restores the pinned build tools from official checksum-verified archives. Then run `python3 scripts/build.py`. Standard Android Studio setups can instead use JDK 17+ (tested here with 21), Gradle 8.14.3, Android SDK platform/build-tools 35, and the Android SDK platform tools. Set `ANDROID_HOME`, create `local.properties` if needed, and run `./gradlew assembleRelease testDebugUnitTest lintRelease`. `scripts/build.py` is a convenience for the current managed environment and respects its proxy settings. `scripts/device_lab.py` keeps an emulator and adb inside the same execution sandbox for device tests.

Release signing keys and credentials are not included. Use `./gradlew :app:assembleDebug` for local builds; a debug APK cannot update the signed release in place.

## Licensing

AndroidX (including SwipeRefreshLayout), Media3, WorkManager, OkHttp, Okio, Guava, Kotlin and related dependencies use Apache License 2.0. See `LICENSES/Apache-2.0.txt` and `THIRD_PARTY_NOTICES.md`. Podcast audio, text, and artwork remain the respective publishers' content. The test MP3 is a synthetic tone created for this project.

For native checks, `python3 scripts/bootstrap_device_lab.py` installs official checksummed free emulator/platform-tools/API30 AOSP packages. Finish Gradle builds first, then start `scripts/device_lab.py`. The native test runner refuses physical devices and runs within the emulator's adb namespace. No user phone is erased for a test. The public test APK uses a synthetic artwork fixture; the production APK does not bundle publisher artwork.


## Search on Qin F21 Pro / DumberOS

1.2.2 supports the physical Back/Delete key after the selected keyboard has handled its own composition. Use the clear button to erase a query and keep typing. The search field stays pinned while the keyboard is open; bottom tabs and the mini-player return when it closes. Per-show search stays above the episode list. The app permits TT9 prediction and avoids fullscreen keyboard extraction.

The release passed52 automated checks and2 native Android14/TT9 search checks, plus an exact signed upgrade/launch. No physical DumberOS handset was connected. Background screen-off timing remains an explicit unresolved verification limit; see VERIFICATION.md for the retained failure. Install the signed APK as an update over your existing Tempo installation.


## Responsiveness update (1.3.0)

The library window stays in place during feed updates. Metadata lists load on a dedicated background reader; recent tab data appears immediately while the next snapshot loads. Refreshes preserve the visible content anchor and wait for touch scrolling to finish. A small status line replaces the overlay loading wheel. Show, grid, discover, playlist and episode rows reuse their views and artwork. Scrolling never queries the audio cache or download index. The initial library launch no longer starts a media service when there is no saved/current episode.

Swipe down over the full player's details to minimize it while audio continues. A down chevron replaces the close button; Settings uses a cog. The exact supplied light/dark ribbon artwork is packaged in theme-aware launcher aliases; Light/Dark follows Tempo's Appearance setting and Match device uses Android's night resources. Launcher refresh timing depends on the installed launcher. Icon changes use DONT_KILL_APP and leave the media service running.

Smart preloading and mobile-data preloading default to enabled. Existing explicit opt-outs remain respected. Bounded episode beginnings use the selected cache budget; offline download network settings remain separate. An active background preload connection is canceled when playback needs data. Search's TT9 physical Delete/Back handling and pinned search bar are retained.
