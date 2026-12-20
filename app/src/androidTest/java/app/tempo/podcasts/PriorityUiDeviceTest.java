package app.tempo.podcasts;

import static org.junit.Assert.*;

import android.graphics.*;
import android.os.*;
import android.view.*;
import android.widget.*;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import okhttp3.mockwebserver.*;
import okio.Buffer;
import org.junit.*;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
public class PriorityUiDeviceTest {
  TempoApp app;
  ResilienceDeviceTest fixture;

  @Before
  public void setup() throws Exception {
    app =
        (TempoApp)
            InstrumentationRegistry.getInstrumentation().getTargetContext().getApplicationContext();
    fixture = new ResilienceDeviceTest();
    fixture.app = app;
    try (InputStream in =
        InstrumentationRegistry.getInstrumentation().getContext().getAssets().open("fixture.mp3")) {
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      byte[] bytes = new byte[8192];
      int n;
      while ((n = in.read(bytes)) != -1) out.write(bytes, 0, n);
      fixture.tone = out.toByteArray();
    }
    app.store
        .prefs
        .edit()
        .putBoolean("preload", false)
        .putBoolean("live_updates", false)
        .putBoolean("artwork_mobile", true)
        .commit();
  }

  @Test
  public void stalledArtworkYieldsToPlaybackThenDecodesAndReusesCache() throws Exception {
    CountDownLatch started = new CountDownLatch(1);
    AtomicInteger calls = new AtomicInteger();
    Bitmap bitmap = Bitmap.createBitmap(40, 40, Bitmap.Config.ARGB_8888);
    bitmap.eraseColor(0xff2674ad);
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    bitmap.compress(Bitmap.CompressFormat.PNG, 100, out);
    byte[] png = out.toByteArray();
    try (MockWebServer server = new MockWebServer();
        ActivityScenario<MainActivity> activity = ActivityScenario.launch(MainActivity.class)) {
      server.setDispatcher(
          new Dispatcher() {
            public MockResponse dispatch(RecordedRequest r) {
              if (r.getPath().startsWith("/art")) {
                int count = calls.incrementAndGet();
                started.countDown();
                return count == 1
                    ? new MockResponse()
                        .setBody(new Buffer().write(png).write(new byte[64000]))
                        .throttleBody(1024, 1, TimeUnit.SECONDS)
                    : new MockResponse()
                        .setBody(new Buffer().write(png))
                        .setHeader("Content-Type", "image/png");
              }
              return fixture.response(r);
            }
          });
      server.start();
      Models.Episode e = fixture.fixture(server, "Artwork priority");
      String image = server.url("/art-" + SystemClock.elapsedRealtime() + ".png").toString();
      PlaybackPriority.audioNeedsData(false);
      activity.onActivity(
          a -> {
            a.body.removeAllViews();
            a.body.addView(
                new Visuals.Cover(a, "Real test artwork", image),
                new FrameLayout.LayoutParams(120, 120));
          });
      assertTrue(started.await(30, TimeUnit.SECONDS));
      PlaybackDeviceTest.await("service", 60, () -> PlaybackService.active != null);
      PlaybackDeviceTest.main(() -> PlaybackService.active.play(e));
      AtomicLong position = new AtomicLong();
      PlaybackDeviceTest.await(
          "audio playing while artwork stalls",
          60,
          () -> {
            PlaybackDeviceTest.main(
                () -> position.set(PlaybackService.active.player.getCurrentPosition()));
            return position.get() > 1500;
          });
      PlaybackDeviceTest.await("artwork resumes", 30, () -> Visuals.cachedArtwork(image) != null);
      assertEquals(0xff2674ad, Visuals.cachedArtwork(image).getPixel(20, 20));
      assertEquals(2, calls.get());
      activity.onActivity(
          a -> {
            a.body.removeAllViews();
            a.body.addView(
                new Visuals.Cover(a, "Cached artwork", image),
                new FrameLayout.LayoutParams(120, 120));
          });
      assertEquals(2, calls.get());
      PlaybackDeviceTest.main(() -> PlaybackService.active.player.pause());
      System.out.println(
          "TEMPO_DEVICE artwork_priority_playback=PASS position="
              + position.get()
              + " art_requests="
              + calls.get()
              + " decoded=40x40");
    }
  }

  @Test
  public void nativeEpisodeSwipesQueueArchiveAndUndo() throws Exception {
    try (MockWebServer server = new MockWebServer();
        ActivityScenario<MainActivity> activity = ActivityScenario.launch(MainActivity.class)) {
      server.start();
      Models.Episode e = fixture.fixture(server, "Swipe fixture");
      e.published = System.currentTimeMillis();
      Models.Feed f = new Models.Feed();
      f.show = app.store.show(e.feed);
      f.episodes.add(e);
      app.store.mergeFeed(f);
      activity.onActivity(
          a -> {
            app.store.removeQueue(e.id);
            a.page = "show";
            a.feed = e.feed;
            a.render();
          });
      InstrumentationRegistry.getInstrumentation().waitForIdleSync();
      activity.onActivity(
          a -> {
            View row = a.root.findViewWithTag("episode:" + e.id);
            assertNotNull(row);
            swipe((MainActivity.EpisodeRow) row, true);
          });
      assertTrue(
          app.store.episodes("queue", null, null, 2000).stream()
              .anyMatch(item -> item.id.equals(e.id)));
      InstrumentationRegistry.getInstrumentation().waitForIdleSync();
      activity.onActivity(
          a -> swipe((MainActivity.EpisodeRow) a.root.findViewWithTag("episode:" + e.id), false));
      assertTrue(app.store.episode(e.id).archived);
      assertTrue(
          app.store.playlists.episodes("new-releases", 1000, 0).stream()
              .noneMatch(item -> item.id.equals(e.id)));
      PlaybackDeviceTest.main(UndoBar::undoCurrent);
      assertFalse(app.store.episode(e.id).archived);
      assertTrue(
          app.store.episodes("queue", null, null, 2000).stream()
              .anyMatch(item -> item.id.equals(e.id)));
      System.out.println("TEMPO_DEVICE native_swipe_queue_archive_undo=PASS");
    }
  }

  static void swipe(MainActivity.EpisodeRow row, boolean right) {
    long now = SystemClock.uptimeMillis();
    float start = row.getWidth() * (right ? .2f : .8f), end = row.getWidth() * (right ? .8f : .2f);
    for (int n = 0; n < 4; n++) {
      MotionEvent event =
          MotionEvent.obtain(
              now,
              now + n * 50,
              n == 0
                  ? MotionEvent.ACTION_DOWN
                  : n == 3 ? MotionEvent.ACTION_UP : MotionEvent.ACTION_MOVE,
              start + (end - start) * n / 3,
              row.getHeight() * .5f,
              0);
      row.dispatchTouchEvent(event);
      event.recycle();
    }
  }
}
