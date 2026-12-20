package app.tempo.podcasts;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.bluetooth.BluetoothA2dp;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.content.Context;
import android.content.pm.PackageManager;
import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.Build;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

final class AirPodsConnection {
  private static final AudioAttributes PODCAST_AUDIO = new AudioAttributes.Builder()
      .setUsage(AudioAttributes.USAGE_MEDIA)
      .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
      .build();
  private static final Executor bluetoothWorker = Executors.newSingleThreadExecutor(work -> {
    Thread thread = new Thread(work, "tempo-airpods");
    thread.setDaemon(true);
    return thread;
  });

  private AirPodsConnection() {}

  static void requestAccess(Activity activity) {
    if (!canConnect(activity)) {
      activity.requestPermissions(new String[] {Manifest.permission.BLUETOOTH_CONNECT}, 41);
    }
  }

  static void tryReconnect(Context context, AtomicBoolean cancelled) {
    Context app = context.getApplicationContext();
    bluetoothWorker.execute(() -> connect(app, cancelled));
  }

  private static boolean canConnect(Context context) {
    return Build.VERSION.SDK_INT < 31 || context.checkSelfPermission(
        Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED;
  }

  @SuppressLint("MissingPermission") // Permission is checked before accessing Bluetooth.
  private static void connect(Context context, AtomicBoolean cancelled) {
    if (cancelled.get()) return;
    try {
      if (!canConnect(context) || airPodsRouted(context) || cancelled.get()) return;
      BluetoothManager manager = context.getSystemService(BluetoothManager.class);
      BluetoothAdapter adapter = manager == null ? null : manager.getAdapter();
      if (adapter == null || !adapter.isEnabled()) return;
      BluetoothDevice target = null;
      for (BluetoothDevice paired : adapter.getBondedDevices()) {
        String alias = Build.VERSION.SDK_INT >= 30 ? paired.getAlias() : null;
        if (!isAirPodsName(alias) && !isAirPodsName(paired.getName()))
          continue;
        if (target != null) return; // Let the user choose when more than one pair matches.
        target = paired;
      }
      if (target == null || cancelled.get()) return;
      BluetoothDevice device = target;
      adapter.getProfileProxy(context, new BluetoothProfile.ServiceListener() {
        @Override public void onServiceConnected(int profile, BluetoothProfile proxy) {
          bluetoothWorker.execute(() -> {
            try {
              if (!cancelled.get() && proxy instanceof BluetoothA2dp)
                requestAudioRoute((BluetoothA2dp) proxy, device, cancelled);
            } catch (ReflectiveOperationException | RuntimeException ignored) {
              // Keep playing on the current route when the firmware rejects the request.
            } finally {
              adapter.closeProfileProxy(profile, proxy);
            }
          });
        }

        @Override public void onServiceDisconnected(int profile) {}
      }, BluetoothProfile.A2DP);
    } catch (RuntimeException ignored) {
      // Bluetooth can be turned off or its permission withdrawn during this attempt.
    }
  }

  private static boolean airPodsRouted(Context context) {
    AudioManager audio = context.getSystemService(AudioManager.class);
    if (audio == null) return false;
    try {
      List<AudioDeviceInfo> devices = Build.VERSION.SDK_INT >= 33
          ? audio.getAudioDevicesForAttributes(PODCAST_AUDIO)
          : Arrays.asList(audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS));
      return devices.stream().anyMatch(device ->
          isAirPodsOutput(device.getType(), device.getProductName()));
    } catch (RuntimeException unavailable) {
      return false;
    }
  }

  static boolean isAirPodsOutput(int type, CharSequence name) {
    return (type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || type == AudioDeviceInfo.TYPE_BLE_HEADSET)
        && isAirPodsName(name);
  }

  private static boolean isAirPodsName(CharSequence name) {
    return name != null && name.toString().toLowerCase(Locale.ROOT).contains("airpods");
  }

  @SuppressLint("MissingPermission")
  private static void requestAudioRoute(
      BluetoothA2dp profile, BluetoothDevice device, AtomicBoolean cancelled)
      throws ReflectiveOperationException {
    int state = profile.getConnectionState(device);
    if (state == BluetoothProfile.STATE_CONNECTING || cancelled.get()) return;
    // These non-SDK calls are allowed on some Android builds. Honor runtime access checks.
    String operation = state == BluetoothProfile.STATE_CONNECTED ? "setActiveDevice" : "connect";
    BluetoothA2dp.class.getMethod(operation, BluetoothDevice.class).invoke(profile, device);
  }
}
