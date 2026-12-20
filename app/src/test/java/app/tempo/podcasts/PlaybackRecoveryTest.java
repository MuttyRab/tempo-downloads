package app.tempo.podcasts;

import static org.junit.Assert.*;

import android.content.*;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import androidx.media3.common.C;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.Timeline;
import androidx.media3.exoplayer.ExoPlaybackException;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.LoadControl;
import androidx.media3.exoplayer.analytics.PlayerId;
import androidx.media3.exoplayer.source.MediaSource.MediaPeriodId;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import org.robolectric.util.ReflectionHelpers;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = TempoApp.class)
public class PlaybackRecoveryTest {
  @Test
  public void customShowOrderUsesFeedIdentityAndAppendsNewShows() throws Exception {
    Models.Show first = new Models.Show();
    first.url = "https://example.com/a";
    Models.Show second = new Models.Show();
    second.url = "https://example.com/b";
    Models.Show latest = new Models.Show();
    latest.url = "https://example.com/c";
    java.util.List<Models.Show> shows =
        new java.util.ArrayList<>(java.util.List.of(first, second, latest));
    String saved = new org.json.JSONArray(java.util.List.of(second.url, "removed", first.url))
        .toString();
    LibraryScreens.orderShows(shows, "custom", saved);
    assertEquals(java.util.List.of(second, first, latest), shows);
    shows.remove(first);
    LibraryScreens.orderShows(shows, "custom", saved);
    assertEquals(java.util.List.of(second, latest), shows);
  }

  @Test
  public void recoversOnlyRecentExplicitPlayIntentAndHonorsOptOut() {
    SharedPreferences p =
        RuntimeEnvironment.getApplication()
            .getSharedPreferences("recovery-test", Context.MODE_PRIVATE);
    long now = 1_000_000_000L;
    p.edit()
        .clear()
        .putBoolean("playback_wanted", true)
        .putLong("playback_pulse", now - 60000)
        .commit();
    assertTrue(PlaybackService.canRecover(p, now));
    p.edit().putBoolean("playback_wanted", false).commit();
    assertFalse(
        "User pause must not turn into an automatic resume", PlaybackService.canRecover(p, now));
    p.edit().putBoolean("playback_wanted", true).putBoolean("recover_playback", false).commit();
    assertFalse(PlaybackService.canRecover(p, now));
    p.edit()
        .putBoolean("recover_playback", true)
        .putLong("playback_pulse", now - 13 * 60 * 60_000L)
        .commit();
    assertFalse(
        "Do not resume an old session on a later app launch", PlaybackService.canRecover(p, now));
  }

  @Test
  public void processRecoveryHonorsTheSleepDeadline() {
    SharedPreferences p = RuntimeEnvironment.getApplication()
        .getSharedPreferences("sleep-recovery", Context.MODE_PRIVATE);
    long now = 1_000_000L;
    p.edit().putBoolean("playback_wanted", true).putLong("playback_pulse", now - 1000)
        .putLong("sleep_deadline", now + 500).commit();
    assertTrue(PlaybackService.canRecover(p, now));
    assertFalse(PlaybackService.canRecover(p, now + 500));
  }

  @Test
  public void queueSortPersistsPlacementAndKeepsEveryEpisode() {
    PodStore store = TempoApp.get().store;
    Models.Feed feed = LocalSearchTest.fixture("Queue sorting", 3);
    for (int i = 0; i < feed.episodes.size(); i++) {
      feed.episodes.get(i).published = i * 1000L + 100;
      feed.episodes.get(i).duration = (i == 1 ? 50 : i + 10) * 1000L;
    }
    store.mergeFeed(feed);
    for (Models.Episode item : feed.episodes) store.enqueue(item.id, false);
    store.sortQueue(0);
    assertEquals(feed.episodes.get(2).id, store.episodes("queue", null, null, 3).get(0).id);
    store.sortQueue(3);
    java.util.List<Models.Episode> sorted = store.episodes("queue", null, null, 3);
    assertEquals(3, sorted.size());
    assertEquals(feed.episodes.get(1).id, sorted.get(0).id);
  }

  @Test
  public void bulkQueueDoesNotMoveAnExistingEpisodeOrAddDuplicates() {
    PodStore store = TempoApp.get().store;
    Models.Feed feed = LocalSearchTest.fixture("Queue selection", 3);
    store.mergeFeed(feed);
    store.enqueue(feed.episodes.get(1).id, false);
    assertEquals(2, store.appendQueue(feed.episodes));
    assertEquals(0, store.appendQueue(feed.episodes));
    java.util.List<Models.Episode> queue = store.episodes("queue", null, null, 10);
    assertEquals(java.util.List.of(feed.episodes.get(1).id, feed.episodes.get(0).id,
        feed.episodes.get(2).id), queue.stream().map(e -> e.id).toList());
  }

  @Test
  public void queueUndoRestoresASavedPositionAndClampsItAfterQueueChanges() {
    PodStore store = TempoApp.get().store;
    Models.Feed feed = LocalSearchTest.fixture("Queue undo", 140);
    feed.show.url = "http://127.0.0.1:9/queue-undo.xml";
    for (Models.Episode episode : feed.episodes) {
      episode.feed = feed.show.url;
      episode.audio = "http://127.0.0.1:9/" + episode.id + ".mp3";
    }
    store.mergeFeed(feed);
    assertEquals(140, store.appendQueue(feed.episodes));
    String restored = feed.episodes.get(125).id;
    int originalPosition = store.queuePosition(restored);
    List<String> originalOrder =
        store.episodes("queue", null, null, 140).stream().map(e -> e.id).toList();

    store.removeQueue(restored);
    assertEquals(-1, store.queuePosition(restored));
    store.restoreQueuePosition(restored, originalPosition);
    assertEquals(originalOrder,
        store.episodes("queue", null, null, 140).stream().map(e -> e.id).toList());

    for (int i = 0; i < 40; i++) store.removeQueue(originalOrder.get(i));
    store.restoreQueuePosition(restored, originalPosition);
    List<String> expected = new java.util.ArrayList<>(originalOrder.subList(40, 140));
    expected.remove(restored);
    expected.add(restored);
    assertEquals(expected,
        store.episodes("queue", null, null, 140).stream().map(e -> e.id).toList());
  }

  @Test
  public void reselectingTheBufferingEpisodeKeepsTheCurrentPosition() {
    TempoApp app = TempoApp.get();
    Models.Feed feed = LocalSearchTest.fixture("Already playing", 1);
    Models.Episode staleRow = feed.episodes.get(0);
    staleRow.position = 1_000;
    app.store.mergeFeed(feed);
    app.store.prefs.edit().putBoolean("recover_playback", false).commit();
    var controller = Robolectric.buildService(PlaybackService.class).create();
    PlaybackService service = controller.get();
    try {
      service.play(staleRow);
      assertEquals(androidx.media3.common.Player.STATE_BUFFERING, service.player.getPlaybackState());
      service.player.seekTo(38_000);
      app.store.enqueue(staleRow.id, false);
      service.play(staleRow);
      assertEquals(38_000, service.player.getCurrentPosition());

      service.player.stop();
      assertEquals(androidx.media3.common.Player.STATE_IDLE, service.player.getPlaybackState());
      service.play(staleRow);
      assertEquals("Restarting the loaded episode must keep the live position",
          38_000, service.player.getCurrentPosition());
      assertTrue(service.wantsPlayback());
      service.toggle();
      service.player.stop();
      service.play(staleRow);
      assertEquals(38_000, service.player.getCurrentPosition());
      assertTrue(service.wantsPlayback());
      assertTrue(app.store.episodes("queue", null, null, 1).isEmpty());

      service.toggle();
      assertFalse(service.wantsPlayback());
      service.play(staleRow);
      assertTrue(service.wantsPlayback());
      assertEquals(38_000, service.player.getCurrentPosition());
    } finally {
      controller.destroy();
    }
  }

  @Test
  public void networkErrorsRemainRecoverableAndUnsupportedFormatsDoNotLoop() {
    assertFalse(
        PlaybackService.permanentFailure(
            new PlaybackException(
                "network", null, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED)));
    assertTrue(
        PlaybackService.permanentFailure(
            new PlaybackException(
                "format", null, PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED)));
  }

  @Test
  public void validatedConnectionExpeditesOneRetryWithoutResettingBackoff() throws Exception {
    TempoApp app = TempoApp.get();
    Models.Feed feed = LocalSearchTest.fixture("Reconnect", 1);
    app.store.mergeFeed(feed);
    app.store.prefs.edit().putBoolean("recover_playback", false).commit();
    var controller = Robolectric.buildService(PlaybackService.class).create();
    PlaybackService service = controller.get();
    ExoPlayer realPlayer = service.player;
    ExoPlaybackException failure = ExoPlaybackException.createForSource(new IOException("Network down"),
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED);
    AtomicInteger prepares = new AtomicInteger();
    var looper = Shadows.shadowOf(Looper.getMainLooper());
    var loadControlField = PlaybackService.class.getDeclaredField("loadControl");
    loadControlField.setAccessible(true);
    Object originalLoadControl = loadControlField.get(service);
    PodcastLoadControl loadControl = new PodcastLoadControl();
    loadControl.onPrepared(PlayerId.UNSET);
    PowerManager.WakeLock wake = ReflectionHelpers.getField(service, "recoveryWake");
    try {
      service.play(feed.episodes.get(0));
      // The real player's load control is bound to the playback thread.
      loadControlField.set(service, loadControl);
      service.playbackEvents.onPlaybackStateChanged(Player.STATE_READY);
      assertTrue(service.firstAudioMs() >= 0);
      service.player = (ExoPlayer) Proxy.newProxyInstance(ExoPlayer.class.getClassLoader(),
          new Class<?>[] {ExoPlayer.class}, (object, method, args) -> {
            switch (method.getName()) {
              case "getPlayerError":
                return failure;
              case "prepare":
                prepares.incrementAndGet();
                return null;
              case "play":
                return null;
              default:
                try {
                  return method.invoke(realPlayer, args);
                } catch (InvocationTargetException e) {
                  throw e.getCause();
                }
            }
          });

      service.playbackEvents.onPlayerError(failure);
      assertTrue(wake.isHeld());
      wake.release(); // Simulate the first wake window expiring while the phone is offline.
      service.retryOnValidatedConnection();
      assertTrue("Restored connectivity wakes a retry even after the first lease expires", wake.isHeld());
      looper.idleFor(Duration.ofMillis(499));
      assertEquals(0, prepares.get());
      looper.idleFor(Duration.ofMillis(1));
      assertEquals(1, prepares.get());
      LoadControl.Parameters twelveSeconds = new LoadControl.Parameters(
          PlayerId.UNSET, Timeline.EMPTY, new MediaPeriodId("episode"), 0, 12_000_000, 1f,
          true, false, C.TIME_UNSET, C.TIME_UNSET);
      assertTrue(loadControl.shouldStartPlayback(twelveSeconds));

      service.playbackEvents.onPlaybackStateChanged(Player.STATE_READY);
      assertFalse("Ready releases the retry wake lock", wake.isHeld());
      service.playbackEvents.onPlayerError(failure);
      assertTrue(wake.isHeld());
      // Validation arrives just before the initial lease expires. The next retry is two seconds out.
      long now = SystemClock.uptimeMillis();
      ReflectionHelpers.setField(service, "recoveryWakeUntil", now + 100);
      service.retryOnValidatedConnection();
      long renewedUntil = ReflectionHelpers.getField(service, "recoveryWakeUntil");
      assertEquals("Renew a held lease through the retry and its grace period", now + 7000, renewedUntil);
      looper.idleFor(Duration.ofMillis(1999));
      assertEquals(1, prepares.get());
      looper.idleFor(Duration.ofMillis(1));
      assertEquals(2, prepares.get());
      assertFalse("A second early reconnect needs a deeper reserve",
          loadControl.shouldStartPlayback(twelveSeconds));

      service.playbackEvents.onPlayerError(failure);
      service.toggle();
      service.retryOnValidatedConnection();
      assertFalse("An intentional Pause prevents a new retry wake lock", wake.isHeld());
      looper.idleFor(Duration.ofSeconds(5));
      assertEquals(2, prepares.get());
      assertFalse(service.wantsPlayback());

      LoadControl.Parameters fiveSeconds = new LoadControl.Parameters(
          PlayerId.UNSET, Timeline.EMPTY, new MediaPeriodId("episode"), 0, 5_000_000, 1f,
          true, false, C.TIME_UNSET, C.TIME_UNSET);
      service.toggle();
      assertEquals(3, prepares.get());
      assertTrue(service.wantsPlayback());
      assertFalse("In-app Play after an error waits for the recovery reserve",
          loadControl.shouldStartPlayback(fiveSeconds));
      assertTrue(loadControl.shouldStartPlayback(twelveSeconds));

      service.toggle();
      assertFalse(service.wantsPlayback());
      service.onGetSession(null).getPlayer().play();
      assertEquals(4, prepares.get());
      assertTrue(service.wantsPlayback());
      assertFalse("Android's Play command uses the same recovery reserve",
          loadControl.shouldStartPlayback(fiveSeconds));
      assertTrue(loadControl.shouldStartPlayback(twelveSeconds));

      service.setSleep(1, false);
      service.playbackEvents.onPlayerError(failure);
      assertTrue(wake.isHeld());
      // Simulate the retry callback running before the normal tick after the phone wakes.
      ReflectionHelpers.setField(service, "sleepAt", SystemClock.elapsedRealtime() - 1);
      Runnable recover = ReflectionHelpers.getField(service, "recover");
      recover.run();
      assertEquals("An expired sleep timer must prevent re-preparing the stream", 4, prepares.get());
      assertFalse(service.wantsPlayback());
      assertFalse(wake.isHeld());
      assertEquals("Off", service.sleepLabel());
    } finally {
      loadControlField.set(service, originalLoadControl);
      service.player = realPlayer;
      controller.destroy();
    }
  }

  @Test
  public void listPagesAvoidDescriptionsButFullDetailsAndDescriptionSearchRemainAvailable() {
    PodStore store = TempoApp.get().store;
    Models.Feed feed = new Models.Feed();
    feed.show.url = "https://example.com/large-feed";
    feed.show.title = "Large feed";
    feed.show.followed = true;
    String detail = "A searchable needle " + "long notes ".repeat(2000);
    for (int n = 0; n < 125; n++) {
      Models.Episode e = new Models.Episode();
      e.id = "page-fixture-" + n;
      e.feed = feed.show.url;
      e.audio = "https://example.com/" + n + ".mp3";
      e.title = "Episode " + n;
      e.description = detail;
      e.published = n;
      feed.episodes.add(e);
    }
    store.mergeFeed(feed);
    java.util.List<Models.Episode> first = store.episodePage("all", feed.show.url, null, 60, 0),
        second = store.episodePage("all", feed.show.url, null, 60, 60);
    assertEquals(60, first.size());
    assertEquals(60, second.size());
    assertEquals("", first.get(0).description);
    assertNotEquals(first.get(59).id, second.get(0).id);
    assertEquals(detail, store.episode(first.get(0).id).description);
    assertEquals(60, store.episodes("all", feed.show.url, "searchable needle", 60).size());
  }
}
