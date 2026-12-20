package app.tempo.podcasts;

import static app.tempo.podcasts.Models.*;
import static org.junit.Assert.*;

import android.app.Application;
import android.database.sqlite.SQLiteDatabase;
import androidx.test.core.app.ApplicationProvider;
import java.util.*;
import org.json.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = Application.class)
public class PlaylistTest {
  PodStore store;
  Application context;

  @Before
  public void setup() {
    context = ApplicationProvider.getApplicationContext();
    context.deleteDatabase("tempo.db");
    store = new PodStore(context);
  }

  @After
  public void close() {
    store.close();
  }

  Episode fixture(String id, boolean followed, int days) {
    Feed f = new Feed();
    f.show.url = "https://example.com/" + (followed ? "followed" : "other");
    f.show.title = "Technology show";
    f.show.followed = followed;
    Episode e = new Episode();
    e.id = id;
    e.feed = f.show.url;
    e.show = f.show.title;
    e.title = id;
    e.audio = "https://example.com/" + id + ".mp3";
    e.published = System.currentTimeMillis() - days * 86400000L;
    e.duration = 1200000;
    f.episodes.add(e);
    store.mergeFeed(f);
    return e;
  }

  static List<String> ids(List<Episode> eps) {
    List<String> ids = new ArrayList<>();
    for (Episode e : eps) ids.add(e.id);
    return ids;
  }

  @Test
  public void newReleasesIncludesRecentUnfinishedFollowedUnarchived() {
    fixture("recent", true, 0);
    fixture("old", true, 15);
    fixture("played", true, 0);
    fixture("archived", true, 0);
    fixture("other", false, 0);
    store.flag("played", "played", true);
    store.flag("archived", "archived", true);
    assertTrue(
        store.episodes("all", "https://example.com/followed", null, 60).stream()
            .noneMatch(e -> e.id.equals("archived")));
    assertEquals(
        List.of("archived"),
        ids(store.episodes("archived", "https://example.com/followed", null, 60)));
    assertEquals(List.of("recent"), ids(store.playlists.episodes("new-releases", 60, 0)));
  }

  @Test
  public void manualOrderUnfollowedArchiveAndBackupSurviveFreshDatabase() throws Exception {
    fixture("one", true, 0);
    fixture("two", false, 1);
    fixture("three", true, 2);
    Playlist p = store.playlists.create("My commute", false);
    for (String id : List.of("one", "two", "one", "three")) store.playlists.add(p.id, id);
    assertEquals(List.of("one", "two", "three"), ids(store.playlists.episodes(p.id, 60, 0)));
    store.playlists.move(p.id, "three", -1);
    store.flag("two", "archived", true);
    JSONObject backup = store.backup();
    store.close();
    context.deleteDatabase("tempo.db");
    store = new PodStore(context);
    store.restore(backup);
    assertEquals(List.of("one", "three", "two"), ids(store.playlists.episodes(p.id, 60, 0)));
    assertTrue(store.episode("two").archived);
    assertFalse(store.show("https://example.com/other").followed);
    assertTrue(store.episode("one").published > 0);
  }

  @Test
  public void smartRulesCombineDurationDownloadAndExplicitFeedSelection() throws Exception {
    Episode e = fixture("matching", true, 0);
    store.offlineStatus(e.id, true);
    fixture("other", true, 0);
    store.progress(e.id, 30000, 1200000, false);
    Playlist p = store.playlists.create("Saved progress", true);
    p.rules =
        new JSONObject()
            .put("status", "progress")
            .put("download", "saved")
            .put("min_minutes", 10)
            .put("max_minutes", 30)
            .toString();
    store.playlists.save(p);
    assertEquals(List.of(e.id), ids(store.playlists.episodes(p.id, 60, 0)));
    p.rules = new JSONObject(p.rules).put("feeds", new JSONArray()).toString();
    store.playlists.save(p);
    assertTrue(store.playlists.episodes(p.id, 60, 0).isEmpty());
  }

  @Test
  public void schemaV1UpgradePreservesQueueProgressStarsBookmarks() {
    fixture("old", true, 0);
    store.progress("old", 45678, 1200000, false);
    store.flag("old", "starred", true);
    store.enqueue("old", false);
    store.bookmark("old", 10000, "Bookmark");
    SQLiteDatabase db = store.getWritableDatabase();
    db.execSQL("ALTER TABLE episodes RENAME TO episodes_v2");
    db.execSQL(
        "CREATE TABLE episodes AS SELECT"
            + " id,feed,title,show_title,audio,image,description,mime,published,duration,bytes,position,played,starred,last_played,chapters,transcript,inline_chapters,website"
            + " FROM episodes_v2");
    db.execSQL("DROP TABLE episodes_v2");
    db.execSQL("ALTER TABLE shows RENAME TO shows_v2");
    db.execSQL(
        "CREATE TABLE shows AS SELECT"
            + " url,title,author,description,image,folder,followed,etag,modified,refreshed,error,speed,skip_start,skip_end,auto_download"
            + " FROM shows_v2");
    db.execSQL("DROP TABLE shows_v2");
    for (String table : List.of("playlists", "playlist_entries", "offline_status"))
      db.execSQL("DROP TABLE " + table);
    db.setVersion(1);
    store.close();
    store = new PodStore(context);
    assertEquals(45678, store.episode("old").position);
    assertTrue(store.episode("old").starred);
    assertEquals(List.of("old"), ids(store.episodes("queue", null, null, 10)));
    assertEquals(1, store.bookmarks("old").length());
    assertNotNull(store.playlists.get("new-releases"));
    assertFalse(store.episode("old").archived);
  }

  @Test
  public void sparseRssKeepsDirectoryArtworkAndCategories() {
    Episode e = fixture("one", true, 0);
    Show show = store.show(e.feed);
    show.image = "https://example.com/art.jpg";
    show.categories = "Technology";
    store.saveShow(show);
    Feed refresh = new Feed();
    refresh.show.url = e.feed;
    refresh.show.title = show.title;
    Episode next = new Episode();
    next.id = "next";
    next.feed = e.feed;
    next.title = "Next";
    next.audio = "https://example.com/next.mp3";
    refresh.episodes.add(next);
    store.mergeFeed(refresh);
    assertEquals(show.image, store.show(e.feed).image);
    assertEquals(show.image, store.episode("next").image);
    assertEquals("Technology", store.show(e.feed).categories);
  }
}
