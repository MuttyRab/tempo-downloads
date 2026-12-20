package app.tempo.podcasts;

import static org.junit.Assert.*;

import android.net.Uri;
import android.os.Looper;
import androidx.media3.database.StandaloneDatabaseProvider;
import androidx.media3.exoplayer.offline.DefaultDownloadIndex;
import androidx.media3.exoplayer.offline.Download;
import androidx.media3.exoplayer.offline.DownloadRequest;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30, application = TempoApp.class)
@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
public class RetentionUpgradeTest {
  @Test public void upgradeKeepsTheRetentionSettingAndRecognizesOnlyAutomaticCopies() throws Exception {
    TempoApp app = TempoApp.get();
    Models.Feed feed = LocalSearchTest.fixture("Saved before the upgrade", 4);
    app.store.mergeFeed(feed);
    android.os.SystemClock.setCurrentTimeMillis(
        Math.max(System.currentTimeMillis(), TimeUnit.DAYS.toMillis(60)));
    long old = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(40);
    DefaultDownloadIndex index = new DefaultDownloadIndex(new StandaloneDatabaseProvider(app));
    for (int i = 0; i < feed.episodes.size(); i++) {
      Models.Episode e = feed.episodes.get(i);
      app.store.flag(e.id, "played", true);
      byte[] data = (i == 1 ? "Manual\nShow" : "tempo:auto:v1").getBytes(StandardCharsets.UTF_8);
      DownloadRequest request = new DownloadRequest.Builder(e.id, Uri.parse(e.audio)).setData(data).build();
      index.putDownload(new Download(request, Download.STATE_COMPLETED, old, old, 1,
          Download.STOP_REASON_NONE, Download.FAILURE_REASON_NONE));
    }
    app.store.enqueue(feed.episodes.get(2).id, false);
    app.store.flag(feed.episodes.get(3).id, "starred", true);
    app.store.prefs.edit().putInt("auto_retention_days", 7).commit();
    String expired = feed.episodes.get(0).id;
    app.audio.scheduleAutoDownloads();
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
    while (index.getDownload(expired) != null && System.nanoTime() < deadline) {
      Shadows.shadowOf(Looper.getMainLooper()).idle();
      Thread.sleep(10);
    }
    assertNull(index.getDownload(expired));
    for (int i = 1; i < feed.episodes.size(); i++) assertNotNull(index.getDownload(feed.episodes.get(i).id));
    assertTrue(app.store.episodeSummary(expired).played);
  }
}
