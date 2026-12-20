package app.tempo.podcasts;

import static org.junit.Assert.*;
import android.graphics.*;
import android.text.Spanned;
import android.widget.TextView;
import androidx.core.graphics.ColorUtils;
import java.util.concurrent.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30, application = TempoApp.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
public class ArtworkThemeTest {
  @Test public void dominantColorPrefersLargeUsableArtworkAreaOverBlackWhiteLettering() {
    Bitmap image = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888);
    image.eraseColor(0xffb65b25);
    Canvas canvas = new Canvas(image); Paint paint = new Paint();
    paint.setColor(Color.WHITE); canvas.drawRect(0, 0, 48, 12, paint);
    paint.setColor(Color.BLACK); canvas.drawRect(0, 38, 48, 48, paint);
    assertEquals(0xffb65b25, ArtworkTheme.dominant(image));
    image.eraseColor(0xff235ab6);
    assertEquals(0xff235ab6, ArtworkTheme.dominant(image));
    image.eraseColor(Color.GRAY);
    assertEquals(Color.GRAY, ArtworkTheme.dominant(image));
  }

  @Test public void colorsKeepReadableContrastAcrossArtworkHuesAndModes() {
    for (boolean dark : new boolean[] {false, true})
      for (int hue = 0; hue < 360; hue += 6)
        for (float saturation : new float[] {0, .25f, 1f}) {
          ArtworkTheme.Palette p = new ArtworkTheme.Palette(Color.HSVToColor(new float[] {hue, saturation, .8f}), dark);
          assertTrue(ColorUtils.calculateContrast(p.ink, p.bg) >= 4.5);
          assertTrue(ColorUtils.calculateContrast(p.ink, p.gradientTop) >= 4.5);
          assertTrue(ColorUtils.calculateContrast(p.muted, p.gradientTop) >= 4.5);
          assertTrue(ColorUtils.calculateContrast(p.accent, p.gradientTop) >= 4.5);
          assertTrue(ColorUtils.calculateContrast(p.muted, p.soft) >= 4.5);
          assertTrue(ColorUtils.calculateContrast(p.accent, p.selected) >= 4.5);
          assertTrue(ColorUtils.calculateContrast(p.accent, p.bg) >= 4.5);
          assertTrue(ColorUtils.calculateContrast(p.onPrimary, p.primary) >= 4.5);
          assertEquals("High contrast text and play glyph share a light foreground", Color.WHITE, p.onPrimary);
          assertNotEquals("Gradient has visible depth in both modes", p.bg, p.gradientTop);
        }
    assertNotEquals(new ArtworkTheme.Palette(0xff235ab6, false).primary,
        new ArtworkTheme.Palette(0xffb65b25, false).primary);
  }

  @Test public void onlySelectedArtworkCanChangeThePersistedLastPlayedPalette() throws Exception {
    TempoApp app = TempoApp.get();
    Bitmap orange = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888); orange.eraseColor(0xffb65b25);
    Bitmap blue = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888); blue.eraseColor(0xff235ab6);
    ArtworkTheme.select(app, "https://example.com/selected-blue.png", blue);
    drain();
    assertEquals(0xff235ab6, ArtworkTheme.base(app));
    ArtworkTheme.imageAvailable(app, "https://example.com/stale-orange.png", orange);
    drain();
    assertEquals(0xff235ab6, ArtworkTheme.base(app));
    ArtworkTheme.select(app, "", null);
    drain();
    assertEquals("Missing new artwork keeps last played color across screens/restart", 0xff235ab6,
        app.createConfigurationContext(app.getResources().getConfiguration())
            .getSharedPreferences("tempo_artwork_theme", 0).getInt("color", 0));
    ArtworkTheme.select(app, "https://example.com/selected-orange.png", orange);
    drain();
    assertEquals(0xffb65b25, ArtworkTheme.base(app));
  }

  @Test public void playGlyphScalesWithTextAndUsesTheSameForeground() {
    Shadows.shadowOf(RuntimeEnvironment.getApplication())
        .grantPermissions("app.tempo.podcasts.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION");
    try (var activity = Robolectric.buildActivity(MainActivity.class).create()) {
      TextView label = activity.get().playButton("Play all", () -> {});
      CenteredPlaySpan[] spans = ((Spanned) label.getText()).getSpans(0, label.length(), CenteredPlaySpan.class);
      assertEquals(1, spans.length);
      Paint paint = new Paint(); paint.setTextSize(14);
      int small = spans[0].getSize(paint, label.getText(), 0, 1, null);
      paint.setTextSize(28);
      int large = spans[0].getSize(paint, label.getText(), 0, 1, null);
      assertTrue("Icon scales with large text instead of staying 15dp", large >= small * 1.9f);
      assertEquals(Visuals.ON_PRIMARY, label.getCurrentTextColor());
    }
  }

  @Test public void paletteDialogKeepsNumberValidationAndSaveCallback() {
    Shadows.shadowOf(RuntimeEnvironment.getApplication())
        .grantPermissions("app.tempo.podcasts.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION");
    try (var activity = Robolectric.buildActivity(MainActivity.class).create()) {
      MainActivity a = activity.get();
      java.util.concurrent.atomic.AtomicInteger saved = new java.util.concurrent.atomic.AtomicInteger(-1);
      a.number("Playback setting", "Seconds", 5, 1, 10, saved::set);
      Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
      android.app.AlertDialog dialog = org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
      android.widget.EditText input = dialog.getWindow().getDecorView().findViewWithTag("input:Seconds");
      assertNotNull(input);
      assertEquals(Visuals.ACCENT, dialog.getButton(-1).getCurrentTextColor());
      input.setText("99"); dialog.getButton(-1).performClick();
      assertTrue("Validation still keeps an invalid setting open", dialog.isShowing());
      assertEquals(-1, saved.get());
      assertNotNull(input.getError());
      input.setText("8"); dialog.getButton(-1).performClick();
      assertFalse(dialog.isShowing());
      assertEquals(8, saved.get());
    }
  }

  private static void drain() throws Exception {
    var field = ArtworkTheme.class.getDeclaredField("worker"); field.setAccessible(true);
    ((ExecutorService) field.get(null)).submit(() -> {}).get(8, TimeUnit.SECONDS);
  }
}
