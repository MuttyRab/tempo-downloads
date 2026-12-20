package app.tempo.podcasts;

import static org.junit.Assert.*;

import android.content.Intent;
import android.os.*;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.*;
import java.util.concurrent.atomic.*;
import okhttp3.mockwebserver.*;
import org.junit.*;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
public class BackgroundDeviceTest {
  TempoApp app;
  ResilienceDeviceTest fixture;

  @Before
  public void setup() throws Exception {
    app =
        (TempoApp)
            InstrumentationRegistry.getInstrumentation().getTargetContext().getApplicationContext();
    fixture = new ResilienceDeviceTest();
    fixture.app = app;
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    try (InputStream in =
        InstrumentationRegistry.getInstrumentation()
            .getContext()
            .getAssets()
            .open("background.mp3")) {
      byte[] buffer = new byte[8192];
      int n;
      while ((n = in.read(buffer)) != -1) out.write(buffer, 0, n);
    }
    fixture.tone = out.toByteArray();
    app.store
        .prefs
        .edit()
        .putFloat("speed", 1)
        .putBoolean("silence", false)
        .putBoolean("recover_playback", true)
        .putBoolean("preload", false)
        .commit();
  }

  Models.Episode offline(String label) throws Exception {
    try (MockWebServer server = new MockWebServer()) {
      server.setDispatcher(
          new Dispatcher() {
            @Override
            public MockResponse dispatch(RecordedRequest request) {
              return fixture.response(request);
            }
          });
      server.start();
      Models.Episode e = fixture.fixture(server, label);
      e.duration = 120000;
      Models.Feed f = new Models.Feed();
      f.show = app.store.show(e.feed);
      f.episodes.add(e);
      app.store.mergeFeed(f);
      PlaybackDeviceTest.main(
          () -> {
            app.audio
                .downloads()
                .setRequirements(new androidx.media3.exoplayer.scheduler.Requirements(0));
            app.audio.addDownload(e);
          });
      PlaybackDeviceTest.await("offline background fixture", 90, () -> app.audio.complete(e));
      return e;
    }
  }

  void start(Models.Episode e) throws Exception {
    PlaybackDeviceTest.await("service binding", 60, () -> PlaybackService.active != null);
    PlaybackDeviceTest.main(() -> PlaybackService.active.play(e));
    PlaybackDeviceTest.await("audio decoder playing", 60, () -> position() > 2500);
  }

  long position() {
    AtomicLong value = new AtomicLong();
    PlaybackDeviceTest.main(
        () -> {
          if (PlaybackService.active != null)
            value.set(PlaybackService.active.player.getCurrentPosition());
        });
    return value.get();
  }

  static void shell(String command) throws Exception {
    try (ParcelFileDescriptor fd =
            InstrumentationRegistry.getInstrumentation()
                .getUiAutomation()
                .executeShellCommand(command);
        InputStream in = new ParcelFileDescriptor.AutoCloseInputStream(fd)) {
      byte[] buf = new byte[1024];
      while (in.read(buf) != -1) {}
    }
  }

  @Test
  public void screenOffAndRemovedTaskContinueOfflineForFortyFiveSeconds() throws Exception {
    ActivityScenario<MainActivity> activity = ActivityScenario.launch(MainActivity.class);
    try {
      Models.Episode e = offline("Background screen-off verification");
      activity.onActivity(screen -> screen.play(e));
      PlaybackDeviceTest.await("audio decoder playing", 60, () -> position() > 2500);
      long before = position();
      PlaybackDeviceTest.main(() -> PlaybackService.active.onTaskRemoved(new Intent()));
      shell("input keyevent KEYCODE_HOME");
      activity.close();
      shell("input keyevent KEYCODE_SLEEP");
      long until = SystemClock.elapsedRealtime() + 45_000;
      while (SystemClock.elapsedRealtime() < until) {
        Thread.sleep(1000);
        assertNotNull("Foreground playback service stays alive", PlaybackService.active);
      }
      long after = position();
      assertTrue(
          "Playback advances with screen off and no Activity; before="
              + before
              + " after="
              + after
              + " events="
              + PlaybackJournal.report(app, app.store.prefs),
          after - before > 35_000);
      assertTrue(app.store.prefs.getBoolean("playback_wanted", false));
      PlaybackDeviceTest.main(() -> PlaybackService.active.player.pause());
      assertFalse(
          "Explicit pause is persisted", app.store.prefs.getBoolean("playback_wanted", true));
      System.out.println(
          "TEMPO_DEVICE screen_off_without_activity_45s=PASS advanced=" + (after - before));
    } finally {
      shell("input keyevent KEYCODE_WAKEUP");
      activity.close();
    }
  }

  @Test
  public void serviceRecreationResumesWantedPlaybackButExplicitPauseDoesNot() throws Exception {
    ActivityScenario<MainActivity> activity = ActivityScenario.launch(MainActivity.class);
    Models.Episode e = offline("Service recovery verification");
    start(e);
    long before = position();
    activity.close();
    app.stopService(new Intent(app, PlaybackService.class));
    PlaybackDeviceTest.await("service destroyed", 60, () -> PlaybackService.active == null);
    assertTrue(app.store.prefs.getBoolean("playback_wanted", false));
    try (ActivityScenario<MainActivity> reopened = ActivityScenario.launch(MainActivity.class)) {
      PlaybackDeviceTest.await(
          "restored service and playback", 90, () -> position() > before + 1000);
      assertEquals(e.id, app.store.prefs.getString("current", ""));
      PlaybackDeviceTest.main(() -> PlaybackService.active.player.pause());
      assertFalse(app.store.prefs.getBoolean("playback_wanted", true));
    }
    app.stopService(new Intent(app, PlaybackService.class));
    PlaybackDeviceTest.await("paused service destroyed", 60, () -> PlaybackService.active == null);
    try (ActivityScenario<MainActivity> reopened = ActivityScenario.launch(MainActivity.class)) {
      PlaybackDeviceTest.await(
          "paused service recreated", 60, () -> PlaybackService.active != null);
      AtomicBoolean ready = new AtomicBoolean(true);
      PlaybackDeviceTest.main(() -> ready.set(PlaybackService.active.player.getPlayWhenReady()));
      assertFalse("User pause must be preserved after recreation", ready.get());
    }
    System.out.println(
        "TEMPO_DEVICE service_recreation_resumes_wanted_and_preserves_pause=PASS position="
            + before);
  }
}
