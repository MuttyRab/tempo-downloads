package app.tempo.podcasts;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

final class AirPodsOnPlay {
  static final String ENABLED = "airpods_on_play";

  private final SharedPreferences prefs;
  private final Consumer<AtomicBoolean> reconnect;
  private AtomicBoolean currentAttempt;

  AirPodsOnPlay(Context context, SharedPreferences prefs) {
    this(prefs, cancelled -> AirPodsConnection.tryReconnect(context, cancelled));
  }

  AirPodsOnPlay(SharedPreferences prefs, Consumer<AtomicBoolean> reconnect) {
    this.prefs = prefs;
    this.reconnect = reconnect;
  }

  void play(Runnable action) {
    clear();
    // Playback has no dependency on Bluetooth permissions, routing, or connection callbacks.
    action.run();
    if (prefs.getBoolean(ENABLED, false)) {
      currentAttempt = new AtomicBoolean();
      reconnect.accept(currentAttempt);
    }
  }

  void clear() {
    if (currentAttempt != null) {
      currentAttempt.set(true);
      currentAttempt = null;
    }
  }
}
