package app.tempo.podcasts;

import static app.tempo.podcasts.Models.*;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.util.*;
import org.json.*;

/** Named/manual lists and query-backed smart lists. Metadata only; no audio or notes copied. */
public final class PlaylistStore {
  private final PodStore store;

  PlaylistStore(PodStore store) {
    this.store = store;
  }

  static void install(SQLiteDatabase db) {
    db.execSQL(
        "CREATE TABLE IF NOT EXISTS playlists (id TEXT PRIMARY KEY,name TEXT NOT NULL,kind TEXT NOT"
            + " NULL,rules TEXT NOT NULL DEFAULT '{}',sort TEXT NOT NULL DEFAULT 'newest',created"
            + " INTEGER,rank INTEGER DEFAULT 0)");
    db.execSQL(
        "CREATE TABLE IF NOT EXISTS playlist_entries (playlist TEXT,episode TEXT,rank"
            + " INTEGER,PRIMARY KEY(playlist,episode))");
    db.execSQL("CREATE INDEX IF NOT EXISTS playlist_rank ON playlist_entries(playlist,rank)");
    db.execSQL(
        "CREATE TABLE IF NOT EXISTS offline_status (id TEXT PRIMARY KEY,complete INTEGER DEFAULT"
            + " 0)");
    db.execSQL(
        "CREATE INDEX IF NOT EXISTS episode_publication ON episodes(published DESC,id DESC)");
    seed(db, "new-releases", "New Releases", "{\"unplayed\":true,\"days\":14}");
    seed(db, "in-progress", "In Progress", "{\"progress\":true}");
    seed(db, "starred", "Starred", "{\"starred\":true}");
  }

  private static void seed(SQLiteDatabase db, String id, String name, String rules) {
    ContentValues v = new ContentValues();
    v.put("id", id);
    v.put("name", name);
    v.put("kind", "smart");
    v.put("rules", rules);
    v.put("sort", "newest");
    v.put("created", 0);
    v.put("rank", id.equals("new-releases") ? 0 : id.equals("in-progress") ? 1 : 2);
    db.insertWithOnConflict("playlists", null, v, SQLiteDatabase.CONFLICT_IGNORE);
  }

  private static Playlist read(Cursor c) {
    Playlist p = new Playlist();
    p.id = c.getString(0);
    p.name = c.getString(1);
    p.kind = c.getString(2);
    p.rules = c.getString(3);
    p.sort = c.getString(4);
    p.created = c.getLong(5);
    p.rank = c.getInt(6);
    return p;
  }

  public List<Playlist> all() {
    List<Playlist> result = new ArrayList<>();
    try (Cursor c =
        store
            .getReadableDatabase()
            .rawQuery(
                "SELECT id,name,kind,rules,sort,created,rank FROM playlists ORDER BY"
                    + " rank,created,id",
                null)) {
      while (c.moveToNext()) result.add(read(c));
    }
    return result;
  }

  public Playlist get(String id) {
    try (Cursor c =
        store
            .getReadableDatabase()
            .rawQuery(
                "SELECT id,name,kind,rules,sort,created,rank FROM playlists WHERE id=?",
                new String[] {id})) {
      return c.moveToFirst() ? read(c) : null;
    }
  }

  public Playlist create(String name, boolean smart) {
    Playlist p = new Playlist();
    p.id = UUID.randomUUID().toString();
    p.name = name.trim().isEmpty() ? "My playlist" : name.trim();
    p.kind = smart ? "smart" : "manual";
    p.sort = smart ? "newest" : "manual";
    p.created = System.currentTimeMillis();
    p.rank = all().size();
    save(p);
    return p;
  }

  public void save(Playlist p) {
    ContentValues v = new ContentValues();
    v.put("id", p.id);
    v.put("name", p.name);
    v.put("kind", p.kind);
    v.put("rules", p.rules);
    v.put("sort", p.sort);
    v.put("created", p.created);
    v.put("rank", p.rank);
    store
        .getWritableDatabase()
        .insertWithOnConflict("playlists", null, v, SQLiteDatabase.CONFLICT_REPLACE);
  }

  public void delete(String id) {
    SQLiteDatabase db = store.getWritableDatabase();
    db.beginTransaction();
    try {
      db.delete("playlist_entries", "playlist=?", new String[] {id});
      db.delete("playlists", "id=?", new String[] {id});
      db.setTransactionSuccessful();
    } finally {
      db.endTransaction();
    }
  }

  public void add(String id, String episode) {
    Playlist p = get(id);
    if (p == null || !p.kind.equals("manual") || store.episodeSummary(episode) == null) return;
    SQLiteDatabase db = store.getWritableDatabase();
    ContentValues v = new ContentValues();
    v.put("playlist", id);
    v.put("episode", episode);
    try (Cursor c =
        db.rawQuery(
            "SELECT COALESCE(MAX(rank),-1)+1 FROM playlist_entries WHERE playlist=?",
            new String[] {id})) {
      c.moveToFirst();
      v.put("rank", c.getLong(0));
    }
    db.insertWithOnConflict("playlist_entries", null, v, SQLiteDatabase.CONFLICT_IGNORE);
  }

  public void remove(String id, String episode) {
    store
        .getWritableDatabase()
        .delete("playlist_entries", "playlist=? AND episode=?", new String[] {id, episode});
  }

  public void move(String id, String episode, int delta) {
    List<Episode> episodes = episodes(id, 10000, 0);
    int at = -1;
    for (int n = 0; n < episodes.size(); n++) if (episodes.get(n).id.equals(episode)) at = n;
    if (at < 0) return;
    int target = Math.max(0, Math.min(episodes.size() - 1, at + delta));
    Collections.swap(episodes, at, target);
    SQLiteDatabase db = store.getWritableDatabase();
    db.beginTransaction();
    try {
      for (int n = 0; n < episodes.size(); n++) {
        ContentValues v = new ContentValues();
        v.put("rank", n);
        db.update(
            "playlist_entries",
            v,
            "playlist=? AND episode=?",
            new String[] {id, episodes.get(n).id});
      }
      db.setTransactionSuccessful();
    } finally {
      db.endTransaction();
    }
  }

  public List<Episode> episodes(String id, int limit, int offset) {
    Playlist p = get(id);
    if (p == null) return new ArrayList<>();
    List<String> args = new ArrayList<>();
    String sql = "SELECT " + PodStore.SUMMARY + " FROM episodes e";
    if (p.kind.equals("manual")) {
      sql += " INNER JOIN playlist_entries pe ON pe.episode=e.id WHERE pe.playlist=?";
      args.add(id);
    } else {
      JSONObject rules;
      try {
        rules = new JSONObject(p.rules);
      } catch (JSONException e) {
        rules = new JSONObject();
      }
      sql += " WHERE e.archived=0 AND e.feed IN (SELECT url FROM shows WHERE followed=1)";
      String status = rules.optString("status", "any");
      if (status.equals("unfinished")) sql += " AND e.played=0";
      else if (status.equals("unplayed")) sql += " AND e.played=0 AND e.position=0";
      else if (status.equals("progress")) sql += " AND e.played=0 AND e.position>0";
      else if (status.equals("played")) sql += " AND e.played=1";
      if (rules.optBoolean("unplayed")) sql += " AND e.played=0";
      if (rules.optBoolean("played")) sql += " AND e.played=1";
      if (rules.optBoolean("progress")) sql += " AND e.position>0 AND e.played=0";
      if (rules.optBoolean("starred")) sql += " AND e.starred=1";
      int days = rules.optInt("days");
      if (days > 0) {
        sql += " AND e.published>=?";
        args.add(Long.toString(System.currentTimeMillis() - days * 86400000L));
      }
      long minimum = rules.optLong("min_minutes"), maximum = rules.optLong("max_minutes");
      if (minimum > 0) {
        sql += " AND e.duration>=?";
        args.add(Long.toString(minimum * 60000));
      }
      if (maximum > 0) {
        sql += " AND e.duration<=?";
        args.add(Long.toString(maximum * 60000));
      }
      String downloads = rules.optString("download", "any");
      if (!downloads.equals("any"))
        sql +=
            " AND e.id "
                + (downloads.equals("saved") ? "IN" : "NOT IN")
                + " (SELECT id FROM offline_status WHERE complete=1)";
      JSONArray feeds = rules.optJSONArray("feeds");
      if (feeds != null && feeds.length() == 0) sql += " AND 0=1";
      if (feeds != null && feeds.length() > 0) {
        sql += " AND e.feed IN (";
        for (int n = 0; n < feeds.length(); n++) {
          if (n > 0) sql += ",";
          sql += "?";
          args.add(feeds.optString(n));
        }
        sql += ")";
      }
    }
    String sort = p.sort;
    sql +=
        " ORDER BY "
            + (sort.equals("oldest")
                ? "e.published ASC,e.id"
                : sort.equals("shortest")
                    ? "e.duration ASC,e.id"
                    : sort.equals("longest")
                        ? "e.duration DESC,e.id"
                        : sort.equals("manual") && p.kind.equals("manual")
                            ? "pe.rank,e.id"
                            : "e.published DESC,e.id DESC");
    sql += " LIMIT " + Math.max(1, Math.min(10000, limit)) + " OFFSET " + Math.max(0, offset);
    List<Episode> result = new ArrayList<>();
    try (Cursor c = store.getReadableDatabase().rawQuery(sql, args.toArray(new String[0]))) {
      while (c.moveToNext()) result.add(store.episode(c));
    }
    return result;
  }
}
