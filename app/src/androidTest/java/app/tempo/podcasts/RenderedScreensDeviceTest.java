package app.tempo.podcasts;

import static org.junit.Assert.*;

import android.graphics.*;
import android.view.*;
import android.widget.*;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.*;
import java.util.*;
import okhttp3.mockwebserver.*;
import okio.Buffer;
import org.junit.*;
import org.junit.runner.RunWith;

/** Native screenshots use synthetic cover artwork from the test APK. */
@RunWith(AndroidJUnit4.class)
@androidx.annotation.OptIn(markerClass=androidx.media3.common.util.UnstableApi.class)
public class RenderedScreensDeviceTest {
  @Test
  public void actualPublisherArtworkAndNativeSectionsRender() throws Exception {
    TempoApp app =
        (TempoApp)
            InstrumentationRegistry.getInstrumentation().getTargetContext().getApplicationContext();
    byte[] artwork; byte[] tone;
    try (InputStream in =
        InstrumentationRegistry.getInstrumentation()
            .getContext()
            .getAssets()
            .open("publisher-art.jpg")) {
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      byte[] buf = new byte[4096];
      int n;
      while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
      artwork = out.toByteArray();
    }
    try(InputStream in=InstrumentationRegistry.getInstrumentation().getContext().getAssets().open("fixture.mp3")){ByteArrayOutputStream bytes=new ByteArrayOutputStream();byte[] buffer=new byte[4096];int n;while((n=in.read(buffer))!=-1)bytes.write(buffer,0,n);tone=bytes.toByteArray();}
    app.store
        .prefs
        .edit()
        .putBoolean("live_updates", false)
        .putBoolean("preload", false)
        .putBoolean("artwork_mobile", true)
        .putBoolean("show_grid", true)
        .commit();
    try (MockWebServer server = new MockWebServer();
        ActivityScenario<MainActivity> activity = ActivityScenario.launch(MainActivity.class)) {
      server.setDispatcher(
          new Dispatcher() {
            public MockResponse dispatch(RecordedRequest r) {
              if(r.getPath().startsWith("/fixture.mp3"))return new MockResponse().setHeader("Content-Type","audio/mpeg").setBody(new Buffer().write(tone));
              return new MockResponse()
                  .setHeader("Content-Type", "image/jpeg")
                  .setBody(new Buffer().write(artwork));
            }
          });
      server.start();
      String url = server.url("/bbc-real-art.jpg").toString();
      Models.Feed feed = new Models.Feed();
      feed.show.url = "https://podcasts.files.bbci.co.uk/p02nq0gn.rss";
      feed.show.title = "Global News Podcast";
      feed.show.author = "BBC World Service";
      feed.show.image = url;
      feed.show.followed = true;
      feed.show.refreshed = System.currentTimeMillis();
      Models.Episode e = new Models.Episode();
      e.id = "native-layout-preview";
      e.feed = feed.show.url;
      e.show = feed.show.title;
      e.title = "Native layout verification episode";
      e.image = url;
      e.audio = server.url("/fixture.mp3").toString();
      e.duration = 1800000;
      e.published = System.currentTimeMillis();
      feed.episodes.add(e);
      app.store.mergeFeed(feed);
      app.store.prefs.edit().putString("current", e.id).commit();
      PlaybackDeviceTest.await("playback service",60,()->PlaybackService.active!=null);
      PlaybackDeviceTest.main(()->{PlaybackService.active.play(e);PlaybackService.active.player.pause();});
      PlaybackPriority.audioNeedsData(false);
      activity.onActivity(
          a -> {
            a.page = "library";
            a.render();
          });
      PlaybackDeviceTest.await(
          "test cover decoded", 30, () -> Visuals.cachedArtwork(url) != null);
      assertEquals(300, Visuals.cachedArtwork(url).getWidth());
      File directory = new File(app.getExternalFilesDir(null), "verification");
      directory.mkdirs();
      for (String page : List.of("library", "playlists", "playlist", "player", "settings")) {
        activity.onActivity(
            a -> {
              a.page = page;
              a.playlistId = "new-releases";
              a.settingsGroup = "";
              a.render();
            });
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        save(directory, page);
      }
      activity.onActivity(
          a -> {
            a.page = "settings";
            a.settingsGroup = "Playback";
            a.render();
          });
      InstrumentationRegistry.getInstrumentation().waitForIdleSync();
      save(directory, "settings-playback");
      activity.onActivity(
          a -> {
            View label = find(a.root, "Skip buttons");
            assertNotNull(label);
            ((View) label.getParent()).performClick();
          });
      InstrumentationRegistry.getInstrumentation().waitForIdleSync();
      save(directory, "settings-dialog");
      InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
      // Show the same public BBC candidate in Discover after temporarily removing it from followed.
      Models.Show bbc = app.store.show(feed.show.url);
      bbc.followed = false;
      app.store.saveShow(bbc);
      DiscoveryRepository.Snapshot snapshot = new DiscoveryRepository.Snapshot();
      snapshot.updated = System.currentTimeMillis();
      snapshot.hot.add(bbc);
      app.discovery.snapshot = snapshot;
      try (FileOutputStream out =
          new FileOutputStream(new File(app.getFilesDir(), "discover-v1.json"))) {
        out.write(
            DiscoveryRepository.encode(snapshot)
                .toString()
                .getBytes(java.nio.charset.StandardCharsets.UTF_8));
      }
      activity.onActivity(
          a -> {
            a.page = "discover";
            a.render();
          });
      InstrumentationRegistry.getInstrumentation().waitForIdleSync();
      save(directory, "discover");
      System.out.println(
          "TEMPO_DEVICE native_publisher_artwork_and_sections=PASS dimensions="
              + Visuals.cachedArtwork(url).getWidth()
              + "x"
              + Visuals.cachedArtwork(url).getHeight()
              + " screenshots="
              + directory);
    }
  }

  static View find(View view, String text) {
    if (view instanceof TextView && ((TextView) view).getText().toString().equals(text))
      return view;
    if (view instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) view;
      for (int n = 0; n < group.getChildCount(); n++) {
        View result = find(group.getChildAt(n), text);
        if (result != null) return result;
      }
    }
    return null;
  }

  static void save(File directory, String name) throws Exception {
    Bitmap screenshot =
        InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot();
    assertNotNull(screenshot);
    try (FileOutputStream out = new FileOutputStream(new File(directory, name + ".png"))) {
      screenshot.compress(Bitmap.CompressFormat.PNG, 100, out);
    }
    screenshot.recycle();
  }
}
