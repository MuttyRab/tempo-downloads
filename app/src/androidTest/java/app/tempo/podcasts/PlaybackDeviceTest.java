package app.tempo.podcasts;

import static org.junit.Assert.*;

import android.content.*;
import android.os.*;
import androidx.media3.common.Player;
import androidx.media3.datasource.*;
import androidx.media3.datasource.cache.*;
import androidx.media3.exoplayer.offline.*;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import okhttp3.mockwebserver.*;
import okio.Buffer;
import org.junit.*;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
public class PlaybackDeviceTest {
  private TempoApp app;
  private byte[] tone;

  interface Check {
    boolean good() throws Exception;
  }

  static void await(String label, int seconds, Check check) throws Exception {
    long end = SystemClock.elapsedRealtime() + seconds * 1000L;
    while (SystemClock.elapsedRealtime() < end) {
      if (check.good()) return;
      Thread.sleep(100);
    }
    fail("Timed out: " + label);
  }

  static void main(Runnable task) {
    InstrumentationRegistry.getInstrumentation().runOnMainSync(task);
  }

  @Before
  public void prepare() throws Exception {
    app =
        (TempoApp)
            InstrumentationRegistry.getInstrumentation().getTargetContext().getApplicationContext();
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    try (InputStream in =
        InstrumentationRegistry.getInstrumentation().getContext().getAssets().open("fixture.mp3")) {
      byte[] b = new byte[4096];
      int n;
      while ((n = in.read(b)) != -1) out.write(b, 0, n);
    }
    tone = out.toByteArray();
    app.store
        .prefs
        .edit()
        .putBoolean("wifi_downloads", false)
        .putBoolean("mobile_preload", true)
        .apply();
  }

  MockWebServer server(boolean slow) throws Exception {
    return server(slow, 0);
  }

  MockWebServer server(boolean slow, int chunkLimit) throws Exception {
    MockWebServer server = new MockWebServer();
    server.setDispatcher(
        new Dispatcher() {
          @Override
          public MockResponse dispatch(RecordedRequest req) {
            String path = req.getPath();
            if (path.startsWith("/feed")) {
              String body =
                  "<rss version='2.0'><channel><title>Device verification</title><description>Real"
                      + " native playback tests</description><item><title>Throttled MP3"
                      + " fixture</title><guid>tone</guid><enclosure url='"
                      + server.url("/tone.mp3")
                      + "' type='audio/mpeg' length='"
                      + tone.length
                      + "'/><duration>30</duration></item></channel></rss>";
              return new MockResponse()
                  .setHeader("Content-Type", "application/rss+xml")
                  .setHeader("ETag", "\"fixture-v1\"")
                  .setBody(body);
            }
            int start = 0, end = tone.length - 1;
            String range = req.getHeader("Range");
            if (range != null && range.startsWith("bytes=")) {
              String[] values = range.substring(6).split("-", -1);
              try {
                start = Integer.parseInt(values[0]);
                if (values.length > 1 && !values[1].isEmpty())
                  end = Math.min(end, Integer.parseInt(values[1]));
              } catch (Exception ignored) {
              }
            }
            if (start >= tone.length) return new MockResponse().setResponseCode(416);
            if (chunkLimit > 0) end = Math.min(end, start + chunkLimit - 1);
            MockResponse response =
                new MockResponse()
                    .setHeader("Content-Type", "audio/mpeg")
                    .setHeader("Accept-Ranges", "bytes")
                    .setBody(new Buffer().write(tone, start, end - start + 1));
            if (range != null || chunkLimit > 0)
              response
                  .setResponseCode(206)
                  .setHeader("Content-Range", "bytes " + start + "-" + end + "/" + tone.length);
            if (slow) response.throttleBody(8192, 1, TimeUnit.SECONDS);
            return response;
          }
        });
    server.start(java.net.InetAddress.getByAddress(new byte[] {127, 0, 0, 1}), 0);
    return server;
  }

  @Test
  public void upgradedLengthlessMp3KeepsScrubberAndSkipAtTheirTargets() throws Exception {
    try (InputStream in = InstrumentationRegistry.getInstrumentation().getContext().getAssets()
        .open("no-seek-table.mp3")) {
      tone = in.readAllBytes();
    }
    try (MockWebServer source = server(false)) {
      Models.Show show = app.repository.follow(source.url("/feed").toString());
      Models.Episode episode = app.store.episodes("all", show.url, null, 1).get(0);
      String key = AudioEngine.cacheKey(episode);
      // Model a preloaded prefix left by 1.5.25 after it stripped length metadata.
      androidx.media3.database.StandaloneDatabaseProvider db =
          new androidx.media3.database.StandaloneDatabaseProvider(app);
      SimpleCache old = new SimpleCache(new File(app.getCacheDir(), "audio"),
          new NoOpCacheEvictor(), db);
      try {
        DataSource.Factory network = new androidx.media3.datasource.okhttp.OkHttpDataSource.Factory(
            new okhttp3.OkHttpClient());
        CacheDataSource.Factory cached = new CacheDataSource.Factory().setCache(old)
            .setUpstreamDataSourceFactory(network);
        new CacheWriter(cached.createDataSource(), new DataSpec.Builder().setUri(episode.audio)
            .setKey(key).setLength(48_000).build(), null, null).cache();
        assertTrue(old.isCached(key, 0, 48_000));
        assertEquals(-1, ContentMetadata.getContentLength(old.getContentMetadata(key)));

        // Demonstrate that the old cache state is a real decoder failure mode,
        // not just a metadata assertion on the Java side.
        java.util.concurrent.atomic.AtomicReference<androidx.media3.exoplayer.ExoPlayer> control =
            new java.util.concurrent.atomic.AtomicReference<>();
        main(() -> {
          var previous = new androidx.media3.exoplayer.ExoPlayer.Builder(app)
              .setMediaSourceFactory(new androidx.media3.exoplayer.source.DefaultMediaSourceFactory(cached))
              .build();
          control.set(previous);
          previous.setMediaItem(new androidx.media3.common.MediaItem.Builder()
              .setUri(episode.audio).setCustomCacheKey(key).build());
          previous.prepare();
        });
        try {
          await("baseline prepares", 30, () -> readState(control.get()) == Player.STATE_READY);
          main(() -> {
            assertFalse("1.5.25-like lengthless cache must reproduce an unseekable timeline",
                control.get().isCurrentMediaItemSeekable());
          });
        } finally {
          main(() -> control.get().release());
        }
      } finally {
        old.release();
        db.close();
      }

      app.store.prefs.edit().putString("current", episode.id).putBoolean("playback_wanted", false)
          .putBoolean("stream_lengths_v2", true).remove("stream_seek_repair_v1")
          .putInt("skip_forward", 15).putInt("skip_back", 10).commit();
      try (ActivityScenario<MainActivity> activity = ActivityScenario.launch(MainActivity.class)) {
        await("playback service binding", 45, () -> PlaybackService.active != null);
        activity.onActivity(a -> {
          PlaybackService.active.play(episode);
          a.go("player");
        });
        await("real playback on a seekable timeline", 60, () -> {
          AtomicBoolean ready = new AtomicBoolean();
          main(() -> {
            Player p = PlaybackService.active.player;
            ready.set(p.isPlaying() && p.getCurrentPosition() > 1200
                && p.isCurrentMediaItemSeekable() && p.getDuration() > 70_000);
          });
          return ready.get();
        });
        activity.onActivity(a -> {
          Bundle input = new Bundle();
          input.putFloat(android.view.accessibility.AccessibilityNodeInfo
              .ACTION_ARGUMENT_PROGRESS_VALUE, 520);
          assertTrue(a.seek.performAccessibilityAction(
              android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS
                  .getId(), input));
        });
        keepsPlayingIn(37_000, 45_000);
        activity.onActivity(a -> assertTrue(a.root.findViewWithTag("action:Forward 15 seconds").performClick()));
        keepsPlayingIn(51_000, 62_000);
        activity.onActivity(a -> assertTrue(a.root.findViewWithTag("action:Rewind 10 seconds").performClick()));
        keepsPlayingIn(42_000, 53_000);
        assertTrue(app.store.prefs.getBoolean("stream_seek_repair_v1", false));
        main(() -> PlaybackService.active.player.pause());
      }
    }
  }

  private static int readState(Player player) {
    AtomicInteger state = new AtomicInteger();
    main(() -> state.set(player.getPlaybackState()));
    return state.get();
  }

  private static void keepsPlayingIn(long low, long high) throws Exception {
    AtomicLong last = new AtomicLong(-1);
    await("seek landed in " + low + ".." + high + " and kept advancing", 45, () -> {
      AtomicBoolean done = new AtomicBoolean();
      main(() -> {
        Player p = PlaybackService.active.player;
        long position = p.getCurrentPosition();
        if (p.isPlaying() && position >= low && position <= high) {
          if (last.get() < 0) last.set(position);
          done.set(position - last.get() >= 600);
        } else last.set(-1);
      });
      return done.get();
    });
  }

  @Test
  public void a_streamsThrottledRssThroughNativeDecoderAndCachesForDisconnection()
      throws Exception {
    try (MockWebServer source = server(true)) {
      Models.Show show = app.repository.follow(source.url("/feed").toString());
      Models.Episode e = app.store.episodes("all", show.url, null, 1).get(0);
      // A fresh install starts the playback service on demand or when restoring an episode.
      app.store.prefs.edit().putString("current", e.id).putBoolean("playback_wanted", false).commit();
      try (ActivityScenario<MainActivity> activity = ActivityScenario.launch(MainActivity.class)) {
        await("playback service binding", 60, () -> PlaybackService.active != null);
        AtomicLong start = new AtomicLong(SystemClock.elapsedRealtime());
        AtomicInteger rebuffer = new AtomicInteger();
        main(
            () -> {
              PlaybackService.active.player.addListener(
                  new Player.Listener() {
                    boolean started = false;

                    @Override
                    public void onPlaybackStateChanged(int state) {
                      if (state == Player.STATE_READY) started = true;
                      if (started && state == Player.STATE_BUFFERING) rebuffer.incrementAndGet();
                    }
                  });
              PlaybackService.active.play(e);
            });
        AtomicLong pos = new AtomicLong();
        await(
            "native MP3 playback over 64 kbps HTTP",
            90,
            () -> {
              main(() -> pos.set(PlaybackService.active.player.getCurrentPosition()));
              return pos.get() > 3000;
            });
        long startup = SystemClock.elapsedRealtime() - start.get();
        assertTrue("Expected media requests", source.getRequestCount() >= 2);
        await(
            "entire fixture buffered",
            90,
            () -> {
              AtomicBoolean full = new AtomicBoolean();
              main(() -> full.set(PlaybackService.active.player.getBufferedPosition() > 29_000));
              return full.get();
            });
        int streamingRebuffers = rebuffer.get();
        long readiness = PlaybackService.active.firstAudioMs();
        main(() -> PlaybackService.active.player.pause());
        source.shutdown();
        main(
            () -> {
              PlaybackService.active.player.stop();
              PlaybackService.active.play(e);
              PlaybackService.active.player.seekTo(15_000);
            });
        await(
            "cached decoder playback without source server",
            60,
            () -> {
              main(() -> pos.set(PlaybackService.active.player.getCurrentPosition()));
              return pos.get() > 17_000;
            });
        System.out.println(
            "TEMPO_DEVICE throttled_64kbps_start_to_3s="
                + startup
                + "ms readiness="
                + readiness
                + "ms streaming_rebuffer_events="
                + streamingRebuffers
                + " cached_source_unavailable=PASS");
        main(() -> PlaybackService.active.player.pause());
      }
    }
  }

  @Test
  public void playsBeyondTheFirstPublisherByteSegment() throws Exception {
    try (MockWebServer source = server(false, 32_000)) {
      Models.Show show = app.repository.follow(source.url("/feed").toString());
      Models.Episode e = app.store.episodes("all", show.url, null, 1).get(0);
      app.store.prefs.edit().putString("current", e.id).putBoolean("playback_wanted", false).commit();
      try (ActivityScenario<MainActivity> activity = ActivityScenario.launch(MainActivity.class)) {
        await("playback service binding", 60, () -> PlaybackService.active != null);
        main(() -> PlaybackService.active.play(e));
        AtomicLong pos = new AtomicLong();
        await("playback well past the initial byte segment", 90, () -> {
          main(() -> pos.set(PlaybackService.active.player.getCurrentPosition()));
          return pos.get() > 12_000;
        });
        assertTrue("Publisher was queried for following segments", source.getRequestCount() > 4);
        main(() -> PlaybackService.active.player.pause());
      }
    }
  }

  @Test
  public void b_downloadCompletesAndPlaysWithPublisherUnavailable() throws Exception {
    try (MockWebServer source = server(false);
        ActivityScenario<MainActivity> activity = ActivityScenario.launch(MainActivity.class)) {
      Models.Show show = app.repository.follow(source.url("/feed").toString());
      Models.Episode e = app.store.episodes("all", show.url, null, 1).get(0);
      await("service", 60, () -> PlaybackService.active != null);
      main(
          () -> {
            app.audio
                .downloads()
                .setRequirements(new androidx.media3.exoplayer.scheduler.Requirements(0));
            app.audio.addDownload(e);
          });
      await(
          "persistent offline download",
          90,
          () -> {
            Download dl = app.audio.download(e.id);
            return dl != null && dl.state == Download.STATE_COMPLETED;
          });
      assertTrue(app.audio.offlineBytes() >= tone.length);
      source.shutdown();
      main(() -> PlaybackService.active.play(e));
      AtomicLong pos = new AtomicLong();
      await(
          "offline playback",
          60,
          () -> {
            main(() -> pos.set(PlaybackService.active.player.getCurrentPosition()));
            return pos.get() > 2000;
          });
      main(() -> PlaybackService.active.player.pause());
      System.out.println(
          "TEMPO_DEVICE durable_offline_download_and_play=PASS bytes=" + app.audio.offlineBytes());
    }
  }

  @Test
  public void c_smallScreenKeypadScreensRender() throws Exception {
    try (ActivityScenario<MainActivity> activity = ActivityScenario.launch(MainActivity.class)) {
      activity.onActivity(
          a -> {
            assertEquals(320, a.getResources().getConfiguration().screenWidthDp);
            for (String page :
                new String[] {"listen", "library", "queue", "settings", "discover", "player"}) {
              a.page = page;
              a.render();
              assertTrue(a.root.getChildCount() >= 3);
            }
            a.onKeyDown(
                android.view.KeyEvent.KEYCODE_2,
                new android.view.KeyEvent(
                    android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_2));
            assertEquals("library", a.page);
            a.onKeyDown(
                android.view.KeyEvent.KEYCODE_3,
                new android.view.KeyEvent(
                    android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_3));
            assertEquals("queue", a.page);
            a.onKeyDown(
                android.view.KeyEvent.KEYCODE_1,
                new android.view.KeyEvent(
                    android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_1));
            assertEquals("listen", a.page);
          });
    }
    System.out.println("TEMPO_DEVICE small_screen_and_keypad=PASS");
  }
}
