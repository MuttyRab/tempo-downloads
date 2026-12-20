package app.tempo.podcasts;

import static org.junit.Assert.*;

import android.os.Looper;
import android.os.SystemClock;
import android.view.KeyEvent;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.source.SilenceMediaSource;
import java.time.Duration;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;
import org.robolectric.android.controller.ServiceController;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30, application = TempoApp.class)
@LooperMode(LooperMode.Mode.PAUSED)
public class HeadsetControlsTest {
  @Test public void androidTrackKeysAndGroupedPressesSeekWithoutToggling() {
    ServiceController<PlaybackService> controller = headsetService();
    PlaybackService service = controller.get();
    try {
      service.player.seekTo(15_000);
      send(service, KeyEvent.KEYCODE_MEDIA_NEXT);
      assertEquals(44_000, service.player.getCurrentPosition());
      send(service, KeyEvent.KEYCODE_MEDIA_PREVIOUS);
      assertEquals(33_000, service.player.getCurrentPosition());
      send(service, KeyEvent.KEYCODE_HEADSETHOOK);
      send(service, KeyEvent.KEYCODE_HEADSETHOOK);
      assertEquals(33_000, service.player.getCurrentPosition());
      Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(301));
      assertEquals(62_000, service.player.getCurrentPosition());
      for (int i = 0; i < 3; i++) send(service, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE);
      assertEquals(51_000, service.player.getCurrentPosition());
      assertFalse(service.wantsPlayback());
    } finally {
      controller.destroy();
    }
  }

  @Test public void delayedDeliveryKeepsSeparatePressesSeparate() {
    ServiceController<PlaybackService> controller = headsetService();
    PlaybackService service = controller.get();
    var main = Shadows.shadowOf(Looper.getMainLooper());
    try {
      main.idleFor(Duration.ofMillis(500));
      long now = SystemClock.uptimeMillis();
      sendAt(service, KeyEvent.KEYCODE_HEADSETHOOK, now - 400);
      sendAt(service, KeyEvent.KEYCODE_HEADSETHOOK, now - 50);
      assertTrue("The earlier press starts playback", service.wantsPlayback());
      main.idleFor(Duration.ofMillis(301));
      assertFalse("The later press pauses playback", service.wantsPlayback());
    } finally {
      controller.destroy();
    }
  }

  @Test public void tappingPlayCancelsAnEarlierPendingHeadsetToggle() {
    ServiceController<PlaybackService> controller = headsetService();
    PlaybackService service = controller.get();
    try {
      send(service, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE);
      assertFalse(service.wantsPlayback());
      service.toggle();
      Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(301));
      assertTrue(service.wantsPlayback());
    } finally {
      controller.destroy();
    }
  }

  @Test public void duplicatedPressesAndDifferentDevicesDoNotProduceAnAccidentalSeek() {
    ServiceController<PlaybackService> controller = headsetService();
    PlaybackService service = controller.get();
    var main = Shadows.shadowOf(Looper.getMainLooper());
    try {
      service.player.seekTo(15_000);
      int hook = KeyEvent.KEYCODE_HEADSETHOOK;
      long first = SystemClock.uptimeMillis();
      sendAt(service, hook, first, 4);
      sendAt(service, hook, first, 4);
      main.idleFor(Duration.ofMillis(301));
      assertTrue("Duplicate delivery is a single Play press", service.wantsPlayback());
      service.toggle();
      assertFalse(service.wantsPlayback());

      sendAt(service, hook, SystemClock.uptimeMillis(), 4);
      main.idleFor(Duration.ofMillis(100));
      sendAt(service, hook, SystemClock.uptimeMillis(), 7);
      assertTrue("The first device's press is handled separately", service.wantsPlayback());
      main.idleFor(Duration.ofMillis(301));
      assertFalse("The second device's press pauses playback", service.wantsPlayback());
      assertEquals(15_000, service.player.getCurrentPosition());
    } finally {
      controller.destroy();
    }
  }

  @Test public void staleDuplicateCannotTurnDoublePressIntoTriplePressOrPause() {
    ServiceController<PlaybackService> controller = headsetService();
    PlaybackService service = controller.get();
    var main = Shadows.shadowOf(Looper.getMainLooper());
    try {
      service.player.seekTo(15_000);
      main.idleFor(Duration.ofMillis(200));
      long second = SystemClock.uptimeMillis();
      long first = second - 120;
      int hook = KeyEvent.KEYCODE_HEADSETHOOK;
      sendAt(service, hook, first, 4);
      sendAt(service, hook, second, 4);
      sendAt(service, hook, first, 4);
      assertEquals("Delayed duplicate must not trigger a triple-press rewind",
          15_000, service.player.getCurrentPosition());
      main.idleFor(Duration.ofMillis(301));
      assertEquals(44_000, service.player.getCurrentPosition());
      sendAt(service, hook, first, 4);
      main.idleFor(Duration.ofMillis(301));
      assertFalse("Delayed duplicate after the skip must not toggle playback", service.wantsPlayback());
      assertEquals(44_000, service.player.getCurrentPosition());
    } finally {
      controller.destroy();
    }
  }

  @Test public void mediaItemControllerCommandsUseTheConfiguredTimeSkips() throws Exception {
    ServiceController<PlaybackService> controller = headsetService();
    PlaybackService service = controller.get();
    try {
      Player controls = service.onGetSession(null).getPlayer();
      Player.Commands[] announced = {null};
      controls.addListener(new Player.Listener() {
        @Override public void onAvailableCommandsChanged(Player.Commands commands) {
          announced[0] = commands;
        }
      });
      service.player.setMediaSource(new SilenceMediaSource.Factory()
          .setDurationUs(120_000_000L).createMediaSource());
      service.player.prepare();
      for (int i = 0; i < 100 && (announced[0] == null || !announced[0].contains(
          Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)); i++) {
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50));
        Thread.sleep(10);
      }
      assertTrue("Fixture must expose a seekable timeline", service.player.isCommandAvailable(
          Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM));
      service.player.seekTo(15_000);
      for (int command : new int[] {
          Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_PREVIOUS,
          Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM}) {
        assertTrue("Controller command should be available: " + command,
            controls.isCommandAvailable(command));
        assertTrue(controls.getAvailableCommands().contains(command));
        assertNotNull("Listeners must receive command availability", announced[0]);
        assertTrue("Listeners must retain mapped command: " + command, announced[0].contains(command));
      }
      send(service, KeyEvent.KEYCODE_HEADSETHOOK);
      controls.seekToNextMediaItem();
      assertEquals(44_000, service.player.getCurrentPosition());
      Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(301));
      assertFalse("An explicit next command cancels a pending headset toggle", service.wantsPlayback());
      assertEquals(44_000, service.player.getCurrentPosition());

      send(service, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE);
      send(service, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE);
      controls.seekToPreviousMediaItem();
      assertEquals(33_000, service.player.getCurrentPosition());
      Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(301));
      assertEquals("An explicit previous command cancels a pending double press",
          33_000, service.player.getCurrentPosition());
      assertFalse("Seeking must keep intentional pause", service.wantsPlayback());
      service.player.clearMediaItems();
      Shadows.shadowOf(Looper.getMainLooper()).idle();
      for (int command : new int[] {
          Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_PREVIOUS,
          Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM}) {
        assertFalse(controls.isCommandAvailable(command));
        assertFalse(controls.getAvailableCommands().contains(command));
        assertFalse(announced[0].contains(command));
      }
    } finally {
      controller.destroy();
    }
  }

  private ServiceController<PlaybackService> headsetService() {
    TempoApp app = TempoApp.get();
    Models.Feed feed = LocalSearchTest.fixture("Headset", 1);
    feed.show.url = "http://127.0.0.1:9/headset-fixture.xml";
    feed.episodes.get(0).feed = feed.show.url;
    feed.episodes.get(0).audio = "http://127.0.0.1:9/headset-fixture.mp3";
    app.store.mergeFeed(feed);
    app.store.prefs.edit().putString("current", feed.episodes.get(0).id)
        .putInt("skip_forward", 29).putInt("skip_back", 11)
        .putBoolean("recover_playback", false).commit();
    return Robolectric.buildService(PlaybackService.class).create();
  }

  private void send(PlaybackService playback, int code) {
    Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1));
    sendAt(playback, code, SystemClock.uptimeMillis());
  }

  private void sendAt(PlaybackService playback, int code, long eventTime) {
    sendAt(playback, code, eventTime, KeyEvent.KEYCODE_UNKNOWN);
  }

  private void sendAt(PlaybackService playback, int code, long eventTime, int device) {
    assertTrue(playback.handleMediaKey(new KeyEvent(
        eventTime, eventTime, KeyEvent.ACTION_DOWN, code, 0, 0, device, 0)));
    assertTrue(playback.handleMediaKey(new KeyEvent(
        eventTime, eventTime, KeyEvent.ACTION_UP, code, 0, 0, device, 0)));
  }
}
