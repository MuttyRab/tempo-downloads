package app.tempo.podcasts;

import static org.junit.Assert.*;

import android.graphics.Bitmap;
import java.io.File;
import java.io.FileOutputStream;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30, application = TempoApp.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class SavedArtworkTest {
  @Test public void migratesExistingCoverAndReusesItAfterCacheClears() throws Exception {
    TempoApp app = TempoApp.get();
    File cache = new File(app.getCacheDir(), "artwork");
    assertTrue(cache.isDirectory() || cache.mkdirs());
    File old = new File(cache, "legacy-cover");
    Bitmap cover = Bitmap.createBitmap(20, 20, Bitmap.Config.ARGB_8888);
    try (FileOutputStream stream = new FileOutputStream(old)) {
      assertTrue(cover.compress(Bitmap.CompressFormat.PNG, 100, stream));
    }
    assertEquals(20, Visuals.savedArtwork(app, old.getName()).getWidth());
    assertTrue(old.delete());
    assertEquals(20, Visuals.savedArtwork(app, old.getName()).getWidth());
  }
}
