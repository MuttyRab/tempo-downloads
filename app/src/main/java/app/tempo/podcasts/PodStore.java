package app.tempo.podcasts;

import static app.tempo.podcasts.Models.*;

import android.content.*;
import android.database.Cursor;
import android.database.sqlite.*;
import java.util.*;
import org.json.*;

public final class PodStore extends SQLiteOpenHelper {
  private static final String QUEUE_ORDER = "q.rank,e.id";
  static final String HISTORY_RESET_PENDING = "history_reset_pending";
  static final String HISTORY_EPOCH = "history_epoch";
  public final SharedPreferences prefs;
  public final PlaylistStore playlists;

  public PodStore(Context c) {
    super(c, "tempo.db", null, 3);
    playlists = new PlaylistStore(this);
    prefs = c.getSharedPreferences("tempo", Context.MODE_PRIVATE);
    setWriteAheadLoggingEnabled(true);
  }

  @Override
  public void onCreate(SQLiteDatabase db) {
    db.execSQL(
        "CREATE TABLE shows (url TEXT PRIMARY KEY,title TEXT,author TEXT,description TEXT,image"
            + " TEXT,folder TEXT DEFAULT '',followed INTEGER DEFAULT 0,etag TEXT,modified"
            + " TEXT,refreshed INTEGER DEFAULT 0,error TEXT DEFAULT '',speed REAL DEFAULT"
            + " 0,skip_start INTEGER DEFAULT 0,skip_end INTEGER DEFAULT 0,auto_download INTEGER"
            + " DEFAULT 0,categories TEXT DEFAULT '',language TEXT DEFAULT '')");
    db.execSQL(
        "CREATE TABLE episodes (id TEXT PRIMARY KEY,feed TEXT,title TEXT,show_title TEXT,audio"
            + " TEXT,image TEXT,description TEXT,mime TEXT,published INTEGER,duration INTEGER"
            + " DEFAULT 0,bytes INTEGER DEFAULT 0,position INTEGER DEFAULT 0,played INTEGER DEFAULT"
            + " 0,starred INTEGER DEFAULT 0,last_played INTEGER DEFAULT 0,chapters TEXT,transcript"
            + " TEXT,inline_chapters TEXT,website TEXT,archived INTEGER NOT NULL DEFAULT 0)");
    db.execSQL("CREATE INDEX episode_feed ON episodes(feed,published DESC,id DESC)");
    db.execSQL("CREATE INDEX episode_last_played ON episodes(last_played DESC)");
    db.execSQL("CREATE TABLE queue (id TEXT PRIMARY KEY,rank INTEGER)");
    db.execSQL(
        "CREATE TABLE bookmarks (id INTEGER PRIMARY KEY AUTOINCREMENT,episode TEXT,position"
            + " INTEGER,note TEXT,created INTEGER)");
    PlaylistStore.install(db);
  }

  @Override
  public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
    if (oldVersion < 2) {
      db.execSQL("ALTER TABLE episodes ADD COLUMN archived INTEGER NOT NULL DEFAULT 0");
      db.execSQL("ALTER TABLE shows ADD COLUMN categories TEXT DEFAULT ''");
      db.execSQL("ALTER TABLE shows ADD COLUMN language TEXT DEFAULT ''");
      PlaylistStore.install(db);
    }
    if (oldVersion < 3) {
      db.execSQL("DROP INDEX IF EXISTS episode_feed");
      db.execSQL("UPDATE episodes SET published=0 WHERE published IS NULL");
      db.execSQL("CREATE INDEX episode_feed ON episodes(feed,published DESC,id DESC)");
    }
  }

  private static String s(Cursor c, String k) {
    String v = c.getString(c.getColumnIndexOrThrow(k));
    return v == null ? "" : v;
  }

  private static long n(Cursor c, String k) {
    return c.getLong(c.getColumnIndexOrThrow(k));
  }

  private Show show(Cursor c) {
    Show x = new Show();
    x.url = s(c, "url");
    x.title = s(c, "title");
    x.author = s(c, "author");
    x.description = s(c, "description");
    x.image = s(c, "image");
    x.folder = s(c, "folder");
    x.etag = s(c, "etag");
    x.modified = s(c, "modified");
    x.refreshed = n(c, "refreshed");
    x.error = s(c, "error");
    x.followed = n(c, "followed") == 1;
    x.speed = c.getFloat(c.getColumnIndexOrThrow("speed"));
    x.skipStart = (int) n(c, "skip_start");
    x.skipEnd = (int) n(c, "skip_end");
    x.autoDownload = n(c, "auto_download") == 1;
    x.categories = s(c, "categories");
    x.language = s(c, "language");
    return x;
  }

  Episode episode(Cursor c) {
    Episode e = new Episode();
    e.id = s(c, "id");
    e.feed = s(c, "feed");
    e.title = s(c, "title");
    e.show = s(c, "show_title");
    e.audio = s(c, "audio");
    e.image = s(c, "image");
    e.description = s(c, "description");
    e.mime = s(c, "mime");
    e.published = n(c, "published");
    e.duration = n(c, "duration");
    e.bytes = n(c, "bytes");
    e.position = n(c, "position");
    e.played = n(c, "played") == 1;
    e.starred = n(c, "starred") == 1;
    e.archived = n(c, "archived") == 1;
    e.lastPlayed = n(c, "last_played");
    e.chapters = s(c, "chapters");
    e.transcript = s(c, "transcript");
    e.inlineChapters = s(c, "inline_chapters");
    e.website = s(c, "website");
    return e;
  }

  public List<Show> shows() {
    ArrayList<Show> a = new ArrayList<>();
    try (Cursor c =
        getReadableDatabase()
            .rawQuery("SELECT * FROM shows WHERE followed=1 ORDER BY title COLLATE NOCASE", null)) {
      while (c.moveToNext()) a.add(show(c));
    }
    return a;
  }

  public Show show(String url) {
    try (Cursor c =
        getReadableDatabase().rawQuery("SELECT * FROM shows WHERE url=?", new String[] {url})) {
      return c.moveToFirst() ? show(c) : null;
    }
  }

  public synchronized void saveShow(Show x) {
    ContentValues v = new ContentValues();
    v.put("url", x.url);
    v.put("title", x.title);
    v.put("author", x.author);
    v.put("description", x.description);
    v.put("image", x.image);
    v.put("folder", x.folder);
    v.put("followed", x.followed);
    v.put("etag", x.etag);
    v.put("modified", x.modified);
    v.put("refreshed", x.refreshed);
    v.put("error", x.error);
    v.put("speed", x.speed);
    v.put("skip_start", x.skipStart);
    v.put("skip_end", x.skipEnd);
    v.put("auto_download", x.autoDownload);
    v.put("categories", x.categories);
    v.put("language", x.language);
    getWritableDatabase().insertWithOnConflict("shows", null, v, SQLiteDatabase.CONFLICT_REPLACE);
  }

  boolean autoQueueEnabled(String feed) {
    return prefs.getBoolean("auto_queue:" + feed, false);
  }

  void setAutoQueue(String feed, boolean enabled) {
    prefs.edit().putBoolean("auto_queue:" + feed, enabled).apply();
  }

  public void mergeFeed(Feed f) {
    mergeFeed(f, 0);
  }

  /** Appends only newly inserted episodes as part of the same transaction as the feed batch. */
  synchronized int mergeFeed(Feed f, int queueAllowance) {
    SQLiteDatabase db = getWritableDatabase();
    db.beginTransaction();
    try {
      Show old = show(f.show.url);
      if (old != null) {
        f.show.followed = old.followed;
        f.show.folder = old.folder;
        f.show.speed = old.speed;
        f.show.skipStart = old.skipStart;
        f.show.skipEnd = old.skipEnd;
        f.show.autoDownload = old.autoDownload;
        if (f.show.image.isEmpty()) f.show.image = old.image;
        if (f.show.categories.isEmpty()) f.show.categories = old.categories;
        if (f.show.language.isEmpty()) f.show.language = old.language;
      }
      saveShow(f.show);
      int added = 0;
      long nextRank = -1;
      if (queueAllowance > 0 && f.show.followed && autoQueueEnabled(f.show.url)) {
        try (Cursor queue = db.rawQuery("SELECT COUNT(*), COALESCE(MAX(rank), -1) FROM queue", null)) {
          queue.moveToFirst();
          queueAllowance = Math.min(queueAllowance, Math.max(0, 100 - queue.getInt(0)));
          nextRank = queue.getLong(1) + 1;
        }
      } else {
        queueAllowance = 0;
      }
      for (Episode e : f.episodes) {
        if (e.image.isEmpty()) e.image = f.show.image;
        ContentValues v = new ContentValues();
        v.put("id", e.id);
        v.put("feed", e.feed);
        v.put("title", e.title);
        v.put("show_title", e.show);
        v.put("audio", e.audio);
        v.put("image", e.image);
        v.put("description", e.description);
        v.put("mime", e.mime);
        v.put("published", e.published);
        if (e.duration > 0) v.put("duration", e.duration);
        if (e.bytes > 0) v.put("bytes", e.bytes);
        v.put("chapters", e.chapters);
        v.put("transcript", e.transcript);
        v.put("inline_chapters", e.inlineChapters);
        v.put("website", e.website);
        if (db.update("episodes", v, "id=?", new String[] {e.id}) != 0) continue;
        db.insertOrThrow("episodes", null, v);
        if (added < queueAllowance) {
          ContentValues queued = new ContentValues();
          queued.put("id", e.id);
          queued.put("rank", nextRank);
          if (db.insertWithOnConflict("queue", null, queued, SQLiteDatabase.CONFLICT_IGNORE) != -1) {
            nextRank++;
            added++;
          }
        }
      }
      db.setTransactionSuccessful();
      return added;
    } finally {
      db.endTransaction();
    }
  }

  synchronized void saveImportedEpisode(Episode episode) {
    if (!LocalEpisodes.isLocal(episode)) throw new IllegalArgumentException("Not imported audio");
    Feed batch = new Feed();
    batch.show.url = LocalEpisodes.FEED;
    batch.show.title = LocalEpisodes.NAME;
    batch.episodes.add(episode);
    SQLiteDatabase db = getWritableDatabase();
    db.beginTransaction();
    try {
      mergeFeed(batch);
      offlineStatus(episode.id, true);
      db.setTransactionSuccessful();
    } finally { db.endTransaction(); }
  }

  synchronized boolean renameImportedEpisode(Episode episode, String title) {
    if (!LocalEpisodes.isLocal(episode)) return false;
    ContentValues values = new ContentValues();
    values.put("title", LocalEpisodes.renameTitle(title));
    return getWritableDatabase().update("episodes", values, "id=? AND feed=?",
        new String[] {episode.id, LocalEpisodes.FEED}) == 1;
  }

  synchronized void removeImportedEpisode(Episode episode) {
    if (!LocalEpisodes.isLocal(episode)) return;
    SQLiteDatabase db = getWritableDatabase();
    String[] id = {episode.id};
    db.beginTransaction();
    try {
      db.delete("queue", "id=?", id);
      db.delete("offline_status", "id=?", id);
      db.delete("bookmarks", "episode=?", id);
      db.delete("playlist_entries", "episode=?", id);
      db.delete("episodes", "id=?", id);
      db.setTransactionSuccessful();
    } finally { db.endTransaction(); }
  }

  public synchronized Episode episode(String id) {
    if (id == null) return null;
    try (Cursor c =
        getReadableDatabase().rawQuery("SELECT * FROM episodes WHERE id=?", new String[] {id})) {
      return c.moveToFirst() ? episode(c) : null;
    }
  }

  // List screens never copy large descriptions or inline chapter payloads into the UI heap.
  static final String SUMMARY =
      "e.id,e.feed,e.title,e.show_title,e.audio,e.image,'' AS"
          + " description,e.mime,e.published,e.duration,e.bytes,e.position,e.played,e.starred,e.archived,e.last_played,e.chapters,e.transcript,''"
          + " AS inline_chapters,e.website";

  public Episode episodeSummary(String id) {
    if (id == null) return null;
    try (Cursor c =
        getReadableDatabase()
            .rawQuery("SELECT " + SUMMARY + " FROM episodes e WHERE e.id=?", new String[] {id})) {
      return c.moveToFirst() ? episode(c) : null;
    }
  }

  public List<Episode> episodes(String filter, String feed, String query, int limit) {
    return episodePage(filter, feed, query, limit, 0);
  }

  public List<Episode> episodePage(
      String filter, String feed, String query, int limit, int offset) {
    return queryEpisodes(filter, feed, query, limit, offset, true);
  }

  /** WAL permits this background reader without holding the UI/progress Java monitor. */
  public List<Episode> searchEpisodes(String query, int limit, int offset, boolean includeNotes) {
    if (query == null || query.trim().isEmpty()) return new ArrayList<>();
    return queryEpisodes("all", null, query, limit, offset, includeNotes);
  }

  private List<Episode> queryEpisodes(
      String filter, String feed, String query, int limit, int offset, boolean includeNotes) {
    return queryEpisodes(filter, feed, query, limit, offset, includeNotes, false, "");
  }

  static final int SHOW_PAGE_SIZE = 60;

  static String showCursor(Episode episode) {
    return episode.published + ":" + episode.id;
  }

  List<Episode> showEpisodePage(String feed, String filter, String query, boolean oldest, String after) {
    return queryEpisodes(filter, feed, query, SHOW_PAGE_SIZE + 1, 0, true, oldest, after);
  }

  private List<Episode> queryEpisodes(
      String filter, String feed, String query, int limit, int offset, boolean includeNotes,
      boolean oldest, String after) {
    String sql = "SELECT " + SUMMARY + " FROM episodes e";
    List<String> args = new ArrayList<>();
    if ("queue".equals(filter)) sql += " INNER JOIN queue q ON q.id=e.id";
    sql += " WHERE 1=1";
    if (feed != null) {
      sql += " AND e.feed=?";
      args.add(feed);
      if (!"archived".equals(filter)) sql += " AND e.archived=0";
    } else if (!"history".equals(filter)
        && !"archived".equals(filter)
        && !"starred".equals(filter)
        && !"queue".equals(filter)
        && !"all".equals(filter)) sql += " AND e.feed IN (SELECT url FROM shows WHERE followed=1)";
    if ("inbox".equals(filter)) sql += " AND played=0 AND archived=0";
    if ("archived".equals(filter)) sql += " AND archived=1";
    if ("continue".equals(filter)) sql += " AND position>0 AND played=0 AND archived=0";
    if ("history".equals(filter)) sql += " AND last_played>0";
    if ("starred".equals(filter)) sql += " AND starred=1";
    if (query != null && !query.trim().isEmpty()) {
      sql += " AND (e.title LIKE ? ESCAPE '\\' OR e.show_title LIKE ? ESCAPE '\\'";
      if (includeNotes) sql += " OR e.description LIKE ? ESCAPE '\\'";
      sql += ")";
      String q =
          "%" + query.trim().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
      args.add(q);
      args.add(q);
      if (includeNotes) args.add(q);
    }
    if (!after.isEmpty()) {
      int separator = after.indexOf(':');
      String date = after.substring(0, separator);
      String comparison = oldest ? ">" : "<";
      sql += " AND e.published " + comparison + "= ?"
          + " AND (e.published " + comparison + " ? OR (e.published=? AND e.id "
          + comparison + " ?))";
      args.add(date);
      args.add(date);
      args.add(date);
      args.add(after.substring(separator + 1));
    }
    sql +=
        " ORDER BY "
            + ("queue".equals(filter)
                ? QUEUE_ORDER
                : "history".equals(filter) || "continue".equals(filter)
                    ? "last_played DESC"
                    : oldest ? "e.published ASC,e.id ASC" : "e.published DESC,e.id DESC")
            + " LIMIT "
            + Math.max(1, Math.min(2000, limit))
            + " OFFSET "
            + Math.max(0, offset);
    ArrayList<Episode> list = new ArrayList<>();
    try (Cursor c = getReadableDatabase().rawQuery(sql, args.toArray(new String[0]))) {
      while (c.moveToNext()) list.add(episode(c));
    }
    return list;
  }

  public void offlineStatus(String id, boolean complete) {
    offlineStatus(getWritableDatabase(), id, complete);
  }

  private static void offlineStatus(SQLiteDatabase db, String id, boolean complete) {
    ContentValues v = new ContentValues();
    v.put("id", id);
    v.put("complete", complete);
    db.insertWithOnConflict("offline_status", null, v, SQLiteDatabase.CONFLICT_REPLACE);
  }

  // Runs beside feed refreshes and progress saves at launch. getWritableDatabase locks this
  // object, and other writers hold that lock while they wait for the connection. Calling it (or
  // any synchronized method) inside this transaction deadlocks the library, then the UI thread.
  public void replaceOfflineStatus(Map<String, Boolean> states) {
    SQLiteDatabase db = getWritableDatabase();
    db.beginTransaction();
    try {
      db.delete("offline_status", "id NOT LIKE ?", new String[] {"local-%"});
      for (Map.Entry<String, Boolean> e : states.entrySet())
        offlineStatus(db, e.getKey(), e.getValue());
      db.setTransactionSuccessful();
    } finally {
      db.endTransaction();
    }
  }

  boolean playedDownloadCanExpire(String id, long cutoff) {
    try (Cursor c = getReadableDatabase().rawQuery(
        "SELECT 1 FROM episodes WHERE id=? AND played=1 AND starred=0 AND last_played<=?"
            + " AND NOT EXISTS (SELECT 1 FROM queue WHERE queue.id=episodes.id)",
        new String[] {id, Long.toString(cutoff)})) {
      return c.moveToFirst();
    }
  }

  public synchronized void progress(String id, long pos, long duration, boolean played) {
    if (id == null || historyResetPending()) return;
    ContentValues v = new ContentValues();
    v.put("position", Math.max(0, pos));
    if (duration > 0) v.put("duration", duration);
    v.put("last_played", System.currentTimeMillis());
    v.put("played", played);
    getWritableDatabase().update("episodes", v, "id=?", new String[] {id});
    prefs.edit().putString("current", id).apply();
  }

  public synchronized void flag(String id, String flag, boolean value) {
    if (!flag.equals("played") && !flag.equals("starred") && !flag.equals("archived"))
      throw new IllegalArgumentException();
    if (flag.equals("played") && historyResetPending()) return;
    ContentValues v = new ContentValues();
    v.put(flag, value);
    if (flag.equals("archived") && value) removeQueue(id);
    if (flag.equals("played")) {
      v.put("position", 0);
      if (value) removeQueue(id);
    }
    getWritableDatabase().update("episodes", v, "id=?", new String[] {id});
  }

  public synchronized void enqueue(String id, boolean next) {
    if (episodeSummary(id) == null) return;
    SQLiteDatabase db = getWritableDatabase();
    db.beginTransaction();
    try {
      db.delete("queue", "id=?", new String[] {id});
      if (next) db.execSQL("UPDATE queue SET rank=rank+1");
      ContentValues v = new ContentValues();
      v.put("id", id);
      long rank = 0;
      if (!next)
        try (Cursor c = db.rawQuery("SELECT COALESCE(MAX(rank),-1)+1 FROM queue", null)) {
          c.moveToFirst();
          rank = c.getLong(0);
        }
      v.put("rank", rank);
      db.insertOrThrow("queue", null, v);
      db.setTransactionSuccessful();
    } finally {
      db.endTransaction();
    }
  }

  synchronized int appendQueue(List<Episode> episodes) {
    SQLiteDatabase db = getWritableDatabase();
    int added = 0;
    db.beginTransaction();
    try {
      long rank;
      try (Cursor c = db.rawQuery("SELECT COALESCE(MAX(rank), -1) + 1 FROM queue", null)) {
        c.moveToFirst();
        rank = c.getLong(0);
      }
      for (Episode episode : episodes) {
        if (episodeSummary(episode.id) == null) continue;
        ContentValues values = new ContentValues();
        values.put("id", episode.id);
        values.put("rank", rank);
        if (db.insertWithOnConflict("queue", null, values, SQLiteDatabase.CONFLICT_IGNORE) != -1) {
          rank++;
          added++;
        }
      }
      db.setTransactionSuccessful();
    } finally {
      db.endTransaction();
    }
    return added;
  }

  boolean isQueued(String id) {
    try (Cursor c = getReadableDatabase().rawQuery(
        "SELECT 1 FROM queue WHERE id=?", new String[] {id})) {
      return c.moveToFirst();
    }
  }

  public synchronized void removeQueue(String id) {
    getWritableDatabase().delete("queue", "id=?", new String[] {id});
  }

  int queuePosition(String id) {
    return queueIds(getReadableDatabase()).indexOf(id);
  }

  private List<String> queueIds(SQLiteDatabase db) {
    List<String> ids = new ArrayList<>();
    try (Cursor c = db.rawQuery("SELECT q.id FROM queue q JOIN episodes e ON e.id=q.id ORDER BY "
        + QUEUE_ORDER, null)) {
      while (c.moveToNext()) ids.add(c.getString(0));
    }
    return ids;
  }

  synchronized void restoreQueuePosition(String id, int position) {
    if (episodeSummary(id) == null) return;
    SQLiteDatabase db = getWritableDatabase();
    db.beginTransaction();
    try {
      List<String> ids = queueIds(db);
      ids.remove(id);
      int index = Math.max(0, Math.min(position, ids.size()));
      ids.add(index, id);
      ContentValues entry = new ContentValues();
      entry.put("id", id);
      entry.put("rank", index);
      db.insertWithOnConflict("queue", null, entry, SQLiteDatabase.CONFLICT_IGNORE);
      updateQueueRanks(db, ids);
      db.setTransactionSuccessful();
    } finally {
      db.endTransaction();
    }
  }

  synchronized void sortQueue(int order) {
    List<Episode> rows = episodes("queue", null, null, Integer.MAX_VALUE);
    Comparator<Episode> date = Comparator.comparingLong(e -> e.published);
    Comparator<Episode> duration = Comparator.comparingLong(e -> e.duration);
    rows.sort(switch (order) {
      case 0 -> date.reversed();
      case 1 -> date;
      case 2 -> duration;
      case 3 -> duration.reversed();
      default -> throw new IllegalArgumentException("Unknown queue sort");
    });
    updateQueueRanks(rows);
  }

  public synchronized void moveQueue(String id, int delta) {
    List<Episode> a = episodes("queue", null, null, 2000);
    int at = -1;
    for (int i = 0; i < a.size(); i++) if (a.get(i).id.equals(id)) at = i;
    if (at < 0 || at + delta < 0 || at + delta >= a.size()) return;
    Collections.swap(a, at, at + delta);
    updateQueueRanks(a);
  }

  private void updateQueueRanks(List<Episode> a) {
    SQLiteDatabase db = getWritableDatabase();
    db.beginTransaction();
    try {
      updateQueueRanks(db, a.stream().map(e -> e.id).collect(java.util.stream.Collectors.toList()));
      db.setTransactionSuccessful();
    } finally {
      db.endTransaction();
    }
  }

  private void updateQueueRanks(SQLiteDatabase db, List<String> ids) {
    ContentValues values = new ContentValues();
    for (int i = 0; i < ids.size(); i++) {
      values.put("rank", i);
      db.update("queue", values, "id=?", new String[] {ids.get(i)});
    }
  }

  public synchronized void bookmark(String episode, long pos, String note) {
    if (historyResetPending()) return;
    ContentValues v = new ContentValues();
    v.put("episode", episode);
    v.put("position", pos);
    v.put("note", note);
    v.put("created", System.currentTimeMillis());
    getWritableDatabase().insertOrThrow("bookmarks", null, v);
  }

  public synchronized JSONArray bookmarks(String episode) {
    JSONArray a = new JSONArray();
    try (Cursor c =
        getReadableDatabase()
            .rawQuery(
                "SELECT * FROM bookmarks WHERE episode=? ORDER BY position",
                new String[] {episode})) {
      while (c.moveToNext())
        try {
          a.put(
              new JSONObject()
                  .put("id", n(c, "id"))
                  .put("position", n(c, "position"))
                  .put("note", s(c, "note")));
        } catch (JSONException ignored) {
        }
    }
    return a;
  }

  public synchronized void deleteBookmark(long id) {
    getWritableDatabase().delete("bookmarks", "id=?", new String[] {Long.toString(id)});
  }

  long historyEpoch() { return prefs.getLong(HISTORY_EPOCH, 0); }
  boolean historyResetPending() { return prefs.getBoolean(HISTORY_RESET_PENDING, false); }

  long beginListeningHistoryReset() {
    if (historyResetPending()) return historyEpoch();
    long next = historyEpoch() + 1;
    if (!prefs.edit().putLong(HISTORY_EPOCH, next).putBoolean(HISTORY_RESET_PENDING, true).commit())
      throw new IllegalStateException("Could not start history deletion");
    return next;
  }

  public synchronized void deleteListeningHistory() {
    SQLiteDatabase db = getWritableDatabase();
    db.beginTransaction();
    try {
      db.execSQL("UPDATE episodes SET position=0,played=0,last_played=0");
      db.delete("bookmarks", null, null);
      db.execSQL("DELETE FROM episodes WHERE feed IN (SELECT url FROM shows WHERE followed=0)"
          + " AND starred=0 AND archived=0 AND id NOT IN (SELECT id FROM queue)"
          + " AND id NOT IN (SELECT episode FROM playlist_entries)"
          + " AND id NOT IN (SELECT id FROM offline_status)");
      db.execSQL("DELETE FROM shows WHERE followed=0 AND url NOT IN (SELECT DISTINCT feed FROM episodes)");
      db.setTransactionSuccessful();
    } finally { db.endTransaction(); }
    long finished = historyEpoch() + 1;
    boolean committed = prefs.edit().remove("current").remove("playback_wanted")
        .remove("playback_pulse").remove("sleep_deadline").remove("sleep_at_end")
        .remove("playback_events").putLong(HISTORY_EPOCH, finished)
        .putBoolean(HISTORY_RESET_PENDING, false).commit();
    if (!committed) {
      prefs.edit().putBoolean(HISTORY_RESET_PENDING, true).commit();
      throw new IllegalStateException("History deletion will retry after restart");
    }
  }

  public synchronized JSONObject backup() throws JSONException {
    JSONObject root = new JSONObject().put("version", 2);
    JSONArray shows = new JSONArray(),
        eps = new JSONArray(),
        queue = new JSONArray(),
        marks = new JSONArray();
    List<Show> savedShows = new ArrayList<>();
    try (Cursor rows =
        getReadableDatabase()
            .rawQuery(
                "SELECT * FROM shows WHERE followed=1 OR url IN (SELECT feed FROM episodes WHERE"
                    + " position>0 OR played=1 OR starred=1 OR archived=1 OR id IN (SELECT episode"
                    + " FROM playlist_entries) OR id IN (SELECT id FROM queue) OR id IN (SELECT"
                    + " episode FROM bookmarks))",
                null)) {
      while (rows.moveToNext()) {
        Show item = show(rows);
        if (!LocalEpisodes.FEED.equals(item.url)) savedShows.add(item);
      }
    }
    for (Show s : savedShows)
      shows.put(
          new JSONObject()
              .put("url", s.url)
              .put("title", s.title)
              .put("followed", s.followed)
              .put("image", s.image)
              .put("author", s.author)
              .put("folder", s.folder)
              .put("speed", s.speed)
              .put("skipStart", s.skipStart)
              .put("skipEnd", s.skipEnd)
              .put("autoDownload", s.autoDownload)
              .put("categories", s.categories)
              .put("language", s.language));
    try (Cursor c =
        getReadableDatabase()
            .rawQuery(
                "SELECT * FROM episodes WHERE position>0 OR played=1 OR starred=1 OR archived=1 OR"
                    + " id IN (SELECT episode FROM playlist_entries) OR id IN (SELECT id FROM"
                    + " queue) OR id IN (SELECT episode FROM bookmarks)",
                null)) {
      while (c.moveToNext()) {
        Episode e = episode(c);
        if (LocalEpisodes.isLocal(e)) continue;
        eps.put(
            new JSONObject()
                .put("id", e.id)
                .put("feed", e.feed)
                .put("audio", e.audio)
                .put("title", e.title)
                .put("image", e.image)
                .put("published", e.published)
                .put("mime", e.mime)
                .put("website", e.website)
                .put("show", e.show)
                .put("duration", e.duration)
                .put("position", e.position)
                .put("played", e.played)
                .put("starred", e.starred)
                .put("archived", e.archived)
                .put("lastPlayed", e.lastPlayed));
      }
    }
    for (Episode e : episodes("queue", null, null, 2000))
      if (!LocalEpisodes.isLocal(e)) queue.put(e.id);
    try (Cursor c = getReadableDatabase().rawQuery("SELECT * FROM bookmarks", null)) {
      while (c.moveToNext()) {
        if (s(c, "episode").startsWith("local-")) continue;
        marks.put(
            new JSONObject()
                .put("episode", s(c, "episode"))
                .put("position", n(c, "position"))
                .put("note", s(c, "note")));
      }
    }
    JSONArray lists = new JSONArray();
    for (Playlist playlist : playlists.all()) {
      JSONArray entries = new JSONArray();
      if (playlist.kind.equals("manual"))
        for (Episode episode : playlists.episodes(playlist.id, 10000, 0)) if (!LocalEpisodes.isLocal(episode)) entries.put(episode.id);
      lists.put(
          new JSONObject()
              .put("id", playlist.id)
              .put("name", playlist.name)
              .put("kind", playlist.kind)
              .put("rules", playlist.rules)
              .put("sort", playlist.sort)
              .put("rank", playlist.rank)
              .put("created", playlist.created)
              .put("entries", entries));
    }
    root.put("playlists", lists);
    return root.put("shows", shows)
        .put("episodes", eps)
        .put("queue", queue)
        .put("bookmarks", marks);
  }

  public synchronized void restore(JSONObject root) throws JSONException {
    if (root.optInt("version") < 1 || root.optInt("version") > 2)
      throw new JSONException("Unrecognized backup version");
    SQLiteDatabase db = getWritableDatabase();
    db.beginTransaction();
    try {
      JSONArray ss = root.optJSONArray("shows");
      if (ss != null)
        for (int i = 0; i < ss.length(); i++) {
          JSONObject j = ss.getJSONObject(i);
          String url = Repository.validUrl(j.getString("url"));
          Show s = show(url);
          if (s == null) {
            s = new Show();
            s.url = url;
            s.title = j.optString("title", url);
          }
          s.followed = j.optBoolean("followed", true);
          s.image = j.optString("image", s.image);
          s.author = j.optString("author", s.author);
          s.folder = j.optString("folder");
          s.speed = (float) j.optDouble("speed", 0);
          s.skipStart = j.optInt("skipStart");
          s.skipEnd = j.optInt("skipEnd");
          s.autoDownload = j.optBoolean("autoDownload");
          s.categories = j.optString("categories", s.categories);
          s.language = j.optString("language", s.language);
          saveShow(s);
        }
      JSONArray es = root.optJSONArray("episodes");
      if (es != null)
        for (int i = 0; i < es.length(); i++) {
          JSONObject j = es.getJSONObject(i);
          if (LocalEpisodes.FEED.equals(j.optString("feed")) || j.optString("id").startsWith("local-"))
            continue;
          ContentValues v = new ContentValues();
          v.put("id", j.getString("id"));
          v.put("feed", j.getString("feed"));
          v.put("audio", j.getString("audio"));
          v.put("title", j.optString("title"));
          if (j.has("image")) v.put("image", j.optString("image"));
          if (j.has("published")) v.put("published", j.optLong("published"));
          if (j.has("mime")) v.put("mime", j.optString("mime"));
          if (j.has("website")) v.put("website", j.optString("website"));
          v.put("show_title", j.optString("show"));
          v.put("duration", j.optLong("duration"));
          v.put("position", j.optLong("position"));
          v.put("played", j.optBoolean("played"));
          v.put("starred", j.optBoolean("starred"));
          v.put("archived", j.optBoolean("archived"));
          v.put("last_played", j.optLong("lastPlayed"));
          if (db.update("episodes", v, "id=?", new String[] {j.getString("id")}) == 0) {
            if (!v.containsKey("published")) v.put("published", 0L);
            db.insertOrThrow("episodes", null, v);
          }
        }
      JSONArray qs = root.optJSONArray("queue");
      if (qs != null) for (int i = 0; i < qs.length(); i++) enqueue(qs.getString(i), false);
      JSONArray bs = root.optJSONArray("bookmarks");
      if (bs != null)
        for (int i = 0; i < bs.length(); i++) {
          JSONObject j = bs.getJSONObject(i);
          try (Cursor c =
              db.rawQuery(
                  "SELECT id FROM bookmarks WHERE episode=? AND position=? AND note=?",
                  new String[] {
                    j.getString("episode"),
                    Long.toString(j.getLong("position")),
                    j.optString("note")
                  })) {
            if (!c.moveToFirst())
              bookmark(j.getString("episode"), j.getLong("position"), j.optString("note"));
          }
        }
      JSONArray savedLists = root.optJSONArray("playlists");
      if (savedLists != null)
        for (int n = 0; n < savedLists.length(); n++) {
          JSONObject j = savedLists.getJSONObject(n);
          Playlist playlist = new Playlist();
          playlist.id = j.getString("id");
          playlist.name = j.optString("name", "My playlist");
          playlist.kind = j.optString("kind", "manual");
          playlist.rules = j.optString("rules", "{}");
          playlist.sort = j.optString("sort", "newest");
          playlist.created = j.optLong("created");
          playlist.rank = j.optInt("rank");
          playlists.save(playlist);
          JSONArray entries = j.optJSONArray("entries");
          if (entries != null)
            for (int at = 0; at < entries.length(); at++)
              playlists.add(playlist.id, entries.getString(at));
        }
      db.setTransactionSuccessful();
    } finally {
      db.endTransaction();
    }
  }
}
