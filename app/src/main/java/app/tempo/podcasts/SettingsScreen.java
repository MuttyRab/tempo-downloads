package app.tempo.podcasts;

import static app.tempo.podcasts.Visuals.*;

import android.app.AlertDialog;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.view.*;
import android.widget.*;
import java.util.*;

final class SettingsScreen {
  private SettingsScreen() {}

  static void render(MainActivity a) {
    ScrollView scroll = new ScrollView(a);
    scroll.setFillViewport(true);
    LinearLayout content = a.vertical();
    a.padding(content, 16, 4, 16, 20);
    scroll.addView(content);
    a.body.addView(scroll, new FrameLayout.LayoutParams(-1, -1));
    if (a.settingsGroup.isEmpty()) {
      hub(a, content, "Playback", "Speed, silence, skip buttons and sleep", "play");
      hub(a, content, "Controls & gestures", "Swipes and Up next behavior", "queue");
      hub(a, content, "Ready ahead", "Preloading and temporary audio cache", "clock");
      hub(a, content, "Downloads & data", "Offline listening and artwork", "download");
      hub(a, content, "Library & appearance", "Import, backup and your theme", "library");
      hub(a, content, "Refresh & discovery", "Latest episodes and recommendations", "search");
      hub(a, content, "Your phone", "Background reliability and keypad", "headphones");
      hub(a, content, "About", "Privacy and open-source notices", "notes");
      return;
    }
    switch (a.settingsGroup) {
      case "Playback":
        group0(a, content);
        break;
      case "Ready ahead":
        group1(a, content);
        break;
      case "Downloads & data":
        group2(a, content);
        break;
      case "Library & appearance":
        group3(a, content);
        break;
      case "Your Qin F21 Pro":
      case "Your phone":
        group4(a, content);
        break;
      case "About":
        group5(a, content);
        break;
      case "Controls & gestures":
        controls(a, content);
        break;
      case "Refresh & discovery":
        discovery(a, content);
        break;
    }
  }

  static void hub(
      MainActivity a, LinearLayout content, String title, String description, String icon) {
    action(a, content, title, description, icon, "settings:" + title, () -> {
      a.settingsGroup = title;
      a.render();
    });
  }

  static void controls(MainActivity a, LinearLayout content) {
    action(
        a,
        content,
        "Swipe right",
        a.store.prefs.getString("swipe_queue", "next").equals("next") ? "Play next" : "Play last",
        () ->
            Visuals.dialog(a)
                .setTitle("Swipe right")
                .setItems(
                    new String[] {"Play next", "Play last"},
                    (d, n) -> {
                      a.store
                          .prefs
                          .edit()
                          .putString("swipe_queue", n == 0 ? "next" : "last")
                          .apply();
                      a.render();
                    })
                .show());
    action(
        a,
        content,
        "Swipe left",
        a.store.prefs.getString("swipe_left", "archive").equals("archive")
            ? "Archive episode"
            : "Star episode",
        () ->
            Visuals.dialog(a)
                .setTitle("Swipe left")
                .setItems(
                    new String[] {"Archive episode", "Star episode"},
                    (d, n) -> {
                      a.store
                          .prefs
                          .edit()
                          .putString("swipe_left", n == 0 ? "archive" : "star")
                          .apply();
                      a.render();
                    })
                .show());
    action(
        a,
        content,
        "Player gestures",
        "Swipe up on the mini player to open it. Swipe down on the player details to minimize"
            + " while your episode keeps playing.",
        () ->
            a.longText(
                "Player gestures",
                "Swipe episode rows right to queue, or remove them if already queued. Swipe left to"
                    + " archive or star. An Undo button lets you reverse a row swipe.\n\n"
                    + "Pull a list down to check for new releases. Long press an episode for every"
                    + " action, including playlist and queue ordering. All actions also work with"
                    + " the keypad."));
    toggle(
        a,
        content,
        "Delete archived downloads",
        "Saved audio is removed after the Undo window. The playing episode is kept.",
        "delete_archived",
        false,
        null);
  }

  static void discovery(MainActivity a, LinearLayout content) {
    toggle(
        a,
        content,
        "Live feed checks",
        "While Tempo is open, check followed feeds for new episodes. Always yields to audio.",
        "live_updates",
        true,
        null);
    action(
        a,
        content,
        "Check interval",
        a.store.prefs.getInt("live_refresh_minutes", 1) + " minutes while open",
        () ->
            Visuals.dialog(a)
                .setTitle("Check followed feeds")
                .setItems(
                    new String[] {
                      "Every minute", "Every 5 minutes", "Every 15 minutes", "Every 30 minutes"
                    },
                    (d, n) -> {
                      a.store
                          .prefs
                          .edit()
                          .putInt("live_refresh_minutes", new int[] {1, 5, 15, 30}[n])
                          .apply();
                      a.render();
                    })
                .show());
    action(
        a,
        content,
        "Refresh now",
        "Check every followed RSS feed for its newest episodes",
        a::refresh);
    toggle(
        a,
        content,
        "Personal recommendations",
        "Rank public catalog results on this device from listening and followed-show topics."
            + " History and private feed URLs stay here.",
        "recommendations",
        true,
        () -> {
          TempoApp.get().discovery.invalidateProfile();
        });
    action(
        a,
        content,
        "Reset hidden recommendations",
        "Show podcasts you marked as not interested again",
        () -> {
          a.store.prefs.edit().remove("discover_hidden").apply();
          a.toast("Hidden recommendations reset");
        });
    action(
        a,
        content,
        "Discovery sources",
        "fyyd, gPodder community favorites and Apple search",
        () ->
            a.longText(
                "Discovery & privacy",
                "Browse public podcasts through fyyd and the open-source gPodder service. Search"
                    + " uses Apple's podcast directory. Public images come from their publishers or"
                    + " directory artwork servers.\n\n"
                    + "Recommendations are ranked on this device using listening and followed-show"
                    + " topics. Only broad topic searches go to the directory; your listening"
                    + " history and private feed URLs are never uploaded. Turn personal"
                    + " recommendations off to browse public selections only.\n\n"
                    + "Discovery results are cached for offline browsing. Every artwork, catalog"
                    + " and feed request pauses when playback needs data."));
  }

  static void group0(MainActivity a, LinearLayout content) {
    toggle(
        a, content, "AirPods on Play",
        "Try to reconnect paired AirPods in the background when you tap Play.",
        AirPodsOnPlay.ENABLED, false, () -> {
          if (a.store.prefs.getBoolean(AirPodsOnPlay.ENABLED, false))
            AirPodsConnection.requestAccess(a);
          else a.airPodsOnPlay.clear();
        });
    action(
        a,
        content,
        "Background playback",
        BackgroundPlayback.status(a),
        () -> BackgroundPlayback.open(a));
    action(
        a,
        content,
        "Skip buttons",
        a.store.prefs.getInt("skip_back", 15)
            + " seconds back · "
            + a.store.prefs.getInt("skip_forward", 30)
            + " seconds forward",
        () ->
            Visuals.dialog(a)
                .setTitle("Skip buttons")
                .setItems(
                    new String[] {"Rewind interval", "Forward interval"},
                    (d, n) ->
                        a.number(
                            "Skip interval",
                            "Seconds",
                            a.store.prefs.getInt(
                                n == 0 ? "skip_back" : "skip_forward", n == 0 ? 15 : 30),
                            5,
                            300,
                            v -> {
                              a.store
                                  .prefs
                                  .edit()
                                  .putInt(n == 0 ? "skip_back" : "skip_forward", v)
                                  .apply();
                              a.toast(
                                  "Saved. Notification skip buttons update after the player"
                                      + " restarts.");
                              a.render();
                            }))
                .show());
    action(
        a,
        content,
        "Default speed",
        a.store.prefs.getFloat("speed", 1f) + "×",
        () -> {
          float[] speeds = {.5f, .75f, 1, 1.1f, 1.25f, 1.5f, 1.75f, 2, 2.5f, 3};
          String[] labels = new String[speeds.length];
          for (int i = 0; i < labels.length; i++) labels[i] = speeds[i] + "×";
          Visuals.dialog(a)
              .setTitle("Default playback speed")
              .setItems(
                  labels,
                  (d, n) -> {
                    a.store.prefs.edit().putFloat("speed", speeds[n]).apply();
                    changed(a);
                  })
              .show();
        });
    toggle(
        a,
        content,
        "Skip silence",
        "Reduce quiet gaps in speech",
        "silence",
        false,
        () -> {
          if (PlaybackService.active != null) PlaybackService.active.settingsChanged();
        });
    toggle(
        a,
        content,
        "Voice boost",
        "Amplify quiet voices; availability depends on your device",
        "boost",
        false,
        () -> {
          if (PlaybackService.active != null) PlaybackService.active.settingsChanged();
        });
    toggle(
        a,
        content,
        "Continue through queue",
        "Play the next queued episode automatically",
        "autoplay",
        true,
        null);
    toggle(
        a,
        content,
        "Delete played downloads",
        "Remove saved audio when an episode finishes",
        "delete_played",
        false,
        null);
    action(a, content, "Sleep timer", "Off, minutes, or end of episode", a::sleepMenu);
  }

  static void group1(MainActivity a, LinearLayout content) {
    toggle(
        a,
        content,
        "Smart preloading",
        "Prepare episode beginnings; pause when playback needs data",
        "preload",
        true,
        () -> {
          if (!a.store.prefs.getBoolean("preload", true)) a.audio.cancelWarm();
        });
    toggle(
        a,
        content,
        "Preload on mobile data",
        "On by default · uses your cache limit and yields to playback",
        "mobile_preload",
        true,
        () -> {
          if (!a.audio.canWarm()) a.audio.cancelWarm();
          else a.audio.preloadLibrary();
        });
    action(
        a,
        content,
        "Episodes to prepare",
        a.store.prefs.getInt("preload_count", 4) + " queued episodes",
        () ->
            a.number(
                "Episodes to prepare",
                "Episodes",
                a.store.prefs.getInt("preload_count", 4),
                1,
                20,
                v -> {
                  a.store.prefs.edit().putInt("preload_count", v).apply();
                  a.render();
                }));
    action(
        a,
        content,
        "Audio per episode",
        a.store.prefs.getInt("head_mb", 4) + " MB of the beginning",
        () ->
            a.number(
                "Preload per episode",
                "Megabytes",
                a.store.prefs.getInt("head_mb", 4),
                1,
                32,
                v -> {
                  a.store.prefs.edit().putInt("head_mb", v).apply();
                  a.render();
                }));
    TextView cacheUsage =
        action(
            a,
            content,
            "Temporary audio cache",
            "Calculating cache usage…",
            () ->
                Visuals.dialog(a)
                    .setTitle("Temporary audio cache")
                    .setMessage(
                        "Recently streamed and preloaded audio uses a bounded cache. The oldest"
                            + " chunks are removed when it fills. Android may clear temporary cache"
                            + " under storage pressure. Your offline downloads are stored"
                            + " separately.\n\n"
                            + "Changes to the cache limit apply after restarting Tempo.")
                    .setItems(
                        new String[] {
                          "128 MB", "256 MB", "512 MB", "1 GB", "2 GB", "Clear temporary audio"
                        },
                        (d, n) -> {
                          if (n == 5) {
                            a.repo.async(
                                () -> {
                                  a.audio.clearStream();
                                  return true;
                                },
                                (x, e) -> {
                                  if (e != null) a.error(e);
                                  else {
                                    a.toast("Temporary cache cleared");
                                    a.render();
                                  }
                                });
                          } else {
                            a.store
                                .prefs
                                .edit()
                                .putInt("cache_mb", new int[] {128, 256, 512, 1024, 2048}[n])
                                .apply();
                            a.toast("Cache limit saved; applies after restarting Tempo");
                            a.render();
                          }
                        })
                    .show());
    a.loadRows(
        "storage:stream",
        () -> a.audio.streamBytes(),
        bytes ->
            cacheUsage.setText(
                AudioEngine.formatBytes(bytes)
                    + " used · "
                    + a.store.prefs.getInt("cache_mb", 512)
                    + " MB limit"));
  }

  static void group2(MainActivity a, LinearLayout content) {
    toggle(
        a,
        content,
        "Download on Wi-Fi only",
        "Pause and resume automatically as networks change",
        "wifi_downloads",
        true,
        a.audio::applyRequirements);
    toggle(
        a,
        content,
        "Automatic downloads",
        "Enable per show from its settings; refresh checks every 6 hours",
        "auto_download",
        false,
        a::scheduleAutoDownloads);
    action(
        a,
        content,
        "Auto-download limit",
        a.store.prefs.getInt("auto_count", 2) + " latest unplayed per show",
        () ->
            a.number(
                "Automatic download count",
                "Episodes per show",
                a.store.prefs.getInt("auto_count", 2),
                1,
                10,
                v -> {
                  a.store.prefs.edit().putInt("auto_count", v).apply();
                  a.render();
                }));
    int budget = a.store.prefs.getInt("auto_budget_mb", 0);
    TextView budgetSummary = action(
        a,
        content,
        "Auto-download storage budget",
        budget == 0 ? "Unlimited · manual downloads are separate"
            : AudioEngine.formatBytes(budget * AudioEngine.MIB) + " · estimated offline usage",
        () -> {
          int[] choices = {0, 128, 256, 512, 1024, 2048, 4096};
          String[] labels = new String[choices.length];
          int selected = 0;
          labels[0] = "Unlimited";
          for (int i = 1; i < choices.length; i++) {
            labels[i] = AudioEngine.formatBytes(choices[i] * AudioEngine.MIB);
            if (choices[i] == budget) selected = i;
          }
          Visuals.dialog(a)
              .setTitle("Auto-download storage budget")
              .setSingleChoiceItems(labels, selected, (dialog, index) -> {
                a.store.prefs.edit().putInt("auto_budget_mb", choices[index]).apply();
                dialog.dismiss();
                a.render();
              })
              .setNegativeButton("Cancel", null)
              .show();
        });
    budgetSummary.setTag("storage:auto-budget");
    TextView budgetHint = a.text(
        "A budget skips automatic downloads with unknown sizes. Manual downloads are still available.",
        12, MUTED);
    a.padding(budgetHint, 16, 0, 16, 8);
    content.addView(budgetHint);
    int days = a.store.prefs.getInt(AudioEngine.RETENTION_DAYS, 0);
    action(a, content, "Played auto-downloads",
        days == 0 ? "Keep all" : "Remove after " + days + " days",
        () -> {
          int[] choices = {0, 7, 14, 30};
          String[] labels = {"Keep all", "After 7 days", "After 14 days", "After 30 days"};
          int selected = 0;
          for (int i = 1; i < choices.length; i++) if (choices[i] == days) selected = i;
          Visuals.dialog(a)
              .setTitle("Played auto-downloads")
              .setSingleChoiceItems(labels, selected, (dialog, index) -> {
                a.store.prefs.edit().putInt(AudioEngine.RETENTION_DAYS, choices[index]).apply();
                dialog.dismiss();
                a.render();
              })
              .setNegativeButton("Cancel", null)
              .show();
        });
    TextView retentionHint = a.text(
        "Keeps manual, starred and queued episodes, plus downloads from older versions.", 12, MUTED);
    a.padding(retentionHint, 16, 0, 16, 8);
    content.addView(retentionHint);
    TextView savedUsage =
        action(
            a,
            content,
            "Saved offline",
            "View downloads",
            () -> {
              a.filter = "downloads";
              a.go("episodes");
            });
    toggle(
        a,
        content,
        "Artwork on mobile data",
        "Small, cached images; always pauses for audio",
        "artwork_mobile",
        true,
        null);
    action(
        a,
        content,
        "Refresh followed feeds",
        "Conditional requests reuse unchanged feeds",
        a::refresh);
    a.loadRows(
        "storage:offline",
        () -> a.audio.offlineBytes(),
        bytes -> savedUsage.setText(AudioEngine.formatBytes(bytes) + " · view downloads"));
  }

  static void group3(MainActivity a, LinearLayout content) {
    action(
        a,
        content,
        "Import from Pocket Casts",
        "Bring over followed shows using OPML",
        a::importGuide);
    action(a, content, "Export followed shows", "Portable OPML file", () -> a.export(false));
    action(
        a,
        content,
        "Back up listening data",
        "Shows, progress, stars, playlists, queue and bookmarks",
        () -> a.export(true));
    action(a, content, "Restore listening backup", "Merge a Tempo JSON backup", () -> a.pick(true));
    action(a, content, "Delete listening history", "Keep total hours", null,
        "settings:delete-history", () -> Visuals.dialog(a)
            .setTitle("Delete listening history?")
            .setMessage("Tempo will stop playback and permanently clear episode progress, played"
                + " history, bookmarks, recent searches and listening-based recommendations."
                + " Your total hours listened stays. Followed shows, downloads, stars, playlists"
                + " and queue stay.\n\nFiles you exported and words remembered by your keyboard"
                + " are outside Tempo and are not deleted.")
            .setPositiveButton("Delete history", (dialog, which) -> a.deleteListeningHistory())
            .setNegativeButton("Cancel", null).show());
    action(
        a,
        content,
        "Appearance",
        a.store.prefs.getString("theme", "light"),
        () ->
            Visuals.dialog(a)
                .setTitle("Appearance")
                .setItems(
                    new String[] {"Light", "Dark", "Match device"},
                    (d, n) -> {
                      a.store
                          .prefs
                          .edit()
                          .putString("theme", new String[] {"light", "dark", "system"}[n])
                          .apply();
                      a.recreate();
                    })
                .show());
  }

  static void group4(MainActivity a, LinearLayout content) {
    action(
        a,
        content,
        "Keypad shortcuts",
        "Touch is optional",
        () ->
            a.longText(
                "Keypad shortcuts",
                "D-pad: move focus\n"
                    + "Center / Enter: select focused control\n"
                    + "1: Listen\n"
                    + "2: Shows\n"
                    + "3: Queue\n"
                    + "4: Rewind 15 seconds\n"
                    + "5: Play / pause\n"
                    + "6: Forward 30 seconds\n"
                    + "0: Now playing\n"
                    + "*: Playback speed\n"
                    + "#: Sleep timer\n"
                    + "Menu: More actions\n"
                    + "Back: Previous screen\n\n"
                    + "Shortcuts are disabled while you type in a text field. Long press an episode"
                    + " to open its actions."));
    long listened = a.store.prefs.getLong("listened_ms", 0),
        audio = a.store.prefs.getLong("audio_ms", 0);
    action(
        a,
        content,
        "Listening statistics",
        MainActivity.time(listened)
            + " listened · "
            + MainActivity.time(Math.max(0, audio - listened))
            + " saved at speed",
        () ->
            a.longText(
                "Listening statistics",
                "Time spent listening: "
                    + MainActivity.time(listened)
                    + "\nAudio played at your selected speed: "
                    + MainActivity.time(audio)
                    + "\nTime saved by faster playback: "
                    + MainActivity.time(Math.max(0, audio - listened))
                    + "\n\n"
                    + "These local statistics count active playback. Silence skipping is not"
                    + " included in the time-saved estimate."));
    action(
        a,
        content,
        "Playback diagnostics",
        "See what the player is actually doing",
        () -> {
          PlaybackService s = PlaybackService.active;
          Models.Episode e = a.currentEpisode();
          String status =
              s == null
                  ? "Playback service inactive"
                  : "Startup preparation: "
                      + (s.firstAudioMs() < 0 ? "Not measured" : s.firstAudioMs() + " ms")
                      + "\nRebuffer events this session: "
                      + s.bufferEvents()
                      + "\nBuffered ahead: "
                      + MainActivity.time(
                          Math.max(
                              0, s.player.getBufferedPosition() - s.player.getCurrentPosition()))
                      + "\nPlayback state: "
                      + s.player.getPlaybackState();
          a.longText(
              "Playback diagnostics",
              status
                  + "\nTemporary audio: "
                  + AudioEngine.formatBytes(a.audio.streamBytes())
                  + "\nOffline audio: "
                  + AudioEngine.formatBytes(a.audio.offlineBytes())
                  + "\n\n"
                  + "Startup measures player readiness rather than the exact moment sound leaves"
                  + " the speaker. Buffering depends on the publisher, audio bitrate and available"
                  + " connection.");
        });
  }

  static void group5(MainActivity a, LinearLayout content) {
    TextView about =
        a.text(
            "A native RSS podcast player. No account, ads, analytics, or subscription required."
                + " Audio streams directly from the publisher. Podcast search uses Apple’s public"
                + " directory. Discover uses fyyd and gPodder. Recommendations stay on this"
                + " device.",
            13,
            MUTED);
    about.setLineSpacing(a.d(3), 1);
    content.addView(about);
    a.gap(content, 12);
    action(
        a,
        content,
        "Open-source notices",
        "AndroidX Media3, WorkManager, OkHttp and dependencies",
        () -> licenses(a));
  }

  static void licenses(MainActivity a) {
    try (java.io.InputStream in = a.getAssets().open("licenses.txt")) {
      a.longText("Open-source notices", Repository.readBounded(in, 256 * 1024));
    } catch (java.io.IOException e) {
      a.error(e);
    }
  }

  static void changed(MainActivity a) {
    if (PlaybackService.active != null) PlaybackService.active.settingsChanged();
    a.render();
  }

  static void section(MainActivity a, LinearLayout content, String title) {
    a.gap(content, a.compact() ? 12 : 20);
    content.addView(a.heading(title, 19));
    a.gap(content, 4);
  }

  static TextView action(
      MainActivity a, LinearLayout content, String heading, String desc, Runnable click) {
    return action(a, content, heading, desc, null, null, click);
  }

  static TextView action(
      MainActivity a, LinearLayout content, String heading, String desc, String icon,
      Runnable click) {
    return action(a, content, heading, desc, icon, null, click);
  }

  private static TextView action(
      MainActivity a, LinearLayout content, String heading, String desc, String icon, String tag,
      Runnable click) {
    LinearLayout row = a.horizontal();
    a.padding(row, 0, 11, 0, 11);
    row.setMinimumHeight(a.d(56));
    row.setFocusable(true);
    row.setTag(tag);
    row.setBackground(touch(a, Color.TRANSPARENT, 10));
    if (icon != null) {
      Icon tile = new Icon(a, icon, ACCENT);
      tile.setBackground(shape(SELECTED, 10, a));
      tile.glyphScale = .57f;
      tile.setFocusable(false);
      tile.setClickable(false);
      tile.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
      LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(a.d(36), a.d(36));
      lp.setMarginEnd(a.d(12));
      row.addView(tile, lp);
    }
    LinearLayout copy = a.vertical();
    copy.addView(a.title(heading, 16));
    a.gap(copy, 2);
    TextView detail = a.text(desc, 13, MUTED);
    copy.addView(detail);
    row.addView(copy, new LinearLayout.LayoutParams(0, -2, 1));
    Icon arrow = new Icon(a, "chevron", MUTED);
    arrow.glyphScale = .60f;
    arrow.setFocusable(false);
    arrow.setClickable(false);
    arrow.setBackground(null);
    arrow.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
    row.addView(arrow, new LinearLayout.LayoutParams(a.d(20), a.d(36)));
    row.setOnClickListener(v -> click.run());
    content.addView(row);
    View rule = a.line();
    if (icon != null) ((LinearLayout.LayoutParams) rule.getLayoutParams()).setMarginStart(a.d(48));
    content.addView(rule);
    return detail;
  }

  static void toggle(
      MainActivity a,
      LinearLayout content,
      String heading,
      String desc,
      String key,
      boolean def,
      Runnable after) {
    LinearLayout row = a.horizontal();
    a.padding(row, 0, 8, 0, 8);
    LinearLayout copy = a.vertical();
    a.padding(copy, 0, 0, 8, 0);
    copy.addView(a.title(heading, 16));
    a.gap(copy, 2);
    copy.addView(a.text(desc, 13, MUTED));
    row.addView(copy, new LinearLayout.LayoutParams(0, -2, 1));
    Switch toggle = new Switch(a);
    toggle.setContentDescription(heading);
    toggle.setChecked(a.store.prefs.getBoolean(key, def));
    toggle.setMinHeight(a.d(48));
    toggle.setMinWidth(a.d(48));
    int[][] states = {{android.R.attr.state_checked}, {}};
    int offTrack = androidx.core.graphics.ColorUtils.blendARGB(LINE, MUTED, .42f);
    toggle.setThumbTintList(new ColorStateList(states, new int[] {ON_PRIMARY, SURFACE}));
    toggle.setTrackTintList(new ColorStateList(states, new int[] {PRIMARY, offTrack}));
    toggle.setOnCheckedChangeListener(
        (v, checked) -> {
          a.store.prefs.edit().putBoolean(key, checked).apply();
          if (after != null) after.run();
        });
    row.addView(toggle);
    content.addView(row);
    content.addView(a.line());
  }
}
