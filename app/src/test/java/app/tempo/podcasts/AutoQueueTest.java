package app.tempo.podcasts;

import static org.junit.Assert.*;

import android.app.Application;
import androidx.test.core.app.ApplicationProvider;
import java.util.List;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = Application.class)
public class AutoQueueTest {
  @Test public void onlyNewEpisodesAppendAcrossBatchesAndRepeatRefresh() throws Exception {
    Application app = ApplicationProvider.getApplicationContext();
    try (PodStore store = new PodStore(app); MockWebServer server = new MockWebServer()) {
      server.start();
      String url = server.url("/rss").toString();
      Repository repository = new Repository(app, store);
      try {
        store.setAutoQueue(url, true);
        String original = LiveRefreshTest.item("manual", 60);
        server.enqueue(feed(original));
        repository.follow(url);
        assertTrue(queue(store).isEmpty());
        store.enqueue(store.episodes("all", url, null, 1).get(0).id, false);

        StringBuilder episodes = new StringBuilder(original);
        for (int i = 1; i <= 14; i++) episodes.append(LiveRefreshTest.item("new-" + i, i));
        server.enqueue(feed(episodes.toString()));
        repository.refreshAll(false);
        List<Models.Episode> queued = queue(store);
        assertEquals(6, queued.size());
        assertEquals("manual", queued.get(0).title);
        assertEquals("new-5", queued.get(5).title);
        String removed = queued.get(1).id;
        store.removeQueue(removed);
        server.enqueue(feed(episodes.toString()));
        repository.refreshAll(true);
        assertEquals(5, queue(store).size());
        assertTrue(queue(store).stream().noneMatch(e -> e.id.equals(removed)));

        store.setAutoQueue(url, false);
        server.enqueue(feed(episodes + LiveRefreshTest.item("opted-out", 0)));
        repository.refreshAll(true);
        assertEquals(5, queue(store).size());
      } finally {
        repository.io.shutdownNow();
      }
    }
  }

  @Test public void automaticLimitKeepsManualQueueOrderAndSlots() {
    Application app = ApplicationProvider.getApplicationContext();
    try (PodStore store = new PodStore(app)) {
      Models.Feed saved = new Models.Feed();
      saved.show.url = "https://example.com/archive";
      saved.show.followed = true;
      for (int i = 0; i < 99; i++) saved.episodes.add(episode(saved.show.url, "manual-" + i));
      store.mergeFeed(saved);
      for (Models.Episode e : saved.episodes) store.enqueue(e.id, false);
      store.setAutoQueue(saved.show.url, true);
      Models.Feed latest = new Models.Feed();
      latest.show.url = saved.show.url;
      latest.episodes.add(episode(saved.show.url, "first"));
      latest.episodes.add(episode(saved.show.url, "second"));
      assertEquals(1, store.mergeFeed(latest, 5));
      assertEquals("manual-0", queue(store).get(0).id);
      assertEquals("first", queue(store).get(99).id);
      store.enqueue("second", false);
      assertEquals("second", queue(store).get(100).id);
    }
  }

  private static List<Models.Episode> queue(PodStore store) {
    return store.episodes("queue", null, null, 2000);
  }

  private static MockResponse feed(String items) {
    return new MockResponse().setBody("<rss><channel><title>Queue test</title>" + items + "</channel></rss>");
  }

  private static Models.Episode episode(String url, String id) {
    Models.Episode e = new Models.Episode();
    e.feed = url;
    e.id = id;
    e.audio = "https://example.com/" + id + ".mp3";
    return e;
  }
}
