package app.tempo.podcasts;

import static app.tempo.podcasts.Models.*;
import static org.junit.Assert.*;

import android.app.Application;
import android.database.sqlite.SQLiteDatabase;
import java.util.*;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30, application = Application.class)
public class ShowPagingTest {
  static final String FEED = "https://example.com/archive";

  static Feed archive(int count) {
    Feed feed = new Feed();
    feed.show.url = FEED;
    feed.show.title = "Long archive";
    feed.show.followed = true;
    feed.show.refreshed = System.currentTimeMillis();
    for (int i = 0; i < count; i++) {
      Episode episode = new Episode();
      episode.id = String.format(Locale.ROOT, "archive-%05d", i);
      episode.title = "Episode " + i;
      episode.feed = FEED;
      episode.audio = "https://example.com/" + i + ".mp3";
      episode.published = i / 7;
      feed.episodes.add(episode);
    }
    return feed;
  }

  @Test public void walkArchiveBothWaysWithoutSkippingEqualDates() {
    try (PodStore store = new PodStore(RuntimeEnvironment.getApplication())) {
      store.mergeFeed(archive(2505));
      for (boolean oldest : new boolean[] {false, true}) {
        int found = 0;
        String after = "";
        while (true) {
          List<Episode> page = store.showEpisodePage(FEED, "all", "", oldest, after);
          int displayed = Math.min(60, page.size());
          for (int i = 0; i < displayed; i++) {
            int expected = oldest ? found : 2504 - found;
            assertEquals(String.format(Locale.ROOT, "archive-%05d", expected), page.get(i).id);
            found++;
          }
          if (page.size() <= 60) break;
          after = PodStore.showCursor(page.get(displayed - 1));
        }
        assertEquals(2505, found);
      }
    }
  }

  @Test public void newReleaseDoesNotShiftNextPage() {
    try (PodStore store = new PodStore(RuntimeEnvironment.getApplication())) {
      store.mergeFeed(archive(120));
      String boundary = PodStore.showCursor(store.showEpisodePage(FEED, "all", "", false, "").get(59));
      Feed update = archive(1);
      update.episodes.get(0).id = "new";
      update.episodes.get(0).published = 999;
      store.mergeFeed(update);
      List<Episode> next = store.showEpisodePage(FEED, "all", "", false, boundary);
      assertEquals("archive-00059", next.get(0).id);
      assertEquals(60, next.size());
    }
  }

  @Test public void upgradeKeepsProgressQueueAndUndatedEpisodes() {
    try (PodStore store = new PodStore(RuntimeEnvironment.getApplication())) {
      store.mergeFeed(archive(130));
      store.progress("archive-00003", 44000, 120000, false);
      store.enqueue("archive-00003", false);
      SQLiteDatabase db = store.getWritableDatabase();
      db.execSQL("UPDATE episodes SET published=NULL WHERE id='archive-00003'");
      db.execSQL("DROP INDEX episode_feed");
      db.execSQL("CREATE INDEX episode_feed ON episodes(feed,published DESC)");
      db.setVersion(2);
    }
    try (PodStore store = new PodStore(RuntimeEnvironment.getApplication())) {
      assertEquals(44000, store.episode("archive-00003").position);
      assertEquals("archive-00003", store.episodes("queue", null, null, 1).get(0).id);
      assertTrue(store.showEpisodePage(FEED, "all", "", true, "").stream()
          .anyMatch(episode -> episode.id.equals("archive-00003") && episode.published == 0));
    }
  }
}
