package app.tempo.podcasts;

import static org.junit.Assert.*;

import android.content.Context;
import android.net.*;
import java.lang.reflect.Field;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import okhttp3.mockwebserver.*;
import okio.Buffer;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import org.robolectric.shadows.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30, application = TempoApp.class)
public class MobilePreloadTest {
  @Test
  public void defaultsPreloadOnMeteredDataAndActiveTransferYieldsToPlayback() throws Exception {
    TempoApp app = TempoApp.get();
    app.store.prefs.edit().remove("preload").remove("mobile_preload").commit();
    ConnectivityManager network =
        (ConnectivityManager) app.getSystemService(Context.CONNECTIVITY_SERVICE);
    ShadowConnectivityManager shadow = Shadows.shadowOf(network);
    shadow.setActiveNetworkInfo(
        ShadowNetworkInfo.newInstance(
            NetworkInfo.DetailedState.CONNECTED, ConnectivityManager.TYPE_MOBILE, 0, true, true));
    NetworkCapabilities capabilities = ShadowNetworkCapabilities.newInstance();
    Shadows.shadowOf(capabilities).addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR);
    Shadows.shadowOf(capabilities).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
    shadow.setNetworkCapabilities(network.getActiveNetwork(), capabilities);
    assertTrue(network.isActiveNetworkMetered());
    assertTrue(app.audio.canWarm());
    try (MockWebServer source = new MockWebServer()) {
      source.enqueue(
          new MockResponse()
              .setBody(new Buffer().write(new byte[256 * 1024]))
              .throttleBody(1024, 100, TimeUnit.MILLISECONDS));
      source.start();
      Models.Episode episode = new Models.Episode();
      episode.id = "metered-warm";
      episode.audio = source.url("/episode.mp3").toString();
      episode.bytes = 256 * 1024;
      app.audio.preload(Collections.singletonList(episode));
      assertNotNull(
          "A fresh install must preload over cellular without a setting change",
          source.takeRequest(15, TimeUnit.SECONDS));
      app.audio.networkPriority(true);
      Field writer = AudioEngine.class.getDeclaredField("writer");
      writer.setAccessible(true);
      long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
      while (writer.get(app.audio) != null && System.nanoTime() < until) Thread.sleep(10);
      assertNull(
          "An active preload body must be canceled when playback needs data",
          writer.get(app.audio));
      assertTrue(PlaybackPriority.isBlocked());
      app.audio.networkPriority(false);
      app.store.prefs.edit().putBoolean("mobile_preload", false).commit();
      assertFalse("An explicit mobile-data opt-out remains respected", app.audio.canWarm());
    } finally {
      app.audio.networkPriority(false);
    }
  }

  @Test
  public void turningOffMobilePreloadingCancelsAnActiveCellularTransfer() throws Exception {
    TempoApp app = TempoApp.get();
    app.store.prefs.edit().remove("preload").remove("mobile_preload")
        .putBoolean("live_updates", false).commit();
    ConnectivityManager network =
        (ConnectivityManager) app.getSystemService(Context.CONNECTIVITY_SERVICE);
    ShadowConnectivityManager shadow = Shadows.shadowOf(network);
    shadow.setActiveNetworkInfo(ShadowNetworkInfo.newInstance(
        NetworkInfo.DetailedState.CONNECTED, ConnectivityManager.TYPE_MOBILE, 0, true, true));
    NetworkCapabilities capabilities = ShadowNetworkCapabilities.newInstance();
    Shadows.shadowOf(capabilities).addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR);
    Shadows.shadowOf(capabilities).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
    shadow.setNetworkCapabilities(network.getActiveNetwork(), capabilities);
    Shadows.shadowOf(app).grantPermissions("app.tempo.podcasts.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION");

    try (MockWebServer source = new MockWebServer();
        var controller = Robolectric.buildActivity(MainActivity.class).create()) {
      source.enqueue(new MockResponse().setBody(new Buffer().write(new byte[256 * 1024]))
          .throttleBody(1024, 100, TimeUnit.MILLISECONDS));
      source.start();
      Models.Episode episode = new Models.Episode();
      episode.id = "mobile-preload-opt-out";
      episode.audio = source.url("/episode.mp3").toString();
      episode.bytes = 256 * 1024;
      app.audio.preload(Collections.singletonList(episode));
      assertNotNull(source.takeRequest(15, TimeUnit.SECONDS));

      MainActivity activity = controller.get();
      android.widget.LinearLayout settings = activity.vertical();
      SettingsScreen.group1(activity, settings);
      ArrayList<android.view.View> matches = new ArrayList<>();
      settings.findViewsWithText(matches, "Preload on mobile data",
          android.view.View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
      assertEquals(1, matches.size());
      ((android.widget.Switch) matches.get(0)).setChecked(false);
      assertFalse(app.store.prefs.getBoolean("mobile_preload", true));

      Field writer = AudioEngine.class.getDeclaredField("writer");
      writer.setAccessible(true);
      long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
      while (writer.get(app.audio) != null && System.nanoTime() < until) Thread.sleep(10);
      assertNull("The mobile-data switch must stop bytes already being preloaded",
          writer.get(app.audio));
      assertFalse(app.audio.canWarm());
    }
  }

  @Test
  public void cancelledQueuedPreloadsStayCancelledAndFreshRequestsStillWork() throws Exception {
    TempoApp app = TempoApp.get();
    app.store.prefs.edit().remove("preload").remove("mobile_preload").commit();
    ConnectivityManager network =
        (ConnectivityManager) app.getSystemService(Context.CONNECTIVITY_SERVICE);
    ShadowConnectivityManager shadow = Shadows.shadowOf(network);
    shadow.setActiveNetworkInfo(ShadowNetworkInfo.newInstance(
        NetworkInfo.DetailedState.CONNECTED, ConnectivityManager.TYPE_MOBILE, 0, true, true));
    NetworkCapabilities capabilities = ShadowNetworkCapabilities.newInstance();
    Shadows.shadowOf(capabilities).addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR);
    Shadows.shadowOf(capabilities).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
    shadow.setNetworkCapabilities(network.getActiveNetwork(), capabilities);

    Field executor = AudioEngine.class.getDeclaredField("warm");
    executor.setAccessible(true);
    ExecutorService worker = (ExecutorService) executor.get(app.audio);
    CountDownLatch occupied = new CountDownLatch(1), release = new CountDownLatch(1);
    worker.execute(() -> {
      occupied.countDown();
      try {
        release.await();
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
      }
    });
    try (MockWebServer source = new MockWebServer()) {
      source.enqueue(new MockResponse().setBody(new Buffer().write(new byte[4096])));
      source.start();
      assertTrue(occupied.await(5, TimeUnit.SECONDS));
      Models.Episode episode = new Models.Episode();
      episode.id = "cancelled-before-start";
      episode.audio = source.url("/episode.mp3").toString();
      episode.bytes = 4096;
      app.audio.preload(Collections.singletonList(episode));
      app.audio.cancelWarm();
      release.countDown();
      worker.submit(() -> {}).get(10, TimeUnit.SECONDS);
      assertEquals("Cancelled queued work must not reach the publisher", 0, source.getRequestCount());

      app.audio.preload(Collections.singletonList(episode));
      worker.submit(() -> {}).get(10, TimeUnit.SECONDS);
      assertEquals(1, source.getRequestCount());
      assertTrue(app.audio.headPrepared(episode));
    } finally {
      release.countDown();
      app.audio.cancelWarm();
    }
  }
}
