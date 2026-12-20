package app.tempo.podcasts;

import static org.junit.Assert.*;
import android.app.AlertDialog;
import android.graphics.*;
import android.view.*;
import android.widget.*;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.*;
import java.util.concurrent.atomic.AtomicReference;
import okhttp3.mockwebserver.*;
import okio.Buffer;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class ArtworkThemeDeviceTest {
  @Test public void artworkPalettePersistsAndDefersWhileEditing() throws Exception {
    TempoApp app = TempoApp.get();
    app.store.prefs.edit().putString("theme", "dark").putBoolean("live_updates", false)
        .putBoolean("preload", false).putBoolean("show_grid", true).remove("current").commit();
    Bitmap orange = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888);
    orange.eraseColor(0xffb65b25);
    Bitmap blue = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888);
    blue.eraseColor(0xff235ab6);
    ByteArrayOutputStream encoded = new ByteArrayOutputStream();
    blue.compress(Bitmap.CompressFormat.PNG, 100, encoded);
    try (MockWebServer server = new MockWebServer()) {
      server.enqueue(new MockResponse().setHeader("Content-Type", "image/png")
          .setBody(new Buffer().write(encoded.toByteArray())));
      server.start(java.net.InetAddress.getByAddress(new byte[] {127,0,0,1}), 0);
      String blueUrl = server.url("/theme-blue.png").toString();
      Models.Feed feed = new Models.Feed();
      feed.show.url = "https://example.com/artwork-theme-fixture";
      feed.show.title = "Daily conversations"; feed.show.author = "Native layout fixture";
      feed.show.image = blueUrl; feed.show.followed = true; feed.show.refreshed = System.currentTimeMillis();
      Models.Episode e = new Models.Episode();
      e.id = "artwork-theme-fixture"; e.feed = feed.show.url; e.show = feed.show.title;
      e.title = "A new perspective on the everyday"; e.published = System.currentTimeMillis();
      e.duration = 600000; e.audio = server.url("/not-requested.mp3").toString(); feed.episodes.add(e);
      app.store.mergeFeed(feed);
      try (ActivityScenario<MainActivity> activity = ActivityScenario.launch(MainActivity.class)) {
        PlaybackPriority.audioNeedsData(false);
        Visuals.prioritizeArtwork(app, blueUrl);
        PlaybackDeviceTest.await("cached artwork derives a blue palette", 30,
            () -> Visuals.cachedArtwork(blueUrl) != null
                && ArtworkTheme.base(app) == ArtworkTheme.dominant(Visuals.cachedArtwork(blueUrl))
                && Visuals.PRIMARY == new ArtworkTheme.Palette(ArtworkTheme.base(app), true).primary);
        assertEquals("Only artwork, no audio or extra theme transfer", 1, server.getRequestCount());
        File screenshots = new File(app.getExternalFilesDir(null), "verification"); screenshots.mkdirs();
        activity.onActivity(a -> { a.page = "library"; a.render(); });
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        activity.onActivity(a -> {
          for (String key : new String[] {"library", "playlists", "discover", "profile"}) {
            ViewGroup tab = a.root.findViewWithTag("nav:" + key);
            assertTrue(tab.getHeight() >= a.d(80));
            assertTrue(tab.getChildAt(0).getHeight() >= a.d(36));
          }
          assertTrue(a.root.getBackground() instanceof android.graphics.drawable.GradientDrawable);
          int[] stops = ((android.graphics.drawable.GradientDrawable) a.root.getBackground()).getColors();
          assertNotEquals(stops[0], stops[2]);
        });
        RenderedScreensDeviceTest.save(screenshots, "artwork-blue-pods");
        activity.onActivity(a -> { a.page = "playlist"; a.playlistId = "new-releases"; a.render(); });
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        activity.onActivity(a -> {
          TextView button = a.root.findViewWithTag("button:Play all"); assertNotNull(button);
          assertEquals(Color.WHITE, button.getCurrentTextColor());
          assertTrue(button.getHeight() >= a.d(48));
        });
        RenderedScreensDeviceTest.save(screenshots, "artwork-blue-play-all-high-contrast");
        AtomicReference<EditText> editor = new AtomicReference<>();
        activity.onActivity(a -> {
          a.page = "search"; a.searchScope = "episodes"; a.render();
          EditText input = findEditor(a.root); assertNotNull(input);
          input.requestFocus(); input.setText("Keep this query"); editor.set(input);
        });
        String orangeUrl = "https://example.com/local-orange-art.png";
        ArtworkTheme.select(app, orangeUrl, orange);
        PlaybackDeviceTest.await("last played color saved", 15, () -> ArtworkTheme.base(app) == 0xffb65b25);
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        activity.onActivity(a -> {
          assertSame("Palette update does not replace a focused search field", editor.get(), findEditor(a.root));
          assertEquals("Keep this query", editor.get().getText().toString());
          a.root.requestFocus();
          ((android.view.inputmethod.InputMethodManager) a.getSystemService(android.content.Context.INPUT_METHOD_SERVICE))
              .hideSoftInputFromWindow(editor.get().getWindowToken(), 0);
        });
        PlaybackDeviceTest.await("palette applied after editing", 15,
            () -> Visuals.PRIMARY == new ArtworkTheme.Palette(0xffb65b25, true).primary);
        activity.recreate();
        activity.onActivity(a -> {
          assertEquals(new ArtworkTheme.Palette(0xffb65b25, true).primary, Visuals.PRIMARY);
          a.page = "playlist"; a.render();
        });
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        RenderedScreensDeviceTest.save(screenshots, "artwork-orange-play-all-high-contrast");
        AtomicReference<AlertDialog> dialog = new AtomicReference<>();
        activity.onActivity(a -> dialog.set(Visuals.dialog(a).setTitle("Show order")
            .setSingleChoiceItems(new String[] {"Recent episodes", "Show name"}, 0, (d, which) -> {})
            .setPositiveButton("Done", (d, which) -> {}).show()));
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        PlaybackDeviceTest.main(() -> assertEquals(Visuals.ACCENT,
            dialog.get().getButton(AlertDialog.BUTTON_POSITIVE).getCurrentTextColor()));
        RenderedScreensDeviceTest.save(screenshots, "artwork-orange-dialog-high-contrast");
        PlaybackDeviceTest.main(() -> dialog.get().dismiss());
        System.out.println("TEMPO_DEVICE artwork_palette_cached_load_persistence_edit_deferral=PASS screenshots=" + screenshots);
      }
    }
  }

  private static EditText findEditor(View view) {
    if (view instanceof EditText) return (EditText) view;
    if (view instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) view;
      for (int i = 0; i < group.getChildCount(); i++) { EditText found = findEditor(group.getChildAt(i)); if (found != null) return found; }
    }
    return null;
  }
}
