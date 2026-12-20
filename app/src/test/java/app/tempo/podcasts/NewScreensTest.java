package app.tempo.podcasts;

import static app.tempo.podcasts.Models.*;
import static org.junit.Assert.*;

import android.content.res.Configuration;
import android.graphics.*;
import android.view.*;
import android.widget.*;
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
public class NewScreensTest {
  @Test
  public void newSectionsFitNarrowScreensAndLargeFonts() throws Exception {
    Shadows.shadowOf(RuntimeEnvironment.getApplication())
        .grantPermissions("app.tempo.podcasts.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION");
    TempoApp app = TempoApp.get();
    app.store.prefs.edit().putBoolean("preload", false).putBoolean("live_updates", false).apply();
    DiscoveryRepository.Snapshot catalog = new DiscoveryRepository.Snapshot();
    catalog.updated = System.currentTimeMillis();
    Show suggestion = new Show();
    suggestion.url = "https://example.com/explore";
    suggestion.title = "The Science of Everyday Life";
    suggestion.author = "Independent voices";
    suggestion.description = "Physics, science and the world around us";
    catalog.hot.add(suggestion);
    catalog.community.add(suggestion);
    app.discovery.snapshot = catalog;
    try (FileOutputStream out =
        new FileOutputStream(new File(app.getFilesDir(), "discover-v1.json"))) {
      out.write(
          DiscoveryRepository.encode(catalog)
              .toString()
              .getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }
    Feed f = new Feed();
    f.show.url = "https://example.com/followed";
    f.show.title = "Science & Stories";
    f.show.followed = true;
    f.show.refreshed = System.currentTimeMillis();
    Episode e = new Episode();
    e.id = "new-ui";
    e.feed = f.show.url;
    e.show = f.show.title;
    e.title = "Making room for a better conversation";
    e.audio = "https://example.com/audio.mp3";
    e.published = System.currentTimeMillis();
    e.duration = 1800000;
    f.episodes.add(e);
    app.store.mergeFeed(f);
    app.store.prefs.edit().putString("current", e.id).apply();
    Playlist manual = app.store.playlists.create("On the way home", false);
    app.store.playlists.add(manual.id, e.id);
    File dir = new File("build/ui-previews");
    dir.mkdirs();
    try (ActivityController<MainActivity> controller =
        Robolectric.buildActivity(MainActivity.class).create()) {
      MainActivity a = controller.get();
      for (int width : new int[] {240, 280, 320})
        for (float scale : new float[] {1f, 1.5f, 2f}) {
          RuntimeEnvironment.setQualifiers("w" + width + "dp-h426dp-mdpi");
          Configuration config = new Configuration(a.getResources().getConfiguration());
          config.fontScale = scale;
          a.getResources().updateConfiguration(config, a.getResources().getDisplayMetrics());
          for (String page : new String[] {"playlists", "playlist", "discover", "settings"}) {
            a.page = page;
            a.playlistId = "new-releases";
            a.settingsGroup = "";
            a.render();
            render(a, width, 354, new File(dir, page + "-" + width + "-font" + scale + ".png"));
            tabs(a, width);
            if (page.equals("playlists"))
              assertNotNull(a.root.findViewWithTag("playlist:new-releases"));
            if (page.equals("playlist")) assertPlaylistPlayButton(a);
          }
          for (String group :
              new String[] {
                "Playback",
                "Controls & gestures",
                "Ready ahead",
                "Downloads & data",
                "Refresh & discovery"
              }) {
            a.page = "settings";
            a.settingsGroup = group;
            a.render();
            render(
                a,
                width,
                354,
                new File(
                    dir,
                    "settings-"
                        + group.replace(' ', '-').replace('&', '-')
                        + "-"
                        + width
                        + "-font"
                        + scale
                        + ".png"));
            tabs(a, width);
            noOverlap(a.root);
            if (group.equals("Downloads & data") && scale == 1f) {
              View budget = a.root.findViewWithTag("storage:auto-budget");
              assertNotNull(budget);
              int offset = 0;
              View ancestor = budget;
              while (!(ancestor instanceof ScrollView)) {
                offset += ancestor.getTop();
                ancestor = (View) ancestor.getParent();
              }
              ((ScrollView) ancestor).scrollTo(0, Math.max(0, offset - a.d(48)));
              render(a, width, 354, new File(dir, "download-budget-" + width + ".png"));
            }
          }
        }
      Visuals.theme(RuntimeEnvironment.getApplication(), true);
      a.page = "playlist";
      a.render();
      render(a, 320, 354, new File(dir, "playlist-dark-320.png"));
      assertPlaylistPlayButton(a);
      a.page = "settings";
      a.settingsGroup = "Playback";
      a.render();
      render(a, 320, 354, new File(dir, "settings-dark-320.png"));
      Visuals.theme(RuntimeEnvironment.getApplication(), false);
    }
  }

  private static void assertPlaylistPlayButton(MainActivity a) {
    TextView button = a.root.findViewWithTag("button:Play all");
    assertNotNull(button);
    assertEquals(View.VISIBLE, button.getVisibility());
    android.graphics.Rect bounds = new android.graphics.Rect(0, 0, button.getWidth(),
        button.getHeight());
    a.root.offsetDescendantRectToMyCoords(button, bounds);
    assertTrue("Playback action fits above the tab bar", bounds.bottom <= a.bottomBar.getTop());
    assertTrue(button.getHeight() >= 48 && button.getWidth() >= 48);
    Bitmap swatch = Bitmap.createBitmap(button.getWidth(), button.getHeight(),
        Bitmap.Config.ARGB_8888);
    button.getBackground().draw(new Canvas(swatch));
    int fill = swatch.getPixel(swatch.getWidth() / 2, swatch.getHeight() / 2);
    swatch.recycle();
    assertEquals("Play all follows the artwork palette", Visuals.PRIMARY, fill);
    assertTrue(androidx.core.graphics.ColorUtils.calculateContrast(button.getCurrentTextColor(),
        fill) >= 4.5);
  }

  static void tabs(MainActivity a, int width) {
    for (String key : new String[] {"library", "playlists", "discover", "profile"}) {
      View v = a.root.findViewWithTag("nav:" + key);
      assertNotNull(v);
      assertTrue(v.getWidth() >= 48);
      assertTrue(v.getHeight() >= 80);
      ViewGroup tab = (ViewGroup) v;
      assertTrue("Navigation glyph has a real 36dp drawing area", tab.getChildAt(0).getHeight() >= 36);
      TextView label = (TextView) tab.getChildAt(1);
      assertTrue("Large text never triggers the old 11sp navigation label", label.getTextSize()
          / a.getResources().getDisplayMetrics().scaledDensity >= 14f);
      assertTrue(v.getLeft() >= 0 && v.getRight() <= width);
    }
  }

  static void noOverlap(View view) {
    if (view instanceof LinearLayout
        && ((LinearLayout) view).getOrientation() == LinearLayout.VERTICAL) {
      ViewGroup g = (ViewGroup) view;
      int bottom = 0;
      for (int n = 0; n < g.getChildCount(); n++) {
        View child = g.getChildAt(n);
        if (child.getVisibility() != View.VISIBLE) continue;
        assertTrue("Sequential rows never overlap", child.getTop() >= bottom);
        bottom = child.getBottom();
      }
    }
    if (view instanceof ViewGroup) {
      ViewGroup g = (ViewGroup) view;
      for (int n = 0; n < g.getChildCount(); n++) noOverlap(g.getChildAt(n));
    }
  }

  static void render(MainActivity a, int width, int height, File file) throws Exception {
    UiAwait.reads(a);
    a.root.measure(
        View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
        View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
    a.root.layout(0, 0, width, height);
    Bitmap image = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
    a.root.draw(new Canvas(image));
    try (FileOutputStream out = new FileOutputStream(file)) {
      image.compress(Bitmap.CompressFormat.PNG, 100, out);
    }
    image.recycle();
  }
}
