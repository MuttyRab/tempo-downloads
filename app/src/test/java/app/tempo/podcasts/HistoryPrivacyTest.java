package app.tempo.podcasts;

import static org.junit.Assert.*;
import android.app.Application;
import androidx.test.core.app.ApplicationProvider;
import java.util.concurrent.*;
import okhttp3.mockwebserver.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = Application.class)
public class HistoryPrivacyTest {
  Application context; PodStore store;
  @Before public void setUp() {
    context = ApplicationProvider.getApplicationContext();
    context.deleteDatabase("tempo.db");
    context.getSharedPreferences("tempo", 0).edit().clear().commit();
    store = new PodStore(context);
  }
  @After public void close() { store.close(); }
  private Models.Feed feed(String url, boolean followed, String id) {
    Models.Feed f = new Models.Feed(); f.show.url=url; f.show.title=id+" show"; f.show.followed=followed;
    Models.Episode e = new Models.Episode(); e.id=id; e.feed=url; e.show=f.show.title;
    e.title=id+" episode"; e.audio="https://audio.example/"+id+".mp3"; f.episodes.add(e); return f;
  }
  @Test public void clearsTracesButKeepsHoursAndExplicitSaves() {
    store.mergeFeed(feed("https://followed.example/rss",true,"followed"));
    store.mergeFeed(feed("https://browsed.example/rss",false,"browsed"));
    store.progress("followed",42000,60000,false); store.progress("browsed",11000,60000,true);
    store.bookmark("followed",4000,"private note"); store.flag("followed","starred",true);
    store.enqueue("followed",false);
    store.prefs.edit().putLong("listened_ms",7200000).putLong("audio_ms",9000000)
        .putString("current","followed").putString("playback_events","private").commit();
    store.beginListeningHistoryReset(); store.deleteListeningHistory();
    Models.Episode kept=store.episode("followed"); assertNotNull(kept);
    assertEquals(0,kept.position); assertFalse(kept.played); assertEquals(0,kept.lastPlayed);
    assertTrue(kept.starred); assertEquals(1,store.episodes("queue",null,null,10).size());
    assertEquals(0,store.bookmarks("followed").length()); assertNull(store.episode("browsed"));
    assertNull(store.show("https://browsed.example/rss"));
    assertEquals(7200000,store.prefs.getLong("listened_ms",-1));
    assertEquals(9000000,store.prefs.getLong("audio_ms",-1));
    assertFalse(store.prefs.contains("current")); assertFalse(store.historyResetPending());
  }
  @Test public void interruptedResetBlocksNewTraceWritesAndResumes() {
    store.mergeFeed(feed("https://followed.example/rss",true,"followed"));
    long epoch=store.beginListeningHistoryReset();
    store.progress("followed",20000,60000,false); store.bookmark("followed",3000,"late");
    assertEquals(0,store.episode("followed").position); assertEquals(0,store.bookmarks("followed").length());
    store.deleteListeningHistory(); assertTrue(store.historyEpoch()>epoch);
    store.progress("followed",5000,60000,false); assertEquals(5000,store.episode("followed").position);
  }

  @Test public void inFlightFeedCannotRestoreBrowsingTraceAfterReset() throws Exception {
    CountDownLatch releaseResponse = new CountDownLatch(1);
    try (MockWebServer server = new MockWebServer()) {
      server.setDispatcher(new Dispatcher() {
        @Override public MockResponse dispatch(RecordedRequest request) throws InterruptedException {
          releaseResponse.await(5, TimeUnit.SECONDS);
          return new MockResponse().setBody("<rss><channel><title>Private browse</title>"
              + "<item><title>Private episode</title><guid>private</guid>"
              + "<enclosure url='https://audio.example/private.mp3' type='audio/mpeg'/></item>"
              + "</channel></rss>");
        }
      });
      server.start();
      String url = server.url("/private-feed").toString();
      Repository repository = new Repository(context, store);
      ExecutorService worker = Executors.newSingleThreadExecutor();
      Future<Models.Show> request = worker.submit(() -> repository.fetch(url, false));
      assertNotNull(server.takeRequest(5, TimeUnit.SECONDS));
      store.beginListeningHistoryReset();
      store.deleteListeningHistory();
      releaseResponse.countDown();
      try {
        request.get(5, TimeUnit.SECONDS);
        fail("A pre-reset feed request was allowed to commit");
      } catch (ExecutionException expected) {
        assertTrue(expected.getCause() instanceof java.io.InterruptedIOException);
      } finally {
        releaseResponse.countDown();
        worker.shutdownNow();
        repository.io.shutdownNow();
      }
      assertNull(store.show(url));
      assertNull(store.episode("private"));
    }
  }
}
