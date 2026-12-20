package app.tempo.podcasts;

import static org.junit.Assert.*;

import android.app.Application;
import androidx.test.core.app.ApplicationProvider;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import okhttp3.mockwebserver.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = Application.class)
public class IncrementalFeedTest {
  PodStore store;

  @Before
  public void setup() {
    Application c = ApplicationProvider.getApplicationContext();
    c.deleteDatabase("tempo.db");
    store = new PodStore(c);
  }

  @After
  public void close() {
    store.close();
  }

  static String episode(String id) {
    return "<item><title>Episode "
        + id
        + "</title><guid>"
        + id
        + "</guid><enclosure url='https://example.com/"
        + id
        + ".mp3' type='audio/mpeg'/></item>";
  }

  @Test
  public void firstEpisodeIsUsableBeforeTailArrivesAndProgressSurvivesCompletion()
      throws Exception {
    String first = "<rss><channel><title>Slow feed</title>" + episode("one") + " ".repeat(16384);
    String tail = episode("two") + "</channel></rss>";
    CountDownLatch releaseTail = new CountDownLatch(1), available = new CountDownLatch(1);
    AtomicReference<String> id = new AtomicReference<>();
    byte[] prefix = first.getBytes(StandardCharsets.UTF_8),
        suffix = tail.getBytes(StandardCharsets.UTF_8);
    InputStream in =
        new InputStream() {
          int at = 0, after = 0;

          public int read() throws IOException {
            byte[] b = new byte[1];
            return read(b, 0, 1) == -1 ? -1 : b[0] & 255;
          }

          public int read(byte[] b, int off, int len) throws IOException {
            if (at < prefix.length) {
              int n = Math.min(len, prefix.length - at);
              System.arraycopy(prefix, at, b, off, n);
              at += n;
              return n;
            }
            try {
              if (!releaseTail.await(10, TimeUnit.SECONDS))
                throw new IOException("Tail gate timeout");
            } catch (InterruptedException e) {
              throw new IOException(e);
            }
            if (after >= suffix.length) return -1;
            int n = Math.min(len, suffix.length - after);
            System.arraycopy(suffix, after, b, off, n);
            after += n;
            return n;
          }
        };
    ExecutorService worker = Executors.newSingleThreadExecutor();
    try {
      Future<Models.Feed> parsed =
          worker.submit(
              () ->
                  FeedParser.parse(
                      in,
                      "https://example.com/feed",
                      batch -> {
                        store.mergeFeed(batch);
                        if (id.compareAndSet(null, batch.episodes.get(0).id)) available.countDown();
                      }));
      assertTrue(
          "First episode published without waiting for feed EOF",
          available.await(10, TimeUnit.SECONDS));
      assertFalse(parsed.isDone());
      assertNotNull(store.episode(id.get()));
      store.progress(id.get(), 12345, 60000, false);
      store.flag(id.get(), "starred", true);
      releaseTail.countDown();
      store.mergeFeed(parsed.get(10, TimeUnit.SECONDS));
      assertEquals(2, store.episodes("all", "https://example.com/feed", null, 10).size());
      assertEquals(12345, store.episode(id.get()).position);
      assertTrue(store.episode(id.get()).starred);
    } finally {
      releaseTail.countDown();
      worker.shutdownNow();
    }
  }

  @Test
  public void incompleteResponseDoesNotCommitValidatorsAndCanBeRetried() throws Exception {
    try (MockWebServer server = new MockWebServer()) {
      String prefix =
          "<rss><channel><title>Interrupted feed</title>" + episode("one") + " ".repeat(16384);
      server.enqueue(new MockResponse().setHeader("ETag", "\"must-not-commit\"").setBody(prefix));
      server.enqueue(
          new MockResponse()
              .setHeader("ETag", "\"complete\"")
              .setBody(
                  "<rss><channel><title>Recovered</title>"
                      + episode("one")
                      + episode("two")
                      + "</channel></rss>"));
      server.enqueue(new MockResponse().setResponseCode(304));
      server.start();
      String url = server.url("/feed").toString();
      Repository repo = new Repository(ApplicationProvider.getApplicationContext(), store);
      try {
        repo.fetch(url, false);
        fail("Truncated XML accepted as complete");
      } catch (Exception expected) {
      }
      assertEquals(1, store.episodes("all", url, null, 10).size());
      assertEquals("", store.show(url).etag);
      assertEquals(0, store.show(url).refreshed);
      assertFalse(store.show(url).error.isEmpty());
      repo.fetch(url, false);
      assertEquals(2, store.episodes("all", url, null, 10).size());
      assertEquals("\"complete\"", store.show(url).etag);
      repo.fetch(url, false);
      assertNull(server.takeRequest().getHeader("If-None-Match"));
      assertNull(server.takeRequest().getHeader("If-None-Match"));
      assertEquals("\"complete\"", server.takeRequest().getHeader("If-None-Match"));
    }
  }

  @Test
  public void metadataAfterEntriesReplacesProvisionalHostName() throws Exception {
    String xml =
        "<feed xmlns='http://www.w3.org/2005/Atom'><entry><id>one</id><title>First</title><link"
            + " rel='enclosure' type='audio/mpeg'"
            + " href='https://example.com/a.mp3'/></entry><title>Late"
            + " title</title><logo>https://example.com/cover.png</logo></feed>";
    Models.Feed complete =
        FeedParser.parse(
            new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)),
            "https://example.com/feed",
            store::mergeFeed);
    store.mergeFeed(complete);
    assertEquals("Late title", store.show(complete.show.url).title);
    assertEquals("Late title", store.episode(complete.episodes.get(0).id).show);
    assertEquals("https://example.com/cover.png", store.episode(complete.episodes.get(0).id).image);
  }
}
