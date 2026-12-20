package app.tempo.podcasts;

import static org.junit.Assert.*;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.InputStream;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
public class LocalEpisodesDeviceTest {
  @Test public void importedMp3PlaysAndSeeksWithoutNetwork() throws Exception {
    var inst = InstrumentationRegistry.getInstrumentation();
    var app = (TempoApp) inst.getTargetContext().getApplicationContext();
    try (InputStream input = inst.getContext().getAssets().open("no-seek-table.mp3")) {
      assertTrue(LocalEpisodes.copy(app, app.store, "Offline episode.mp3", input));
    }
    var episode = app.store.episodes("all", LocalEpisodes.FEED, null, 10).get(0);
    assertTrue(LocalEpisodes.file(app, episode).isFile());
    try (InputStream input = inst.getContext().getAssets().open("no-seek-table.mp3")) {
      assertFalse(LocalEpisodes.copy(app, app.store, "Duplicate.mp3", input));
    }
    assertEquals(1, app.store.episodes("all", LocalEpisodes.FEED, null, 10).size());
    try (var scenario = ActivityScenario.launch(MainActivity.class)) {
      scenario.onActivity(activity -> {
        activity.go("imports");
        activity.play(episode);
      });
      AtomicBoolean matches = new AtomicBoolean();
      PlaybackDeviceTest.await("offline playback", 120, () -> {
        inst.runOnMainSync(() -> {
          var s = PlaybackService.active;
          matches.set(s != null && episode.id.equals(s.currentId()) && s.player.isPlaying());
        });
        return matches.get();
      });
      inst.runOnMainSync(() -> PlaybackService.active.player.seekTo(9000));
      PlaybackDeviceTest.await("offline seek", 60, () -> {
        inst.runOnMainSync(() -> {
          var s = PlaybackService.active;
          matches.set(s != null && s.player.isCurrentMediaItemSeekable()
              && s.player.getCurrentPosition() >= 8500 && s.player.isPlaying());
        });
        return matches.get();
      });
      assertTrue(app.store.renameImportedEpisode(episode, "Renamed offline"));
      inst.runOnMainSync(() -> {
        var s = PlaybackService.active;
        long position = s.player.getCurrentPosition();
        s.refreshImportedTitle(episode.id, "Renamed offline");
        assertEquals(episode.id, s.currentId());
        assertEquals("Renamed offline", s.player.getCurrentMediaItem().mediaMetadata.title.toString());
        assertTrue(s.player.getPlayWhenReady());
        assertTrue(s.player.getCurrentPosition() >= position - 100);
      });
      PlaybackDeviceTest.await("continued offline playback", 60, () -> {
        inst.runOnMainSync(() -> matches.set(PlaybackService.active.player.isPlaying()
            && PlaybackService.active.player.getCurrentPosition() >= 9500));
        return matches.get();
      });
      inst.runOnMainSync(() -> PlaybackService.active.detachImportedAudio(episode.id));
    }
    LocalEpisodes.remove(app, app.store, episode);
    assertFalse(LocalEpisodes.file(app, episode).exists());
  }
}
