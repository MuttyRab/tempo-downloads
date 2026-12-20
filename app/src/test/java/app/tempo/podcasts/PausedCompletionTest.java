package app.tempo.podcasts;

import static org.junit.Assert.*;
import androidx.media3.common.Player;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30, application = TempoApp.class)
@LooperMode(LooperMode.Mode.PAUSED)
public class PausedCompletionTest {
  @Test public void lateEndAfterPauseDoesNotConsumeTheQueueOrResumePlayback() {
    TempoApp app = TempoApp.get();
    Models.Feed feed = LocalSearchTest.fixture("Paused completion", 2);
    for (Models.Episode episode : feed.episodes) episode.audio = "http://127.0.0.1:9/fixture.mp3";
    app.store.mergeFeed(feed);
    Models.Episode first = feed.episodes.get(0), next = feed.episodes.get(1);
    app.store.prefs.edit().putString("current", first.id).putBoolean("recover_playback", false)
        .putBoolean("playback_wanted", false).putBoolean("autoplay", true).commit();
    app.store.enqueue(next.id, false);
    var lifecycle = Robolectric.buildService(PlaybackService.class).create();
    PlaybackService service = lifecycle.get();
    try {
      service.player.play();
      assertTrue(service.wantsPlayback());
      service.onGetSession(null).getPlayer().pause();
      assertFalse(service.wantsPlayback());
      service.playbackEvents.onPlaybackStateChanged(Player.STATE_ENDED);
      assertEquals("An end event cannot replace the episode after Pause", first.id, service.currentId());
      assertFalse("An end event cannot undo Pause", service.wantsPlayback());
      assertFalse(service.player.getPlayWhenReady());
      assertEquals(next.id, app.store.episodes("queue", null, null, 1).get(0).id);
      assertFalse("A stale end event does not mark a paused episode completed", app.store.episode(first.id).played);
    } finally { lifecycle.destroy(); }
  }

  @Test public void activeCompletionStillAdvancesToTheNextQueuedEpisode() {
    TempoApp app = TempoApp.get();
    Models.Feed feed = LocalSearchTest.fixture("Playing completion", 2);
    for (Models.Episode episode : feed.episodes) episode.audio = "http://127.0.0.1:9/fixture.mp3";
    app.store.mergeFeed(feed);
    Models.Episode first = feed.episodes.get(0), next = feed.episodes.get(1);
    app.store.prefs.edit().putString("current", first.id).putBoolean("recover_playback", false)
        .putBoolean("playback_wanted", false).putBoolean("autoplay", true).commit();
    app.store.enqueue(next.id, false);
    var lifecycle = Robolectric.buildService(PlaybackService.class).create();
    PlaybackService service = lifecycle.get();
    try {
      service.player.play();
      assertTrue(service.wantsPlayback());
      service.playbackEvents.onPlaybackStateChanged(Player.STATE_ENDED);
      assertEquals(next.id, service.currentId());
      assertTrue(service.wantsPlayback());
      assertTrue(app.store.episode(first.id).played);
      assertTrue(app.store.episodes("queue", null, null, 1).isEmpty());
    } finally { lifecycle.destroy(); }
  }
}
