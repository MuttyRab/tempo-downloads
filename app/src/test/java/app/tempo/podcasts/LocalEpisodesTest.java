package app.tempo.podcasts;

import static org.junit.Assert.*;
import android.app.Application;
import androidx.test.core.app.ApplicationProvider;
import java.util.Map;
import java.io.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = Application.class)
public class LocalEpisodesTest {
  Application context;
  PodStore store;
  Models.Episode episode;
  @Before public void setup() {
    context = ApplicationProvider.getApplicationContext();
    store = new PodStore(context);
    episode = new Models.Episode();
    episode.id = "local-" + "a".repeat(64);
    episode.feed = LocalEpisodes.FEED;
    episode.title = "My episode";
    episode.show = LocalEpisodes.NAME;
    episode.audio = episode.id;
  }
  @After public void cleanup() { store.close(); }

  @Test public void savesWithoutAddingAnRssSubscriptionAndKeepsProgress() {
    store.saveImportedEpisode(episode);
    assertTrue(store.shows().isEmpty());
    store.progress(episode.id, 3500, 20000, false);
    store.saveImportedEpisode(episode);
    assertEquals(1, store.episodes("all", LocalEpisodes.FEED, null, 20).size());
    assertEquals(3500, store.episode(episode.id).position);
    assertEquals(20000, store.episode(episode.id).duration);
  }

  @Test public void keepsImportsWhenRebuildingDownloadIndexOrDeletingHistory() {
    store.saveImportedEpisode(episode);
    store.replaceOfflineStatus(Map.of());
    store.beginListeningHistoryReset();
    store.deleteListeningHistory();
    assertNotNull(store.episode(episode.id));
    assertNotNull(store.show(LocalEpisodes.FEED));
  }

  @Test public void backupDoesNotExportDanglingLocalReferences() throws Exception {
    store.saveImportedEpisode(episode);
    store.enqueue(episode.id, false);
    store.bookmark(episode.id, 600, "local bookmark");
    store.progress(episode.id, 5000, 10000, false);
    String backup = store.backup().toString();
    assertFalse(backup.contains(episode.id));
    assertFalse(backup.contains(LocalEpisodes.FEED));
    store.restore(store.backup());
    assertNotNull(store.episode(episode.id));
  }

  @Test public void removingImportedEpisodeClearsQueueAndBookmarks() {
    store.saveImportedEpisode(episode);
    store.enqueue(episode.id, false);
    store.bookmark(episode.id, 1000, "local");
    store.removeImportedEpisode(episode);
    assertNull(store.episode(episode.id));
    assertFalse(store.isQueued(episode.id));
    assertEquals(0, store.bookmarks(episode.id).length());
  }

  @Test public void namesKeepHebrewAndContentIdsCannotEscapePrivateDirectory() {
    assertEquals("שיעור ארוך", LocalEpisodes.title(" שיעור ארוך.M4A "));
    assertEquals("Audio episode", LocalEpisodes.title(""));
    assertEquals(episode.id, LocalEpisodes.file(context, episode).getName());
    episode.id = "local-../../shared";
    assertThrows(IllegalArgumentException.class, () -> LocalEpisodes.file(context, episode));
  }

  @Test public void renamePreservesTheFileQueueBookmarkAndResumePoint() throws Exception {
    store.saveImportedEpisode(episode);
    store.enqueue(episode.id, false);
    store.bookmark(episode.id, 2400, "Keep this");
    store.progress(episode.id, 6400, 20000, false);
    File file = LocalEpisodes.file(context, episode);
    assertTrue(file.getParentFile().mkdirs());
    try (FileOutputStream output = new FileOutputStream(file)) { output.write(42); }
    assertTrue(store.renameImportedEpisode(episode, "  שיעור 1.mp3  "));
    try (PodStore reopened = new PodStore(context);
        InputStream input = new FileInputStream(LocalEpisodes.file(context, reopened.episode(episode.id)))) {
      Models.Episode saved = reopened.episode(episode.id);
      assertEquals("שיעור 1.mp3", saved.title);
      assertEquals(episode.id, saved.audio);
      assertEquals(6400, saved.position);
      assertEquals(20000, saved.duration);
      assertTrue(reopened.isQueued(episode.id));
      assertEquals(1, reopened.bookmarks(episode.id).length());
      assertEquals(42, input.read());
    }
  }

  @Test public void renameRejectsBlankOverlongNonlocalAndRemovedEntries() {
    store.saveImportedEpisode(episode);
    assertThrows(IllegalArgumentException.class, () -> store.renameImportedEpisode(episode, "  "));
    assertThrows(IllegalArgumentException.class, () -> store.renameImportedEpisode(episode, "😀".repeat(241)));
    assertEquals("My episode", store.episode(episode.id).title);
    Models.Episode remote = new Models.Episode();
    remote.id = episode.id;
    remote.feed = "https://example.com/rss";
    assertFalse(store.renameImportedEpisode(remote, "Not mine"));
    store.removeImportedEpisode(episode);
    assertFalse(store.renameImportedEpisode(episode, "Removed"));
    assertNull(store.episode(episode.id));
  }

  @Test public void refusesEmptyFileWithoutLeavingPartialCopy() {
    assertThrows(IOException.class,
        () -> LocalEpisodes.copy(context, store, "empty.mp3", new ByteArrayInputStream(new byte[0])));
    assertTrue(store.episodes("all", LocalEpisodes.FEED, null, 20).isEmpty());
    assertEquals(0, new File(context.getFilesDir(), "imported-audio").list().length);
  }
}
