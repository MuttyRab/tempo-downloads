package app.tempo.podcasts;

import static org.junit.Assert.*;

import android.os.Bundle;
import android.view.*;
import android.widget.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = TempoApp.class, qualifiers = "w320dp-h426dp-mdpi")
@LooperMode(LooperMode.Mode.PAUSED)
public class UiStateTest {
  @Before
  public void permissions() {
    Shadows.shadowOf(RuntimeEnvironment.getApplication())
        .grantPermissions("app.tempo.podcasts.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION");
  }

  static Models.Show show(String name) {
    Models.Show s = new Models.Show();
    s.url = "https://example.com/" + name;
    s.title = name;
    s.followed = true;
    s.refreshed = System.currentTimeMillis();
    return s;
  }

  static void layout(MainActivity a) {
    UiAwait.reads(a);
    a.root.measure(
        View.MeasureSpec.makeMeasureSpec(320, View.MeasureSpec.EXACTLY),
        View.MeasureSpec.makeMeasureSpec(354, View.MeasureSpec.EXACTLY));
    a.root.layout(0, 0, 320, 354);
    a.root.getViewTreeObserver().dispatchOnGlobalLayout();
  }

  @Test
  public void insertingDataBeforeVisibleShowsKeepsTheSameContentAnchor() {
    try (ActivityController<MainActivity> c =
        Robolectric.buildActivity(MainActivity.class).create()) {
      MainActivity a = c.get();
      a.store.prefs.edit().putBoolean("show_grid", false).commit();
      for (int n = 0; n < 40; n++)
        a.store.saveShow(show(String.format(java.util.Locale.ROOT, "Show%02d", n)));
      a.page = "library";
      a.render();
      layout(a);
      a.list.setSelectionFromTop(16, -7);
      layout(a);
      String anchor = (String) a.list.getChildAt(0).getTag();
      int offset = a.list.getChildAt(0).getTop();
      assertNotNull(anchor);
      a.store.saveShow(show("AAA New Show"));
      a.render();
      layout(a);
      assertEquals(anchor, a.list.getChildAt(0).getTag());
      assertEquals(offset, a.list.getChildAt(0).getTop());
    }
  }

  @Test
  public void showSearchSelectionAndFiltersSurviveRecreation() {
    Bundle saved = new Bundle();
    try (ActivityController<MainActivity> c =
        Robolectric.buildActivity(MainActivity.class).create()) {
      MainActivity a = c.get();
      Models.Show s = show("SearchShow");
      a.store.saveShow(s);
      a.page = "show";
      a.showSearchVisible = true;
      a.feed = s.url;
      a.showOrigin = "discover";
      a.filter = "downloads";
      a.homeFilter = "inbox";
      a.render();
      layout(a);
      EditText q = a.root.findViewWithTag("input:Search this show");
      q.requestFocus();
      q.setText("Episode query");
      assertTrue("Filtering must retain the editor focus", q.hasFocus());
      q.setSelection(2, 6);
      a.render();
      layout(a);
      EditText restored = a.root.findViewWithTag("input:Search this show");
      assertEquals("Episode query", restored.getText().toString());
      assertTrue(restored.hasFocus());
      assertEquals(2, restored.getSelectionStart());
      assertEquals(6, restored.getSelectionEnd());
      a.onSaveInstanceState(saved);
    }
    try (ActivityController<MainActivity> c =
        Robolectric.buildActivity(MainActivity.class).create(saved)) {
      MainActivity a = c.get();
      layout(a);
      EditText q = a.root.findViewWithTag("input:Search this show");
      assertEquals("Episode query", q.getText().toString());
      assertEquals(2, q.getSelectionStart());
      assertEquals(6, q.getSelectionEnd());
      assertEquals("downloads", a.filter);
      assertEquals("inbox", a.homeFilter);
      assertEquals("discover", a.showOrigin);
    }
  }

  @Test
  public void closingAFoundShowReturnsToTheSameDirectorySearch() {
    try (ActivityController<MainActivity> c =
        Robolectric.buildActivity(MainActivity.class).create()) {
      MainActivity a = c.get();
      Models.Show s = show("FoundShow");
      a.store.saveShow(s);
      a.page = "search";
      a.searchText = "Space";
      a.searchResults.add(s);
      a.render();
      layout(a);
      a.openShow(s);
      assertEquals("show", a.page);
      a.back();
      layout(a);
      assertEquals("search", a.page);
      EditText q = a.root.findViewWithTag("input:Show name or RSS feed URL");
      assertEquals("Space", q.getText().toString());
      assertEquals(1, a.list.getAdapter().getCount());
    }
  }
}
