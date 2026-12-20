package app.tempo.podcasts;

import static org.junit.Assert.*;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.*;
import java.util.*;
import java.util.concurrent.atomic.*;
import okhttp3.mockwebserver.*;
import okio.Buffer;
import org.junit.*;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
public class ResilienceDeviceTest {
  byte[] tone;
  TempoApp app;

  @Before
  public void setup() throws Exception {
    app =
        (TempoApp)
            InstrumentationRegistry.getInstrumentation().getTargetContext().getApplicationContext();
    ByteArrayOutputStream b = new ByteArrayOutputStream();
    try (InputStream in =
        InstrumentationRegistry.getInstrumentation().getContext().getAssets().open("fixture.mp3")) {
      byte[] buf = new byte[4096];
      int n;
      while ((n = in.read(buf)) != -1) b.write(buf, 0, n);
    }
    tone = b.toByteArray();
  }

  Models.Episode fixture(MockWebServer server, String guid) {
    Models.Feed f = new Models.Feed();
    f.show.url = server.url("/feed").toString();
    f.show.title = "Resilience test";
    f.show.followed = true;
    Models.Episode e = new Models.Episode();
    e.id = Models.key(f.show.url + guid);
    e.feed = f.show.url;
    e.show = f.show.title;
    e.title = guid;
    e.audio = server.url("/tone.mp3").toString();
    e.mime = "audio/mpeg";
    e.duration = 30000;
    e.bytes = tone.length;
    f.episodes.add(e);
    app.store.mergeFeed(f);
    return e;
  }

  MockResponse response(RecordedRequest r) {
    int start = 0, end = tone.length - 1;
    String range = r.getHeader("Range");
    if (range != null) {
      String[] p = range.substring(6).split("-", -1);
      start = Integer.parseInt(p[0]);
      if (p.length > 1 && !p[1].isEmpty()) end = Math.min(end, Integer.parseInt(p[1]));
    }
    if (start >= tone.length) return new MockResponse().setResponseCode(416);
    MockResponse out =
        new MockResponse()
            .setHeader("Content-Type", "audio/mpeg")
            .setHeader("Accept-Ranges", "bytes")
            .setBody(new Buffer().write(tone, start, end - start + 1));
    if (range != null)
      out.setResponseCode(206)
          .setHeader("Content-Range", "bytes " + start + "-" + end + "/" + tone.length);
    return out;
  }

  @Test
  public void interruptedHttpResumesAtNonzeroRange() throws Exception {
    AtomicInteger calls = new AtomicInteger();
    AtomicLong resumed = new AtomicLong();
    try (MockWebServer source = new MockWebServer();
        ActivityScenario<MainActivity> activity = ActivityScenario.launch(MainActivity.class)) {
      source.setDispatcher(
          new Dispatcher() {
            @Override
            public MockResponse dispatch(RecordedRequest request) {
              int at = calls.incrementAndGet();
              String range = request.getHeader("Range");
              if (at > 1 && range != null)
                resumed.set(Long.parseLong(range.substring(6).split("-")[0]));
              MockResponse out = response(request);
              return at == 1
                  ? out.setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY)
                  : out;
            }
          });
      source.start(java.net.InetAddress.getByAddress(new byte[] {127, 0, 0, 1}), 0);
      Models.Episode e = fixture(source, "Interrupted connection");
      PlaybackDeviceTest.await("playback service", 60, () -> PlaybackService.active != null);
      PlaybackDeviceTest.main(() -> PlaybackService.active.play(e));
      AtomicLong pos = new AtomicLong(), buffered = new AtomicLong();
      PlaybackDeviceTest.await(
          "resumed HTTP range and buffered end",
          90,
          () -> {
            PlaybackDeviceTest.main(
                () -> {
                  pos.set(PlaybackService.active.player.getCurrentPosition());
                  buffered.set(PlaybackService.active.player.getBufferedPosition());
                });
            return pos.get() > 2500 && buffered.get() > 29000 && resumed.get() > 0;
          });
      assertTrue(calls.get() > 1);
      PlaybackDeviceTest.main(() -> PlaybackService.active.player.pause());
      System.out.println("TEMPO_DEVICE interrupted_http_range_resume=PASS offset=" + resumed.get());
    }
  }

  @Test
  public void preloadingAvoidsDuplicateTransferAndPlaysWithoutSource() throws Exception {
    try (MockWebServer source = new MockWebServer();
        ActivityScenario<MainActivity> activity = ActivityScenario.launch(MainActivity.class)) {
      source.setDispatcher(
          new Dispatcher() {
            @Override
            public MockResponse dispatch(RecordedRequest r) {
              return response(r).setChunkedBody(new Buffer().write(tone), 8192);
            }
          });
      source.start(java.net.InetAddress.getByAddress(new byte[] {127, 0, 0, 1}), 0);
      Models.Episode e = fixture(source, "Prepared before play");
      PlaybackDeviceTest.await("service", 60, () -> PlaybackService.active != null);
      app.store
          .prefs
          .edit()
          .putBoolean("preload", true)
          .putBoolean("mobile_preload", true)
          .putInt("head_mb", 1)
          .apply();
      PlaybackDeviceTest.main(
          () -> {
            PlaybackService.active.player.stop();
            app.audio.networkPriority(false);
            app.audio.preload(List.of(e));
          });
      PlaybackDeviceTest.await(
          "head preloaded", 60, () -> app.audio.headCachedBytes(e) >= tone.length);
      int requests = source.getRequestCount();
      app.audio.preload(List.of(e));
      Thread.sleep(500);
      assertEquals("Cached head must not redownload", requests, source.getRequestCount());
      source.shutdown();
      PlaybackDeviceTest.main(() -> PlaybackService.active.play(e));
      AtomicLong pos = new AtomicLong();
      PlaybackDeviceTest.await(
          "prepared audio without server",
          60,
          () -> {
            PlaybackDeviceTest.main(
                () -> pos.set(PlaybackService.active.player.getCurrentPosition()));
            return pos.get() > 2500;
          });
      PlaybackDeviceTest.main(() -> PlaybackService.active.player.pause());
      PlaybackDeviceTest.main(
          () -> {
            app.audio.networkPriority(false);
            app.audio
                .downloads()
                .setRequirements(new androidx.media3.exoplayer.scheduler.Requirements(0));
            app.audio.addDownload(e);
          });
      PlaybackDeviceTest.await(
          "promoted offline download using prepared bytes with source offline",
          60,
          () -> {
            androidx.media3.exoplayer.offline.Download dl = app.audio.download(e.id);
            return dl != null
                && dl.state == androidx.media3.exoplayer.offline.Download.STATE_COMPLETED;
          });
      System.out.println(
          "TEMPO_DEVICE"
              + " preloading_reuses_bytes_offline_start_and_zero_network_download_promotion=PASS"
              + " requests="
              + requests);
    }
  }

  @Test
  public void repeatedPublisherFailuresRecoverAfterPlayerErrorWithoutAnotherTap() throws Exception {
    AtomicInteger calls = new AtomicInteger(), errors = new AtomicInteger();
    try (MockWebServer source = new MockWebServer();
        ActivityScenario<MainActivity> activity = ActivityScenario.launch(MainActivity.class)) {
      source.setDispatcher(
          new Dispatcher() {
            @Override
            public MockResponse dispatch(RecordedRequest r) {
              return calls.incrementAndGet() <= 8
                  ? new MockResponse().setResponseCode(503).setBody("Temporarily unavailable")
                  : response(r);
            }
          });
      source.start(java.net.InetAddress.getByAddress(new byte[] {127, 0, 0, 1}), 0);
      Models.Episode e = fixture(source, "Repeated publisher failures");
      PlaybackDeviceTest.await("service", 60, () -> PlaybackService.active != null);
      PlaybackDeviceTest.main(
          () -> {
            PlaybackService.active.player.addListener(
                new androidx.media3.common.Player.Listener() {
                  @Override
                  public void onPlayerError(androidx.media3.common.PlaybackException failure) {
                    errors.incrementAndGet();
                  }
                });
            PlaybackService.active.play(e);
          });
      AtomicLong position = new AtomicLong();
      PlaybackDeviceTest.await(
          "automatic retry after terminal player error",
          120,
          () -> {
            PlaybackDeviceTest.main(
                () -> position.set(PlaybackService.active.player.getCurrentPosition()));
            return position.get() > 2500;
          });
      assertTrue("Service-level recovery was exercised", errors.get() > 0);
      assertTrue(calls.get() > 8);
      assertTrue(app.store.prefs.getBoolean("playback_wanted", false));
      PlaybackDeviceTest.main(() -> PlaybackService.active.player.pause());
      System.out.println(
          "TEMPO_DEVICE repeated_503_service_recovery_without_tap=PASS requests="
              + calls.get()
              + " player_errors="
              + errors.get());
    }
  }
}
