package app.tempo.podcasts;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.media.AudioDeviceInfo;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAlertDialog;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30, application = TempoApp.class, qualifiers = "w240dp-h432dp-mdpi")
public class AirPodsOnPlayTest {
  @Test public void continuesOnCurrentOutputWithoutADialogOrBluetoothCallback() {
    shadowOf(TempoApp.get()).grantPermissions(
        "app.tempo.podcasts.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION");
    try (var controller = Robolectric.buildActivity(MainActivity.class).create()) {
      MainActivity activity = controller.get();
      activity.store.prefs.edit().putBoolean(AirPodsOnPlay.ENABLED, true).commit();
      AtomicInteger starts = new AtomicInteger();
      AtomicInteger reconnects = new AtomicInteger();
      activity.airPodsOnPlay = new AirPodsOnPlay(activity.store.prefs, cancelled -> {
        assertEquals(1, starts.get());
        reconnects.incrementAndGet();
        // Never report a connection, as when AirPods are out of range.
      });
      activity.airPodsOnPlay.play(starts::incrementAndGet);
      assertEquals(1, starts.get());
      assertEquals(1, reconnects.get());
      assertNull(ShadowAlertDialog.getLatestAlertDialog());
      assertNull(shadowOf(activity).getNextStartedActivity());
    }
  }

  @Test public void recentPlayAndPauseCancelStaleReconnects() {
    var prefs = TempoApp.get().store.prefs;
    prefs.edit().putBoolean(AirPodsOnPlay.ENABLED, true).commit();
    List<AtomicBoolean> attempts = new ArrayList<>();
    AtomicInteger starts = new AtomicInteger();
    AirPodsOnPlay flow = new AirPodsOnPlay(prefs, attempts::add);
    flow.play(starts::incrementAndGet);
    assertFalse(attempts.get(0).get());
    flow.play(starts::incrementAndGet);
    assertTrue(attempts.get(0).get());
    assertFalse(attempts.get(1).get());
    flow.clear();
    assertTrue(attempts.get(1).get());
    assertEquals(2, starts.get());
  }

  @Test public void disabledSettingDoesNotRequestReconnectOrDelayPlayback() {
    var prefs = TempoApp.get().store.prefs;
    prefs.edit().putBoolean(AirPodsOnPlay.ENABLED, false).commit();
    AtomicInteger starts = new AtomicInteger();
    AirPodsOnPlay flow = new AirPodsOnPlay(prefs, cancelled -> fail("Opt-out must be honored"));
    flow.play(starts::incrementAndGet);
    assertEquals(1, starts.get());
  }

  @Test public void onlyMatchesBluetoothMediaOutputsNamedAirPods() {
    assertTrue(AirPodsConnection.isAirPodsOutput(
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, "My AirPods Pro"));
    assertTrue(AirPodsConnection.isAirPodsOutput(AudioDeviceInfo.TYPE_BLE_HEADSET, "AIRPODS"));
    assertFalse(AirPodsConnection.isAirPodsOutput(AudioDeviceInfo.TYPE_BLUETOOTH_SCO, "AirPods"));
    assertFalse(AirPodsConnection.isAirPodsOutput(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, "Car Audio"));
    assertFalse(AirPodsConnection.isAirPodsOutput(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, "AirPods"));
  }
}
