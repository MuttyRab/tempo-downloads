package app.tempo.podcasts;

import static org.junit.Assert.*;

import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Rect;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = TempoApp.class, qualifiers = "w240dp-h320dp-mdpi")
@LooperMode(LooperMode.Mode.PAUSED)
public class LocalEpisodesUiTest {
  private static TextView named(View v, String value) {
    if (v instanceof TextView && value.contentEquals(((TextView) v).getText())) return (TextView)v;
    if (v instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) v;
      for (int i = 0; i < group.getChildCount(); i++) {
        TextView hit = named(group.getChildAt(i), value);
        if (hit != null) return hit;
      }
    }
    return null;
  }

  @Test public void opensMultiFilePickerFromNarrowLargeTextLibrary() {
    Shadows.shadowOf(RuntimeEnvironment.getApplication())
        .grantPermissions("app.tempo.podcasts.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION");
    TempoApp.get().store.prefs.edit().putBoolean("preload", false).apply();
    try (var controller = Robolectric.buildActivity(MainActivity.class).create()) {
      MainActivity activity = controller.get();
      Configuration config = new Configuration(activity.getResources().getConfiguration());
      config.fontScale = 2f;
      activity.getResources().updateConfiguration(config, activity.getResources().getDisplayMetrics());
      activity.go("library");
      layout(activity);
      TextView imported = named(activity.body, "Imported audio");
      assertNotNull(imported);
      assertTrue(imported.isFocusable());
      imported.performClick();
      assertEquals("imports", activity.page);
      layout(activity);
      TextView add = named(activity.body, "Add audio files");
      assertNotNull(add);
      assertTrue(add.isFocusable());
      Rect bounds = new Rect(0, 0, add.getWidth(), add.getHeight());
      activity.root.offsetDescendantRectToMyCoords(add, bounds);
      assertTrue(bounds.left >= 0 && bounds.right <= 240);
      assertTrue(bounds.top >= 0 && bounds.bottom <= 320 && bounds.height() >= 48);
      add.performClick();
      Intent intent = Shadows.shadowOf(activity).getNextStartedActivityForResult().intent;
      assertEquals(Intent.ACTION_OPEN_DOCUMENT, intent.getAction());
      assertTrue(intent.hasCategory(Intent.CATEGORY_OPENABLE));
      assertTrue(intent.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false));
    }
  }
  @Test public void renameFromEpisodeActionsRejectsBlankAndSavesAtLargeText() throws Exception {
    Shadows.shadowOf(RuntimeEnvironment.getApplication())
        .grantPermissions("app.tempo.podcasts.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION");
    TempoApp.get().store.prefs.edit().putBoolean("preload", false).apply();
    try (var controller = Robolectric.buildActivity(MainActivity.class).create()) {
      MainActivity a = controller.get();
      Configuration config = new Configuration(a.getResources().getConfiguration());
      config.fontScale = 2f;
      a.getResources().updateConfiguration(config, a.getResources().getDisplayMetrics());
      Models.Episode episode = new Models.Episode();
      episode.id = "local-" + "b".repeat(64);
      episode.feed = LocalEpisodes.FEED;
      episode.title = "An imported recording";
      episode.show = LocalEpisodes.NAME;
      episode.audio = episode.id;
      a.store.saveImportedEpisode(episode);
      a.go("imports");
      layout(a);
      a.episodeMenu(episode);
      var menu = org.robolectric.shadows.ShadowDialog.getLatestDialog();
      var rename = named(menu.getWindow().getDecorView(), "Rename episode");
      assertNotNull(rename);
      assertTrue(rename.isFocusable());
      assertTrue(rename.getMinimumHeight() >= 48);
      rename.performClick();
      Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
      var dialog = org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
      assertNotNull(dialog);
      android.widget.EditText field =
          dialog.getWindow().getDecorView().findViewWithTag("input:Episode title");
      assertEquals(episode.title, field.getText().toString());
      assertEquals("Episode title", field.getContentDescription());
      var save = dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE);
      field.setText("   ");
      save.performClick();
      assertTrue(dialog.isShowing());
      assertNotNull(field.getError());
      assertEquals(episode.title, a.store.episode(episode.id).title);
      field.setText("New episode title");
      save.performClick();
      for (int i = 0; i < 100 && dialog.isShowing(); i++) {
        Thread.sleep(10);
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
      }
      assertFalse(dialog.isShowing());
      assertEquals("New episode title", a.store.episode(episode.id).title);
    }
  }

  private static void layout(MainActivity a) {
    a.root.measure(View.MeasureSpec.makeMeasureSpec(240, View.MeasureSpec.EXACTLY),
        View.MeasureSpec.makeMeasureSpec(320, View.MeasureSpec.EXACTLY));
    a.root.layout(0, 0, 240, 320);
  }
}
