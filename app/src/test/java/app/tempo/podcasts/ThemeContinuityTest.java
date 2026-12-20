package app.tempo.podcasts;

import static org.junit.Assert.*;
import android.graphics.drawable.GradientDrawable;
import android.view.*;
import android.widget.*;
import java.io.File;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30, application = TempoApp.class, qualifiers = "w320dp-h426dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
public class ThemeContinuityTest {
  @Test public void sharedGradientAndBiggerTabsStayConsistentAcrossSectionsAndModes() throws Exception {
    Shadows.shadowOf(RuntimeEnvironment.getApplication())
        .grantPermissions("app.tempo.podcasts.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION");
    TempoApp app = TempoApp.get();
    app.store.prefs.edit().putBoolean("live_updates", false).putBoolean("preload", false).apply();
    Models.Feed feed = new Models.Feed();
    feed.show.url = "https://example.com/theme-rss"; feed.show.title = "The Listening Room";
    feed.show.author = "Independent voices"; feed.show.followed = true;
    Models.Episode episode = new Models.Episode();
    episode.id = "theme-preview"; episode.feed = feed.show.url; episode.show = feed.show.title;
    episode.title = "A new perspective on the everyday"; episode.audio = "https://example.com/fixture.mp3";
    episode.published = System.currentTimeMillis(); episode.duration = 1800000;
    feed.episodes.add(episode); app.store.mergeFeed(feed);
    app.store.prefs.edit().putString("current", episode.id).apply();
    DiscoveryRepository.Snapshot catalog = new DiscoveryRepository.Snapshot();
    catalog.updated = System.currentTimeMillis();
    Models.Show suggestion = new Models.Show(); suggestion.url = "https://example.com/ideas";
    suggestion.title = "Good ideas, great conversations"; suggestion.author = "Independent voices";
    catalog.hot.add(suggestion); app.discovery.snapshot = catalog;
    File directory = new File("build/ui-previews"); directory.mkdirs();
    for (int base : new int[] {0xffb65b25, 0xff235ab6})
      for (boolean dark : new boolean[] {false, true}) {
        app.getSharedPreferences("tempo_artwork_theme", 0).edit().putInt("color", base).commit();
        app.store.prefs.edit().putString("theme", dark ? "dark" : "light").commit();
        try (var activity = Robolectric.buildActivity(MainActivity.class).create()) {
          MainActivity a = activity.get();
          for (String page : new String[] {"library", "playlist", "discover", "settings", "player"}) {
            a.page = page; a.playlistId = "new-releases"; a.settingsGroup = ""; a.render();
            String name = "theme-" + (base == 0xffb65b25 ? "orange" : "blue") + "-"
                + (dark ? "dark" : "light") + "-" + page + ".png";
            NewScreensTest.render(a, 320, 354, new File(directory, name));
            assertTrue(a.root.getBackground() instanceof GradientDrawable);
            int[] stops = ((GradientDrawable) a.root.getBackground()).getColors();
            assertArrayEquals(new int[] {Visuals.GRADIENT_TOP, Visuals.GRADIENT_MIDDLE, Visuals.BG}, stops);
            assertNotEquals(stops[0], stops[2]);
            if (!page.equals("player")) {
              NewScreensTest.tabs(a, 320);
              ViewGroup selected = a.root.findViewWithTag("nav:" +
                  (page.equals("playlist") ? "playlists" : page.equals("settings") ? "profile" : page));
              assertTrue(selected.isSelected());
              assertEquals(Visuals.ACCENT, ((TextView) selected.getChildAt(1)).getCurrentTextColor());
            } else {
              ViewGroup times = a.root.findViewWithTag("player:time-labels");
              assertEquals(2, times.getChildCount());
              assertEquals(View.GONE, a.playerStatus.getVisibility());
            }
          }
        }
      }
  }
}
