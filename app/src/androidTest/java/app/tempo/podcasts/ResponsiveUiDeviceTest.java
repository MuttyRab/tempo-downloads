package app.tempo.podcasts;

import static org.junit.Assert.*;

import android.content.*;
import android.content.pm.*;
import android.os.*;
import android.view.*;
import android.widget.*;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import java.util.*;
import java.util.concurrent.atomic.*;
import okhttp3.mockwebserver.*;
import org.junit.*;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
public class ResponsiveUiDeviceTest {
  TempoApp app;

  @Before
  public void setup() {
    app =
        (TempoApp)
            InstrumentationRegistry.getInstrumentation().getTargetContext().getApplicationContext();
    app.store
        .prefs
        .edit()
        .putBoolean("live_updates", false)
        .putBoolean("preload", false)
        .putBoolean("show_grid", false)
        .putBoolean("playback_wanted", false)
        .commit();
  }

  @Test
  public void rapidNavigationAndScrolledRefreshKeepTheSameWindowAndList() throws Exception {
    for (int i = 0; i < 120; i++) {
      Models.Show show = new Models.Show();
      show.url = "https://example.com/native-responsive/" + i;
      show.title = String.format(Locale.ROOT, "Native show %03d", i);
      show.followed = true;
      app.store.saveShow(show);
    }
    try (ActivityScenario<MainActivity> activity = ActivityScenario.launch(MainActivity.class)) {
      AtomicBoolean ready = new AtomicBoolean();
      PlaybackDeviceTest.await(
          "library rows",
          40,
          () -> {
            activity.onActivity(
                a -> ready.set(a.list != null && a.list.getAdapter().getCount() > 100));
            return ready.get();
          });
      AtomicReference<View> root = new AtomicReference<>();
      activity.onActivity(
          a -> {
            root.set(a.root);
            for (int i = 0; i < 8; i++) {
              a.go("playlists");
              a.go("library");
            }
            assertSame(root.get(), a.root);
            assertTrue(a.list.getAdapter().getCount() > 100);
            a.list.setSelectionFromTop(45, -3);
          });
      InstrumentationRegistry.getInstrumentation().waitForIdleSync();
      AtomicReference<ListView> list = new AtomicReference<>();
      AtomicReference<Object> anchor = new AtomicReference<>();
      AtomicInteger offset = new AtomicInteger(), initialCount = new AtomicInteger();
      activity.onActivity(
          a -> {
            list.set(a.list);
            anchor.set(a.list.getChildAt(0).getTag());
            offset.set(a.list.getChildAt(0).getTop());
            initialCount.set(a.list.getAdapter().getCount());
          });
      Models.Show inserted = new Models.Show();
      inserted.url = "https://example.com/new-responsive/" + SystemClock.elapsedRealtime();
      inserted.title = "AAA new arrival";
      inserted.followed = true;
      app.store.saveShow(inserted);
      activity.onActivity(MainActivity::reloadVisibleRows);
      PlaybackDeviceTest.await(
          "refreshed row",
          30,
          () -> {
            activity.onActivity(
                a -> ready.set(a.list.getAdapter().getCount() == initialCount.get() + 1));
            return ready.get();
          });
      InstrumentationRegistry.getInstrumentation().waitForIdleSync();
      activity.onActivity(
          a -> {
            assertSame(root.get(), a.root);
            assertSame(list.get(), a.list);
            assertEquals(anchor.get(), a.list.getChildAt(0).getTag());
            assertEquals(offset.get(), a.list.getChildAt(0).getTop());
            a.pullRefresh.setRefreshing(true);
            assertFalse(a.pullRefresh.isRefreshing());
            System.out.println(
                "TEMPO_DEVICE persistent_window_scrolled_refresh_rapid_tabs=PASS width="
                    + a.getResources().getConfiguration().screenWidthDp);
          });
    }
  }

  @Test
  public void downwardPlayerGestureAndThemeChangeKeepAudioPlaying() throws Exception {
    ResilienceDeviceTest fixture = new ResilienceDeviceTest();
    fixture.setup();
    try (MockWebServer source = new MockWebServer()) {
      source.setDispatcher(
          new Dispatcher() {
            @Override
            public MockResponse dispatch(RecordedRequest request) {
              return fixture.response(request);
            }
          });
      source.start(java.net.InetAddress.getByName("127.0.0.1"), 0);
      Models.Episode episode = fixture.fixture(source, "Minimize active audio");
      try (ActivityScenario<MainActivity> activity = ActivityScenario.launch(MainActivity.class)) {
        activity.onActivity(a -> a.play(episode));
        AtomicBoolean playing = new AtomicBoolean();
        PlaybackDeviceTest.await(
            "lazy-started player playing",
            60,
            () -> {
              activity.onActivity(
                  a ->
                      playing.set(
                          PlaybackService.active != null
                              && PlaybackService.active.player.isPlaying()));
              return playing.get();
            });
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        activity.onActivity(
            a -> {
              assertEquals("player", a.page);
              assertNotNull(a.root.findViewWithTag("action:Minimize player"));
              View details = a.root.findViewWithTag("player:details");
              PlayerSheet sheet = (PlayerSheet) a.body.getChildAt(0);
              float x = details.getLeft() + details.getWidth() / 2f, y = details.getTop() + 8;
              long time = SystemClock.uptimeMillis();
              sheet.dispatchTouchEvent(
                  MotionEvent.obtain(time, time, MotionEvent.ACTION_DOWN, x, y, 0));
              sheet.dispatchTouchEvent(
                  MotionEvent.obtain(time, time + 90, MotionEvent.ACTION_MOVE, x, y + 45, 0));
              sheet.dispatchTouchEvent(
                  MotionEvent.obtain(time, time + 180, MotionEvent.ACTION_UP, x, y + 110, 0));
              assertTrue(sheet.getTranslationY() > 0);
            });
        PlaybackDeviceTest.await(
            "minimize transition finishes", 5,
            () -> {
              AtomicBoolean minimized = new AtomicBoolean();
              activity.onActivity(a -> minimized.set(!a.page.equals("player")));
              return minimized.get();
            });
        activity.onActivity(a -> {
              assertNotNull(a.mini);
              assertEquals(episode.id, PlaybackService.active.currentId());
              assertTrue(PlaybackService.active.player.getPlayWhenReady());
            });
        for (String theme : new String[] {"dark", "light", "system"}) {
          LauncherIcon.apply(app, theme);
          List<ResolveInfo> launchers =
              app.getPackageManager()
                  .queryIntentActivities(
                      new Intent(Intent.ACTION_MAIN)
                          .addCategory(Intent.CATEGORY_LAUNCHER)
                          .setPackage(app.getPackageName()),
                      0);
          assertEquals(1, launchers.size());
        }
        activity.onActivity(
            a -> {
              assertTrue(PlaybackService.active.player.getPlayWhenReady());
              assertEquals(episode.id, PlaybackService.active.currentId());
              System.out.println(
                  "TEMPO_DEVICE swipe_minimize_and_launcher_change_preserve_playback=PASS");
              PlaybackService.active.player.pause();
            });
      }
    }
  }
}
