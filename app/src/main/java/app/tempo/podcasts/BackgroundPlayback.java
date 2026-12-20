package app.tempo.podcasts;

import static app.tempo.podcasts.Visuals.*;

import android.app.ActivityManager;
import android.app.AlertDialog;
import android.content.*;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.widget.*;

final class BackgroundPlayback {
  private BackgroundPlayback() {}

  static boolean restricted(Context c) {
    return Build.VERSION.SDK_INT >= 28
        && ((ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE))
            .isBackgroundRestricted();
  }

  static boolean unrestricted(Context c) {
    return !restricted(c)
        && ((PowerManager) c.getSystemService(Context.POWER_SERVICE))
            .isIgnoringBatteryOptimizations(c.getPackageName());
  }

  static String status(Context c) {
    return restricted(c)
        ? "Restricted by Android"
        : unrestricted(c) ? "Unrestricted" : "Battery optimization is active";
  }

  static void open(MainActivity a) {
    ScrollView scroll = new ScrollView(a);
    LinearLayout content = a.vertical();
    a.padding(content, 20, 8, 20, 20);
    scroll.addView(content);
    TextView status = a.title(status(a), 20);
    content.addView(status);
    a.gap(content, 10);
    TextView detail =
        a.text(
            "Tempo keeps a foreground media session, holds the network awake during playback, and"
                + " reconnects from your saved position. Your phone’s battery settings can still"
                + " stop an app while the screen is off.",
            14,
            MUTED);
    detail.setLineSpacing(a.d(3), 1);
    content.addView(detail);
    a.gap(content, 16);
    content.addView(a.button("Allow background playback", true, () -> openBatterySettings(a)));
    a.gap(content, 8);
    content.addView(
        a.button(
            "Open app settings",
            false,
            () ->
                launch(
                    a,
                    new Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + a.getPackageName())))));
    a.gap(content, 8);
    SettingsScreen.toggle(
        a,
        content,
        "Recover interrupted playback",
        "Resume after Android recreates the playback service. Explicit pause and sleep timers stay"
            + " paused.",
        "recover_playback",
        true,
        null);
    a.gap(content, 8);
    content.addView(
        a.button(
            "Recent playback events",
            false,
            () -> a.longText("Playback events", PlaybackJournal.report(a, a.store.prefs))));
    a.gap(content, 12);
    content.addView(
        a.text(
            "On the F21 / DumberOS, choose Unrestricted under Battery and allow background activity"
                + " or autostart if those options appear. Android’s Force stop always stops"
                + " playback until you open the app again.",
            12,
            MUTED));
    a.gap(content, 8);
    content.addView(
        a.button(
            "Copy playback report",
            false,
            () -> {
              String report =
                  "Tempo playback report\nDevice: "
                      + Build.MANUFACTURER
                      + " "
                      + Build.MODEL
                      + "\nAndroid: "
                      + Build.VERSION.RELEASE
                      + "\nBackground: "
                      + status(a)
                      + "\n\n"
                      + PlaybackJournal.report(a, a.store.prefs);
              ((ClipboardManager) a.getSystemService(Context.CLIPBOARD_SERVICE))
                  .setPrimaryClip(ClipData.newPlainText("Tempo playback report", report));
              a.toast("Playback report copied");
            }));
    Visuals.dialog(a)
        .setTitle("Background playback")
        .setView(scroll)
        .setPositiveButton("Done", null)
        .show();
  }

  static void openBatterySettings(MainActivity a) {
    Intent intent;
    if (restricted(a) || unrestricted(a))
      intent =
          new Intent(
              Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
              Uri.parse("package:" + a.getPackageName()));
    else
      intent =
          new Intent(
              Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
              Uri.parse("package:" + a.getPackageName()));
    launch(a, intent);
  }

  private static void launch(MainActivity a, Intent intent) {
    try {
      a.startActivity(intent);
    } catch (ActivityNotFoundException | SecurityException e) {
      try {
        a.startActivity(new Intent(Settings.ACTION_SETTINGS));
      } catch (ActivityNotFoundException ignored) {
        a.toast("Open Android Settings → Apps → Tempo → Battery");
      }
    }
  }
}
