package app.tempo.podcasts;

import static org.junit.Assert.*;

import android.app.Activity;
import android.app.Application;
import android.app.Instrumentation;
import android.content.Intent;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.view.View;
import android.view.ViewTreeObserver;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.*;
import org.junit.runner.RunWith;

/**
 * Launches the real activity while the offline index restore and a progress save contend for the
 * library database. Before the lock-order repair Android's splash stayed until a force stop.
 * Run on a cleared, disposable emulator.
 */
@RunWith(AndroidJUnit4.class)
public class StartupDeadlockDeviceTest {
  // Software emulation can take tens of seconds for a healthy first frame.
  private static final int FIRST_FRAME_SECONDS = 90;

  @Test
  public void firstFrameSurvivesOfflineIndexRestoreRace() throws Exception {
    Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
    TempoApp app = (TempoApp) instrumentation.getTargetContext().getApplicationContext();
    PodStore store = app.store;
    store.prefs.edit().putBoolean("live_updates", false).putBoolean("preload", false).commit();
    Map<String, Boolean> offline = seed(store);

    CountDownLatch insideTransaction = new CountDownLatch(1), resume = new CountDownLatch(1);
    start("offline-restore",
        () -> store.replaceOfflineStatus(pausing(offline, insideTransaction, resume)));
    assertTrue(insideTransaction.await(30, TimeUnit.SECONDS));
    Thread writer = start("progress-save", () -> store.progress("ep-0-0", 12_345, 60_000, false));
    awaitContention(writer);
    resume.countDown();

    CountDownLatch drawn = new CountDownLatch(1);
    app.registerActivityLifecycleCallbacks(new FirstDraw(drawn));
    long started = System.nanoTime();
    app.startActivity(new Intent(app, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    boolean visible = drawn.await(FIRST_FRAME_SECONDS, TimeUnit.SECONDS);
    long elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
    if (visible) Thread.sleep(3000);
    Bitmap screen = instrumentation.getUiAutomation().takeScreenshot();
    if (screen != null)
      try (OutputStream out = new FileOutputStream(
          new File(app.getExternalFilesDir(null), "startup.png"))) {
        screen.compress(Bitmap.CompressFormat.PNG, 100, out);
      }
    android.util.Log.i("TempoStartup", "first_frame=" + visible + " ms=" + elapsed);
    assertTrue("Splash never gave way to the library", visible);
    assertEquals(12_345, store.episode("ep-0-0").position);
    assertEquals("ep-0-0", store.prefs.getString("current", ""));
    assertEquals(3, store.episodes("queue", null, null, 10).size());
  }

  /** Followed shows, a saved current episode, a retained queue and offline rows. */
  static Map<String, Boolean> seed(PodStore store) {
    Map<String, Boolean> offline = new LinkedHashMap<>();
    for (int show = 0; show < 12; show++) {
      Models.Feed feed = new Models.Feed();
      feed.show.url = "http://127.0.0.1:9/" + show;
      feed.show.title = "Show " + show;
      feed.show.followed = true;
      for (int n = 0; n < 25; n++) {
        Models.Episode e = new Models.Episode();
        e.id = "ep-" + show + "-" + n;
        e.feed = feed.show.url;
        e.show = feed.show.title;
        e.title = "Episode " + n;
        e.audio = "http://127.0.0.1:9/" + e.id + ".mp3";
        e.published = 1_700_000_000_000L + n;
        feed.episodes.add(e);
        if (n < 3) offline.put(e.id, true);
      }
      store.mergeFeed(feed);
    }
    for (int n = 1; n < 4; n++) store.enqueue("ep-" + n + "-0", false);
    store.prefs.edit().putString("current", "ep-0-0").commit();
    return offline;
  }

  private static Thread start(String name, Runnable task) {
    Thread thread = new Thread(task, name);
    thread.setDaemon(true);
    thread.start();
    return thread;
  }

  private static void awaitContention(Thread thread) throws Exception {
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
    while (System.nanoTime() < deadline) {
      if (thread.getState() == Thread.State.BLOCKED) return;
      for (StackTraceElement frame : thread.getStackTrace())
        if (frame.getMethodName().equals("waitForConnection")) return;
      Thread.sleep(5);
    }
    fail("The progress save never contended for the database");
  }

  private static Map<String, Boolean> pausing(
      Map<String, Boolean> rows, CountDownLatch entered, CountDownLatch resume) {
    return new AbstractMap<String, Boolean>() {
      @Override
      public Set<Entry<String, Boolean>> entrySet() {
        entered.countDown();
        try {
          resume.await();
        } catch (InterruptedException error) {
          throw new AssertionError(error);
        }
        return rows.entrySet();
      }
    };
  }

  private static final class FirstDraw implements Application.ActivityLifecycleCallbacks {
    private final CountDownLatch drawn;

    FirstDraw(CountDownLatch drawn) {
      this.drawn = drawn;
    }

    @Override
    public void onActivityResumed(Activity activity) {
      View decor = activity.getWindow().getDecorView();
      decor.getViewTreeObserver().addOnDrawListener(new ViewTreeObserver.OnDrawListener() {
        @Override
        public void onDraw() {
          drawn.countDown();
        }
      });
    }

    @Override public void onActivityCreated(Activity activity, Bundle state) {}
    @Override public void onActivityStarted(Activity activity) {}
    @Override public void onActivityPaused(Activity activity) {}
    @Override public void onActivityStopped(Activity activity) {}
    @Override public void onActivitySaveInstanceState(Activity activity, Bundle out) {}
    @Override public void onActivityDestroyed(Activity activity) {}
  }
}
