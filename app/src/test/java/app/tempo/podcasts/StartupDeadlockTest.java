package app.tempo.podcasts;

import static org.junit.Assert.*;

import java.util.*;
import java.util.concurrent.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;

/**
 * Restoring the offline index at launch used to take the database connection first and PodStore's
 * monitor second (SQLiteOpenHelper synchronizes every getWritableDatabase call on the helper).
 * Every other writer takes them in the opposite order. Losing that race hung both threads forever,
 * and then the main thread at its next library read, before Android could draw the first frame.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = {30, 34}, application = TempoApp.class)
public class StartupDeadlockTest {
  private static final int TIMEOUT_SECONDS = 10;
  private PodStore store;

  @Before
  public void setup() {
    store = TempoApp.get().store;
    store.prefs.edit().putBoolean("live_updates", false).putBoolean("preload", false).commit();
    store.mergeFeed(feed("one", "two"));
    store.enqueue("two", false);
  }

  static Models.Feed feed(String... ids) {
    Models.Feed feed = new Models.Feed();
    feed.show.url = "https://example.test/feed";
    feed.show.title = "Show";
    feed.show.followed = true;
    for (String id : ids) {
      Models.Episode e = new Models.Episode();
      e.id = id;
      e.feed = feed.show.url;
      e.title = "Episode " + id;
      e.show = feed.show.title;
      e.audio = "https://example.test/" + id + ".mp3";
      feed.episodes.add(e);
    }
    return feed;
  }

  @Test
  public void offlineIndexRestoreCannotDeadlockWithProgressSave() throws Exception {
    raceWithOfflineRestore(() -> store.progress("one", 12_345, 60_000, false));
    assertEquals(12_345, store.episode("one").position);
  }

  @Test
  public void offlineIndexRestoreCannotDeadlockWithFeedRefresh() throws Exception {
    raceWithOfflineRestore(() -> store.mergeFeed(feed("one", "two", "three")));
    assertNotNull(store.episode("three"));
  }

  /** Forces the exact interleaving instead of relying on a stress loop. */
  private void raceWithOfflineRestore(Runnable otherWriter) throws Exception {
    CountDownLatch insideTransaction = new CountDownLatch(1), resume = new CountDownLatch(1);
    Map<String, Boolean> index = new LinkedHashMap<>();
    index.put("one", true);
    index.put("two", false);
    FutureTask<Void> restore = new FutureTask<>(
        () -> store.replaceOfflineStatus(pausing(index, insideTransaction, resume)), null);
    FutureTask<Void> writer = new FutureTask<>(otherWriter, null);
    start("offline-restore", restore);
    assertTrue(insideTransaction.await(TIMEOUT_SECONDS, TimeUnit.SECONDS));
    Thread writing = start("other-writer", writer);
    awaitContention(writing);
    resume.countDown();

    // Stands in for MainActivity's first render, which must read the library before drawing.
    FutureTask<List<Models.Show>> firstFrame = new FutureTask<>(store::shows);
    start("first-frame", firstFrame);
    List<String> stuck = new ArrayList<>();
    for (Map.Entry<String, FutureTask<?>> task : Map.<String, FutureTask<?>>of(
        "offline-restore", restore, "other-writer", writer, "first-frame", firstFrame).entrySet()) {
      try {
        task.getValue().get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
      } catch (TimeoutException error) {
        stuck.add(task.getKey());
      }
    }
    Collections.sort(stuck);
    assertEquals("Threads deadlocked on the library database", List.of(), stuck);
    assertEquals(1, firstFrame.get().size());
    assertEquals(index, statuses());
    assertTrue(store.isQueued("two"));
  }

  @Test
  public void offlineIndexRestoreKeepsImportsAndReplacesStaleRows() {
    store.offlineStatus("local-import", true);
    store.offlineStatus("removed-download", true);
    store.replaceOfflineStatus(Map.of("one", true));
    assertEquals(Map.of("local-import", true, "one", true), statuses());
  }

  @Test
  public void failedOfflineIndexRestoreRollsBackAndReleasesTheDatabase() {
    store.offlineStatus("one", true);
    Map<String, Boolean> broken = new LinkedHashMap<>();
    broken.put("two", true);
    broken.put("bad", null);
    assertThrows(NullPointerException.class, () -> store.replaceOfflineStatus(broken));
    assertEquals(Map.of("one", true), statuses());
    store.progress("one", 500, 0, false);
    assertEquals(500, store.episode("one").position);
  }

  private Map<String, Boolean> statuses() {
    Map<String, Boolean> result = new LinkedHashMap<>();
    try (android.database.Cursor rows = store.getReadableDatabase()
        .rawQuery("SELECT id,complete FROM offline_status ORDER BY id", null)) {
      while (rows.moveToNext()) result.put(rows.getString(0), rows.getInt(1) == 1);
    }
    return result;
  }

  private static Thread start(String name, Runnable task) {
    Thread thread = new Thread(task, name);
    thread.setDaemon(true);
    thread.start();
    return thread;
  }

  /** The other writer must own its first lock and be waiting for the second (or be shut out). */
  private static void awaitContention(Thread thread) throws Exception {
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIMEOUT_SECONDS);
    while (System.nanoTime() < deadline) {
      if (thread.getState() == Thread.State.BLOCKED) return;
      for (StackTraceElement frame : thread.getStackTrace())
        if (frame.getMethodName().equals("waitForConnection")) return;
      Thread.sleep(5);
    }
    fail("The other writer never contended for the database");
  }

  /** A map that stops the restore once its transaction is open and its first row is requested. */
  static Map<String, Boolean> pausing(
      Map<String, Boolean> rows, CountDownLatch entered, CountDownLatch resume) {
    return new AbstractMap<>() {
      @Override
      public Set<Entry<String, Boolean>> entrySet() {
        entered.countDown();
        try {
          if (!resume.await(60, TimeUnit.SECONDS)) throw new AssertionError("Never resumed");
        } catch (InterruptedException error) {
          throw new AssertionError(error);
        }
        return rows.entrySet();
      }
    };
  }
}
