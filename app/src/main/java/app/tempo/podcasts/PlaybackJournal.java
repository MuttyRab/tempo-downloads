package app.tempo.podcasts;

import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import java.text.DateFormat;
import java.util.Date;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONException;

/** Local, bounded diagnostics. Never records feed URLs, credentials or episode titles. */
final class PlaybackJournal {
  private PlaybackJournal() {}

  static synchronized void record(SharedPreferences prefs, String event) {
    if (prefs.getBoolean(PodStore.HISTORY_RESET_PENDING, false)) return;
    try {
      JSONArray old = new JSONArray(prefs.getString("playback_events", "[]"));
      JSONArray events = new JSONArray();
      for (int n = Math.max(0, old.length() - 39); n < old.length(); n++) events.put(old.get(n));
      events.put(System.currentTimeMillis() + "|" + event);
      prefs.edit().putString("playback_events", events.toString()).apply();
    } catch (JSONException ignored) {
      prefs.edit().remove("playback_events").apply();
    }
  }

  static String report(Context context, SharedPreferences prefs) {
    StringBuilder out = new StringBuilder();
    if (Build.VERSION.SDK_INT >= 30) {
      try {
        ActivityManager am = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
        List<ApplicationExitInfo> exits = am.getHistoricalProcessExitReasons(null, 0, 3);
        for (ApplicationExitInfo exit : exits) {
          String reason;
          switch (exit.getReason()) {
            case ApplicationExitInfo.REASON_LOW_MEMORY:
              reason = "Low memory";
              break;
            case ApplicationExitInfo.REASON_CRASH:
              reason = "App crash";
              break;
            case ApplicationExitInfo.REASON_ANR:
              reason = "App not responding";
              break;
            case ApplicationExitInfo.REASON_USER_REQUESTED:
              reason = "Stopped by user or system settings";
              break;
            case ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE:
              reason = "System resource limit";
              break;
            default:
              reason = "System exit (" + exit.getReason() + ")";
          }
          out.append(
                  DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                      .format(new Date(exit.getTimestamp())))
              .append(" · ")
              .append(reason)
              .append('\n');
        }
      } catch (RuntimeException ignored) {
      }
    }
    try {
      JSONArray events = new JSONArray(prefs.getString("playback_events", "[]"));
      for (int n = events.length() - 1; n >= 0; n--) {
        String[] parts = events.getString(n).split("\\|", 2);
        out.append(
                DateFormat.getTimeInstance(DateFormat.SHORT)
                    .format(new Date(Long.parseLong(parts[0]))))
            .append(" · ")
            .append(parts[1])
            .append('\n');
      }
    } catch (JSONException | NumberFormatException ignored) {
    }
    return out.length() == 0 ? "No playback events recorded yet." : out.toString();
  }
}
