package app.tempo.podcasts;

import static app.tempo.podcasts.Models.*;
import static org.junit.Assert.*;

import android.content.Intent;
import android.net.Uri;
import androidx.media3.database.StandaloneDatabaseProvider;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DataSpec;
import androidx.media3.exoplayer.offline.DefaultDownloadIndex;
import androidx.media3.exoplayer.offline.Download;
import androidx.media3.exoplayer.offline.DownloadRequest;
import java.net.InetAddress;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowApplication;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30, application = TempoApp.class)
@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
public class AutoDownloadBudgetTest {
  @Test public void offlineConnectionWaitsWhilePlaybackHasNetworkPriority()
      throws Exception {
    AudioEngine audio = TempoApp.get().audio;
    var network = AudioEngine.class.getDeclaredMethod("network", boolean.class);
    network.setAccessible(true);
    DataSource offline = ((DataSource.Factory) network.invoke(audio, false)).createDataSource();
    DataSource playback = ((DataSource.Factory) network.invoke(audio, true)).createDataSource();
    var worker = Executors.newSingleThreadExecutor();
    CountDownLatch starting = new CountDownLatch(1);
    try (MockWebServer publisher = new MockWebServer()) {
      publisher.enqueue(new MockResponse().setBody("play"));
      publisher.enqueue(new MockResponse().setBody("offline"));
      publisher.start(InetAddress.getByName("127.0.0.1"), 0);
      audio.networkPriority(true);
      var download = worker.submit(() -> {
        starting.countDown();
        try {
          return offline.open(new DataSpec.Builder().setUri(publisher.url("/download").toString()).build());
        } finally {
          offline.close();
        }
      });
      assertTrue(starting.await(5, TimeUnit.SECONDS));
      assertNull("A resumed offline job cannot make a connection during buffering",
          publisher.takeRequest(300, TimeUnit.MILLISECONDS));
      try {
        assertEquals(4, playback.open(
            new DataSpec.Builder().setUri(publisher.url("/play").toString()).build()));
      } finally {
        playback.close();
      }
      assertEquals("/play", publisher.takeRequest(5, TimeUnit.SECONDS).getPath());
      assertFalse(download.isDone());
      audio.networkPriority(false);
      assertEquals(7L, download.get(5, TimeUnit.SECONDS).longValue());
      assertEquals("/download", publisher.takeRequest(5, TimeUnit.SECONDS).getPath());
    } finally {
      audio.networkPriority(false);
      worker.shutdownNow();
    }
  }

  @Test public void budgetReservesQueuedAudioAndYieldsToPlayback() throws Exception {
    TempoApp app = TempoApp.get();
    ShadowApplication shadow = Shadows.shadowOf(app);
    Feed feed = new Feed();
    feed.show.url = "https://example.com/downloads";
    feed.show.title = "Budget test";
    feed.show.followed = true;
    feed.show.autoDownload = true;
    Episode first = add(feed, "first", 96, 3);
    Episode second = add(feed, "second", 64, 2);
    Episode unknown = add(feed, "unknown", 0, 1);
    app.store.mergeFeed(feed);
    app.store.prefs.edit().putBoolean("auto_download", true)
        .putInt("auto_count", 3).putInt("auto_budget_mb", 128).commit();
    try {
      PlaybackPriority.audioNeedsData(true);
      app.audio.scheduleAutoDownloads();
      assertNull(shadow.getNextStartedService());
      PlaybackPriority.audioNeedsData(false);
      app.audio.scheduleAutoDownloads();
      assertEquals(first.id, request(shadow.getNextStartedService()).id);
      assertNull(shadow.getNextStartedService());
      app.audio.scheduleAutoDownloads();
      assertNull("Pending request still counts before the index sees it", shadow.getNextStartedService());

      app.store.prefs.edit().putInt("auto_budget_mb", 256).commit();
      app.audio.scheduleAutoDownloads();
      assertEquals(second.id, request(shadow.getNextStartedService()).id);
      assertNull("Unknown sizes are skipped under a budget", shadow.getNextStartedService());

      app.audio.addDownload(unknown);
      assertEquals("Manual downloads bypass the automatic budget",
          unknown.id, request(shadow.getNextStartedService()).id);
    } finally {
      PlaybackPriority.audioNeedsData(false);
    }
  }

  @Test public void persistedStoppedDownloadReservesRemainingBytes() throws Exception {
    TempoApp app = TempoApp.get();
    ShadowApplication shadow = Shadows.shadowOf(app);
    Feed feed = new Feed();
    feed.show.url = "https://example.com/restored";
    feed.show.followed = true;
    feed.show.autoDownload = true;
    Episode stopped = add(feed, "restored", 96, 2);
    Episode next = add(feed, "next", 64, 1);
    app.store.mergeFeed(feed);
    app.store.prefs.edit().putBoolean("auto_download", true)
        .putInt("auto_budget_mb", 128).commit();

    DefaultDownloadIndex index = new DefaultDownloadIndex(new StandaloneDatabaseProvider(app));
    DownloadRequest request = new DownloadRequest.Builder(stopped.id, Uri.parse(stopped.audio)).build();
    index.putDownload(new Download(request, Download.STATE_STOPPED, 0, 0, -1, 1,
        Download.FAILURE_REASON_NONE));
    app.audio.scheduleAutoDownloads();
    assertNull("A restored stopped download counts even before it resumes", shadow.getNextStartedService());

    app.store.prefs.edit().putInt("auto_budget_mb", 256).commit();
    app.audio.scheduleAutoDownloads();
    assertEquals(next.id, request(shadow.getNextStartedService()).id);
    assertNull(shadow.getNextStartedService());
  }

  private static DownloadRequest request(Intent intent) {
    assertNotNull("Expected a download service request", intent);
    DownloadRequest request = intent.getParcelableExtra("download_request");
    assertNotNull(request);
    return request;
  }

  private static Episode add(Feed feed, String id, long mib, long published) {
    Episode episode = new Episode();
    episode.id = id;
    episode.feed = feed.show.url;
    episode.title = id;
    episode.audio = "https://example.com/" + id + ".mp3";
    episode.bytes = mib * AudioEngine.MIB;
    episode.published = published;
    feed.episodes.add(episode);
    return episode;
  }
}
