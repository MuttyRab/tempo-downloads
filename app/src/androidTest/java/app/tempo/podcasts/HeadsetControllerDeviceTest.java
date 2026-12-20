package app.tempo.podcasts;

import static org.junit.Assert.*;

import android.content.ComponentName;
import android.os.Looper;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.source.SilenceMediaSource;
import androidx.media3.session.MediaController;
import androidx.media3.session.SessionToken;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import com.google.common.util.concurrent.ListenableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
public class HeadsetControllerDeviceTest {
  @Test
  public void controllerMediaItemCommandsSeekWithinTheEpisodeWhilePaused() throws Exception {
    TempoApp app = TempoApp.get();
    Models.Feed feed = new Models.Feed();
    feed.show.url = "https://example.com/controller-feed";
    feed.show.title = "Controller fixture";
    Models.Episode episode = new Models.Episode();
    episode.id = "controller-device-fixture";
    episode.feed = feed.show.url;
    episode.title = "Controller skip test";
    episode.audio = "https://example.com/controller.mp3";
    feed.episodes.add(episode);
    app.store.mergeFeed(feed);
    app.store.prefs.edit().putString("current", episode.id).putBoolean("playback_wanted", false)
        .putBoolean("live_updates", false).putBoolean("preload", false)
        .putInt("skip_forward", 29).putInt("skip_back", 11).commit();
    try (ActivityScenario<MainActivity> activity = ActivityScenario.launch(MainActivity.class)) {
      PlaybackDeviceTest.await("playback service", 60, () -> PlaybackService.active != null);
      AtomicReference<ListenableFuture<MediaController>> connecting = new AtomicReference<>();
      PlaybackDeviceTest.main(() -> connecting.set(new MediaController.Builder(app,
          new SessionToken(app, new ComponentName(app, PlaybackService.class)))
          .setApplicationLooper(Looper.getMainLooper()).buildAsync()));
      MediaController controller = connecting.get().get(60, TimeUnit.SECONDS);
      try {
        PlaybackDeviceTest.main(() -> {
          assertFalse(controller.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM));
          PlaybackService.active.player.setMediaSource(new SilenceMediaSource.Factory()
              .setDurationUs(120_000_000L).createMediaSource());
          PlaybackService.active.player.prepare();
        });
        AtomicBoolean commandsReady = new AtomicBoolean();
        PlaybackDeviceTest.await("connected controller receives time skip commands", 60, () -> {
          PlaybackDeviceTest.main(() -> commandsReady.set(
              controller.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
              && controller.isCommandAvailable(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)));
          return commandsReady.get();
        });
        PlaybackDeviceTest.main(() -> {
          assertTrue(controller.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM));
          assertTrue(controller.isCommandAvailable(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM));
          PlaybackService.active.player.seekTo(15_000);
        });
        AtomicLong position = new AtomicLong();
        PlaybackDeviceTest.main(controller::seekToNextMediaItem);
        PlaybackDeviceTest.await("forward command reaches service", 15, () -> {
          PlaybackDeviceTest.main(() -> position.set(PlaybackService.active.player.getCurrentPosition()));
          return position.get() == 44_000;
        });
        PlaybackDeviceTest.main(controller::seekToPreviousMediaItem);
        PlaybackDeviceTest.await("back command reaches service", 15, () -> {
          PlaybackDeviceTest.main(() -> position.set(PlaybackService.active.player.getCurrentPosition()));
          return position.get() == 33_000;
        });
        PlaybackDeviceTest.main(() -> {
          assertFalse(PlaybackService.active.wantsPlayback());
          PlaybackService.active.player.clearMediaItems();
        });
        PlaybackDeviceTest.await("connected controller loses empty timeline commands", 15, () -> {
          PlaybackDeviceTest.main(() -> commandsReady.set(
              controller.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
              || controller.isCommandAvailable(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)));
          return !commandsReady.get();
        });
        System.out.println("TEMPO_DEVICE controller_media_item_time_skips_while_paused=PASS");
      } finally {
        PlaybackDeviceTest.main(controller::release);
      }
    }
  }
}
