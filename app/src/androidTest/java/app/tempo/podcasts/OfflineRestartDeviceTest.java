package app.tempo.podcasts;

import static org.junit.Assert.*;

import androidx.media3.exoplayer.offline.Download;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import java.util.concurrent.atomic.*;
import org.junit.*;
import org.junit.runner.RunWith;

/** Run after force-stopping the app following PlaybackDeviceTest. */
@RunWith(AndroidJUnit4.class)
@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
public class OfflineRestartDeviceTest {
  @Test
  public void savedDownloadReopensAfterProcessRestartAndPlaysInBackground() throws Exception {
    TempoApp app =
        (TempoApp)
            InstrumentationRegistry.getInstrumentation().getTargetContext().getApplicationContext();
    Models.Episode downloaded = null;
    for (Models.Episode e : app.audio.downloaded()) {
      Download d = app.audio.download(e.id);
      if (d != null && d.state == Download.STATE_COMPLETED) {
        downloaded = e;
        break;
      }
    }
    org.junit.Assume.assumeNotNull(downloaded);
    final Models.Episode e = downloaded;
    try (ActivityScenario<MainActivity> activity = ActivityScenario.launch(MainActivity.class)) {
      PlaybackDeviceTest.await("restored service", 60, () -> PlaybackService.active != null);
      PlaybackDeviceTest.main(() -> PlaybackService.active.play(e));
      AtomicLong pos = new AtomicLong();
      PlaybackDeviceTest.await(
          "restored offline decoder",
          60,
          () -> {
            PlaybackDeviceTest.main(
                () -> pos.set(PlaybackService.active.player.getCurrentPosition()));
            return pos.get() > 2000;
          });
      long before = pos.get();
      activity.moveToState(androidx.lifecycle.Lifecycle.State.CREATED);
      PlaybackDeviceTest.await(
          "background playback",
          30,
          () -> {
            PlaybackDeviceTest.main(
                () -> pos.set(PlaybackService.active.player.getCurrentPosition()));
            return pos.get() > before + 1500;
          });
      PlaybackDeviceTest.main(() -> PlaybackService.active.player.pause());
      System.out.println("TEMPO_DEVICE download_persists_process_restart_background_play=PASS");
    }
  }
}
