package app.tempo.podcasts;

import static app.tempo.podcasts.Models.*;

import android.content.Context;
import android.net.*;
import android.os.*;
import androidx.media3.common.*;
import androidx.media3.database.StandaloneDatabaseProvider;
import androidx.media3.datasource.*;
import androidx.media3.datasource.cache.*;
import androidx.media3.datasource.okhttp.OkHttpDataSource;
import androidx.media3.exoplayer.offline.*;
import androidx.media3.exoplayer.scheduler.Requirements;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
public final class AudioEngine {
  public static final long MIB = 1024L * 1024L;
  static final String RETENTION_DAYS = "auto_retention_days";
  // This marker matches the one written by Tempo 1.3.4.
  private static final byte[] AUTOMATIC_REQUEST = "tempo:auto:v1".getBytes(StandardCharsets.UTF_8);
  private static final int MAX_EXPIRED_PER_REFRESH = 4;
  private final Context context;
  private final PodStore store;
  private final Handler main = new Handler(Looper.getMainLooper());
  private SimpleCache streamCache, offlineCache;
  private volatile DownloadManager manager;
  private StandaloneDatabaseProvider database;
  private final ExecutorService downloads = Executors.newFixedThreadPool(2),
      warm = Executors.newSingleThreadExecutor();
  private final Object autoDownloadLock = new Object();
  private final Object downloadRequests = new Object();
  private final Set<String> pendingManual = ConcurrentHashMap.newKeySet();
  private final AtomicBoolean cleanupPending = new AtomicBoolean();
  // DownloadService queues asynchronously. Reserve newly dispatched items until they reach the index.
  private final Map<String, Long> autoDownloadReservations = new ConcurrentHashMap<>();
  private final Map<String, Download> visibleDownloads = new ConcurrentHashMap<>();
  private final Set<String> preparedHeads = ConcurrentHashMap.newKeySet();
  private final java.util.concurrent.atomic.AtomicBoolean libraryWarmQueued =
      new java.util.concurrent.atomic.AtomicBoolean();
  private final okhttp3.OkHttpClient warmHttp =
      Repository.HTTP
          .newBuilder()
          .dispatcher(new okhttp3.Dispatcher())
          .readTimeout(12, TimeUnit.SECONDS)
          .build();
  private volatile CacheWriter writer;

  /** UI bindings only consult memory. Cache/index initialization never happens during a scroll. */
  public Download peekDownload(String id) {
    return visibleDownloads.get(id);
  }

  public boolean headPrepared(Episode episode) {
    return preparedHeads.contains(cacheKey(episode));
  }

  public void loadDownloadMetadata() {
    warm.execute(
        () -> {
          android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
          downloads();
        });
  }

  private volatile boolean playbackNeedsNetwork = false;
  private volatile long warmGeneration = 0;
  private static final long QUICK_START_BYTES = 384 * 1024;

  public AudioEngine(Context c, PodStore s) {
    context = c.getApplicationContext();
    store = s;
  }

  private synchronized void ensure() {
    if (streamCache != null) return;
    database = new StandaloneDatabaseProvider(context);
    long mb = store.prefs.getInt("cache_mb", 512);
    streamCache =
        new SimpleCache(
            new File(context.getCacheDir(), "audio"),
            new LeastRecentlyUsedCacheEvictor(mb * MIB),
            database);
    repairLegacyStreamCache();
    offlineCache =
        new SimpleCache(
            new File(context.getFilesDir(), "offline"), new NoOpCacheEvictor(), database);
  }

  public static boolean adaptive(Episode e) {
    String u = e.audio.toLowerCase(java.util.Locale.ROOT).split("\\?", 2)[0];
    return u.endsWith(".m3u8") || e.mime.contains("mpegurl");
  }

  public static String cacheKey(Episode e) {
    return e.id + "_" + key(e.audio).substring(0, 16);
  }

  private void repairLegacyStreamCache() {
    final String repaired = "stream_seek_repair_v1";
    if (!store.prefs.getBoolean("stream_lengths_v2", false)
        || store.prefs.getBoolean(repaired, false)) return;
    // 1.5.25 removed size metadata but left audio prefixes. An MP3 without its
    // own seek table can then get marked unseekable before network data is read.
    // Re-fetch only the affected temporary entries, never installed downloads.
    try {
      discardLengthlessTemporarySpans(streamCache);
      store.prefs.edit().putBoolean(repaired, true).apply();
    } catch (Cache.CacheException ignored) {
      // Reattempt on next process start rather than prevent all playback on an index error.
    }
  }

  static void discardLengthlessTemporarySpans(Cache cache) throws Cache.CacheException {
    for (String key : cache.getKeys()) {
      if (ContentMetadata.getContentLength(cache.getContentMetadata(key)) == C.LENGTH_UNSET)
        cache.removeResource(key);
    }
  }

  private static DataSource.Factory continueRanges(OkHttpDataSource.Factory factory) {
    return () -> new ContinuingHttpDataSource(factory.createDataSource());
  }

  final StreamWatch watch = new StreamWatch();

  private DataSource.Factory network(boolean activePlayback) {
    okhttp3.OkHttpClient.Builder client = Repository.HTTP.newBuilder()
        .readTimeout(12, TimeUnit.SECONDS)
        .callTimeout(0, TimeUnit.MILLISECONDS);
    if (!activePlayback) {
      // Media3 can resume the manager when its service starts, even during buffering.
      client.addInterceptor(chain -> {
        PlaybackPriority.awaitAudio();
        return chain.proceed(chain.request());
      });
    }
    if (activePlayback) client.eventListener(watch);
    OkHttpDataSource.Factory http = new OkHttpDataSource.Factory(client.build())
        .setUserAgent("Tempo/1.0");
    if (activePlayback) http.setTransferListener(watch);
    return () -> new ContinuingHttpDataSource(http.createDataSource(), activePlayback);
  }

  public synchronized CacheDataSource.Factory streaming() {
    ensure();
    CacheDataSource.Factory stream =
        new CacheDataSource.Factory()
            .setCache(streamCache)
            .setUpstreamDataSourceFactory(network(true))
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR);
    return new CacheDataSource.Factory()
        .setCache(offlineCache)
        .setCacheWriteDataSinkFactory(null)
        .setUpstreamDataSourceFactory(stream)
        .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR);
  }

  public synchronized DownloadManager downloads() {
    ensure();
    if (manager == null) {
      manager =
          new DownloadManager(
              context,
              database,
              offlineCache,
              new CacheDataSource.Factory()
                  .setCache(streamCache)
                  .setCacheWriteDataSinkFactory(null)
                  .setUpstreamDataSourceFactory(network(false))
                  .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR),
              downloads);
      manager.addListener(
          new DownloadManager.Listener() {
            @Override
            public void onDownloadChanged(
                DownloadManager downloads, Download download, Exception error) {
              visibleDownloads.put(download.request.id, download);
              if (!automaticDownload(download.request)) pendingManual.remove(download.request.id);
              store.offlineStatus(download.request.id, download.state == Download.STATE_COMPLETED);
              if (download.state == Download.STATE_COMPLETED) libraryChanged();
            }

            @Override
            public void onDownloadRemoved(DownloadManager downloads, Download download) {
              visibleDownloads.remove(download.request.id);
              pendingManual.remove(download.request.id);
              autoDownloadReservations.remove(download.request.id);
              store.offlineStatus(download.request.id, false);
              libraryChanged();
            }

            @Override
            public void onInitialized(DownloadManager downloads) {
              TempoApp.get()
                  .repository
                  .io
                  .execute(
                      () -> {
                        Map<String, Boolean> statuses = new HashMap<>();
                        try (DownloadCursor cursor = downloads.getDownloadIndex().getDownloads()) {
                          while (cursor.moveToNext()) {
                            Download item = cursor.getDownload();
                            visibleDownloads.put(item.request.id, item);
                            statuses.put(item.request.id, item.state == Download.STATE_COMPLETED);
                          }
                        } catch (IOException ignored) {
                        }
                        store.replaceOfflineStatus(statuses);
                      });
            }
          });
      manager.setMaxParallelDownloads(1);
      manager.setMinRetryCount(6);
      applyRequirements();
      if (!playbackNeedsNetwork) manager.resumeDownloads();
    }
    return manager;
  }

  private void libraryChanged() {
    context.sendBroadcast(
        new android.content.Intent("app.tempo.podcasts.UPDATE")
            .setPackage(context.getPackageName())
            .putExtra("library", true));
  }

  public synchronized void applyRequirements() {
    if (manager != null)
      manager.setRequirements(
          new Requirements(
              Requirements.NETWORK
                  | (store.prefs.getBoolean("wifi_downloads", true)
                      ? Requirements.NETWORK_UNMETERED
                      : 0)));
  }

  public synchronized Download download(String id) {
    try {
      return downloads().getDownloadIndex().getDownload(id);
    } catch (IOException e) {
      return null;
    }
  }

  public List<Episode> downloaded() {
    ArrayList<Episode> es = new ArrayList<>();
    try (DownloadCursor c = downloads().getDownloadIndex().getDownloads()) {
      while (c.moveToNext()) {
        Episode e = store.episodeSummary(c.getDownload().request.id);
        if (e != null) es.add(e);
      }
    } catch (IOException ignored) {
    }
    return es;
  }

  public boolean complete(Episode e) {
    if (LocalEpisodes.isLocal(e)) return LocalEpisodes.file(context, e).isFile();
    Download d = download(e.id);
    return d != null && d.state == Download.STATE_COMPLETED;
  }

  // Require both a completed download and coverage through the last byte.
  // A cached prefix (even a long one) is not an offline episode.
  synchronized boolean readyOffline(Episode e, Download d) {
    if (d == null || d.state != Download.STATE_COMPLETED || adaptive(e)
        || !e.id.equals(d.request.id) || !cacheKey(e).equals(d.request.customCacheKey)
        || offlineCache == null) return false;
    String key = d.request.customCacheKey;
    long known = ContentMetadata.getContentLength(offlineCache.getContentMetadata(key));
    long length = d.contentLength > 0 ? d.contentLength : known;
    return length > 0 && (known <= 0 || known == length)
        && d.getBytesDownloaded() >= length && offlineCache.isCached(key, 0, length);
  }

  synchronized DataSource.Factory localReader() {
    ensure();
    return new CacheDataSource.Factory().setCache(offlineCache)
        .setCacheWriteDataSinkFactory(null).setUpstreamDataSourceFactory(null);
  }

  boolean preparing(String id) { return pendingManual.contains(id); }

  public MediaItem item(Episode e) {
    return item(e, download(e.id));
  }

  MediaItem item(Episode e, Download d) {
    MediaItem.Builder b =
        (d != null && d.state == Download.STATE_COMPLETED
            ? d.request.toMediaItem().buildUpon()
            : new MediaItem.Builder()
                .setUri(e.audio)
                .setMimeType(e.mime.isEmpty() ? null : e.mime)
                .setCustomCacheKey(adaptive(e) ? null : cacheKey(e)));
    return b.setMediaId(e.id)
        .setMediaMetadata(
            new MediaMetadata.Builder()
                .setTitle(e.title)
                .setArtist(e.show)
                .setAlbumTitle(e.show)
                .setArtworkUri(e.image.isEmpty() ? null : Uri.parse(e.image))
                .setIsPlayable(true)
                .setMediaType(MediaMetadata.MEDIA_TYPE_PODCAST_EPISODE)
                .build())
        .build();
  }

  boolean hasAutomaticDownloadWork() {
    return store.prefs.getBoolean("auto_download", false)
        || store.prefs.getInt(RETENTION_DAYS, 0) > 0;
  }

  /** Called by both refresh paths on a worker thread. The configured budget is an estimate. */
  void scheduleAutoDownloads() throws IOException {
    if (!hasAutomaticDownloadWork() || PlaybackPriority.isBlocked()) return;
    synchronized (autoDownloadLock) {
      if (PlaybackPriority.isBlocked()) return;
      boolean schedule = store.prefs.getBoolean("auto_download", false);
      int days = store.prefs.getInt(RETENTION_DAYS, 0);
      long now = System.currentTimeMillis();
      boolean eligibleForCleanup = days > 0 && !cleanupPending.get()
          && !PlaybackService.canRecover(store.prefs, now);
      if (!schedule && !eligibleForCleanup) return;
      long cutoff = now - TimeUnit.DAYS.toMillis(days);
      String current = store.prefs.getString("current", "");
      List<String> expired = new ArrayList<>();
      long budget = Math.max(0, store.prefs.getInt("auto_budget_mb", 0)) * MIB;
      long remaining = budget == 0 ? Long.MAX_VALUE : budget;
      DownloadManager manager = downloads();
      Set<String> indexed = new HashSet<>();
      try (DownloadCursor cursor = manager.getDownloadIndex().getDownloads()) {
        while (cursor.moveToNext()) {
          if (PlaybackPriority.isBlocked()) return;
          Download download = cursor.getDownload();
          String id = download.request.id;
          if (eligibleForCleanup && expired.size() < MAX_EXPIRED_PER_REFRESH
              && !id.equals(current) && !pendingManual.contains(id) && expired(download, cutoff)
              && store.playedDownloadCanExpire(id, cutoff)) expired.add(id);
          if (!schedule && expired.size() == MAX_EXPIRED_PER_REFRESH) break;
          if (!schedule) continue;
          indexed.add(id);
          autoDownloadReservations.remove(download.request.id);
          if (budget == 0 || download.state == Download.STATE_COMPLETED
              || download.state == Download.STATE_FAILED || download.state == Download.STATE_REMOVING) {
            continue;
          }
          long length = download.contentLength;
          if (length <= 0) {
            Episode episode = store.episodeSummary(download.request.id);
            length = episode == null || adaptive(episode) ? 0 : episode.bytes;
          }
          if (length <= 0) remaining = 0;
          else remaining = subtractBudget(remaining, length - Math.min(length, download.getBytesDownloaded()));
        }
      }
      if (!expired.isEmpty() && cleanupPending.compareAndSet(false, true))
        main.post(() -> removeExpired(manager, expired, days));
      if (!schedule) return;
      if (budget > 0) {
        remaining = subtractBudget(remaining, offlineBytes());
        for (long bytes : autoDownloadReservations.values()) {
          remaining = bytes <= 0 ? 0 : subtractBudget(remaining, bytes);
        }
      }

      for (Show show : store.shows()) {
        if (PlaybackPriority.isBlocked() || remaining == 0) return;
        if (!show.autoDownload) continue;
        for (Episode episode : store.episodes(
            "inbox", show.url, null, store.prefs.getInt("auto_count", 2))) {
          if (PlaybackPriority.isBlocked() || remaining == 0) return;
          if (indexed.contains(episode.id) || autoDownloadReservations.containsKey(episode.id)) continue;
          long bytes = adaptive(episode) ? 0 : Math.max(0, episode.bytes);
          if (budget > 0 && (bytes == 0 || bytes > remaining)) continue;
          autoDownloadReservations.put(episode.id, bytes);
          try {
            if (!sendDownload(episode, true)) {
              autoDownloadReservations.remove(episode.id);
              continue;
            }
          } catch (RuntimeException error) {
            autoDownloadReservations.remove(episode.id);
            throw error;
          }
          if (budget > 0) remaining = subtractBudget(remaining, bytes);
        }
      }
    }
  }

  private static long subtractBudget(long available, long bytes) {
    return available - Math.min(available, Math.max(0, bytes));
  }

  static boolean automaticDownload(DownloadRequest request) {
    return Arrays.equals(AUTOMATIC_REQUEST, request.data);
  }

  private static boolean expired(Download download, long cutoff) {
    return download != null && download.state == Download.STATE_COMPLETED
        && automaticDownload(download.request) && download.updateTimeMs > 0
        && download.updateTimeMs <= cutoff;
  }

  private void removeExpired(DownloadManager manager, List<String> ids, int days) {
    try {
      long now = System.currentTimeMillis();
      PlaybackService playback = PlaybackService.active;
      if (PlaybackPriority.isBlocked() || store.prefs.getInt(RETENTION_DAYS, 0) != days
          || PlaybackService.canRecover(store.prefs, now)
          || playback != null && playback.wantsPlayback()) return;
      String saved = store.prefs.getString("current", "");
      String current = playback == null ? saved : playback.currentId();
      long cutoff = now - TimeUnit.DAYS.toMillis(days);
      for (String id : ids) {
        if (id.equals(current) || id.equals(saved) || pendingManual.contains(id)) continue;
        if (expired(manager.getDownloadIndex().getDownload(id), cutoff)
            && store.playedDownloadCanExpire(id, cutoff)) manager.removeDownload(id);
      }
    } catch (IOException ignored) {
      // A later refresh can retry if the offline index is temporarily unavailable.
    } finally {
      cleanupPending.set(false);
    }
  }

  public void addDownload(Episode e) {
    cancelWarm();
    sendDownload(e, false);
  }

  private boolean sendDownload(Episode e, boolean automatic) {
    if (LocalEpisodes.isLocal(e)) return false;
    ensure();
    long free = context.getFilesDir().getUsableSpace();
    if (free < Math.max(100 * MIB, e.bytes + 50 * MIB))
      throw new IllegalStateException("Free some storage before downloading this episode");
    DownloadRequest request =
        new DownloadRequest.Builder(e.id, Uri.parse(e.audio))
            .setMimeType(e.mime.isEmpty() ? null : e.mime)
            .setCustomCacheKey(adaptive(e) ? null : cacheKey(e))
            .setData(automatic ? AUTOMATIC_REQUEST
                : (e.title + "\n" + e.show).getBytes(StandardCharsets.UTF_8))
            .build();
    synchronized (downloadRequests) {
      if (automatic && (!store.prefs.getBoolean("auto_download", false)
          || PlaybackPriority.isBlocked() || peekDownload(e.id) != null
          || pendingManual.contains(e.id))) return false;
      boolean pending = !automatic && pendingManual.add(e.id);
      try {
        DownloadService.sendAddDownload(context, OfflineService.class, request, false);
      } catch (RuntimeException error) {
        if (pending) pendingManual.remove(e.id);
        throw error;
      }
      return true;
    }
  }

  public void removeDownload(Episode e) {
    DownloadService.sendRemoveDownload(context, OfflineService.class, e.id, false);
  }

  public synchronized long streamBytes() {
    ensure();
    return streamCache.getCacheSpace();
  }

  public synchronized long offlineBytes() {
    ensure();
    return offlineCache.getCacheSpace();
  }

  public synchronized long headCachedBytes(Episode e) {
    ensure();
    if (adaptive(e)) return 0;
    long length =
        Math.min(
            store.prefs.getInt("head_mb", 4) * MIB,
            e.bytes > 0 ? e.bytes : store.prefs.getInt("head_mb", 4) * MIB);
    return streamCache.getCachedBytes(cacheKey(e), 0, length);
  }

  public synchronized void clearStream() throws Cache.CacheException {
    ensure();
    cancelWarm();
    preparedHeads.clear();
    for (String key : new HashSet<>(streamCache.getKeys())) streamCache.removeResource(key);
  }

  public void cancelWarm() {
    warmGeneration++;
    CacheWriter w = writer;
    if (w != null) w.cancel();
    warmHttp.dispatcher().cancelAll();
  }

  public void networkPriority(boolean needs) {
    PlaybackPriority.audioNeedsData(needs);
    boolean changed = playbackNeedsNetwork != needs;
    playbackNeedsNetwork = needs;
    if (needs && changed) cancelWarm();
    if (changed && manager != null) {
      if (needs) manager.pauseDownloads();
      else manager.resumeDownloads();
    }
  }

  public boolean canWarm() {
    if (!pendingManual.isEmpty()) return false;
    for (Download d : visibleDownloads.values())
      if (d.state == Download.STATE_DOWNLOADING) return false;
    ConnectivityManager cm =
        (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
    Network n = cm.getActiveNetwork();
    NetworkCapabilities caps = n == null ? null : cm.getNetworkCapabilities(n);
    return caps != null
        && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        && (!cm.isActiveNetworkMetered() || store.prefs.getBoolean("mobile_preload", true))
        && context.getCacheDir().getUsableSpace() > 100 * MIB;
  }

  public void preloadLibrary() {
    long generation = warmGeneration;
    if (!store.prefs.getBoolean("preload", true) || !libraryWarmQueued.compareAndSet(false, true))
      return;
    warm.execute(
        () -> {
          android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
          try {
            if (generation != warmGeneration || playbackNeedsNetwork) return;
            List<Episode> candidates = new ArrayList<>(store.episodes("queue", null, null, 20));
            Set<String> feeds = new HashSet<>();
            for (Episode e : candidates) feeds.add(e.feed);
            for (Episode e : store.episodes("inbox", null, null, 80))
              if (feeds.add(e.feed)) candidates.add(e);
            preloadNow(candidates, generation);
          } finally {
            libraryWarmQueued.set(false);
          }
        });
  }

  public void preload(List<Episode> eps) {
    long generation = warmGeneration;
    if (!store.prefs.getBoolean("preload", true)) return;
    List<Episode> copy = new ArrayList<>(eps);
    warm.execute(() -> preloadNow(copy, generation));
  }

  private void preloadNow(List<Episode> eps, long generation) {
    if (generation != warmGeneration || !store.prefs.getBoolean("preload", true)
        || playbackNeedsNetwork || !canWarm()) return;
    ensure();
    int head = store.prefs.getInt("head_mb", 4);
    int budget = Math.max(1, store.prefs.getInt("cache_mb", 512) / 2);
    int max = Math.min(store.prefs.getInt("preload_count", 4), Math.max(1, budget / head));
    List<Episode> candidates = new ArrayList<>();
    Set<String> seen = new HashSet<>();
    for (Episode ep : eps) {
      if (candidates.size() >= max) break;
      if (!ep.audio.isEmpty() && !LocalEpisodes.isLocal(ep) && !adaptive(ep) && !complete(ep) && seen.add(ep.id))
        candidates.add(ep);
    }
    // Use the same batch budget, giving the first queued episode unused room
    // only on unmetered networks. Temporary data stays in the existing LRU.
    ConnectivityManager cm = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
    long quick = Math.min(QUICK_START_BYTES, head * MIB);
    long remaining = Math.min(budget * MIB, max * head * MIB);
    boolean metered = cm.isActiveNetworkMetered();
    if (metered) remaining = Math.min(remaining, 2 * MIB);
    for (Episode ep : candidates) {
      if (generation != warmGeneration || playbackNeedsNetwork || !canWarm() || remaining < quick) return;
      prepareHead(ep, quick, generation);
      remaining -= quick;
    }
    if (metered) return;
    for (Episode ep : candidates) {
      if (generation != warmGeneration || playbackNeedsNetwork || !canWarm()
          || cm.isActiveNetworkMetered() || remaining <= 0) return;
      long extension = Math.min(remaining, head * MIB - quick);
      if (ep == candidates.get(0) && ep.bytes > head * MIB && ep.bytes <= remaining + quick
          && store.isQueued(ep.id)) extension = ep.bytes - quick;
      if (extension > 0) prepareHead(ep, quick + extension, generation);
      remaining -= extension;
    }
  }

  private void prepareHead(Episode ep, long limit, long generation) {
    String key = cacheKey(ep);
    long known = ContentMetadata.getContentLength(streamCache.getContentMetadata(key));
    long target = Math.min(limit, known > 0 ? known : ep.bytes > 0 ? ep.bytes : limit);
    if (streamCache.isCached(key, 0, target)) {
      preparedHeads.add(key);
      return;
    }
    DataSpec data = new DataSpec.Builder().setUri(ep.audio).setKey(key).setPosition(0)
        .setLength(known > 0 ? target : C.LENGTH_UNSET).build();
    CacheDataSource source = new CacheDataSource.Factory().setCache(streamCache)
        .setUpstreamDataSourceFactory(continueRanges(
            new OkHttpDataSource.Factory(warmHttp).setUserAgent("Tempo/1.3")))
        .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR).createDataSource();
    long[] nextNetworkCheck = {QUICK_START_BYTES};
    CacheWriter[] holder = new CacheWriter[1];
    CacheWriter cacheWriter = new CacheWriter(source, data, new byte[32 * 1024],
        (length, cached, added) -> {
          if (target > QUICK_START_BYTES && cached >= nextNetworkCheck[0]) {
            nextNetworkCheck[0] = cached + 128 * 1024;
            if (((ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE))
                .isActiveNetworkMetered()) holder[0].cancel();
          }
          if (cached >= target && (length == C.LENGTH_UNSET || cached < length))
            holder[0].cancel();
        });
    holder[0] = cacheWriter;
    writer = cacheWriter;
    try {
      if (generation == warmGeneration && !playbackNeedsNetwork) cacheWriter.cache();
    } catch (IOException ignored) {
      // Completion, cancellation and partial reads all leave reusable cache spans.
    } finally {
      writer = null;
      if (streamCache.getCachedLength(key, 0, target) >= Math.min(target, QUICK_START_BYTES))
        preparedHeads.add(key);
    }
  }

  public static String formatBytes(long bytes) {
    return bytes < 1024 * 1024
        ? String.format(Locale.US, "%.0f KB", bytes / 1024.0)
        : bytes < 1024L * 1024 * 1024
            ? String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024))
            : String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024 * 1024));
  }
}
