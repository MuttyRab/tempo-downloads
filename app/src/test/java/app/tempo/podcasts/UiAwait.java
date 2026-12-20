package app.tempo.podcasts;

import android.os.Looper;
import java.util.concurrent.TimeUnit;
import org.robolectric.Shadows;

final class UiAwait {
  static void reads(MainActivity activity) {
    try {
      for (int i = 0; i < 3; i++) {
        activity.uiReads.submit(() -> {}).get(15, TimeUnit.SECONDS);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
      }
    } catch (Exception error) {
      throw new AssertionError("Metadata reader did not settle", error);
    }
  }
}
