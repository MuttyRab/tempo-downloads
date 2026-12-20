package app.tempo.podcasts;

import static app.tempo.podcasts.Models.*;
import static app.tempo.podcasts.Visuals.*;

import android.app.AlertDialog;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;
import java.util.*;
import org.json.*;

final class PlaylistScreen {
  private PlaylistScreen() {}

  static void open(MainActivity a, String id) {
    a.playlistId = id;
    a.playlistLimit = 60;
    a.go("playlist");
  }

  static void renderLibrary(MainActivity a) {
    ListView list = a.newList();
    LibraryData data = new LibraryData();
    // The playlist catalog is local and small. Show it before querying any episode artwork.
    data.playlists.addAll(a.store.playlists.all());
    PlaylistAdapter adapter = new PlaylistAdapter(a, data);
    list.setAdapter(adapter);
    a.loadRows(
        "playlists",
        () -> {
          LibraryData next = new LibraryData();
          next.playlists.addAll(a.store.playlists.all());
          for (Playlist playlist : next.playlists)
            next.latest.put(playlist.id, a.store.playlists.episodes(playlist.id, 4, 0));
          return next;
        },
        next -> {
          data.playlists.clear();
          data.playlists.addAll(next.playlists);
          data.latest.clear();
          data.latest.putAll(next.latest);
          adapter.notifyDataSetChanged();
        });
  }

  private static final class LibraryData {
    final List<Playlist> playlists = new ArrayList<>();
    final Map<String, List<Episode>> latest = new HashMap<>();
  }

  private static final class PlaylistAdapter extends BaseAdapter {
    final MainActivity a;
    final LibraryData data;

    PlaylistAdapter(MainActivity a, LibraryData data) {
      this.a = a;
      this.data = data;
    }

    public int getCount() {
      return data.playlists.size();
    }

    public Playlist getItem(int n) {
      return data.playlists.get(n);
    }

    public long getItemId(int n) {
      return MainActivity.stableId(getItem(n).id);
    }

    public boolean hasStableIds() {
      return true;
    }

    public View getView(int n, View recycled, ViewGroup parent) {
      Playlist playlist = getItem(n);
      LinearLayout row;
      if (recycled instanceof LinearLayout) row = (LinearLayout) recycled;
      else {
        row = a.horizontal();
        row.setMinimumHeight(a.d(72));
        row.setFocusable(true);
        row.setBackground(insetTouch(a, SURFACE, 16, 8, 3));
        a.padding(row, 16, 8, 16, 8);
        FrameLayout mosaic = new FrameLayout(a);
        mosaic.setBackground(shape(SOFT, 10, a));
        mosaic.setClipToOutline(true);
        Icon fallback = new Icon(a, "lists", MUTED);
        fallback.glyphScale = .55f;
        fallback.setFocusable(false);
        fallback.setClickable(false);
        fallback.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        mosaic.addView(fallback, new FrameLayout.LayoutParams(-1, -1));
        for (int i = 0; i < 4; i++) mosaic.addView(new Cover(a, "", ""));
        row.addView(mosaic, new LinearLayout.LayoutParams(a.d(56), a.d(56)));
        LinearLayout copy = a.vertical();
        a.padding(copy, 12, 0, 4, 0);
        TextView name = a.title("", 16);
        name.setMaxLines(2);
        name.setEllipsize(TextUtils.TruncateAt.END);
        copy.addView(name);
        TextView desc = a.text("", 12, MUTED);
        desc.setMaxLines(2);
        copy.addView(desc);
        row.addView(copy, new LinearLayout.LayoutParams(0, -2, 1));
        Icon arrow = new Icon(a, "chevron", MUTED);
        arrow.glyphScale = .44f;
        arrow.setFocusable(false);
        arrow.setClickable(false);
        arrow.setBackground(null);
        arrow.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        row.addView(arrow, new LinearLayout.LayoutParams(a.d(20), a.d(32)));
      }
      row.setTag("playlist:" + playlist.id);
      row.setContentDescription("Open " + playlist.name + ". " + summary(playlist));
      row.setOnClickListener(v -> open(a, playlist.id));
      FrameLayout mosaic = (FrameLayout) row.getChildAt(0);
      List<Episode> covers = new ArrayList<>();
      Set<String> feeds = new HashSet<>();
      for (Episode episode : data.latest.getOrDefault(playlist.id, List.of()))
        if (feeds.add(episode.feed)) covers.add(episode);
      ((Icon) mosaic.getChildAt(0)).setName(playlist.kind.equals("smart") ? "smart" : "lists");
      for (int i = 0; i < 4; i++) {
        Cover cover = (Cover) mosaic.getChildAt(i + 1);
        boolean visible = covers.size() >= 4 || i == 0 && !covers.isEmpty();
        cover.setVisibility(visible ? View.VISIBLE : View.GONE);
        if (!visible) continue;
        Episode episode = covers.get(i);
        cover.bind(episode.show, episode.image);
        FrameLayout.LayoutParams lp =
            new FrameLayout.LayoutParams(
                covers.size() >= 4 ? a.d(27) : -1, covers.size() >= 4 ? a.d(27) : -1);
        if (covers.size() >= 4) {
          lp.leftMargin = a.d((i % 2) * 29);
          lp.topMargin = a.d((i / 2) * 29);
        }
        cover.setLayoutParams(lp);
      }
      LinearLayout copy = (LinearLayout) row.getChildAt(1);
      ((TextView) copy.getChildAt(0)).setText(playlist.name);
      ((TextView) copy.getChildAt(1)).setText(summary(playlist));
      return row;
    }
  }

  static String summary(Playlist playlist) {
    if (playlist.id.equals("new-releases")) return "Latest unfinished episodes · last 2 weeks";
    if (playlist.id.equals("in-progress")) return "Pick up where you left off";
    if (playlist.id.equals("starred")) return "Favorites from your followed shows";
    return playlist.kind.equals("smart")
        ? "Smart playlist · updates automatically"
        : "Your episodes, in your order";
  }

  static void render(MainActivity a) {
    Playlist playlist = a.store.playlists.get(a.playlistId);
    ListView list = a.newList();
    if (playlist == null) {
      a.empty(
          list,
          "Playlist unavailable",
          "Choose a playlist or create a new one.",
          "Playlists",
          () -> a.go("playlists"));
      a.setEpisodes(list, List.of());
      return;
    }
    LinearLayout tools = a.horizontal();
    a.padding(tools, 16, 8, 8, 8);
    TextView playAll = a.playButton("Play all", () -> playAll(a, playlist));
    playAll.setMinWidth(a.d(106));
    tools.addView(playAll, new LinearLayout.LayoutParams(0, -2, 1));
    tools.addView(
        a.icon(
            playlist.kind.equals("smart") ? "filter" : "plus",
            playlist.kind.equals("smart") ? "Smart rules" : "Add episodes",
            () -> {
              if (playlist.kind.equals("smart")) rules(a, playlist);
              else addEpisodes(a, playlist);
            }));
    tools.addView(a.icon("sort", "Sort episodes", () -> sort(a, playlist)));
    LinearLayout header = a.vertical();
    header.addView(tools);
    View divider = a.line();
    LinearLayout.LayoutParams rule = (LinearLayout.LayoutParams) divider.getLayoutParams();
    rule.setMargins(a.d(16), 0, a.d(16), 0);
    header.addView(divider);
    list.addHeaderView(header, null, true);
    TextView more =
        a.button(
            "Load more episodes",
            false,
            () -> {
              a.playlistLimit += 60;
              a.render();
            });
    list.addFooterView(a.fixedRow(more), null, false);
    final int limit = a.playlistLimit;
    a.loadEpisodes(
        list,
        "playlist:" + playlist.id + ":" + limit,
        () -> a.store.playlists.episodes(playlist.id, limit, 0),
        more,
        limit,
        playlist.id.equals("new-releases")
            ? "No new unplayed episodes. Pull down to check your followed feeds."
            : playlist.kind.equals("smart")
                ? "No episodes match these smart rules yet."
                : "Add an episode with the + button.");
  }

  static void create(MainActivity a, Episode episode) {
    Visuals.dialog(a)
        .setTitle("Create playlist")
        .setItems(
            new String[] {"Playlist", "Smart playlist"},
            (d, which) ->
                a.input(
                    which == 0 ? "Playlist name" : "Smart playlist name",
                    "Name",
                    "",
                    name -> {
                      Playlist playlist = a.store.playlists.create(name, which == 1);
                      if (episode != null && which == 0) {
                        a.store.playlists.add(playlist.id, episode.id);
                        a.toast("Added to " + playlist.name);
                      } else {
                        open(a, playlist.id);
                        if (which == 1) rules(a, playlist);
                      }
                    }))
        .show();
  }

  static void addTo(MainActivity a, Episode episode) {
    List<Playlist> choices = new ArrayList<>();
    for (Playlist playlist : a.store.playlists.all())
      if (playlist.kind.equals("manual")) choices.add(playlist);
    String[] names = new String[choices.size() + 1];
    for (int n = 0; n < choices.size(); n++) names[n] = choices.get(n).name;
    names[names.length - 1] = "Create playlist…";
    Visuals.dialog(a)
        .setTitle("Add to playlist")
        .setItems(
            names,
            (d, which) -> {
              if (which == choices.size()) {
                create(a, episode);
                return;
              }
              a.store.playlists.add(choices.get(which).id, episode.id);
              a.toast("Added to " + choices.get(which).name);
            })
        .show();
  }

  static void options(MainActivity a) {
    Playlist playlist = a.store.playlists.get(a.playlistId);
    if (playlist == null) return;
    boolean builtIn = playlist.created == 0;
    List<String> names =
        new ArrayList<>(
            Arrays.asList(
                "Sort by",
                playlist.kind.equals("smart") ? "Smart rules" : "Add episodes",
                "Rename playlist",
                "Add all to queue",
                "Play all",
                "Select episodes to queue"));
    if (!builtIn) names.add("Delete playlist");
    Visuals.dialog(a)
        .setTitle(playlist.name)
        .setItems(
            names.toArray(new String[0]),
            (d, n) -> {
              switch (n) {
                case 0:
                  sort(a, playlist);
                  break;
                case 1:
                  if (playlist.kind.equals("smart")) rules(a, playlist);
                  else addEpisodes(a, playlist);
                  break;
                case 2:
                  a.input(
                      "Playlist name",
                      "Name",
                      playlist.name,
                      value -> {
                        if (!value.isEmpty()) {
                          playlist.name = value;
                          a.store.playlists.save(playlist);
                          a.render();
                        }
                      });
                  break;
                case 3:
                  for (Episode episode : a.store.playlists.episodes(playlist.id, 1000, 0))
                    a.store.enqueue(episode.id, false);
                  a.toast("Added to Up next");
                  break;
                case 4:
                  playAll(a, playlist);
                  break;
                case 5:
                  chooseEpisodesToQueue(a, playlist);
                  break;
                case 6:
                  Visuals.dialog(a)
                      .setTitle("Delete " + playlist.name + "?")
                      .setMessage("Episodes and listening progress will be kept.")
                      .setPositiveButton(
                          "Delete",
                          (x, y) -> {
                            a.store.playlists.delete(playlist.id);
                            a.go("playlists");
                          })
                      .setNegativeButton("Cancel", null)
                      .show();
                  break;
              }
            })
        .show();
  }

  private static void chooseEpisodesToQueue(MainActivity a, Playlist playlist) {
    a.repo.async(() -> a.store.playlists.episodes(playlist.id, a.playlistLimit, 0),
        (episodes, failure) -> {
          if (a.isDestroyed() || a.isFinishing() || !a.page.equals("playlist")
              || !a.playlistId.equals(playlist.id)) return;
          if (failure != null) {
            a.error(failure);
            return;
          }
          if (episodes.isEmpty()) {
            a.toast("This playlist is empty");
            return;
          }
          String[] titles = episodes.stream().map(episode -> episode.title).toArray(String[]::new);
          boolean[] checked = new boolean[titles.length];
          Visuals.dialog(a).setTitle("Select episodes")
              .setMultiChoiceItems(titles, checked, (dialog, index, enabled) -> checked[index] = enabled)
              .setPositiveButton("Add to queue", (dialog, which) -> {
                List<Episode> selected = new ArrayList<>();
                for (int index = 0; index < checked.length; index++)
                  if (checked[index]) selected.add(episodes.get(index));
                if (selected.isEmpty()) return;
                a.repo.async(() -> a.store.appendQueue(selected), (count, error) -> {
                  if (a.isDestroyed() || a.isFinishing()) return;
                  if (error != null) a.error(error);
                  else {
                    a.audio.preload(selected);
                    a.toast(count == 1 ? "Added 1 episode" : "Added " + count + " episodes");
                    if (a.page.equals("queue")) a.reloadVisibleRows();
                  }
                });
              }).setNegativeButton("Cancel", null).show();
        });
  }

  static void sort(MainActivity a, Playlist playlist) {
    List<String> labels =
        new ArrayList<>(
            Arrays.asList(
                "Newest to oldest",
                "Oldest to newest",
                "Shortest to longest",
                "Longest to shortest"));
    if (playlist.kind.equals("manual")) labels.add("Manual order");
    String[] keys = {"newest", "oldest", "shortest", "longest", "manual"};
    Visuals.dialog(a)
        .setTitle("Sort by")
        .setItems(
            labels.toArray(new String[0]),
            (d, n) -> {
              playlist.sort = keys[n];
              a.store.playlists.save(playlist);
              a.render();
            })
        .show();
  }

  private static void playAll(MainActivity a, Playlist playlist) {
    List<Episode> episodes = a.store.playlists.episodes(playlist.id, 1000, 0);
    if (episodes.isEmpty()) {
      a.toast("This playlist has no episodes yet");
      return;
    }
    List<Episode> old = a.store.episodes("queue", null, null, 2000);
    java.util.function.Consumer<Boolean> play = save ->
        a.play(episodes.get(0), () -> {
          if (save) {
            Playlist saved =
                a.store.playlists.create(
                    "Up Next · "
                        + new java.text.SimpleDateFormat("MMM d", Locale.getDefault())
                            .format(new Date()),
                    false);
            for (Episode episode : old) a.store.playlists.add(saved.id, episode.id);
          }
          for (Episode episode : old) a.store.removeQueue(episode.id);
          for (int n = 1; n < episodes.size(); n++) a.store.enqueue(episodes.get(n).id, false);
        });
    if (old.isEmpty()) {
      play.accept(false);
      return;
    }
    Visuals.dialog(a)
        .setTitle("Play this playlist")
        .setItems(
            new String[] {
              "Save current queue, then play", "Replace Up next and play", "Add to end of Up next"
            },
            (d, n) -> {
              if (n == 2) {
                for (Episode episode : episodes) a.store.enqueue(episode.id, false);
                a.toast("Added to Up next");
                return;
              }
              play.accept(n == 0);
            })
        .setNegativeButton("Cancel", null)
        .show();
  }

  private static void addEpisodes(MainActivity a, Playlist playlist) {
    List<Show> shows = a.store.shows();
    if (shows.isEmpty()) {
      a.toast("Follow a show first, or add an episode from search");
      return;
    }
    String[] names = new String[shows.size()];
    for (int n = 0; n < names.length; n++) names[n] = shows.get(n).title;
    Visuals.dialog(a)
        .setTitle("Add episodes from…")
        .setItems(
            names,
            (d, n) -> {
              List<Episode> episodes = a.store.episodes("all", shows.get(n).url, null, 100);
              String[] titles = new String[episodes.size()];
              boolean[] selected = new boolean[episodes.size()];
              for (int at = 0; at < titles.length; at++) titles[at] = episodes.get(at).title;
              Visuals.dialog(a)
                  .setTitle(shows.get(n).title)
                  .setMultiChoiceItems(titles, selected, (x, which, on) -> selected[which] = on)
                  .setPositiveButton(
                      "Add",
                      (x, y) -> {
                        for (int at = 0; at < selected.length; at++)
                          if (selected[at]) a.store.playlists.add(playlist.id, episodes.get(at).id);
                        a.render();
                      })
                  .setNegativeButton("Cancel", null)
                  .show();
            })
        .show();
  }

  private static JSONObject rules(Playlist playlist) {
    try {
      return new JSONObject(playlist.rules);
    } catch (JSONException ignored) {
      return new JSONObject();
    }
  }

  private static void save(MainActivity a, Playlist playlist, JSONObject rules) {
    playlist.rules = rules.toString();
    a.store.playlists.save(playlist);
  }

  static void rules(MainActivity a, Playlist playlist) {
    JSONObject rules = rules(playlist);
    ScrollView scroll = new ScrollView(a);
    LinearLayout content = a.vertical();
    a.padding(content, 20, 4, 20, 12);
    scroll.addView(content);
    SettingsScreen.action(
        a,
        content,
        "Podcasts",
        rules.has("feeds")
            ? rules.optJSONArray("feeds").length() + " selected"
            : "All followed shows",
        () ->
            Visuals.dialog(a)
                .setTitle("Podcasts")
                .setItems(
                    new String[] {"All followed shows", "Choose shows…"},
                    (d, n) -> {
                      if (n == 0) {
                        rules.remove("feeds");
                        save(a, playlist, rules);
                        return;
                      }
                      List<Show> shows = a.store.shows();
                      String[] names = new String[shows.size()];
                      boolean[] chosen = new boolean[shows.size()];
                      Set<String> current = new HashSet<>();
                      JSONArray stored = rules.optJSONArray("feeds");
                      if (stored != null)
                        for (int i = 0; i < stored.length(); i++) current.add(stored.optString(i));
                      for (int i = 0; i < shows.size(); i++) {
                        names[i] = shows.get(i).title;
                        chosen[i] = stored == null || current.contains(shows.get(i).url);
                      }
                      Visuals.dialog(a)
                          .setTitle("Included podcasts")
                          .setMultiChoiceItems(names, chosen, (x, i, on) -> chosen[i] = on)
                          .setPositiveButton(
                              "Save",
                              (x, y) -> {
                                JSONArray feeds = new JSONArray();
                                for (int i = 0; i < chosen.length; i++)
                                  if (chosen[i]) feeds.put(shows.get(i).url);
                                try {
                                  rules.put("feeds", feeds);
                                  save(a, playlist, rules);
                                } catch (JSONException ignored) {
                                }
                              })
                          .setNegativeButton("Cancel", null)
                          .show();
                    })
                .show());
    SettingsScreen.action(
        a,
        content,
        "Episode status",
        rules.optString(
            "status",
            rules.optBoolean("progress")
                ? "In progress"
                : rules.optBoolean("unplayed") ? "Unfinished" : "Any status"),
        () ->
            Visuals.dialog(a)
                .setTitle("Episode status")
                .setItems(
                    new String[] {
                      "Any status", "Unfinished", "Unplayed only", "In progress", "Played"
                    },
                    (d, n) -> {
                      rules.remove("unplayed");
                      rules.remove("played");
                      rules.remove("progress");
                      try {
                        rules.put(
                            "status",
                            new String[] {"any", "unfinished", "unplayed", "progress", "played"}
                                [n]);
                        save(a, playlist, rules);
                      } catch (JSONException ignored) {
                      }
                    })
                .show());
    SettingsScreen.action(
        a,
        content,
        "Release date",
        rules.optInt("days", 0) == 0 ? "Any time" : "Last " + rules.optInt("days") + " days",
        () ->
            Visuals.dialog(a)
                .setTitle("Release date")
                .setItems(
                    new String[] {
                      "Any time",
                      "Last 24 hours",
                      "Last 3 days",
                      "Last week",
                      "Last 2 weeks",
                      "Last month"
                    },
                    (d, n) -> {
                      try {
                        rules.put("days", new int[] {0, 1, 3, 7, 14, 30}[n]);
                        save(a, playlist, rules);
                      } catch (JSONException ignored) {
                      }
                    })
                .show());
    SettingsScreen.action(
        a,
        content,
        "Download status",
        rules.optString("download", "any"),
        () ->
            Visuals.dialog(a)
                .setTitle("Download status")
                .setItems(
                    new String[] {"Any", "Downloaded", "Not downloaded"},
                    (d, n) -> {
                      try {
                        rules.put("download", new String[] {"any", "saved", "not-saved"}[n]);
                        save(a, playlist, rules);
                      } catch (JSONException ignored) {
                      }
                    })
                .show());
    SettingsScreen.action(
        a,
        content,
        "Duration",
        "Minimum and maximum length",
        () ->
            Visuals.dialog(a)
                .setTitle("Duration")
                .setItems(
                    new String[] {"Minimum minutes", "Maximum minutes", "Any duration"},
                    (d, n) -> {
                      if (n == 2) {
                        rules.remove("min_minutes");
                        rules.remove("max_minutes");
                        save(a, playlist, rules);
                        return;
                      }
                      String key = n == 0 ? "min_minutes" : "max_minutes";
                      a.number(
                          "Episode duration",
                          "Minutes (0 = any)",
                          rules.optInt(key),
                          0,
                          1440,
                          value -> {
                            try {
                              rules.put(key, value);
                              save(a, playlist, rules);
                            } catch (JSONException ignored) {
                            }
                          });
                    })
                .show());
    SettingsScreen.action(
        a,
        content,
        "Starred episodes",
        rules.optBoolean("starred") ? "Starred only" : "Any",
        () -> {
          try {
            rules.put("starred", !rules.optBoolean("starred"));
            save(a, playlist, rules);
            a.toast(rules.optBoolean("starred") ? "Starred only" : "Any episodes");
          } catch (JSONException ignored) {
          }
        });
    Visuals.dialog(a)
        .setTitle("Smart rules")
        .setView(scroll)
        .setPositiveButton("Done", (d, n) -> a.render())
        .show();
  }
}
