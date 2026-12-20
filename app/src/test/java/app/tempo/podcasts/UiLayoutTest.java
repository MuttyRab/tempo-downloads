package app.tempo.podcasts;

import static org.junit.Assert.*;

import android.content.res.Configuration;
import android.graphics.*;
import android.view.*;
import android.widget.*;
import androidx.core.graphics.ColorUtils;
import java.io.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = TempoApp.class, qualifiers = "w320dp-h426dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
public class UiLayoutTest {
  @Test
  public void playerColorsKeepTextReadableInBothThemes() {
    try {
      for (boolean dark : new boolean[] {false, true}) {
        Visuals.theme(RuntimeEnvironment.getApplication(), dark);
        assertTrue(ColorUtils.calculateContrast(Visuals.ON_PRIMARY, Visuals.PRIMARY) >= 4.5);
        assertTrue(ColorUtils.calculateContrast(Visuals.ACCENT, Visuals.SELECTED) >= 4.5);
        Bitmap art = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888);
        for (int pixel : new int[] {Color.WHITE, Color.BLACK, Color.BLUE, Color.RED}) {
          art.eraseColor(pixel);
          for (int stop : Visuals.nowPlayingBackground("Show", art).getColors())
            assertTrue(ColorUtils.calculateContrast(Visuals.MUTED, stop) >= 4.5);
        }
        art.recycle();
        for (String show : new String[] {"A", "B", "C", "D", "E"}) {
          for (int stop : Visuals.nowPlayingBackground(show, null).getColors()) {
            assertTrue(ColorUtils.calculateContrast(Visuals.MUTED, stop) >= 4.5);
          }
          int mini = Visuals.miniPlayerColor(show);
          assertTrue(ColorUtils.calculateContrast(Visuals.MUTED, mini) >= 4.5);
        }
      }
    } finally {
      Visuals.theme(RuntimeEnvironment.getApplication(), false);
    }
  }

  @Test
  public void narrowLayoutsKeepEveryTransportAndTabInsideScreen() throws Exception {
    org.robolectric.Shadows.shadowOf(RuntimeEnvironment.getApplication())
        .grantPermissions("app.tempo.podcasts.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION");
    try (ActivityController<MainActivity> controller =
        Robolectric.buildActivity(MainActivity.class).create()) {
      MainActivity a = controller.get();
      Models.Show show = new Models.Show();
      show.url = "https://example.com/rss";
      show.title = "The Listening Room";
      show.author = "Tempo layout fixture";
      show.followed = true;
      Models.Feed f = new Models.Feed();
      f.show = show;
      Models.Episode e = new Models.Episode();
      e.id = "layout-fixture";
      e.feed = show.url;
      e.show = show.title;
      e.title = "The surprisingly useful art of slowing down";
      e.description = "A thoughtful conversation about finding a little more room in your day.";
      e.audio = "https://example.com/audio.mp3";
      e.duration = 2400_000;
      e.position = 12_000;
      e.published = 1794000000000L;
      f.episodes.add(e);
      a.store.mergeFeed(f);
      File dir = new File(System.getProperty("user.dir"), "build/ui-previews");
      dir.mkdirs();
      a.store.prefs.edit().remove("current").apply();
      show.followed = false;
      a.store.saveShow(show);
      a.page = "library";
      a.render();
      render(a, 320, 354, new File(dir, "welcome-320.png"));
      show.followed = true;
      a.store.saveShow(show);
      a.store.prefs.edit().putString("current", e.id).apply();
      int[][] sizes = {
        {213, 284, 260}, {240, 320, 248}, {280, 374, 302}, {320, 426, 354}, {426, 320, 248}, {411, 891, 819}, {240, 432, 360}, {320, 568, 496}
      };
      for (int[] size : sizes)
        for (float scale : new float[] {1f, 1.3f, 1.5f, 2f}) {
          RuntimeEnvironment.setQualifiers("w" + size[0] + "dp-h" + size[1] + "dp-mdpi");
          Configuration config = new Configuration(a.getResources().getConfiguration());
          config.fontScale = scale;
          a.getResources().updateConfiguration(config, a.getResources().getDisplayMetrics());
          a.page = "player";
          a.render();
          String suffix = size[0] + "x" + size[1] + "-font" + scale;
          render(a, size[0], size[2], new File(dir, "player-" + suffix + ".png"));
          assertTransport(a, size[0], size[2]);
          assertEquals("No buffering countdown occupies the time row", View.GONE, a.playerStatus.getVisibility());
          ViewGroup times = a.root.findViewWithTag("player:time-labels");
          assertEquals(2, times.getChildCount());
          assertNotSame(times, a.playerStatus.getParent());
          if (scale == 1f && size[0] < size[1]) {
            View cover = a.root.findViewWithTag("player:cover");
            assertVisible(a, cover, size[0], size[2]);
            assertEquals(cover.getWidth(), cover.getHeight());
            if (size[1] >= 550) assertTrue(cover.getHeight() >= 138);
            View details = a.root.findViewWithTag("player:details");
            Rect inside = new Rect(0, 0, cover.getWidth(), cover.getHeight());
            ((ViewGroup) details).offsetDescendantRectToMyCoords(cover, inside);
            assertTrue("Artwork within details at " + suffix + ": " + inside.bottom + "/"
                + details.getHeight(), inside.bottom <= details.getHeight());
            View title = a.root.findViewWithTag("player:episode-title");
            assertVisible(a, title, size[0], size[2]);
          }
          if (size[0] == 213 && scale == 2f) {
            a.openEpisode(e);
            render(a, size[0], size[2], new File(dir, "detail-" + suffix + ".png"));
            android.widget.TextView action = a.root.findViewWithTag("offline:action");
            android.widget.TextView message = a.root.findViewWithTag("offline:status");
            assertTrue(action.isFocusable() && action.isClickable() && action.getHeight() >= 48);
            for (String state : new String[]{"Save offline", "Cancel save", "Play offline", "Retry save"}) {
              action.setText(state);
              render(a, size[0], size[2], new File(dir, "offline-" + suffix + ".png"));
              for (var label : new android.widget.TextView[]{action, message}) {
                assertTrue(label.getWidth() <= size[0]);
                assertTrue(label.getLayout().getHeight() <= label.getHeight());
                for (int line=0; line<label.getLineCount(); line++)
                  assertEquals(0,label.getLayout().getEllipsisCount(line));
              }
            }
          }
          if (size[0] <= 320) {
            a.page = "library";
            a.render();
            render(a, size[0], size[2], new File(dir, "shows-" + suffix + ".png"));
            assertTabs(a, size[0], size[2]);
          }
        }
      RuntimeEnvironment.setQualifiers("w320dp-h426dp-mdpi");
      Configuration config = new Configuration(a.getResources().getConfiguration());
      config.fontScale = 1;
      a.getResources().updateConfiguration(config, a.getResources().getDisplayMetrics());
      for (String page :
          new String[] {"listen", "queue", "profile", "settings", "show", "detail"}) {
        a.page = page;
        a.feed = show.url;
        a.detailId = e.id;
        a.render();
        render(a, 320, 354, new File(dir, page + "-320.png"));
      }

      for (String scope : new String[] {"podcasts", "episodes"}) {
        a.page = "search";
        a.searchScope = scope;
        a.searchText = "";
        a.localQuery = "";
        a.searchResults.clear();
        if (scope.equals("podcasts")) a.searchResults.add(show);
        a.render();
        if (scope.equals("episodes")) {
          android.widget.ListAdapter adapter = a.list.getAdapter();
          if (adapter instanceof HeaderViewListAdapter)
            adapter = ((HeaderViewListAdapter) adapter).getWrappedAdapter();
          MainActivity.EpisodeAdapter rows = (MainActivity.EpisodeAdapter) adapter;
          rows.eps.add(e);
          rows.notifyDataSetChanged();
        }
        render(a, 320, 354, new File(dir, "search-" + scope + "-320.png"));
        assertTabs(a, 320, 354);
      }
      Visuals.theme(RuntimeEnvironment.getApplication(), true);
      a.page = "player";
      a.render();
      render(a, 320, 354, new File(dir, "player-dark-320.png"));
      assertTransport(a, 320, 354);
      RuntimeEnvironment.setQualifiers("w411dp-h891dp-mdpi");
      a.render();
      render(a, 411, 819, new File(dir, "player-dark-411.png"));
      assertTransport(a, 411, 819);
      Visuals.theme(RuntimeEnvironment.getApplication(), false);
    }
  }

  private static void render(MainActivity a, int width, int height, File file) throws IOException {
    UiAwait.reads(a);
    a.root.measure(
        View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
        View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
    a.root.layout(0, 0, width, height);
    Bitmap b = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
    a.root.draw(new Canvas(b));
    try (FileOutputStream out = new FileOutputStream(file)) {
      b.compress(Bitmap.CompressFormat.PNG, 100, out);
    }
    b.recycle();
  }

  private static void assertTransport(MainActivity a, int width, int height) {
    assertNotNull(a.playerPlay);
    ViewGroup transport = a.root.findViewWithTag("player:transport");
    for (int n = 0; n < transport.getChildCount(); n++) {
      View control = transport.getChildAt(n);
      assertVisible(a, control, width, height);
      assertTrue("48dp touch target", control.getHeight() >= 48 && control.getWidth() >= 48);
    }
    for (String label : new String[] {"Effects", "Sleep", "Notes", "Queue"})
      assertVisible(a, a.root.findViewWithTag("tool:" + label), width, height);
  }

  private static void assertTabs(MainActivity a, int width, int height) {
    for (String tab : new String[] {"library", "playlists", "discover", "profile"}) {
      ViewGroup view = a.root.findViewWithTag("nav:" + tab);
      assertVisible(a, view, width, height);
      assertTrue(view.getHeight() >= 80);
      TextView label = (TextView) view.getChildAt(1);
      assertTrue(label.getTextSize() / a.getResources().getDisplayMetrics().scaledDensity >= 14);
      assertTrue(view.getChildAt(0).getHeight() >= 36);
      assertEquals("Tab " + label.getText() + " remains readable at " + width + "dp, font "
          + a.getResources().getConfiguration().fontScale, 0, label.getLayout().getEllipsisCount(0));
      assertTrue(label.getTypeface().isBold());
    }
  }

  private static void assertVisible(MainActivity a, View v, int width, int height) {
    assertNotNull(v);
    int x = 0, y = 0;
    View current = v;
    while (current != a.root) {
      x += current.getLeft();
      y += current.getTop();
      current = (View) current.getParent();
    }
    assertTrue("Left edge inside screen: " + x, x >= 0);
    assertTrue(
        "Right edge inside screen: " + (x + v.getWidth()) + "/" + width, x + v.getWidth() <= width);
    assertTrue("Top edge inside screen: " + y, y >= 0);
    assertTrue(
        "Bottom edge inside screen: " + (y + v.getHeight()) + "/" + height,
        y + v.getHeight() <= height);
  }
}
