package app.tempo.podcasts;

import static org.junit.Assert.*;

import android.app.Application;
import androidx.test.core.app.ApplicationProvider;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import okhttp3.mockwebserver.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = Application.class)
public class LiveRefreshTest {
  static String item(String id, int minutes) {
    return "<item><title>"
        + id
        + "</title><guid>"
        + id
        + "</guid><pubDate>"
        + DateTimeFormatter.RFC_1123_DATE_TIME.format(
            ZonedDateTime.now(ZoneOffset.UTC).minusMinutes(minutes))
        + "</pubDate><enclosure url='https://example.com/"
        + id
        + ".mp3' type='audio/mpeg'/></item>";
  }

  @Test
  @Config(sdk = 30, application = TempoApp.class, qualifiers = "w240dp-h432dp-mdpi")
  @org.robolectric.annotation.LooperMode(org.robolectric.annotation.LooperMode.Mode.PAUSED)
  public void pullFromPlaylistBodyChecksPublisherAndUpdatesTheSameList() throws Exception {
    TempoApp app = TempoApp.get();
    org.robolectric.Shadows.shadowOf(app).grantPermissions(
        "app.tempo.podcasts.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION");
    app.store.prefs.edit().putBoolean("preload", false).putBoolean("live_updates", false).commit();
    try (MockWebServer server = new MockWebServer();
        org.robolectric.android.controller.ActivityController<MainActivity> controller =
            org.robolectric.Robolectric.buildActivity(MainActivity.class).create()) {
      String start = "<rss><channel><title>Followed</title>";
      String end = "</channel></rss>";
      server.enqueue(new MockResponse().setHeader("ETag", "old")
          .setBody(start + item("existing", 10) + end));
      server.enqueue(new MockResponse().setHeader("ETag", "new")
          .setBody(start + item("incoming", 0) + item("existing", 10) + end));
      server.start();
      MainActivity activity = controller.get();
      activity.repo.follow(server.url("/rss").toString());
      assertNotNull(server.takeRequest(5, java.util.concurrent.TimeUnit.SECONDS));
      PlaylistScreen.open(activity, "new-releases");
      UiAwait.reads(activity);
      activity.root.measure(android.view.View.MeasureSpec.makeMeasureSpec(240, android.view.View.MeasureSpec.EXACTLY),
          android.view.View.MeasureSpec.makeMeasureSpec(360, android.view.View.MeasureSpec.EXACTLY));
      activity.root.layout(0, 0, 240, 360);
      android.widget.ListView list = activity.list;
      long time = android.os.SystemClock.uptimeMillis();
      for (int action : new int[] {android.view.MotionEvent.ACTION_DOWN,
          android.view.MotionEvent.ACTION_MOVE, android.view.MotionEvent.ACTION_UP}) {
        android.view.MotionEvent event = android.view.MotionEvent.obtain(time, time, action,
            22, action == android.view.MotionEvent.ACTION_DOWN ? 84 : 144, 0);
        activity.pullRefresh.dispatchTouchEvent(event);
        event.recycle();
      }
      assertTrue(activity.busy);
      RecordedRequest request = server.takeRequest(5, java.util.concurrent.TimeUnit.SECONDS);
      assertNotNull(request);
      assertEquals("no-cache", request.getHeader("Cache-Control"));
      long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
      var main = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper());
      while (activity.busy && System.nanoTime() < deadline) {
        main.idle();
        Thread.sleep(5);
      }
      assertFalse(activity.busy);
      main.idleFor(java.time.Duration.ofMillis(300));
      UiAwait.reads(activity);
      assertSame(list, activity.list);
      assertEquals("playlist", activity.page);
      assertEquals("incoming", ((Models.Episode) list.getAdapter().getItem(1)).title);
    }
  }

  @Test
  public void forcedRefreshFindsNewEpisodeWithoutLosingProgress() throws Exception {
    Application c = ApplicationProvider.getApplicationContext();
    c.deleteDatabase("tempo.db");
    try (PodStore store = new PodStore(c);
        MockWebServer server = new MockWebServer()) {
      server.enqueue(
          new MockResponse()
              .setHeader("ETag", "old")
              .setBody(
                  "<rss><channel><title>Followed</title>" + item("old", 10) + "</channel></rss>"));
      server.enqueue(
          new MockResponse()
              .setHeader("ETag", "new")
              .setBody(
                  "<rss><channel><title>Followed</title>"
                      + item("new", 0)
                      + item("old", 10)
                      + "</channel></rss>"));
      server.start();
      Repository repository = new Repository(c, store);
      Models.Show show = repository.follow(server.url("/rss").toString());
      Models.Episode old = store.episodes("all", show.url, null, 1).get(0);
      store.progress(old.id, 45000, 600000, false);
      assertEquals(1, repository.refreshAll(true));
      List<Models.Episode> releases = store.playlists.episodes("new-releases", 60, 0);
      assertEquals(2, releases.size());
      assertEquals("new", releases.get(0).title);
      assertEquals(45000, store.episode(old.id).position);
      server.takeRequest();
      RecordedRequest request = server.takeRequest();
      assertNull(request.getHeader("If-None-Match"));
      assertEquals("no-cache", request.getHeader("Cache-Control"));
      assertEquals("new", store.show(show.url).etag);
      repository.io.shutdownNow();
    }
  }

  @Test
  public void automaticRefreshReusesUnchangedFeed() throws Exception {
    Application c = ApplicationProvider.getApplicationContext();
    c.deleteDatabase("tempo.db");
    try (PodStore store = new PodStore(c);
        MockWebServer server = new MockWebServer()) {
      server.enqueue(
          new MockResponse()
              .setHeader("ETag", "same")
              .setBody(
                  "<rss><channel><title>Followed</title>" + item("one", 1) + "</channel></rss>"));
      server.enqueue(new MockResponse().setResponseCode(304));
      server.start();
      Repository repository = new Repository(c, store);
      Models.Show show = repository.follow(server.url("/rss").toString());
      assertEquals(1, repository.refreshAll(false));
      server.takeRequest();
      assertEquals("same", server.takeRequest().getHeader("If-None-Match"));
      assertEquals(1, store.episodes("all", show.url, null, 60).size());
      repository.io.shutdownNow();
    }
  }
}
