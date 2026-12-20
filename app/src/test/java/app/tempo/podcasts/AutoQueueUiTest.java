package app.tempo.podcasts;

import static org.junit.Assert.*;

import android.app.AlertDialog;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.view.View;
import android.widget.ListView;
import java.io.File;
import java.io.FileOutputStream;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowAlertDialog;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30, application = TempoApp.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class AutoQueueUiTest {
  @Test public void settingCanBeReachedAndToggledOnNarrowScreens() throws Exception {
    Shadows.shadowOf(RuntimeEnvironment.getApplication())
        .grantPermissions("app.tempo.podcasts.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION");
    Models.Show show = new Models.Show();
    show.url = "https://example.com/queue-menu";
    show.title = "Science & Stories";
    show.followed = true;
    TempoApp.get().store.saveShow(show);
    File dir = new File("build/ui-previews");
    dir.mkdirs();
    for (int width : new int[] {240, 280, 320}) {
      RuntimeEnvironment.setQualifiers("w" + width + "dp-h432dp-mdpi");
      try (ActivityController<MainActivity> controller =
          Robolectric.buildActivity(MainActivity.class).create()) {
        MainActivity a = controller.get();
        a.showSettings(show);
        AlertDialog dialog = ShadowAlertDialog.getLatestAlertDialog();
        ListView list = dialog.getListView();
        // The bitmap capture has no attached Window for platform scroll-indicator drawing.
        list.setScrollIndicators(0);
        int choice = list.getAdapter().getCount() - 1;
        boolean enabled = a.store.autoQueueEnabled(show.url);
        assertEquals("Autoqueue new episodes · " + (enabled ? "On" : "Off"),
            list.getAdapter().getItem(choice).toString());
        View view = dialog.getWindow().getDecorView();
        view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(354, View.MeasureSpec.EXACTLY));
        view.layout(0, 0, width, 354);
        list.setSelection(choice);
        view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(354, View.MeasureSpec.EXACTLY));
        view.layout(0, 0, width, 354);
        View row = list.getChildAt(choice - list.getFirstVisiblePosition());
        assertNotNull("Autoqueue row is reachable at " + width + " dp", row);
        assertTrue(row.getHeight() > 0 && row.getWidth() <= width);
        Bitmap image = Bitmap.createBitmap(width, 354, Bitmap.Config.ARGB_8888);
        View panel = view.findViewById(android.R.id.content);
        Canvas canvas = new Canvas(image);
        canvas.drawColor(Visuals.BG);
        int[] position = new int[2];
        panel.getLocationInWindow(position);
        canvas.translate(position[0], position[1]);
        panel.draw(canvas);
        try (FileOutputStream out = new FileOutputStream(new File(dir, "autoqueue-" + width + ".png"))) {
          image.compress(Bitmap.CompressFormat.PNG, 100, out);
        }
        image.recycle();
        assertTrue(list.performItemClick(row, choice, list.getAdapter().getItemId(choice)));
        assertEquals(!enabled, a.store.autoQueueEnabled(show.url));
        dialog.dismiss();
      }
    }
  }
}
