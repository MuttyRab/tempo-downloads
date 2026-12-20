package app.tempo.podcasts;

import static org.junit.Assert.*;

import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Rect;
import android.os.Looper;
import android.os.SystemClock;
import android.view.*;
import android.view.inputmethod.BaseInputConnection;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.widget.*;
import java.io.File;
import java.time.Duration;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = {28, 34}, application = TempoApp.class, qualifiers = "w320dp-h426dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
public class SearchEditingTest {
  @Before
  public void setup() {
    Shadows.shadowOf(RuntimeEnvironment.getApplication())
        .grantPermissions("app.tempo.podcasts.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION");
    TempoApp.get().store.prefs.edit()
        .putBoolean("preload", false)
        .putBoolean("live_updates", false)
        .putString("search_scope", "episodes")
        .commit();
  }

  EditText search(MainActivity a, String scope) {
    a.page = "search";
    a.searchScope = scope;
    a.render();
    UiStateTest.layout(a);
    EditText q = a.root.findViewWithTag(
        "input:" + (scope.equals("episodes") ? "Search saved episodes" : "Show name or RSS feed URL"));
    assertNotNull(q);
    assertTrue(q.requestFocus());
    return q;
  }

  static KeyEvent physicalBack(int action, int repeat) {
    long now = SystemClock.uptimeMillis();
    return new KeyEvent(now, now, action, KeyEvent.KEYCODE_BACK, repeat, 0, 7, 14,
        KeyEvent.FLAG_FROM_SYSTEM, InputDevice.SOURCE_KEYBOARD);
  }

  @Test
  public void hardwareBackDeletesSelectionAndKeepsEditingTheSameQuery() {
    try (ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class).create()) {
      MainActivity a = c.get();
      EditText q = search(a, "episodes");
      InputConnection ime = q.onCreateInputConnection(new EditorInfo());
      assertNotNull(ime);
      ime.commitText("Daily news", 1);
      q.setSelection(0, 6);
      assertTrue(q.dispatchKeyEvent(physicalBack(KeyEvent.ACTION_DOWN, 0)));
      assertTrue(q.dispatchKeyEvent(physicalBack(KeyEvent.ACTION_UP, 0)));
      assertEquals("news", q.getText().toString());
      assertEquals("news", a.localQuery);
      assertTrue(q.hasFocus());
      assertEquals("search", a.page);
      q.setSelection(q.length());
      q.dispatchKeyEvent(physicalBack(KeyEvent.ACTION_DOWN, 0));
      q.dispatchKeyEvent(physicalBack(KeyEvent.ACTION_UP, 0));
      assertEquals("new", q.getText().toString());
    }
  }

  @Test
  public void deleteRepeatStopsAtEmptyAndVirtualBackDoesNotEraseText() {
    try (ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class).create()) {
      MainActivity a = c.get();
      EditText q = search(a, "episodes");
      q.setText("x");
      q.setSelection(1);
      q.dispatchKeyEvent(physicalBack(KeyEvent.ACTION_DOWN, 0));
      assertTrue(q.dispatchKeyEvent(physicalBack(KeyEvent.ACTION_DOWN, 1)));
      assertTrue(q.dispatchKeyEvent(physicalBack(KeyEvent.ACTION_DOWN, 2)));
      assertTrue(q.dispatchKeyEvent(physicalBack(KeyEvent.ACTION_UP, 2)));
      assertEquals("", q.getText().toString());
      assertEquals("search", a.page);
      q.setText("Daily");
      q.setSelection(q.length());
      q.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK));
      q.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK));
      assertEquals("Virtual system Back must not become Delete", "Daily", q.getText().toString());
      q.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DEL));
      q.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DEL));
      assertEquals("Dail", q.getText().toString());
    }
  }

  @Test
  public void imeDeleteAndClearRemoveComposingTextWithoutLosingTheEditor() {
    try (ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class).create()) {
      MainActivity a = c.get();
      EditText q = search(a, "episodes");
      EditorInfo info = new EditorInfo();
      InputConnection ime = q.onCreateInputConnection(info);
      assertTrue((info.imeOptions & EditorInfo.IME_FLAG_NO_EXTRACT_UI) != 0);
      assertTrue((info.imeOptions & EditorInfo.IME_FLAG_NO_FULLSCREEN) != 0);
      ime.setComposingText("Daily", 1);
      ime.finishComposingText();
      ime.deleteSurroundingText(1, 0);
      assertEquals("Dail", q.getText().toString());
      ime.setComposingText(" news", 1);
      View clear = a.root.findViewWithTag("clear:input:Search saved episodes");
      assertNotNull(clear);
      clear.performClick();
      assertEquals("", q.getText().toString());
      assertEquals("", a.localQuery);
      assertEquals(-1, BaseInputConnection.getComposingSpanStart(q.getText()));
      assertTrue(q.hasFocus());
      assertSame(q, a.root.findViewWithTag("input:Search saved episodes"));
      q.onCreateInputConnection(new EditorInfo()).commitText("Fresh query", 1);
      assertEquals("Fresh query", a.localQuery);
      assertTrue(clear.isEnabled());
    }
  }

  @Test
  public void clearingDirectorySearchDropsCachedResultsAndCancelsOlderSearchGeneration() {
    try (ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class).create()) {
      MainActivity a = c.get();
      Models.Show result = UiStateTest.show("Cached result");
      a.searchResults.add(result);
      EditText q = search(a, "podcasts");
      q.setText("Science");
      int previous = a.searchGeneration;
      a.root.findViewWithTag("clear:input:Show name or RSS feed URL").performClick();
      assertEquals("", a.searchText);
      assertTrue(a.searchResults.isEmpty());
      assertEquals(0, a.list.getAdapter().getCount());
      assertTrue(a.searchGeneration > previous);
      assertTrue(q.hasFocus());
    }
  }

  @Test
  public void arrivingFeedBatchesDoNotReplaceAnActiveComposingShowSearch() {
    try (ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class).create()) {
      MainActivity a = c.get();
      Models.Show show = UiStateTest.show("Following");
      a.store.saveShow(show);
      a.page = "show";
      a.feed = show.url;
      a.showSearchVisible = true;
      a.render();
      UiStateTest.layout(a);
      EditText q = a.root.findViewWithTag("input:Search this show");
      q.requestFocus();
      q.onCreateInputConnection(new EditorInfo()).setComposingText("Unfinished", 1);
      View originalRoot = a.root;
      a.updates.onReceive(a, new Intent(Repository.FEED_UPDATED).putExtra("feed", show.url));
      Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(300));
      assertSame(originalRoot, a.root);
      assertSame(q, a.root.findViewWithTag("input:Search this show"));
      assertEquals("Unfinished", q.getText().toString());
      assertTrue(BaseInputConnection.getComposingSpanStart(q.getText()) >= 0);
      assertTrue(q.hasFocus());
    }
  }

  @Test
  @Config(sdk = 34)
  public void android14EditorsRemainVisibleInTheKeyboardResizedViewport() throws Exception {
    try (ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class).create()) {
      MainActivity a = c.get();
      Models.Feed feed = new Models.Feed();
      feed.show = UiStateTest.show("Following");
      Models.Episode episode = new Models.Episode();
      episode.id = "search-mini";
      episode.feed = feed.show.url;
      episode.show = feed.show.title;
      episode.title = "Episode playing while searching";
      episode.audio = "https://example.com/search.mp3";
      feed.episodes.add(episode);
      a.store.mergeFeed(feed);
      a.store.prefs.edit().putString("current", episode.id).commit();
      File previews = new File("build/ui-previews");
      previews.mkdirs();
      for (int width : new int[] {240, 280, 320}) {
        RuntimeEnvironment.setQualifiers("w" + width + "dp-h426dp-mdpi");
        Configuration config = new Configuration(a.getResources().getConfiguration());
        config.fontScale = 1.5f;
        a.getResources().updateConfiguration(config, a.getResources().getDisplayMetrics());
        for (String scope : new String[] {"podcasts", "episodes", "show"}) {
          EditText q;
          if (scope.equals("show")) {
            a.page = "show";
            a.feed = feed.show.url;
            a.showSearchVisible = true;
            a.render();
            q = a.root.findViewWithTag("input:Search this show");
            q.requestFocus();
          } else q = search(a, scope);
          a.getWindow().getDecorView().dispatchApplyWindowInsets(keyboardInsets(true));
          NewScreensTest.render(a, width, 100,
              new File(previews, "typing-" + scope + "-" + width + ".png"));
          assertEquals(View.GONE, a.bottomBar.getVisibility());
          assertEquals(View.GONE, a.header.getVisibility());
          assertEditorVisible(a, q, width, 100);
          View clear = a.root.findViewWithTag("clear:" + q.getTag());
          assertNotNull(clear);
          assertTrue(clear.getWidth() >= 48 && clear.getHeight() >= 48);
          q.setText("Editable search");
          clear.requestFocus();
          assertEquals("Keep room for the field while selecting its clear button",
              View.GONE, a.bottomBar.getVisibility());
          clear.performClick();
          assertTrue(q.hasFocus());
          assertEquals("", q.getText().toString());
          a.getWindow().getDecorView().dispatchApplyWindowInsets(keyboardInsets(false));
          UiStateTest.layout(a);
          assertEquals(View.VISIBLE, a.bottomBar.getVisibility());
          assertEquals(View.VISIBLE, a.header.getVisibility());
        }
      }
    }
  }

  @android.annotation.TargetApi(30)
  static WindowInsets keyboardInsets(boolean visible) {
    return new WindowInsets.Builder()
        .setInsets(WindowInsets.Type.ime(), android.graphics.Insets.of(0, 0, 0, visible ? 200 : 0))
        .setVisible(WindowInsets.Type.ime(), visible)
        .build();
  }

  static void assertEditorVisible(MainActivity a, EditText q, int width, int height) {
    Rect bounds = new Rect(0, 0, q.getWidth(), q.getHeight());
    a.root.offsetDescendantRectToMyCoords(q, bounds);
    assertTrue("Editor has its full touch height", q.getHeight() >= 48);
    assertTrue("Editor stays above the keyboard: " + bounds,
        bounds.top >= 0 && bounds.bottom <= height);
    assertTrue(bounds.left >= 0 && bounds.right <= width);
  }

  public static class ResizedSearchActivity extends MainActivity {
    int obscuredPixels;

    @Override int hiddenWindowBottom() {
      return obscuredPixels;
    }
  }

  @Test
  @Config(sdk = {30, 34}, qualifiers = "w240dp-h320dp-mdpi")
  public void resizedSearchKeepsEditorAndClearVisibleWithoutImeVisibility() throws Exception {
    try (ActivityController<ResizedSearchActivity> c =
        Robolectric.buildActivity(ResizedSearchActivity.class).setup()) {
      ResizedSearchActivity a = c.get();
      EditText query = search(a, "episodes");
      a.searchOrigin = "library";
      View clear = a.root.findViewWithTag("clear:" + query.getTag());
      query.setText("Now typing");
      a.getWindow().getDecorView().dispatchApplyWindowInsets(new WindowInsets.Builder()
          .setInsets(WindowInsets.Type.navigationBars(), android.graphics.Insets.of(0, 0, 0, 48))
          .setInsetsIgnoringVisibility(
              WindowInsets.Type.navigationBars(), android.graphics.Insets.of(0, 0, 0, 48))
          .setVisible(WindowInsets.Type.navigationBars(), true)
          .build());

      a.obscuredPixels = a.d(48);
      a.root.getViewTreeObserver().dispatchOnGlobalLayout();
      assertEquals("A system bar alone leaves normal navigation visible",
          View.VISIBLE, a.bottomBar.getVisibility());

      a.obscuredPixels = a.d(80);
      a.root.getViewTreeObserver().dispatchOnGlobalLayout();
      assertEquals("Only the obstruction above the system bar counts",
          View.VISIBLE, a.bottomBar.getVisibility());

      a.obscuredPixels = a.d(88);
      a.root.getViewTreeObserver().dispatchOnGlobalLayout();
      assertEquals("A short unreported keyboard opens the compact search layout",
          View.GONE, a.bottomBar.getVisibility());
      assertEquals(View.GONE, a.header.getVisibility());

      a.obscuredPixels = a.d(160);
      a.root.getViewTreeObserver().dispatchOnGlobalLayout();
      File previews = new File("build/ui-previews");
      previews.mkdirs();
      NewScreensTest.render(a, 240, 100,
          new File(previews, "typing-no-ime-flag-" + android.os.Build.VERSION.SDK_INT + ".png"));
      assertEquals(View.GONE, a.bottomBar.getVisibility());
      assertEquals(View.GONE, a.header.getVisibility());
      assertEditorVisible(a, query, 240, 100);
      Rect clearBounds = new Rect(0, 0, clear.getWidth(), clear.getHeight());
      a.root.offsetDescendantRectToMyCoords(clear, clearBounds);
      assertTrue(new Rect(0, 0, 240, 100).contains(clearBounds));
      assertTrue(clear.getWidth() >= 48 && clear.getHeight() >= 48);
      // Emulate keypad focus while Robolectric's window remains in touch mode.
      clear.setFocusableInTouchMode(true);
      assertTrue(clear.requestFocus());
      a.root.getViewTreeObserver().dispatchOnGlobalLayout();
      assertEquals(View.GONE, a.header.getVisibility());
      clear.performClick();
      assertEquals("", query.getText().toString());
      assertTrue(query.hasFocus());

      // A keypad can move focus outside the field before the keyboard closes.
      assertTrue(a.root.requestFocus());
      assertFalse(query.hasFocus());
      a.root.getViewTreeObserver().dispatchOnGlobalLayout();
      assertEquals("Keep space for search until the viewport recovers",
          View.GONE, a.header.getVisibility());
      assertEquals(View.GONE, a.bottomBar.getVisibility());

      query.setText("Keep this query");
      a.onBackPressed();
      assertEquals("Back dismisses the keyboard before leaving Search", "search", a.page);
      assertSame(query, a.root.findViewWithTag("input:Search saved episodes"));
      assertEquals("Keep this query", query.getText().toString());
      assertTrue(clear.requestFocus());
      a.onBackPressed();
      assertEquals("search", a.page);
      assertTrue("Keep keypad focus on Clear", clear.hasFocus());

      a.obscuredPixels = 0;
      a.root.getViewTreeObserver().dispatchOnGlobalLayout();
      assertEquals(View.VISIBLE, a.header.getVisibility());
      assertEquals(View.VISIBLE, a.bottomBar.getVisibility());
      a.onBackPressed();
      assertEquals("library", a.page);
    }
  }
}
