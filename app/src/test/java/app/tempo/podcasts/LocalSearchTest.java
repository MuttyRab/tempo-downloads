package app.tempo.podcasts;

import static org.junit.Assert.*;

import android.os.*;
import android.view.*;
import android.widget.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = TempoApp.class, qualifiers = "w320dp-h426dp-mdpi")
@LooperMode(LooperMode.Mode.PAUSED)
public class LocalSearchTest {
  @Before
  public void setup() {
    Shadows.shadowOf(RuntimeEnvironment.getApplication())
        .grantPermissions("app.tempo.podcasts.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION");
    TempoApp.get().store.prefs.edit().putBoolean("preload", false).apply();
  }

  static Models.Feed fixture(String title, int count) {
    Models.Feed feed = new Models.Feed();
    feed.show.url = "https://example.com/search-fixture";
    feed.show.title = "A saved show";
    feed.show.followed = false;
    for (int n = 0; n < count; n++) {
      Models.Episode e = new Models.Episode();
      e.id = "search-" + n;
      e.feed = feed.show.url;
      e.show = feed.show.title;
      e.title = title + " " + n;
      e.description = "whisperedword in the notes";
      e.audio = "https://example.com/" + n + ".mp3";
      e.published = 1;
      feed.episodes.add(e);
    }
    return feed;
  }

  static MainActivity.EpisodeAdapter rows(MainActivity a) {
    ListAdapter adapter = a.list.getAdapter();
    if (adapter instanceof HeaderViewListAdapter)
      adapter = ((HeaderViewListAdapter) adapter).getWrappedAdapter();
    return (MainActivity.EpisodeAdapter) adapter;
  }

  static void awaitRows(MainActivity a, int count) throws Exception {
    long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
    while (System.nanoTime() < end) {
      Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200));
      UiStateTest.layout(a);
      if (rows(a).getCount() == count) return;
      Thread.sleep(10);
    }
    assertEquals(count, rows(a).getCount());
  }

  @Test
  public void literalSearchIncludesUnfollowedSavedEpisodesAndNotesAreOptIn() {
    PodStore store = TempoApp.get().store;
    Models.Feed feed = fixture("100% certain", 1);
    Models.Episode other = new Models.Episode();
    other.id = "other";
    other.feed = feed.show.url;
    other.show = "Other";
    other.title = "1000 different";
    other.audio = "https://example.com/other.mp3";
    feed.episodes.add(other);
    store.mergeFeed(feed);
    assertEquals(1, store.searchEpisodes("100%", 60, 0, false).size());
    assertEquals(0, store.searchEpisodes("whisperedword", 60, 0, false).size());
    assertEquals(1, store.searchEpisodes("whisperedword", 60, 0, true).size());
    assertEquals(0, store.searchEpisodes(" ", 60, 0, true).size());
    assertEquals("", store.searchEpisodes("100%", 60, 0, false).get(0).description);
  }

  @Test
  public void equalDatePagingDoesNotRepeatOrSkipResults() {
    PodStore store = TempoApp.get().store;
    store.mergeFeed(fixture("Local piece", 125));
    List<Models.Episode> first = store.searchEpisodes("Local piece", 60, 0, false),
        second = store.searchEpisodes("Local piece", 60, 60, false),
        third = store.searchEpisodes("Local piece", 60, 120, false);
    Set<String> ids = new HashSet<>();
    for (List<Models.Episode> page : Arrays.asList(first, second, third))
      for (Models.Episode e : page) assertTrue("Page results are distinct", ids.add(e.id));
    assertEquals(125, ids.size());
  }

  @Test
  public void localSearchDoesNotWaitForOccupiedNetworkWorkers() throws Exception {
    TempoApp app = TempoApp.get();
    app.store.mergeFeed(fixture("Local result", 1));
    CountDownLatch started = new CountDownLatch(3),
        release = new CountDownLatch(1),
        finished = new CountDownLatch(3);
    for (int n = 0; n < 3; n++)
      app.repository.io.execute(
          () -> {
            started.countDown();
            try {
              release.await();
            } catch (InterruptedException error) {
              Thread.currentThread().interrupt();
            } finally {
              finished.countDown();
            }
          });
    try {
      assertTrue(started.await(5, TimeUnit.SECONDS));
      try (ActivityController<MainActivity> controller =
          Robolectric.buildActivity(MainActivity.class).create()) {
        MainActivity a = controller.get();
        a.page = "search";
        a.searchScope = "episodes";
        a.render();
        UiStateTest.layout(a);
        EditText field = a.root.findViewWithTag("input:Search saved episodes");
        field.setText("Local result");
        awaitRows(a, 1);
        assertEquals("Local result 0", rows(a).getItem(0).title);
      }
    } finally {
      release.countDown();
      assertTrue(finished.await(5, TimeUnit.SECONDS));
    }
  }

  @Test
  public void queryCursorAndScopeSurviveResultsAndRecreation() throws Exception {
    TempoApp.get().store.mergeFeed(fixture("Local result", 2));
    Bundle saved = new Bundle();
    try (ActivityController<MainActivity> controller =
        Robolectric.buildActivity(MainActivity.class).create()) {
      MainActivity a = controller.get();
      a.page = "search";
      a.searchScope = "episodes";
      a.searchNotes = true;
      a.render();
      UiStateTest.layout(a);
      EditText field = a.root.findViewWithTag("input:Search saved episodes");
      field.requestFocus();
      field.setText("Local");
      field.setSelection(1, 3);
      awaitRows(a, 2);
      assertTrue(field.hasFocus());
      assertEquals(1, field.getSelectionStart());
      assertEquals(3, field.getSelectionEnd());
      a.onSaveInstanceState(saved);
    }
    try (ActivityController<MainActivity> controller =
        Robolectric.buildActivity(MainActivity.class).create(saved)) {
      MainActivity a = controller.get();
      UiStateTest.layout(a);
      awaitRows(a, 2);
      EditText field = a.root.findViewWithTag("input:Search saved episodes");
      assertEquals("episodes", a.searchScope);
      assertTrue(a.searchNotes);
      assertEquals("Local", field.getText().toString());
      assertEquals(1, field.getSelectionStart());
      assertEquals(3, field.getSelectionEnd());
    }
  }

  @Test
  public void loadingMoreKeepsTheSameResultAtTheSameOffset() throws Exception {
    TempoApp.get().store.mergeFeed(fixture("Local page", 125));
    try (ActivityController<MainActivity> controller =
        Robolectric.buildActivity(MainActivity.class).create()) {
      MainActivity a = controller.get();
      a.page = "search";
      a.searchScope = "episodes";
      a.localQuery = "Local page";
      a.render();
      UiStateTest.layout(a);
      awaitRows(a, 60);
      a.list.setSelectionFromTop(40, -7);
      UiStateTest.layout(a);
      String anchor = (String) a.list.getChildAt(0).getTag();
      int offset = a.list.getChildAt(0).getTop();
      a.searchLimit = 120;
      a.render();
      UiStateTest.layout(a);
      awaitRows(a, 120);
      UiStateTest.layout(a);
      assertEquals(anchor, a.list.getChildAt(0).getTag());
      assertEquals(offset, a.list.getChildAt(0).getTop());
    }
  }
}
