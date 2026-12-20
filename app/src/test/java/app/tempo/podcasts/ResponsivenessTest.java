package app.tempo.podcasts;

import static org.junit.Assert.*;

import android.content.*;
import android.content.pm.*;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.lang.reflect.Field;
import java.util.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.*;

@RunWith(RobolectricTestRunner.class)
@Config(
    sdk = {30, 34},
    application = TempoApp.class,
    qualifiers = "w240dp-h432dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
public class ResponsivenessTest {
  @Before
  public void setup() {
    Shadows.shadowOf(RuntimeEnvironment.getApplication())
        .grantPermissions("app.tempo.podcasts.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION");
    TempoApp.get()
        .store
        .prefs
        .edit()
        .putBoolean("preload", false)
        .putBoolean("live_updates", false)
        .putBoolean("show_grid", false)
        .commit();
    for (int i = 0; i < 50; i++)
      TempoApp.get().store.saveShow(UiStateTest.show(String.format(Locale.ROOT, "Show%02d", i)));
  }

  static void layout(MainActivity a) {
    a.root.measure(
        View.MeasureSpec.makeMeasureSpec(240, View.MeasureSpec.EXACTLY),
        View.MeasureSpec.makeMeasureSpec(360, View.MeasureSpec.EXACTLY));
    a.root.layout(0, 0, 240, 360);
  }

  @Test
  public void headerPullRefreshesFromSettingsWithoutMovingThePage() {
    try (ActivityController<MainActivity> controller =
        Robolectric.buildActivity(MainActivity.class).create()) {
      MainActivity a = controller.get();
      a.go("settings");
      a.busy = true;
      a.header.layout(0, 0, 240, 56);
      long time = android.os.SystemClock.uptimeMillis();
      for (int action : new int[] {MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE,
          MotionEvent.ACTION_UP}) {
        MotionEvent event = MotionEvent.obtain(time, time, action,
            30, action == MotionEvent.ACTION_DOWN ? 20 : 100, 0);
        a.header.dispatchTouchEvent(event);
        event.recycle();
      }
      assertEquals("settings", a.page);
      assertEquals("Refreshing shows…", a.refreshNotice.getText());
    }
  }

  @Test
  public void refreshKeepsTheListAndWaitsForFingerToLeave() {
    try (ActivityController<MainActivity> c =
        Robolectric.buildActivity(MainActivity.class).create()) {
      MainActivity a = c.get();
      UiAwait.reads(a);
      layout(a);
      View root = a.root;
      ListView list = a.list;
      list.setSelectionFromTop(16, -7);
      layout(a);
      String first = (String) list.getChildAt(0).getTag();
      int top = list.getChildAt(0).getTop(), count = list.getAdapter().getCount();
      a.listScrolling = true;
      a.store.saveShow(UiStateTest.show("AAA newly refreshed"));
      a.reloadVisibleRows();
      UiAwait.reads(a);
      assertSame(root, a.root);
      assertSame(list, a.list);
      assertEquals(count, list.getAdapter().getCount());
      assertNotNull(a.pendingRows);
      a.listScrolling = false;
      a.pendingRows.run();
      a.pendingRows = null;
      layout(a);
      assertEquals(count + 1, list.getAdapter().getCount());
      assertEquals(first, list.getChildAt(0).getTag());
      assertEquals(top, list.getChildAt(0).getTop());
      a.pullRefresh.setRefreshing(true);
      assertFalse(a.pullRefresh.isRefreshing());
    }
  }

  @Test
  public void scrollingReusesArtworkAndDoesNotInitializeAudioCache() throws Exception {
    try (ActivityController<MainActivity> c =
        Robolectric.buildActivity(MainActivity.class).create()) {
      MainActivity a = c.get();
      UiAwait.reads(a);
      layout(a);
      MainActivity.ShowAdapter shows = a.new ShowAdapter(a.store.shows());
      View first = shows.getView(0, null, a.list);
      View artwork = ((ViewGroup) first).getChildAt(0);
      View rebound = shows.getView(20, first, a.list);
      assertSame(first, rebound);
      assertSame(artwork, ((ViewGroup) rebound).getChildAt(0));
      Models.Episode episode = new Models.Episode();
      episode.id = "scroll-fixture";
      episode.title = "A title";
      episode.show = "A show";
      MainActivity.EpisodeAdapter episodes = a.new EpisodeAdapter(Arrays.asList(episode, episode));
      View row = episodes.getView(0, null, a.list);
      View cover = ((MainActivity.EpisodeRow) row).art.getChildAt(0);
      assertSame(row, episodes.getView(1, row, a.list));
      assertSame(cover, ((MainActivity.EpisodeRow) row).art.getChildAt(0));
      Field cache = AudioEngine.class.getDeclaredField("streamCache");
      cache.setAccessible(true);
      assertNull(
          "Row binding must never initialize or inspect the audio cache", cache.get(a.audio));
      assertNotEquals(MainActivity.stableId("Aa"), MainActivity.stableId("BB"));
    }
  }

  @Test
  public void artworkGridIsVisibleOnTheFirstFrameAfterDataLoads() {
    try (ActivityController<MainActivity> controller =
        Robolectric.buildActivity(MainActivity.class).create()) {
      MainActivity a = controller.get();
      a.store.prefs.edit().putBoolean("show_grid", true).commit();
      a.render();
      UiAwait.reads(a);
      layout(a);
      View cell = a.root.findViewWithTag("show-cell:https://example.com/Show00");
      assertNotNull("First show must appear without scrolling past a hidden welcome header", cell);
      android.graphics.Rect visible =
          new android.graphics.Rect(0, 0, cell.getWidth(), cell.getHeight());
      a.root.offsetDescendantRectToMyCoords(cell, visible);
      assertTrue(visible.width() > 40 && visible.height() > 40);
      assertTrue(
          visible.top >= a.header.getHeight()
              && visible.top < a.root.getHeight() - a.nav.getHeight());
      assertTrue(a.root.findViewWithTag("pods:layout").performClick());
      UiAwait.reads(a);
      layout(a);
      assertFalse("One tap switches to the saved list view", a.store.prefs.getBoolean("show_grid", true));
      assertTrue(a.root.findViewWithTag("pods:layout").performClick());
      UiAwait.reads(a);
      layout(a);
      assertTrue(a.store.prefs.getBoolean("show_grid", false));
      assertNotNull(a.root.findViewWithTag("show-cell:https://example.com/Show00"));
    }
  }

  @Test
  public void rapidTabsKeepWindowAndIgnoreOldResults() {
    try (ActivityController<MainActivity> c =
        Robolectric.buildActivity(MainActivity.class).create()) {
      MainActivity a = c.get();
      UiAwait.reads(a);
      View root = a.root;
      View tabs = a.nav;
      View libraryTab = a.root.findViewWithTag("nav:library");
      android.graphics.drawable.Drawable selection = libraryTab.getBackground();
      assertFalse(selection instanceof android.graphics.drawable.RippleDrawable);
      for (int i = 0; i < 12; i++) {
        a.go("playlists");
        a.go("library");
      }
      UiAwait.reads(a);
      layout(a);
      assertSame(root, a.root);
      assertSame(tabs, a.nav);
      assertSame(selection, libraryTab.getBackground());
      assertTrue(a.root.findViewWithTag("nav:library").isSelected());
      assertEquals("library", a.page);
      assertTrue(a.list.getAdapter().getItem(2) instanceof Models.Show);
      assertNotNull(a.root.findViewWithTag("nav:library"));
    }
  }

  @Test
  public void dragDetailsMinimizesWithoutClearingTheCurrentEpisode() {
    Models.Feed feed = new Models.Feed();
    feed.show = UiStateTest.show("Gesture show");
    Models.Episode episode = new Models.Episode();
    episode.id = "swipe-episode";
    episode.feed = feed.show.url;
    episode.show = feed.show.title;
    episode.title = "A conversation";
    episode.audio = "https://example.com/audio.mp3";
    feed.episodes.add(episode);
    TempoApp.get().store.mergeFeed(feed);
    TempoApp.get().store.prefs.edit().putString("current", episode.id).commit();
    try (ActivityController<MainActivity> c =
        Robolectric.buildActivity(MainActivity.class).create()) {
      MainActivity a = c.get();
      a.previous = "library";
      a.page = "player";
      a.render();
      layout(a);
      assertNotNull(a.root.findViewWithTag("action:Minimize player"));
      PlayerSheet sheet = (PlayerSheet) a.body.getChildAt(0);
      View details = a.root.findViewWithTag("player:details");
      float x = 100, y = details.getTop() + 10;
      long time = SystemClock.uptimeMillis();
      sheet.dispatchTouchEvent(MotionEvent.obtain(time, time, MotionEvent.ACTION_DOWN, x, y, 0));
      sheet.dispatchTouchEvent(
          MotionEvent.obtain(time, time + 40, MotionEvent.ACTION_MOVE, x, y + 75, 0));
      assertEquals(75f, sheet.getTranslationY(), .01f);
      MotionEvent cancel =
          MotionEvent.obtain(time, time + 50, MotionEvent.ACTION_CANCEL, x, y + 75, 0);
      cancel.offsetLocation(0, -sheet.getTranslationY());
      sheet.dispatchTouchEvent(cancel);
      cancel.recycle();
      Shadows.shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(250));
      assertEquals(0f, sheet.getTranslationY(), .01f);
      assertEquals("player", a.page);

      time = SystemClock.uptimeMillis();
      sheet.dispatchTouchEvent(MotionEvent.obtain(time, time, MotionEvent.ACTION_DOWN, x, y, 0));
      sheet.dispatchTouchEvent(
          MotionEvent.obtain(time, time + 100, MotionEvent.ACTION_MOVE, x, y + 55, 0));
      assertEquals(55f, sheet.getTranslationY(), .01f);
      MotionEvent next =
          MotionEvent.obtain(time, time + 130, MotionEvent.ACTION_MOVE, x, y + 80, 0);
      // The parent dispatches local coordinates corrected by the view's translation.
      next.offsetLocation(0, -sheet.getTranslationY());
      sheet.dispatchTouchEvent(next);
      next.recycle();
      assertEquals(80f, sheet.getTranslationY(), .01f);
      MotionEvent up =
          MotionEvent.obtain(time, time + 200, MotionEvent.ACTION_UP, x, y + 100, 0);
      up.offsetLocation(0, -sheet.getTranslationY());
      sheet.dispatchTouchEvent(up);
      up.recycle();
      assertTrue(sheet.getTranslationY() >= 80f);
      Shadows.shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(250));
      assertEquals("library", a.page);
      assertEquals(episode.id, a.store.prefs.getString("current", ""));
      assertNotNull(a.mini);
    }
  }

  @Test
  public void themeSwitchLeavesExactlyOneLaunchableIcon() {
    Context context = RuntimeEnvironment.getApplication();
    PackageManager pm = context.getPackageManager();
    for (String theme : new String[] {"dark", "light", "system", "dark", "system"}) {
      LauncherIcon.apply(context, theme);
      List<ResolveInfo> entries =
          pm.queryIntentActivities(
              new Intent(Intent.ACTION_MAIN)
                  .addCategory(Intent.CATEGORY_LAUNCHER)
                  .setPackage(context.getPackageName()),
              0);
      assertEquals(1, entries.size());
      String name =
          theme.equals("dark")
              ? "LauncherDark"
              : theme.equals("light") ? "LauncherLight" : "LauncherSystem";
      assertTrue(entries.get(0).activityInfo.name.endsWith(name));
    }
  }
}
