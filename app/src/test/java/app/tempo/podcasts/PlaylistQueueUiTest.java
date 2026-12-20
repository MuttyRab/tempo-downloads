package app.tempo.podcasts;

import static org.junit.Assert.*;

import android.app.Dialog;
import android.view.MotionEvent;
import android.view.View;
import java.io.File;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.*;
import org.robolectric.shadows.ShadowDialog;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30, application = TempoApp.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class PlaylistQueueUiTest {
  @Test public void queueFromPlaylistRowsOnNarrowPhones() throws Exception {
    TempoApp app = TempoApp.get();
    Shadows.shadowOf(app).grantPermissions("app.tempo.podcasts.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION");
    app.store.prefs.edit().putBoolean("preload", false).putBoolean("live_updates", false).commit();
    Models.Feed feed = LocalSearchTest.fixture("Episode for the road", 3);
    feed.show.url = "http://127.0.0.1:9/playlist-queue.xml";
    for (Models.Episode episode : feed.episodes) {
      episode.feed = feed.show.url;
      episode.audio = "http://127.0.0.1:9/" + episode.id + ".mp3";
    }
    app.store.mergeFeed(feed);
    Models.Playlist playlist = app.store.playlists.create("On the way home", false);
    for (Models.Episode item : feed.episodes) app.store.playlists.add(playlist.id, item.id);
    File dir = new File("build/ui-previews");
    dir.mkdirs();
    for (int width : new int[] {240, 280, 320}) {
      RuntimeEnvironment.setQualifiers("w" + width + "dp-h432dp-mdpi");
      try (ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class).create()) {
        MainActivity a = c.get();
        a.go("playlists");
        assertEquals(4, a.list.getAdapter().getCount());
        PlaylistScreen.open(a, playlist.id);
        NewScreensTest.render(a, width, 354, new File(dir, "playlist-queue-" + width + ".png"));
        for (Models.Episode episode : feed.episodes) a.store.removeQueue(episode.id);
        clickQueue(a, feed.episodes.get(0).id, 1);
        clickQueue(a, feed.episodes.get(1).id, 0);
        List<Models.Episode> queue = app.store.episodes("queue", null, null, 5);
        assertEquals(List.of(feed.episodes.get(1).id, feed.episodes.get(0).id),
            List.of(queue.get(0).id, queue.get(1).id));
        assertEquals(2, queue.size());
        assertEquals("playlist", a.page);
        assertNull(PlaybackService.active);
        clickQueue(a, feed.episodes.get(0).id, 0);
        assertEquals(List.of(feed.episodes.get(0).id, feed.episodes.get(1).id), queueIds(a));
        clickQueue(a, feed.episodes.get(0).id, 1);
        assertEquals(List.of(feed.episodes.get(1).id, feed.episodes.get(0).id), queueIds(a));
        String swipeId = feed.episodes.get(0).id;
        app.store.removeQueue(swipeId);
        MainActivity.EpisodeRow row = a.root.findViewWithTag("episode:" + swipeId);
        assertNotNull(row);
        swipeRight(row, a.d(90));
        assertEquals(View.VISIBLE, row.queueActions.getVisibility());
        assertTrue(row.queueLast.performClick());
        assertTrue(app.store.isQueued(swipeId));
        swipeRight(row, a.d(90));
        assertEquals("Remove from queue", row.queueFirst.getContentDescription());
        assertEquals(View.GONE, row.queueLast.getVisibility());
        app.store.removeQueue(swipeId);
        assertTrue(row.queueFirst.performClick());
        assertFalse("A stale Remove action must not put the episode back", app.store.isQueued(swipeId));
        swipeRight(row, a.d(90));
        assertEquals("Add to front of queue", row.queueFirst.getContentDescription());
        app.store.enqueue(swipeId, false);
        assertTrue(row.queueFirst.performClick());
        assertEquals(List.of(swipeId, feed.episodes.get(1).id), queueIds(a));
        swipeRight(row, a.d(90));
        assertEquals("Remove from queue", row.queueFirst.getContentDescription());
        assertTrue(row.queueFirst.performClick());
        assertFalse(app.store.isQueued(swipeId));
        NewScreensTest.render(a, width, 354, new File(dir, "playlist-queue-" + width + ".png"));
        assertEquals(List.of(feed.episodes.get(1).id), queueIds(a));
        String remainingId = feed.episodes.get(1).id;
        clickQueue(a, remainingId, 2);
        assertTrue(queueIds(a).isEmpty());
        UndoBar.undoCurrent();
        assertEquals(List.of(remainingId), queueIds(a));
        NewScreensTest.render(a, width, 354, new File(dir, "playlist-queue-" + width + ".png"));
        clickQueue(a, remainingId, 2, () -> app.store.removeQueue(remainingId));
        assertTrue(queueIds(a).isEmpty());
        a.go("queue");
        a.back();
        assertEquals("playlist", a.page);
        assertEquals(playlist.id, a.playlistId);
      }
    }
  }

  private List<String> queueIds(MainActivity a) {
    return a.store.episodes("queue", null, null, 5).stream().map(episode -> episode.id).toList();
  }

  private void swipeRight(View row, int distance) {
    long time = android.os.SystemClock.uptimeMillis();
    float y = row.getHeight() / 2f;
    for (int action : new int[] {MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP}) {
      MotionEvent event = MotionEvent.obtain(time, time,
          action, action == MotionEvent.ACTION_DOWN ? 4 : 4 + distance, y, 0);
      row.dispatchTouchEvent(event);
      event.recycle();
    }
  }

  private void clickQueue(MainActivity a, String id, int choice) {
    clickQueue(a, id, choice, () -> {});
  }

  private void clickQueue(MainActivity a, String id, int choice, Runnable beforeChoice) {
    View row = a.root.findViewWithTag("episode:" + id);
    assertNotNull(row);
    View button = row.findViewWithTag("action:Up Next options");
    assertNotNull(button);
    assertTrue(button.getWidth() >= a.d(48));
    assertTrue(button.performClick());
    Dialog dialog = ShadowDialog.getLatestDialog();
    View decor = dialog.getWindow().getDecorView();
    android.widget.TextView next = decor.findViewWithTag("sheet:action:0");
    android.widget.TextView last = decor.findViewWithTag("sheet:action:1");
    android.widget.TextView remove = decor.findViewWithTag("sheet:action:2");
    assertEquals("Play next", next.getText());
    assertEquals("Play last", last.getText());
    assertEquals(android.view.Gravity.BOTTOM, dialog.getWindow().getAttributes().gravity);
    if (a.store.isQueued(id)) assertEquals("Remove from queue", remove.getText());
    else assertNull(remove);
    View selected = switch (choice) {
      case 0 -> next;
      case 1 -> last;
      case 2 -> remove;
      default -> throw new IllegalArgumentException("Unknown queue action");
    };
    assertNotNull(selected);
    beforeChoice.run();
    assertTrue(selected.performClick());
  }
}
