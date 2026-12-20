package app.tempo.podcasts;

import static org.junit.Assert.*;

import android.os.PowerManager;
import androidx.media3.common.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.android.controller.ServiceController;
import org.robolectric.annotation.*;
import org.robolectric.util.ReflectionHelpers;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = TempoApp.class)
@LooperMode(LooperMode.Mode.PAUSED)
public class PlaybackShutdownTest {
  @Test
  public void latePlayerCallbacksAfterShutdownCannotAcquireRecoveryWakeOrChangeIntent() {
    TempoApp app = TempoApp.get();
    Models.Feed feed = LocalSearchTest.fixture("Recovery episode", 1);
    app.store.mergeFeed(feed);
    Models.Episode e = feed.episodes.get(0);
    app.store
        .prefs
        .edit()
        .putString("current", e.id)
        .putBoolean("playback_wanted", true)
        .putLong("playback_pulse", System.currentTimeMillis())
        .commit();
    ServiceController<PlaybackService> controller =
        Robolectric.buildService(PlaybackService.class).create();
    PlaybackService service = controller.get();
    Player.Listener events = service.playbackEvents;
    assertNotNull(events);
    controller.destroy();
    String before = app.store.prefs.getString("playback_events", "");
    events.onPlayerError(
        new PlaybackException("Release callback", null, PlaybackException.ERROR_CODE_TIMEOUT));
    events.onPlaybackStateChanged(Player.STATE_ENDED);
    events.onIsPlayingChanged(false);
    events.onPlayWhenReadyChanged(false, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST);
    assertTrue(
        "Recoverable interruption keeps its play intent",
        app.store.prefs.getBoolean("playback_wanted", false));
    assertEquals(
        "Late events are ignored", before, app.store.prefs.getString("playback_events", ""));
    assertFalse(
        ((PowerManager.WakeLock) ReflectionHelpers.getField(service, "recoveryWake")).isHeld());
    assertNull(PlaybackService.active);
  }
}
