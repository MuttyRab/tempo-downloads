package app.tempo.podcasts;

import static org.junit.Assert.*;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.google.common.util.concurrent.Futures;
import java.io.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.*;
import okhttp3.mockwebserver.*;
import okio.Buffer;
import org.junit.*;
import org.junit.runner.RunWith;

/** Exercise the Activity's real play action, rather than calling PlaybackService.play directly. */
@RunWith(AndroidJUnit4.class)
@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
public class PlaybackPathDeviceTest {
  private TempoApp app;
  private byte[] audio;

  @Before public void setup() throws Exception {
    app = TempoApp.get();
    if (android.os.Build.VERSION.SDK_INT >= 33)
      InstrumentationRegistry.getInstrumentation().getUiAutomation().grantRuntimePermission(
          app.getPackageName(), android.Manifest.permission.POST_NOTIFICATIONS);
    try (InputStream input = InstrumentationRegistry.getInstrumentation().getContext()
        .getAssets().open("playback-128k.mp3"); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
      byte[] bytes = new byte[8192];
      for (int count; (count = input.read(bytes)) != -1;) output.write(bytes, 0, count);
      audio = output.toByteArray();
    }
    app.store.prefs.edit().remove("current").putBoolean("playback_wanted", false)
        .putBoolean("preload", false).putBoolean("live_updates", false).commit();
  }

  private Models.Episode episode(MockWebServer source, String name) {
    Models.Feed feed = new Models.Feed();
    feed.show.url = source.url("/feed").toString();
    feed.show.title = "Playback regression checks";
    Models.Episode episode = new Models.Episode();
    episode.id = Models.key(feed.show.url + name);
    episode.title = name;
    episode.show = feed.show.title;
    episode.feed = feed.show.url;
    episode.audio = source.url("/audio.mp3").toString();
    episode.mime = "audio/mpeg";
    episode.bytes = audio.length;
    episode.duration = 30_000;
    feed.episodes.add(episode);
    app.store.mergeFeed(feed);
    return episode;
  }

  private MockResponse response(RecordedRequest request) {
    int start = 0;
    String range = request.getHeader("Range");
    if (range != null) start = Integer.parseInt(range.substring(6).split("-")[0]);
    if (start >= audio.length) return new MockResponse().setResponseCode(416);
    MockResponse response = new MockResponse().setHeader("Content-Type", "audio/mpeg")
        .setHeader("Accept-Ranges", "bytes")
        .setBody(new Buffer().write(audio, start, audio.length - start));
    if (range != null) response.setResponseCode(206)
        .setHeader("Content-Range", "bytes " + start + "-" + (audio.length - 1) + "/" + audio.length);
    return response;
  }

  @Test public void pauseWinsOverLateCompletionAndActivePlaybackStillAdvances() throws Exception {
    try (MockWebServer source = new MockWebServer()) {
      source.setDispatcher(new Dispatcher() {
        @Override public MockResponse dispatch(RecordedRequest request) { return response(request); }
      });
      source.start(java.net.InetAddress.getByAddress(new byte[] {127, 0, 0, 1}), 0);
      Models.Episode first = episode(source, "Paused completion"), next = episode(source, "Next in queue");
      app.store.prefs.edit().putBoolean("autoplay", true).commit();
      app.store.enqueue(next.id, false);
      try (ActivityScenario<MainActivity> activity = ActivityScenario.launch(MainActivity.class)) {
        activity.onActivity(screen -> screen.play(first));
        AtomicLong position = new AtomicLong();
        PlaybackDeviceTest.await("first episode decodes native 128 kbps audio", 90, () -> {
          PlaybackDeviceTest.main(() -> {
            if (PlaybackService.active != null)
              position.set(PlaybackService.active.player.getCurrentPosition());
          });
          return position.get() > 1500;
        });
        activity.onActivity(screen -> { assertNotNull(screen.controller); screen.controller.pause(); });
        AtomicBoolean paused = new AtomicBoolean();
        PlaybackDeviceTest.await("controller Pause reaches the service", 15, () -> {
          PlaybackDeviceTest.main(() -> paused.set(!PlaybackService.active.wantsPlayback()
              && !PlaybackService.active.player.getPlayWhenReady()));
          return paused.get();
        });
        // Replay an end callback that arrives after the controller's pause command.
        PlaybackDeviceTest.main(() -> {
          PlaybackService service = PlaybackService.active;
          service.playbackEvents.onPlaybackStateChanged(androidx.media3.common.Player.STATE_ENDED);
          assertEquals(first.id, service.currentId());
          assertFalse(service.wantsPlayback());
          assertFalse(service.player.getPlayWhenReady());
        });
        assertEquals(next.id, app.store.episodes("queue", null, null, 1).get(0).id);
        assertFalse(app.store.episode(first.id).played);
        activity.onActivity(screen -> screen.controller.play());
        AtomicBoolean resumed = new AtomicBoolean();
        PlaybackDeviceTest.await("explicit controller Play resumes", 15, () -> {
          PlaybackDeviceTest.main(() -> resumed.set(PlaybackService.active.wantsPlayback()
              && PlaybackService.active.player.getPlayWhenReady()));
          return resumed.get();
        });
        PlaybackDeviceTest.main(() -> PlaybackService.active.playbackEvents
            .onPlaybackStateChanged(androidx.media3.common.Player.STATE_ENDED));
        position.set(0);
        PlaybackDeviceTest.await("active completion advances and decodes the queued episode", 90, () -> {
          PlaybackDeviceTest.main(() -> {
            if (next.id.equals(PlaybackService.active.currentId()))
              position.set(PlaybackService.active.player.getCurrentPosition());
          });
          return position.get() > 1500;
        });
        assertTrue(app.store.episode(first.id).played);
        assertTrue(app.store.episodes("queue", null, null, 1).isEmpty());
        PlaybackDeviceTest.main(() -> PlaybackService.active.player.pause());
        System.out.println("TEMPO_DEVICE paused_late_end_and_active_queue_advance_128k=PASS (terminal callbacks replayed at the service boundary)");
      }
    }
  }

  @Test public void pendingPlaySurvivesActivityRecreation() throws Exception {
    java.util.concurrent.CountDownLatch workerHeld = new java.util.concurrent.CountDownLatch(1);
    java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
    try (MockWebServer source = new MockWebServer()) {
      source.setDispatcher(new Dispatcher() {
        @Override public MockResponse dispatch(RecordedRequest request) { return response(request); }
      });
      source.start(java.net.InetAddress.getByAddress(new byte[] {127, 0, 0, 1}), 0);
      Models.Episode episode = episode(source, "Pending play during recreation");
      try (ActivityScenario<MainActivity> activity = ActivityScenario.launch(MainActivity.class)) {
        activity.onActivity(screen -> {
          try {
            java.lang.reflect.Field field = MainActivity.class.getDeclaredField("playbackInit");
            field.setAccessible(true);
            java.util.concurrent.ExecutorService executor =
                (java.util.concurrent.ExecutorService) field.get(screen);
            executor.execute(() -> {
              workerHeld.countDown();
              try { release.await(60, TimeUnit.SECONDS); }
              catch (InterruptedException expected) { Thread.currentThread().interrupt(); }
            });
          } catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
        });
        assertTrue("Hold initialization before the pending request", workerHeld.await(15, TimeUnit.SECONDS));
        activity.onActivity(screen -> {
          screen.play(episode);
          assertNotNull(screen.pendingPlay);
        });
        activity.recreate();
        AtomicLong position = new AtomicLong();
        PlaybackDeviceTest.await("recreated Activity fulfills the pending Play request", 90, () -> {
          PlaybackDeviceTest.main(() -> {
            if (PlaybackService.active != null
                && episode.id.equals(PlaybackService.active.currentId()))
              position.set(PlaybackService.active.player.getCurrentPosition());
          });
          return position.get() > 2000;
        });
        activity.onActivity(screen -> {
          assertNull("The restored request is consumed once", screen.pendingPlay);
          assertEquals("player", screen.page);
        });
        PlaybackDeviceTest.main(() -> PlaybackService.active.player.pause());
        assertTrue(source.getRequestCount() > 0);
        System.out.println("TEMPO_DEVICE pending_play_activity_recreation_128k=PASS");
      } finally { release.countDown(); }
    }
  }

  @Test public void failedControllerCanRetryThroughTheNormalPlayAction() throws Exception {
    try (MockWebServer source = new MockWebServer()) {
      source.setDispatcher(new Dispatcher() {
        @Override public MockResponse dispatch(RecordedRequest request) {
          return response(request).throttleBody(24 * 1024, 1, TimeUnit.SECONDS);
        }
      });
      source.start(java.net.InetAddress.getByAddress(new byte[] {127, 0, 0, 1}), 0);
      Models.Episode episode = episode(source, "Cold-start retry");
      try (ActivityScenario<MainActivity> activity = ActivityScenario.launch(MainActivity.class)) {
        activity.onActivity(screen -> {
          screen.controllerFuture = Futures.immediateFailedFuture(new IOException("Interrupted bind"));
          screen.play(episode);
        });
        AtomicLong position = new AtomicLong(), buffered = new AtomicLong();
        PlaybackDeviceTest.await("normal play action starts native 128 kbps MP3", 90, () -> {
          PlaybackDeviceTest.main(() -> {
            if (PlaybackService.active != null)
              position.set(PlaybackService.active.player.getCurrentPosition());
          });
          return position.get() > 1500;
        });
        activity.onActivity(screen -> {
          assertEquals("player", screen.page);
          assertFalse(screen.playerStatus.getText().toString().contains("buffered ahead"));
          android.view.ViewGroup times = screen.root.findViewWithTag("player:time-labels");
          assertEquals(2, times.getChildCount());
          assertNotSame(times, screen.playerStatus.getParent());
        });
        PlaybackDeviceTest.await("complete fixture cached", 90, () -> {
          PlaybackDeviceTest.main(() -> buffered.set(PlaybackService.active.player.getBufferedPosition()));
          return buffered.get() > 29_000;
        });
        PlaybackDeviceTest.main(() -> PlaybackService.active.player.pause());
        source.shutdown();
        PlaybackDeviceTest.main(() -> {
          PlaybackService.active.play(episode);
          PlaybackService.active.player.seekTo(15_000);
        });
        PlaybackDeviceTest.await("cached audio keeps playing after source disconnects", 30, () -> {
          PlaybackDeviceTest.main(() -> position.set(PlaybackService.active.player.getCurrentPosition()));
          return position.get() > 17_000;
        });
        PlaybackDeviceTest.main(() -> PlaybackService.active.player.pause());
        System.out.println("TEMPO_DEVICE normal_play_failed_binding_retry_128k_and_cached_disconnect=PASS");
      }
    }
  }

  @Test public void interruptedAudioResumesUsingTheNormalPlayAction() throws Exception {
    AtomicInteger requests = new AtomicInteger();
    AtomicLong resumedAt = new AtomicLong();
    try (MockWebServer source = new MockWebServer()) {
      source.setDispatcher(new Dispatcher() {
        @Override public MockResponse dispatch(RecordedRequest request) {
          int count = requests.incrementAndGet();
          String range = request.getHeader("Range");
          if (count > 1 && range != null)
            resumedAt.set(Long.parseLong(range.substring(6).split("-")[0]));
          MockResponse response = response(request);
          return count == 1 ? response.setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY) : response;
        }
      });
      source.start(java.net.InetAddress.getByAddress(new byte[] {127, 0, 0, 1}), 0);
      Models.Episode episode = episode(source, "Interrupted 128 kbps stream");
      try (ActivityScenario<MainActivity> activity = ActivityScenario.launch(MainActivity.class)) {
        activity.onActivity(screen -> screen.play(episode));
        AtomicLong position = new AtomicLong(), buffered = new AtomicLong();
        PlaybackDeviceTest.await("interrupted stream resumes from a nonzero byte range", 90, () -> {
          PlaybackDeviceTest.main(() -> {
            if (PlaybackService.active != null) {
              position.set(PlaybackService.active.player.getCurrentPosition());
              buffered.set(PlaybackService.active.player.getBufferedPosition());
            }
          });
          return position.get() > 2500 && buffered.get() > 29_000 && resumedAt.get() > 0;
        });
        PlaybackDeviceTest.main(() -> PlaybackService.active.player.pause());
        System.out.println("TEMPO_DEVICE normal_play_interrupted_128k_range_resume=PASS offset=" + resumedAt.get());
      }
    }
  }
}
