package app.tempo.podcasts;

import static app.tempo.podcasts.Models.*;

import android.content.Context;
import android.content.Intent;
import android.os.*;
import java.io.*;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import okhttp3.*;
import org.json.*;

public final class Repository {
  public static final OkHttpClient HTTP =
      new OkHttpClient.Builder()
          .connectTimeout(8, TimeUnit.SECONDS)
          .readTimeout(20, TimeUnit.SECONDS)
          .callTimeout(60, TimeUnit.SECONDS)
          .retryOnConnectionFailure(true)
          .connectionPool(new ConnectionPool(5, 5, TimeUnit.MINUTES))
          .build();
  public final ExecutorService io =
      Executors.newFixedThreadPool(
          3,
          r -> {
            Thread t =
                new Thread(
                    () -> {
                      android.os.Process.setThreadPriority(
                          android.os.Process.THREAD_PRIORITY_BACKGROUND);
                      r.run();
                    },
                    "tempo-metadata");
            t.setDaemon(true);
            return t;
          });
  private final Handler main = new Handler(Looper.getMainLooper());
  public static final String FEED_UPDATED = "app.tempo.podcasts.FEED_UPDATED";
  private final Context context;
  private final PodStore store;
  private final ConcurrentHashMap<String, CompletableFuture<Show>> inFlight =
      new ConcurrentHashMap<>();

  public interface Result<T> {
    void done(T value, Exception error);
  }

  public Repository(Context c, PodStore s) {
    context = c.getApplicationContext();
    store = s;
  }

  public static String validUrl(String raw) {
    String s = raw.trim();
    if (!s.matches("(?i)^https?://.*")) s = "https://" + s;
    URI u = URI.create(s);
    if (u.getHost() == null
        || !(u.getScheme().equalsIgnoreCase("http") || u.getScheme().equalsIgnoreCase("https")))
      throw new IllegalArgumentException("Enter a valid http or https RSS feed URL");
    return s.split("#", 2)[0];
  }

  public <T> void async(Callable<T> task, Result<T> callback) {
    io.execute(
        () -> {
          T value = null;
          Exception err = null;
          try {
            value = task.call();
          } catch (Exception e) {
            err = e;
          }
          T v = value;
          Exception e = err;
          main.post(() -> callback.done(v, e));
        });
  }

  public Show fetch(String raw, boolean force) throws Exception {
    String url = validUrl(raw);
    CompletableFuture<Show> pending = new CompletableFuture<>(),
        existing = inFlight.putIfAbsent(url, pending);
    if (existing != null) {
      try {
        return existing.get();
      } catch (ExecutionException e) {
        throw e.getCause() instanceof Exception ? (Exception) e.getCause() : new IOException(e);
      }
    }
    try {
      Show s = fetchInternal(url, force);
      pending.complete(s);
      return s;
    } catch (Exception e) {
      pending.completeExceptionally(e);
      throw e;
    } finally {
      inFlight.remove(url, pending);
    }
  }

  private Show fetchInternal(String url, boolean force) throws Exception {
    long historyEpoch = store.historyEpoch();
    Show old = store.show(url);
    Request.Builder req =
        new Request.Builder()
            .url(url)
            .header("User-Agent", "Tempo/1.2 Android podcast reader")
            .header(
                "Accept",
                "application/rss+xml, application/atom+xml, application/xml, text/xml, */*");
    if (force) req.cacheControl(new CacheControl.Builder().noCache().build());
    if (old != null && !force) {
      if (!old.etag.isEmpty()) req.header("If-None-Match", old.etag);
      if (!old.modified.isEmpty()) req.header("If-Modified-Since", old.modified);
    }
    try {
      return PlaybackPriority.request(
          req.build(),
          response -> {
            if (response.code() == 304 && old != null) {
              ensureHistoryEpoch(historyEpoch);
              old.refreshed = System.currentTimeMillis();
              old.error = "";
              store.saveShow(old);
              return old;
            }
            if (!response.isSuccessful())
              throw new IOException("Feed server returned HTTP " + response.code());
            ResponseBody b = response.body();
            if (b == null) throw new IOException("Empty feed response");
            if (b.contentLength() > 12L * 1024 * 1024)
              throw new IOException("This feed is larger than the 12 MB safety limit");
            // Only feeds that completed an initial refresh can autoqueue later discoveries.
            int[] queueAllowance = {
              old != null && old.followed && old.refreshed > 0 && store.autoQueueEnabled(url) ? 5 : 0
            };
            Feed feed =
                FeedParser.parse(
                    new LimitedInputStream(b.byteStream(), 12L * 1024 * 1024),
                    url,
                    batch -> {
                      ensureHistoryEpoch(historyEpoch);
                      int added = store.mergeFeed(batch, queueAllowance[0]);
                      queueAllowance[0] -= added;
                      feedUpdated(url, added > 0);
                    });
            feed.show.etag = response.header("ETag", "");
            feed.show.modified = response.header("Last-Modified", "");
            feed.show.refreshed = System.currentTimeMillis();
            ensureHistoryEpoch(historyEpoch);
            store.mergeFeed(feed);
            feedUpdated(url);
            return store.show(url);
          });
    } catch (Exception e) {
      if (!historyEpochMatches(historyEpoch)) throw e;
      Show current = store.show(url);
      if (current != null) {
        current.error = message(e);
        store.saveShow(current);
        feedUpdated(url);
      }
      throw e;
    }
  }

  private boolean historyEpochMatches(long expected) {
    return !store.historyResetPending() && store.historyEpoch() == expected;
  }

  private void ensureHistoryEpoch(long expected) throws InterruptedIOException {
    if (!historyEpochMatches(expected))
      throw new InterruptedIOException("Listening history was cleared");
  }

  private void feedUpdated(String url) {
    feedUpdated(url, false);
  }

  private void feedUpdated(String url, boolean queueChanged) {
    context.sendBroadcast(
        new Intent(FEED_UPDATED).setPackage(context.getPackageName()).putExtra("feed", url)
            .putExtra("queue_changed", queueChanged));
  }

  public Show follow(String raw) throws Exception {
    Show s = fetch(raw, false);
    s.followed = true;
    store.saveShow(s);
    return s;
  }

  public int refreshAll() {
    return refreshAll(false);
  }

  public int refreshAll(boolean force) {
    ExecutorService pool =
        Executors.newFixedThreadPool(
            3,
            r -> {
              Thread t =
                  new Thread(
                      () -> {
                        android.os.Process.setThreadPriority(
                            android.os.Process.THREAD_PRIORITY_BACKGROUND);
                        r.run();
                      },
                      "tempo-metadata");
              t.setDaemon(true);
              return t;
            });
    List<Future<Boolean>> jobs = new ArrayList<>();
    try {
      for (Show s : store.shows())
        jobs.add(
            pool.submit(
                () -> {
                  try {
                    fetch(s.url, force);
                    return true;
                  } catch (Exception ignored) {
                    return false;
                  }
                }));
      int ok = 0;
      for (Future<Boolean> job : jobs)
        try {
          if (job.get()) ok++;
        } catch (Exception ignored) {
        }
      return ok;
    } finally {
      pool.shutdown();
    }
  }

  public int importOpml(InputStream in) throws Exception {
    List<Show> shows = FeedParser.opml(new LimitedInputStream(in, 8L * 1024 * 1024));
    int count = 0;
    for (Show s : shows) {
      Show old = store.show(s.url);
      if (old == null) {
        store.saveShow(s);
        count++;
      } else if (!old.followed) {
        old.followed = true;
        store.saveShow(old);
        count++;
      }
    }
    return count;
  }

  public List<Show> search(String query) throws Exception {
    String q = query.trim();
    if (q.matches("(?i)^https?://.*")) {
      Show s = new Show();
      s.url = validUrl(q);
      s.title = s.url;
      s.author = "RSS feed";
      return Collections.singletonList(s);
    }
    HttpUrl url =
        Objects.requireNonNull(HttpUrl.parse("https://itunes.apple.com/search"))
            .newBuilder()
            .addQueryParameter("term", q)
            .addQueryParameter("media", "podcast")
            .addQueryParameter("entity", "podcast")
            .addQueryParameter("limit", "30")
            .build();
    return PlaybackPriority.request(
        new Request.Builder().url(url).build(),
        r -> {
          if (!r.isSuccessful() || r.body() == null)
            throw new IOException(
                "Directory unavailable. You can always add an RSS feed directly.");
          JSONObject o = new JSONObject(readBounded(r.body().byteStream(), 2 * 1024 * 1024));
          JSONArray a = o.getJSONArray("results");
          LinkedHashMap<String, Show> out = new LinkedHashMap<>();
          for (int i = 0; i < a.length(); i++) {
            JSONObject x = a.getJSONObject(i);
            String feed = x.optString("feedUrl");
            if (feed.isEmpty()) continue;
            Show s = new Show();
            s.url = validUrl(feed);
            s.title = x.optString("collectionName");
            s.author = x.optString("artistName");
            s.image = x.optString("artworkUrl600", x.optString("artworkUrl100"));
            JSONArray genres = x.optJSONArray("genres");
            if (genres != null) {
              List<String> categories = new ArrayList<>();
              for (int n = 0; n < genres.length(); n++) categories.add(genres.optString(n));
              s.categories = String.join(" | ", categories);
            }
            out.put(s.url, s);
          }
          return new ArrayList<>(out.values());
        });
  }

  public List<Chapter> chapters(Episode e) throws Exception {
    String json = e.inlineChapters;
    if (!e.chapters.isEmpty()) {
      json =
          PlaybackPriority.request(
              new Request.Builder().url(e.chapters).build(),
              r -> {
                if (!r.isSuccessful() || r.body() == null)
                  throw new IOException("Chapters unavailable");
                return readBounded(r.body().byteStream(), 2 * 1024 * 1024);
              });
    }
    JSONArray list =
        json.trim().startsWith("[")
            ? new JSONArray(json.isEmpty() ? "[]" : json)
            : new JSONObject(json).optJSONArray("chapters");
    ArrayList<Chapter> out = new ArrayList<>();
    if (list != null)
      for (int i = 0; i < list.length(); i++) {
        JSONObject c = list.getJSONObject(i);
        out.add(
            new Chapter(
                c.optString("title", "Chapter " + (i + 1)),
                (long) (c.optDouble("startTime", 0) * 1000)));
      }
    out.sort(Comparator.comparingLong(x -> x.position));
    return out;
  }

  public String transcript(Episode e) throws Exception {
    if (e.transcript.isEmpty())
      throw new IOException("This publisher has not supplied a transcript");
    return PlaybackPriority.request(
        new Request.Builder().url(e.transcript).build(),
        r -> {
          if (!r.isSuccessful() || r.body() == null)
            throw new IOException("Transcript unavailable");
          String text = readBounded(r.body().byteStream(), 4 * 1024 * 1024);
          if (text.trim().startsWith("{")) {
            JSONObject j = new JSONObject(text);
            JSONArray seg = j.optJSONArray("segments");
            if (seg != null) {
              StringBuilder b = new StringBuilder();
              for (int i = 0; i < seg.length(); i++)
                b.append(
                        seg.getJSONObject(i)
                            .optString("body", seg.getJSONObject(i).optString("text")))
                    .append('\n');
              text = b.toString();
            }
          }
          return text;
        });
  }

  public static String message(Exception e) {
    return e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
  }

  public static String readBounded(InputStream in, int max) throws IOException {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    byte[] buf = new byte[8192];
    int n;
    while ((n = in.read(buf)) != -1) {
      if (out.size() + n > max) throw new IOException("File is too large");
      out.write(buf, 0, n);
    }
    return out.toString(StandardCharsets.UTF_8.name());
  }

  static final class LimitedInputStream extends FilterInputStream {
    long remaining;

    LimitedInputStream(InputStream in, long max) {
      super(in);
      remaining = max;
    }

    @Override
    public int read() throws IOException {
      int v = super.read();
      if (v != -1 && --remaining < 0) throw new IOException("File is too large");
      return v;
    }

    @Override
    public int read(byte[] b, int o, int l) throws IOException {
      int n = in.read(b, o, (int) Math.min(l, Math.max(1, remaining + 1)));
      if (n > 0 && (remaining -= n) < 0) throw new IOException("File is too large");
      return n;
    }
  }
}
