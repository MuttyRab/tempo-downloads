package app.tempo.podcasts;

import static org.junit.Assert.*;

import android.os.Looper;
import androidx.media3.common.C;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.ExoPlayer;
import com.google.common.util.concurrent.Futures;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;
import org.robolectric.util.ReflectionHelpers;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30, application = TempoApp.class)
@LooperMode(LooperMode.Mode.PAUSED)
public class PlaybackRegressionTest {
  @Test public void aPendingEpisodeSurvivesActivityRecreation() {
    TempoApp app = TempoApp.get();
    org.robolectric.Shadows.shadowOf(app)
        .grantPermissions("app.tempo.podcasts.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION");
    app.store.prefs.edit().putBoolean("live_updates", false).putBoolean("preload", false).commit();
    var fixture = LocalSearchTest.fixture("Pending play", 1);
    app.store.mergeFeed(fixture);
    android.os.Bundle saved = new android.os.Bundle();
    try (var first = Robolectric.buildActivity(MainActivity.class).create()) {
      first.get().pendingPlay = fixture.episodes.get(0);
      first.saveInstanceState(saved);
    }
    app.store.progress(fixture.episodes.get(0).id, 13_000, 90_000, false);
    try (var restored = Robolectric.buildActivity(MainActivity.class).create(saved)) {
      assertNotNull("Recreation must retain the user's pending Play request", restored.get().pendingPlay);
      assertEquals(fixture.episodes.get(0).id, restored.get().pendingPlay.id);
      assertEquals("Restore current listening progress, not a stale episode copy", 13_000,
          restored.get().pendingPlay.position);
    }
    app.store.getWritableDatabase().delete("episodes", "id=?", new String[] {fixture.episodes.get(0).id});
    try (var restored = Robolectric.buildActivity(MainActivity.class).create(saved)) {
      assertNull("A deleted episode must not turn into a dangling play request", restored.get().pendingPlay);
    }
  }

  @Test public void anotherPlayTapRetriesAFailedControllerConnection() {
    TempoApp app = TempoApp.get();
    org.robolectric.Shadows.shadowOf(app)
        .grantPermissions("app.tempo.podcasts.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION");
    app.store.prefs.edit().putBoolean("live_updates", false).putBoolean("preload", false).commit();
    var fixture = LocalSearchTest.fixture("Connection retry", 1);
    app.store.mergeFeed(fixture);
    try (var activity = Robolectric.buildActivity(MainActivity.class).create()) {
      MainActivity screen = activity.get();
      screen.controllerFuture = Futures.immediateFailedFuture(new IOException("Binding interrupted"));
      screen.play(fixture.episodes.get(0));
      assertTrue("A failed connection must not block every later Play tap", screen.playbackConnecting);
      assertNull("The failed future must be discarded", screen.controllerFuture);
      assertSame(fixture.episodes.get(0), screen.pendingPlay);
    } finally {
      app.audio.networkPriority(false);
    }
  }

  @Test public void stoppedActivityReleasesUnusedPriorityAndIgnoresOldInitFailure()
      throws Exception {
    TempoApp app = TempoApp.get();
    org.robolectric.Shadows.shadowOf(app)
        .grantPermissions("app.tempo.podcasts.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION");
    app.store.prefs.edit().putBoolean("live_updates", false).putBoolean("preload", false).commit();
    var fixture = LocalSearchTest.fixture("Interrupted playback setup", 1);
    app.store.mergeFeed(fixture);
    CountDownLatch allowFirstAttempt = new CountDownLatch(1);
    CountDownLatch firstAttemptFinished = new CountDownLatch(1);
    CountDownLatch allowNextAttempt = new CountDownLatch(1);
    try (var activity = Robolectric.buildActivity(MainActivity.class).setup()) {
      MainActivity screen = activity.get();
      ExecutorService worker = ReflectionHelpers.getField(screen, "playbackInit");
      worker.execute(() -> waitFor(allowFirstAttempt));
      screen.play(fixture.episodes.get(0));
      worker.execute(() -> {
        firstAttemptFinished.countDown();
        waitFor(allowNextAttempt);
      });
      assertTrue(PlaybackPriority.isBlocked());
      activity.pause().stop();
      assertFalse("A pending Play must release its unused network priority in the background",
          PlaybackPriority.isBlocked());
      assertNotNull(screen.pendingPlay);
      activity.restart().start().resume();
      assertTrue(PlaybackPriority.isBlocked());
      try {
        screen.audio = null; // Fail the old attempt before it can reach the controller.
        allowFirstAttempt.countDown();
        assertTrue(firstAttemptFinished.await(5, TimeUnit.SECONDS));
      } finally {
        screen.audio = app.audio;
      }
      org.robolectric.Shadows.shadowOf(Looper.getMainLooper()).idle();
      assertTrue("The newer attempt is still connecting", screen.playbackConnecting);
      assertEquals(fixture.episodes.get(0).id, screen.pendingPlay.id);
      assertTrue(PlaybackPriority.isBlocked());
    } finally {
      allowFirstAttempt.countDown();
      allowNextAttempt.countDown();
      app.audio.networkPriority(false);
    }
  }

  private static void waitFor(CountDownLatch latch) {
    try {
      latch.await();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  @Test public void activeAudioLoadingPreemptsTransfersEvenWithAReserve() throws Exception {
    TempoApp app = TempoApp.get();
    app.store.prefs.edit().putBoolean("recover_playback", false).commit();
    var fixture = LocalSearchTest.fixture("Audio priority", 1);
    app.store.mergeFeed(fixture);
    var lifecycle = Robolectric.buildService(PlaybackService.class).create();
    PlaybackService service = lifecycle.get();
    ExoPlayer original = service.player;
    AtomicBoolean loading = new AtomicBoolean(false);
    AtomicBoolean priorityAtSeek = new AtomicBoolean(false);
    try {
      service.play(fixture.episodes.get(0));
      service.player = (ExoPlayer) Proxy.newProxyInstance(ExoPlayer.class.getClassLoader(),
          new Class<?>[] {ExoPlayer.class}, (object, method, args) -> {
            switch (method.getName()) {
              case "isLoading": return loading.get();
              case "getPlaybackState": return Player.STATE_READY;
              case "getPlayerError": return null;
              case "getCurrentPosition": return 30_000L;
              case "getBufferedPosition": return 180_000L;
              case "getDuration": return 3_600_000L;
              case "seekTo":
                priorityAtSeek.set(PlaybackPriority.isBlocked());
                return null;
              default:
                try { return method.invoke(original, args); }
                catch (InvocationTargetException failure) { throw failure.getCause(); }
            }
          });
      service.playbackEvents.onPlaybackStateChanged(Player.STATE_READY);
      assertFalse("Idle audio loading can release the recovered reserve", PlaybackPriority.isBlocked());
      loading.set(true);
      service.playbackEvents.onIsLoadingChanged(true);
      assertTrue("Audio downloads must not compete with artwork, feeds or preloads", PlaybackPriority.isBlocked());
      loading.set(false);
      service.playbackEvents.onIsLoadingChanged(false);
      assertFalse("Background work may resume when audio stops loading with a reserve", PlaybackPriority.isBlocked());
      priorityAtSeek.set(true);
      service.seekTo(120_000);
      assertFalse("A seek inside the buffer can keep background work enabled", priorityAtSeek.get());
      service.seekTo(240_000);
      assertTrue("An unbuffered seek takes priority before Media3 starts loading", priorityAtSeek.get());
    } finally {
      service.player = original;
      lifecycle.destroy();
      app.audio.networkPriority(false);
    }
  }

  @Test public void autoSkipEndingKeepsTrailersPlayingAndStillAdvancesAfterAnOutro() {
    TempoApp app = TempoApp.get();
    Models.Feed feed = LocalSearchTest.fixture("Short trailer", 2);
    feed.show.skipEnd = 30;
    for (Models.Episode episode : feed.episodes) episode.audio = "http://127.0.0.1:9/fixture.mp3";
    app.store.mergeFeed(feed);
    Models.Episode first = feed.episodes.get(0), next = feed.episodes.get(1);
    app.store.prefs.edit().putString("current", first.id).putBoolean("recover_playback", false)
        .putBoolean("playback_wanted", false).putBoolean("autoplay", true).commit();
    app.store.enqueue(next.id, false);
    var lifecycle = Robolectric.buildService(PlaybackService.class).create();
    PlaybackService service = lifecycle.get();
    ExoPlayer original = service.player;
    AtomicLong durationMs = new AtomicLong(C.TIME_UNSET);
    AtomicLong positionMs = new AtomicLong(0);
    try {
      original.play();
      service.player = (ExoPlayer) Proxy.newProxyInstance(ExoPlayer.class.getClassLoader(),
          new Class<?>[] {ExoPlayer.class}, (object, method, args) -> {
            switch (method.getName()) {
              case "isPlaying": return original.getPlayWhenReady();
              case "getDuration": return durationMs.get();
              case "getCurrentPosition": return positionMs.get();
              default:
                try { return method.invoke(original, args); }
                catch (InvocationTargetException failure) { throw failure.getCause(); }
            }
          });
      var looper = org.robolectric.Shadows.shadowOf(Looper.getMainLooper());
      for (long duration : new long[] {C.TIME_UNSET, 20_000, 30_000, 120_000}) {
        durationMs.set(duration);
        looper.idleFor(Duration.ofSeconds(1));
        assertEquals("Skip ending must leave playable audio", first.id, service.currentId());
        assertTrue(service.wantsPlayback());
        assertFalse(app.store.episode(first.id).played);
        assertTrue(app.store.isQueued(next.id));
      }
      positionMs.set(90_000);
      looper.idleFor(Duration.ofSeconds(1));
      assertEquals(next.id, service.currentId());
      assertTrue(app.store.episode(first.id).played);
      assertFalse(app.store.isQueued(next.id));
    } finally {
      service.player = original;
      lifecycle.destroy();
    }
  }
}
