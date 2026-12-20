package app.tempo.podcasts;

import static org.junit.Assert.*;

import android.graphics.Rect;
import android.os.SystemClock;
import android.view.*;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.widget.EditText;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class SearchInputDeviceTest {
  static EditText open(MainActivity a) {
    a.store.prefs.edit().putBoolean("live_updates", false).putBoolean("preload", false)
        .putBoolean("playback_wanted", false).commit();
    Models.Feed feed = new Models.Feed();
    feed.show.url = "https://example.com/search-device";
    feed.show.title = "Search keyboard fixture";
    feed.show.followed = true;
    Models.Episode episode = new Models.Episode();
    episode.id = "keyboard-device-fixture";
    episode.feed = feed.show.url;
    episode.show = feed.show.title;
    episode.title = "Keep the search field visible";
    episode.audio = "https://example.com/keyboard.mp3";
    feed.episodes.add(episode);
    a.store.mergeFeed(feed);
    a.store.prefs.edit().putString("current", episode.id).commit();
    a.page = "search";
    a.searchScope = "episodes";
    a.localQuery = "";
    a.render();
    EditText query = a.root.findViewWithTag("input:Search saved episodes");
    assertNotNull(query);
    query.requestFocus();
    return query;
  }

  static KeyEvent back(int action) {
    long now = SystemClock.uptimeMillis();
    return new KeyEvent(now, now, action, KeyEvent.KEYCODE_BACK, 0, 0, 7, 14,
        KeyEvent.FLAG_FROM_SYSTEM, InputDevice.SOURCE_KEYBOARD);
  }

  @Test
  public void nativeInputConnectionAndPhysicalBackCanEditClearAndReplaceAQuery() throws Exception {
    try (ActivityScenario<MainActivity> activity = ActivityScenario.launch(MainActivity.class)) {
      activity.onActivity(a -> {
        EditText query = open(a);
        InputConnection input = query.onCreateInputConnection(new EditorInfo());
        assertNotNull(input);
        input.commitText("Daily news", 1);
        query.setSelection(0, 6);
        assertTrue(query.dispatchKeyEvent(back(KeyEvent.ACTION_DOWN)));
        assertTrue(query.dispatchKeyEvent(back(KeyEvent.ACTION_UP)));
        assertEquals("news", query.getText().toString());
        assertEquals("news", a.localQuery);
        input.setComposingText(" new", 1);
        a.root.findViewWithTag("clear:input:Search saved episodes").performClick();
        assertEquals("", a.localQuery);
        assertEquals("", query.getText().toString());
        assertTrue(query.hasFocus());
        query.onCreateInputConnection(new EditorInfo()).commitText("Another query", 1);
        assertEquals("Another query", a.localQuery);
        assertEquals("search", a.page);
        System.out.println("TEMPO_DEVICE native_search_delete_clear_replace=PASS");
      });
    }
  }

  @Test
  @androidx.test.filters.SdkSuppress(minSdkVersion = 30)
  public void actualImeKeepsTheFullSearchFieldAboveTheKeyboardWithPlaybackChromePresent() throws Exception {
    BackgroundDeviceTest.shell("settings put secure show_ime_with_hard_keyboard 1");
    try (ActivityScenario<MainActivity> activity = ActivityScenario.launch(MainActivity.class)) {
      activity.onActivity(a -> {
        EditText query = open(a);
        query.setText("Typing with the keypad");
        query.setSelection(query.length());
        WindowCompat.getInsetsController(a.getWindow(), query).show(WindowInsetsCompat.Type.ime());
      });
      AtomicBoolean visible = new AtomicBoolean();
      PlaybackDeviceTest.await("actual input method becomes visible", 45, () -> {
        activity.onActivity(a -> {
          WindowInsets insets = a.getWindow().getDecorView().getRootWindowInsets();
          visible.set(insets != null && insets.isVisible(WindowInsets.Type.ime()));
        });
        return visible.get();
      });
      InstrumentationRegistry.getInstrumentation().waitForIdleSync();
      activity.onActivity(a -> {
        EditText query = a.root.findViewWithTag("input:Search saved episodes");
        Rect editor = new Rect();
        assertTrue(query.getGlobalVisibleRect(editor));
        Rect viewport = new Rect();
        a.root.getWindowVisibleDisplayFrame(viewport);
        assertEquals("Entire editor is visible", query.getHeight(), editor.height());
        assertTrue("Editor remains above the IME", editor.bottom <= viewport.bottom);
        assertTrue(query.getHeight() >= a.d(48));
        assertEquals(View.GONE, a.bottomBar.getVisibility());
        View clear = a.root.findViewWithTag("clear:input:Search saved episodes");
        Rect clearBounds = new Rect();
        assertTrue(clear.getGlobalVisibleRect(clearBounds));
        assertEquals("Entire Clear target is visible", clear.getHeight(), clearBounds.height());
        assertTrue("Clear remains above the IME", clearBounds.bottom <= viewport.bottom);
        clear.performClick();
        assertEquals("", query.getText().toString());
        assertTrue(query.hasFocus());
        assertEquals(View.GONE, a.bottomBar.getVisibility());
        System.out.println("TEMPO_DEVICE actual_ime_search_visible_and_clear=PASS editor="
            + editor + " viewport=" + viewport);
      });
    }
  }
}
