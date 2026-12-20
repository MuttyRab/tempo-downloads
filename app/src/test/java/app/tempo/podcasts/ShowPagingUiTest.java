package app.tempo.podcasts;

import static org.junit.Assert.*;

import android.os.Bundle;
import android.view.View;
import android.widget.HeaderViewListAdapter;
import java.io.File;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import org.robolectric.android.controller.ActivityController;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30, application = TempoApp.class, qualifiers = "w240dp-h432dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
public class ShowPagingUiTest {
  @Test public void narrowControlsAndPageSurviveActivityRecreation() throws Exception {
    Shadows.shadowOf(RuntimeEnvironment.getApplication())
        .grantPermissions("app.tempo.podcasts.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION");
    TempoApp.get().store.prefs.edit().putBoolean("preload", false)
        .putBoolean("live_updates", false).apply();
    TempoApp.get().store.mergeFeed(ShowPagingTest.archive(121));
    File dir = new File("build/ui-previews");
    dir.mkdirs();
    Bundle saved = new Bundle();
    try (ActivityController<MainActivity> controller =
        Robolectric.buildActivity(MainActivity.class).create()) {
      MainActivity a = controller.get();
      a.page = "show";
      a.feed = ShowPagingTest.FEED;
      a.render();
      for (int width : new int[] {240, 280, 320}) {
        RuntimeEnvironment.setQualifiers("w" + width + "dp-h432dp-mdpi");
        a.render();
        NewScreensTest.render(a, width, 360, new File(dir, "archive-" + width + ".png"));
        NewScreensTest.tabs(a, width);
      }
      assertEquals("archive-00120", rows(a).getItem(0).id);
      assertEquals(60, rows(a).getCount());
      a.list.setSelectionFromTop(a.list.getCount() - 2, 0);
      NewScreensTest.render(a, 320, 360, new File(dir, "archive-next-320.png"));
      View next = a.list.findViewWithTag("show:next");
      assertNotNull(next);
      assertTrue("Measured next page button: " + next.getHeight(), next.getHeight() >= 48);
      assertTrue(next.performClick());
      UiAwait.reads(a);
      assertEquals("archive-00060", rows(a).getItem(0).id);
      a.onSaveInstanceState(saved);
    }
    RuntimeEnvironment.setQualifiers("w240dp-h432dp-mdpi");
    try (ActivityController<MainActivity> controller =
        Robolectric.buildActivity(MainActivity.class).create(saved)) {
      MainActivity a = controller.get();
      NewScreensTest.render(a, 240, 360, new File(dir, "archive-previous-240.png"));
      assertEquals("archive-00060", rows(a).getItem(0).id);
      View previous = a.list.findViewWithTag("show:previous");
      assertNotNull(previous);
      assertTrue(previous.performClick());
      UiAwait.reads(a);
      assertEquals("archive-00120", rows(a).getItem(0).id);
    }
  }

  private MainActivity.EpisodeAdapter rows(MainActivity a) {
    return (MainActivity.EpisodeAdapter)
        ((HeaderViewListAdapter) a.list.getAdapter()).getWrappedAdapter();
  }
}
