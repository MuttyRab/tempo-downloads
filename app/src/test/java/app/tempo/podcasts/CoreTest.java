package app.tempo.podcasts;

import static app.tempo.podcasts.Models.*;
import static org.junit.Assert.*;

import android.app.Application;
import androidx.test.core.app.ApplicationProvider;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.json.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = Application.class)
public class CoreTest {
  PodStore db;

  @Before
  public void setup() {
    Application c = ApplicationProvider.getApplicationContext();
    c.deleteDatabase("tempo.db");
    db = new PodStore(c);
  }

  @After
  public void close() {
    db.close();
  }

  static InputStream stream(String s) {
    return new ByteArrayInputStream(s.getBytes(StandardCharsets.UTF_8));
  }

  Feed fixture() throws Exception {
    return FeedParser.parse(
        stream(
            "<rss version='2.0' xmlns:itunes='http://www.itunes.com/dtds/podcast-1.0.dtd'"
                + " xmlns:podcast='https://podcastindex.org/namespace/1.0'"
                + " xmlns:psc='http://podlove.org/simple-chapters'><channel><title>Test &amp;"
                + " Talk</title><itunes:author>Author</itunes:author><itunes:image"
                + " href='https://example.com/art.jpg'/><item><title>Episode"
                + " One</title><guid>guid-1</guid><description><![CDATA[<p>Real"
                + " notes</p>]]></description><pubDate>Mon, 02 Nov 2026 10:00:00"
                + " +0000</pubDate><itunes:duration>1:02:03</itunes:duration><enclosure"
                + " url='https://cdn.example.com/a.mp3' type='audio/mpeg'"
                + " length='12345'/><podcast:chapters"
                + " url='https://example.com/chapters.json'/><podcast:transcript"
                + " url='https://example.com/transcript.vtt'"
                + " type='text/vtt'/><psc:chapters><psc:chapter start='00:15'"
                + " title='Start'/></psc:chapters></item></channel></rss>"),
        "https://example.com/rss");
  }

  @Test
  public void rssParsesPodcastMetadataAndPlayableEnclosure() throws Exception {
    Feed f = fixture();
    assertEquals("Test & Talk", f.show.title);
    assertEquals("Author", f.show.author);
    assertEquals(1, f.episodes.size());
    Episode e = f.episodes.get(0);
    assertEquals("https://cdn.example.com/a.mp3", e.audio);
    assertEquals(3_723_000, e.duration);
    assertEquals("Test & Talk", e.show);
    assertEquals(f.show.image, e.image);
    assertTrue(e.published > 0);
    assertEquals("https://example.com/transcript.vtt", e.transcript);
    assertEquals(15, new JSONArray(e.inlineChapters).getJSONObject(0).getInt("startTime"));
  }

  @Test
  public void atomRelativeEnclosureAndNoVideo() throws Exception {
    Feed f =
        FeedParser.parse(
            stream(
                "<feed xmlns='http://www.w3.org/2005/Atom'><title>Atom"
                    + " Show</title><entry><id>one</id><title>Audio</title><link rel='enclosure'"
                    + " type='audio/mp4' href='../a.m4a'/></entry><entry><title>Video"
                    + " only</title><link rel='enclosure' type='video/mp4'"
                    + " href='/v.mp4'/></entry></feed>"),
            "https://example.com/feeds/rss");
    assertEquals(1, f.episodes.size());
    assertEquals("https://example.com/a.m4a", f.episodes.get(0).audio);
  }

  @Test
  public void opmlNestedDeduplicatedAndRoundTrips() throws Exception {
    String s =
        "<opml version='2.0'><body><outline text='Folder'><outline text='One &amp; two'"
            + " xmlUrl='https://example.com/rss'/><outline title='Again'"
            + " xmlUrl='https://example.com/rss'/><outline"
            + " xmlUrl='https://second.example/rss?x=1&amp;y=2'/></outline></body></opml>";
    List<Show> shows = FeedParser.opml(stream(s));
    assertEquals(2, shows.size());
    assertEquals(
        shows.get(1).url, FeedParser.opml(stream(FeedParser.exportOpml(shows))).get(1).url);
    assertEquals(
        2, new Repository(ApplicationProvider.getApplicationContext(), db).importOpml(stream(s)));
    assertEquals(
        0, new Repository(ApplicationProvider.getApplicationContext(), db).importOpml(stream(s)));
    assertEquals(2, db.shows().size());
  }

  @Test
  public void refreshPreservesProgressStarsAndShowSettings() throws Exception {
    Feed f = fixture();
    f.show.followed = true;
    db.mergeFeed(f);
    Episode e = f.episodes.get(0);
    db.progress(e.id, 65_000, 3_723_000, false);
    db.flag(e.id, "starred", true);
    Show s = db.show(f.show.url);
    s.speed = 1.5f;
    s.skipStart = 30;
    s.folder = "Travel";
    s.autoDownload = true;
    db.saveShow(s);
    db.mergeFeed(fixture());
    assertEquals(65_000, db.episode(e.id).position);
    assertTrue(db.episode(e.id).starred);
    assertTrue(db.show(s.url).followed);
    assertEquals(1.5f, db.show(s.url).speed, .01f);
    assertEquals("Travel", db.show(s.url).folder);
    assertTrue(db.show(s.url).autoDownload);
  }

  @Test
  public void queueOrderingAndDuplicateInsertionAreStable() throws Exception {
    Feed f = fixture();
    Episode first = f.episodes.get(0);
    Episode other = new Episode();
    other.id = "two";
    other.feed = f.show.url;
    other.title = "Other";
    other.audio = "https://example.com/b.mp3";
    f.episodes.add(other);
    db.mergeFeed(f);
    db.enqueue(first.id, false);
    db.enqueue(other.id, false);
    db.enqueue(first.id, true);
    List<Episode> q = db.episodes("queue", null, null, 20);
    assertEquals(2, q.size());
    assertEquals(first.id, q.get(0).id);
    db.moveQueue(first.id, 1);
    assertEquals(other.id, db.episodes("queue", null, null, 20).get(0).id);
    db.flag(other.id, "played", true);
    assertEquals(1, db.episodes("queue", null, null, 20).size());
  }

  @Test
  public void backupRestoresUnplayedQueueAndBookmarks() throws Exception {
    Feed f = fixture();
    f.show.followed = true;
    db.mergeFeed(f);
    String id = f.episodes.get(0).id;
    db.enqueue(id, false);
    db.bookmark(id, 12000, "Interesting");
    JSONObject backup = db.backup();
    db.getWritableDatabase().delete("episodes", null, null);
    db.getWritableDatabase().delete("queue", null, null);
    db.getWritableDatabase().delete("shows", null, null);
    db.getWritableDatabase().delete("bookmarks", null, null);
    db.restore(backup);
    assertEquals(1, db.shows().size());
    assertEquals(1, db.episodes("queue", null, null, 20).size());
    assertEquals(1, db.bookmarks(id).length());
    db.restore(backup);
    assertEquals(1, db.bookmarks(id).length());
  }

  @Test
  public void searchTreatsPercentLiterally() throws Exception {
    Feed f = fixture();
    f.show.followed = true;
    f.episodes.get(0).title = "100% human";
    db.mergeFeed(f);
    assertEquals(1, db.episodes("inbox", null, "%", 100).size());
    assertEquals(0, db.episodes("inbox", null, "_", 100).size());
  }

  @Test
  public void cacheKeyChangesWithEnclosureWhileEpisodeIdentityPersists() throws Exception {
    Episode e = fixture().episodes.get(0);
    String id = e.id, key = AudioEngine.cacheKey(e);
    e.audio += "?new=1";
    assertEquals(id, e.id);
    assertNotEquals(key, AudioEngine.cacheKey(e));
  }

  @Test
  public void boundedReadRejectsExcessData() throws Exception {
    try {
      Repository.readBounded(stream("123456"), 5);
      fail("oversized input accepted");
    } catch (IOException expected) {
    }
    assertEquals("12345", Repository.readBounded(stream("12345"), 5));
  }

  @Test
  public void rejectsNonPodcastXml() throws Exception {
    try {
      FeedParser.parse(stream("<html><body>Not a feed</body></html>"), "https://example.com/rss");
      fail("non-feed accepted");
    } catch (IOException expected) {
    }
  }

  @Test
  public void livePublisherFeedWhenSupplied() throws Exception {
    String path = System.getenv("TEMPO_LIVE_RSS");
    org.junit.Assume.assumeTrue(path != null && new File(path).isFile());
    try (InputStream in = new FileInputStream(path)) {
      Feed f = FeedParser.parse(in, "https://podcasts.files.bbci.co.uk/p02nq0gn.rss");
      assertTrue(f.episodes.size() > 10);
      for (Episode e : f.episodes) {
        assertFalse(e.audio.isEmpty());
        assertFalse(e.title.isEmpty());
      }
      System.out.println("TEMPO_LIVE_RSS parsed=" + f.episodes.size());
    }
  }

  @Test
  public void safeUrlAndDurationParsing() {
    assertEquals("https://example.com/rss", Repository.validUrl("example.com/rss#section"));
    assertEquals(62000, FeedParser.duration("1:02"));
    assertEquals(1500, FeedParser.duration("1.5"));
    assertEquals(0, FeedParser.duration("invalid"));
    assertEquals("1:02:03", MainActivity.time(3723000));
  }
}
