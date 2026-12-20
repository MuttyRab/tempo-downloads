package app.tempo.podcasts;

import static app.tempo.podcasts.Models.*;

import android.content.Context;
import android.os.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import okhttp3.*;
import org.json.*;

/** Bounded public catalog cache. Network work uses the same audio-first gate as artwork and RSS. */
final class DiscoveryRepository {
  static final long TTL = 6 * 3600000L;

  static final class Snapshot {
    long updated;
    String error = "";
    List<Show> hot = new ArrayList<>(), community = new ArrayList<>(), related = new ArrayList<>();
  }

  private final PodStore store;
  private final Repository publicSearch;
  private final File cache;
  private final Handler main = new Handler(Looper.getMainLooper());
  private final ExecutorService disk =
      Executors.newSingleThreadExecutor(r -> worker(r, "tempo-discovery-cache"));
  private final ExecutorService network =
      Executors.newSingleThreadExecutor(r -> worker(r, "tempo-discovery-network"));
  private final List<Runnable> listeners = new ArrayList<>();
  volatile Snapshot snapshot = new Snapshot();
  volatile Recommender.Profile profile = new Recommender.Profile();
  volatile boolean loading;
  private volatile boolean cacheRead;
  private volatile long privacyGeneration;
  private long lastAttempt, profileAt;

  DiscoveryRepository(Context context, PodStore store, Repository publicSearch) {
    this.store = store;
    this.publicSearch = publicSearch;
    cache = new File(context.getFilesDir(), "discover-v1.json");
  }

  private static Thread worker(Runnable task, String name) {
    Thread thread =
        new Thread(
            () -> {
              android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
              task.run();
            },
            name);
    thread.setDaemon(true);
    return thread;
  }

  void invalidateProfile() {
    profileAt = 0;
  }

  synchronized void forgetListeningProfile() {
    privacyGeneration++;
    profile = new Recommender.Profile();
    profileAt = 0;
    loading = false;
    lastAttempt = 0;
    topics.clear(); pendingTopics.clear(); failedTopics.clear();
    Snapshot kept = new Snapshot();
    kept.updated = snapshot.updated;
    kept.hot = new ArrayList<>(snapshot.hot);
    kept.community = new ArrayList<>(snapshot.community);
    snapshot = kept;
    cacheRead = true;
    cache.delete();
    new File(cache.getPath() + ".tmp").delete();
  }

  void load(boolean force, Runnable changed) {
    synchronized (this) {
      if (changed != null && !listeners.contains(changed)) listeners.add(changed);
    }
    long generation = privacyGeneration;
    disk.execute(
        () -> {
          if (!current(generation)) return;
          if (!cacheRead) {
            cacheRead = true;
            try {
              if (cache.isFile())
                try (InputStream input = new FileInputStream(cache)) {
                  Snapshot cached =
                      decode(new JSONObject(Repository.readBounded(input, 2 * 1024 * 1024)));
                  if (current(generation)) snapshot = cached;
                }
            } catch (Exception ignored) {
            }
            if (!current(generation)) return;
            notifyListeners();
          }
          if (System.currentTimeMillis() - profileAt > 60000) {
            Recommender.Profile loaded = Recommender.profile(store);
            if (!current(generation)) return;
            profile = loaded;
            profileAt = System.currentTimeMillis();
            notifyListeners();
          }
          synchronized (this) {
            if (!current(generation)) return;
            long now = System.currentTimeMillis();
            if (loading) return;
            if (!force && (now - snapshot.updated < TTL || now - lastAttempt < 60000)) {
              releaseListeners();
              return;
            }
            loading = true;
            lastAttempt = now;
          }
          notifyListeners();
          network.execute(() -> refresh(generation));
        });
  }

  private final Map<String, List<Show>> topics = new ConcurrentHashMap<>();
  private final Set<String> pendingTopics = ConcurrentHashMap.newKeySet();
  private final Set<String> failedTopics = ConcurrentHashMap.newKeySet();

  List<Show> topicResults(String topic) {
    return topics.getOrDefault(topic, List.of());
  }

  boolean topicLoading(String topic) {
    return pendingTopics.contains(topic);
  }

  boolean topicFailed(String topic) {
    return failedTopics.contains(topic);
  }

  void topic(String topic, boolean force, Runnable changed) {
    if (!Recommender.validTopic(topic) || (!force && topics.containsKey(topic))
        || !pendingTopics.add(topic)) return;
    failedTopics.remove(topic);
    long generation = privacyGeneration;
    network.execute(() -> {
      try {
        List<Show> results = searchTopic(topic);
        if (current(generation)) topics.put(topic, results);
      } catch (Exception failure) {
        if (current(generation)) failedTopics.add(topic);
      } finally {
        if (current(generation)) {
          pendingTopics.remove(topic);
          if (changed != null) main.post(changed);
        }
      }
    });
  }

  private void refresh(long generation) {
    if (!current(generation)) return;
    Snapshot next = new Snapshot();
    Snapshot old = snapshot;
    next.hot = old.hot;
    next.community = old.community;
    next.related = new ArrayList<>();
    List<String> errors = new ArrayList<>();
    try {
      try {
        next.hot = parseFyyd(json("https://api.fyyd.de/0.2/feature/podcast/hot"));
      } catch (Exception e) {
        next.hot = old.hot;
        errors.add("fyyd");
      }
      publishProgress(next, generation);
      try {
        next.community = parseGpodder(new JSONArray(text("https://gpodder.net/toplist/30.json")));
      } catch (Exception e) {
        next.community = old.community;
        errors.add("gPodder");
      }
      publishProgress(next, generation);
      if (store.prefs.getBoolean("recommendations", true))
        for (String name : profile.top(2))
          try {
            next.related.addAll(searchTopic(name));
            publishProgress(next, generation);
          } catch (Exception e) {
            errors.add("topic search");
          }
      next.updated = errors.isEmpty() ? System.currentTimeMillis() : old.updated;
      if (!errors.isEmpty())
        next.error = "Some catalogs are unavailable. Saved results are still here.";
      if (next.hot.isEmpty() && next.community.isEmpty())
        next.error =
            "Cannot reach podcast directories. Check your connection and pull down to retry.";
      if (!current(generation)) return;
      snapshot = next;
      {
        File temporary = new File(cache.getPath() + ".tmp");
        try (FileOutputStream out = new FileOutputStream(temporary)) {
          out.write(encode(next).toString().getBytes(StandardCharsets.UTF_8));
        }
        if (!current(generation) || !temporary.renameTo(cache)) temporary.delete();
      }
    } catch (Exception error) {
      if (current(generation))
        snapshot.error = "Saved discovery results available. Pull down to retry.";
    } finally {
      if (current(generation)) {
        loading = false;
        notifyListeners();
        releaseListeners();
      }
    }
  }

  private void publishProgress(Snapshot partial, long generation) {
    if (!current(generation)) return;
    Snapshot visible = new Snapshot();
    visible.updated = partial.updated;
    visible.error = partial.error;
    visible.hot = new ArrayList<>(partial.hot);
    visible.community = new ArrayList<>(partial.community);
    visible.related = new ArrayList<>(partial.related);
    snapshot = visible;
    notifyListeners();
  }

  private boolean current(long generation) {
    return privacyGeneration == generation && !store.historyResetPending();
  }

  private List<Show> searchTopic(String topic) throws Exception {
    if (!Recommender.validTopic(topic)) return List.of();
    HttpUrl url =
        HttpUrl.get("https://api.fyyd.de/0.2/search/podcast")
            .newBuilder()
            .addQueryParameter("term", topic)
            .addQueryParameter("count", "24")
            .build();
    List<Show> shows;
    try {
      shows = parseFyyd(json(url.toString()));
    } catch (Exception unavailable) {
      shows = publicSearch.search(topic);
    }
    if (shows.isEmpty()) shows = publicSearch.search(topic);
    for (Show show : shows) show.categories = topic;
    return shows;
  }

  private static JSONObject json(String url) throws Exception {
    return new JSONObject(text(url));
  }

  private static String text(String url) throws Exception {
    return PlaybackPriority.request(
        new Request.Builder()
            .url(url)
            .header("User-Agent", "Tempo/1.2 Android podcast reader")
            .header("Accept", "application/json")
            .build(),
        response -> {
          if (!response.isSuccessful() || response.body() == null)
            throw new IOException("Catalog HTTP " + response.code());
          return Repository.readBounded(response.body().byteStream(), 2 * 1024 * 1024);
        });
  }

  private void notifyListeners() {
    List<Runnable> copy;
    synchronized (this) {
      copy = new ArrayList<>(listeners);
    }
    for (Runnable listener : copy) main.post(listener);
  }

  private synchronized void releaseListeners() {
    listeners.clear();
  }

  static List<Show> parseFyyd(JSONObject root) {
    List<Show> shows = new ArrayList<>();
    JSONArray data = root.optJSONArray("data");
    if (data == null) return shows;
    for (int n = 0; n < Math.min(60, data.length()); n++) {
      JSONObject value = data.optJSONObject(n);
      if (value == null) continue;
      Show show = new Show();
      show.url = value.optString("xmlURL");
      show.title = value.optString("title");
      show.author = value.optString("author");
      show.description = MainActivity.plain(value.optString("description"));
      show.image = first(value, "smallImageURL", "thumbImageURL", "imgURL");
      show.language = value.optString("language");
      if (valid(show)) shows.add(show);
    }
    return shows;
  }

  static List<Show> parseGpodder(JSONArray data) {
    List<Show> shows = new ArrayList<>();
    for (int n = 0; n < Math.min(60, data.length()); n++) {
      JSONObject value = data.optJSONObject(n);
      if (value == null) continue;
      Show show = new Show();
      show.url = value.optString("url");
      show.title = value.optString("title");
      show.author = value.optString("author");
      show.description = MainActivity.plain(value.optString("description"));
      show.image = first(value, "scaled_logo_url", "logo_url");
      if (valid(show)) shows.add(show);
    }
    return shows;
  }

  private static boolean valid(Show show) {
    try {
      HttpUrl.get(show.url);
      return !show.title.isBlank();
    } catch (Exception e) {
      return false;
    }
  }

  private static String first(JSONObject value, String... keys) {
    for (String key : keys) {
      String found = value.optString(key);
      if (!found.isBlank() && !found.equals("null")) return found;
    }
    return "";
  }

  static JSONObject encode(Snapshot snapshot) throws JSONException {
    return new JSONObject()
        .put("updated", snapshot.updated)
        .put("hot", encodeShows(snapshot.hot))
        .put("community", encodeShows(snapshot.community))
        .put("related", encodeShows(snapshot.related));
  }

  private static JSONArray encodeShows(List<Show> shows) throws JSONException {
    JSONArray array = new JSONArray();
    for (Show s : shows)
      array.put(
          new JSONObject()
              .put("url", s.url)
              .put("title", s.title)
              .put("author", s.author)
              .put("description", s.description)
              .put("image", s.image)
              .put("categories", s.categories)
              .put("language", s.language));
    return array;
  }

  static Snapshot decode(JSONObject data) {
    Snapshot snapshot = new Snapshot();
    snapshot.updated = data.optLong("updated");
    snapshot.hot = decodeShows(data.optJSONArray("hot"));
    snapshot.community = decodeShows(data.optJSONArray("community"));
    snapshot.related = decodeShows(data.optJSONArray("related"));
    return snapshot;
  }

  private static List<Show> decodeShows(JSONArray array) {
    List<Show> shows = new ArrayList<>();
    if (array == null) return shows;
    for (int n = 0; n < Math.min(120, array.length()); n++) {
      JSONObject j = array.optJSONObject(n);
      if (j == null) continue;
      Show s = new Show();
      s.url = j.optString("url");
      s.title = j.optString("title");
      s.author = j.optString("author");
      s.description = j.optString("description");
      s.image = j.optString("image");
      s.categories = j.optString("categories");
      s.language = j.optString("language");
      if (valid(s)) shows.add(s);
    }
    return shows;
  }
}
