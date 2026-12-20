package app.tempo.podcasts;

import static app.tempo.podcasts.Models.*;
import static app.tempo.podcasts.Visuals.*;

import android.app.AlertDialog;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;
import java.util.*;

final class LibraryScreens {
  private LibraryScreens() {}

  static void shows(MainActivity a) {
    ListView list = a.newList();
    boolean grid = a.store.prefs.getBoolean("show_grid", true);
    boolean stack = a.getResources().getConfiguration().fontScale >= 1.6f
        && a.getResources().getConfiguration().screenWidthDp <= 320;
    LinearLayout strip = a.horizontal();
    a.padding(strip, 8, 0, 4, 0);
    TextView folders = a.title("All shows ▾", 14);
    folders.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
    folders.setMinHeight(a.d(48));
    folders.setMaxLines(1);
    folders.setEllipsize(android.text.TextUtils.TruncateAt.END);
    folders.setGravity(Gravity.CENTER_VERTICAL);
    folders.setFocusable(true);
    folders.setBackground(touch(a, android.graphics.Color.TRANSPARENT, 8));
    folders.setOnClickListener(v -> folders(a));
    strip.addView(folders, new LinearLayout.LayoutParams(0, -2, 1));
    TextView episodes =
        a.button(
            "Episodes",
            false,
            () -> {
              a.homeFilter = "inbox";
              a.go("listen");
            });
    episodes.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
    episodes.setBackground(insetTouch(a, SELECTED, 11, 1, 4));
    a.padding(episodes, 12, 0, 12, 0);
    if (!stack) strip.addView(episodes);
    Visuals.Icon layout = a.icon(grid ? "lists" : "layout",
        grid ? "Switch to show list" : "Switch to artwork grid", () -> {
          a.store.prefs.edit().putBoolean("show_grid", !grid).apply();
          a.render();
        });
    layout.setTag("pods:layout");
    layout.setOnLongClickListener(v -> { options(a); return true; });
    strip.addView(layout);
    LinearLayout filterCard;
    if (stack) {
      LinearLayout filters = a.vertical();
      filters.addView(strip);
      episodes.setBackground(insetTouch(a, SOFT, 11, 16, 4));
      a.padding(episodes, 28, 0, 28, 0);
      episodes.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
      filters.addView(episodes, new LinearLayout.LayoutParams(-1, -2));
      filterCard = filters;
    } else filterCard = strip;
    filterCard.setBackground(shape(SURFACE, 14, a));
    LinearLayout bar = a.vertical();
    a.padding(bar, 8, 0, 8, 4);
    bar.addView(filterCard, new LinearLayout.LayoutParams(-1, -2));
    list.addHeaderView(bar, null, true);
    LinearLayout imports = a.vertical();
    a.padding(imports, 8, 0, 8, 4);
    TextView imported = a.button(LocalEpisodes.NAME, false, () -> a.go("imports"));
    imported.setContentDescription("Imported audio, add files for offline listening");
    imports.addView(imported, new LinearLayout.LayoutParams(-1, -2));
    list.addHeaderView(imports, null, true);
    LinearLayout intro = a.vertical();
    a.padding(intro, 16, 14, 16, 16);
    intro.addView(a.heading("Add your first podcast", 23));
    a.gap(intro, 10);
    intro.addView(a.text("Bring your shows over, or add any podcast RSS feed.", 14, MUTED));
    a.gap(intro, 18);
    intro.addView(a.button("Import from Pocket Casts", true, a::importGuide));
    a.gap(intro, 8);
    intro.addView(a.button("Find a podcast", false, a::findPodcasts));
    MainActivity.listRowVisible(intro, false);
    list.addHeaderView(a.fixedRow(intro), null, true);
    String folder = a.store.prefs.getString("library_folder", "");
    if (!folder.isEmpty()) folders.setText(folder + " ▾");
    String order = a.store.prefs.getString("show_order", "title");
    String customOrder = a.store.prefs.getString("show_custom_order", "[]");
    Grid tiles = grid ? new Grid(a, new ArrayList<>()) : null;
    MainActivity.ShowAdapter rows = grid ? null : a.new ShowAdapter(new ArrayList<>());
    list.setAdapter(grid ? tiles : rows);
    a.loadRows(
        "shows:" + folder + ":" + order,
        a.store::shows,
        all -> {
          List<Show> shows = new ArrayList<>(all);
          if (!folder.isEmpty()) shows.removeIf(show -> !folder.equals(show.folder));
          orderShows(shows, order, customOrder);
          MainActivity.listRowVisible(intro, all.isEmpty());
          if (grid) {
            tiles.shows.clear();
            tiles.shows.addAll(shows);
            tiles.notifyDataSetChanged();
          } else {
            rows.shows.clear();
            rows.shows.addAll(shows);
            rows.notifyDataSetChanged();
          }
        });
    a.audio.preloadLibrary();
  }

  private static void folders(MainActivity a) {
    LinkedHashSet<String> folders = new LinkedHashSet<>();
    folders.add("All shows");
    for (Show s : a.store.shows()) if (!s.folder.isEmpty()) folders.add(s.folder);
    String[] labels = folders.toArray(new String[0]);
    Visuals.dialog(a)
        .setTitle("Folders")
        .setItems(
            labels,
            (d, n) -> {
              a.store.prefs.edit().putString("library_folder", n == 0 ? "" : labels[n]).apply();
              a.render();
            })
        .show();
  }

  static void options(MainActivity a) {
    Visuals.dialog(a)
        .setTitle("Library layout & order")
        .setItems(new String[] {
            "Reorder shows", "Sort shows", "Artwork grid", "Show list", "Refresh shows"
        }, (dialog, choice) -> {
          switch (choice) {
            case 0 -> reorder(a);
            case 1 -> chooseSort(a);
            case 2, 3 -> {
              a.store.prefs.edit().putBoolean("show_grid", choice == 2).apply();
              a.render();
            }
            case 4 -> a.refresh();
          }
        }).show();
  }

  private static void chooseSort(MainActivity a) {
    List<String> orders = List.of("custom", "title", "reverse", "latest");
    int current = orders.indexOf(a.store.prefs.getString("show_order", "title"));
    Visuals.dialog(a).setTitle("Show order")
        .setSingleChoiceItems(new String[] {"Custom", "A–Z", "Z–A", "Recently refreshed"},
            current, (dialog, choice) -> {
              dialog.dismiss();
              a.store.prefs.edit().putString("show_order", orders.get(choice)).apply();
              a.render();
            }).show();
  }

  static void orderShows(List<Show> shows, String mode, String customOrder) {
    switch (mode) {
      case "custom" -> {
        Map<String, Integer> rank = new HashMap<>();
        try {
          org.json.JSONArray urls = new org.json.JSONArray(customOrder);
          for (int index = 0; index < urls.length(); index++)
            rank.putIfAbsent(urls.optString(index), index);
        } catch (org.json.JSONException ignored) {
          return;
        }
        shows.sort(Comparator.comparingInt(show -> rank.getOrDefault(show.url, Integer.MAX_VALUE)));
      }
      case "latest" -> shows.sort(Comparator.comparingLong((Show show) -> show.refreshed).reversed());
      case "reverse" -> Collections.reverse(shows);
    }
  }

  private static void reorder(MainActivity a) {
    a.repo.async(a.store::shows, (shows, failure) -> {
      if (!a.page.equals("library") || a.isDestroyed() || a.isFinishing()) return;
      if (failure != null) {
        a.error(failure);
        return;
      }
      if (shows.size() < 2) {
        a.toast("Follow at least two shows to reorder them");
        return;
      }
      orderShows(shows, a.store.prefs.getString("show_order", "title"),
          a.store.prefs.getString("show_custom_order", "[]"));
      ListView list = new ListView(a);
      list.setItemsCanFocus(true);
      list.setDivider(null);
      list.setAdapter(new BaseAdapter() {
        @Override public int getCount() { return shows.size(); }
        @Override public Show getItem(int position) { return shows.get(position); }
        @Override public long getItemId(int position) { return MainActivity.stableId(getItem(position).url); }
        @Override public boolean hasStableIds() { return true; }

        @Override public View getView(int position, View recycled, ViewGroup parent) {
          Show show = getItem(position);
          LinearLayout row = recycled instanceof LinearLayout ? (LinearLayout) recycled : a.horizontal();
          if (row.getChildCount() == 0) {
            a.padding(row, 12, 4, 4, 4);
            row.setMinimumHeight(a.d(52));
            TextView title = a.text("", 14, INK);
            title.setMaxLines(2);
            title.setEllipsize(TextUtils.TruncateAt.END);
            row.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
            row.addView(a.icon("up", "Move up", () -> {}), new LinearLayout.LayoutParams(a.d(48), a.d(48)));
            row.addView(a.icon("down", "Move down", () -> {}), new LinearLayout.LayoutParams(a.d(48), a.d(48)));
          }
          ((TextView) row.getChildAt(0)).setText(show.title);
          for (int direction : new int[] {-1, 1}) {
            View button = row.getChildAt(direction < 0 ? 1 : 2);
            int target = position + direction;
            boolean enabled = target >= 0 && target < shows.size();
            button.setEnabled(enabled);
            button.setAlpha(enabled ? 1f : .3f);
            button.setContentDescription((direction < 0 ? "Move up: " : "Move down: ") + show.title);
            button.setOnClickListener(v -> {
              Collections.swap(shows, position, target);
              notifyDataSetChanged();
              if (target < list.getFirstVisiblePosition() || target > list.getLastVisiblePosition())
                list.smoothScrollToPosition(target);
            });
          }
          return row;
        }
      });
      Visuals.dialog(a)
          .setTitle("Reorder shows")
          .setView(list)
          .setNegativeButton("Cancel", null)
          .setPositiveButton("Save order", (dialog, choice) -> {
            org.json.JSONArray order = new org.json.JSONArray();
            for (Show show : shows) order.put(show.url);
            a.store.prefs.edit().putString("show_custom_order", order.toString())
                .putString("show_order", "custom").apply();
            a.rowSnapshots.keySet().removeIf(key -> key.startsWith("shows:"));
            a.render();
          }).show();
    });
  }

  static void profile(MainActivity a) {
    ScrollView scroll = new ScrollView(a);
    LinearLayout content = a.vertical();
    a.padding(content, 16, 4, 16, 20);
    scroll.addView(content);
    a.body.addView(scroll, new FrameLayout.LayoutParams(-1, -1));
    SettingsScreen.section(a, content, "Your listening");
    SettingsScreen.action(
        a,
        content,
        "Search your episodes",
        "Search your saved library offline",
        "search",
        () -> {
          a.searchScope = "episodes";
          a.go("search");
        });
    collection(a, content, "Downloads", "Saved for offline listening", "downloads", "download");
    collection(a, content, "Starred", "Episodes you want to keep", "starred", "star");
    collection(a, content, "Listening history", "Find a previous episode", "history", "clock");
    collection(a, content, "Archived", "Hidden from smart playlists", "archived", "archive");
    collection(a, content, "In progress", "Pick up where you left off", "continue", "play");
    SettingsScreen.section(a, content, "Playback & library");
    SettingsScreen.action(
        a,
        content,
        "Background playback",
        BackgroundPlayback.status(a),
        "headphones",
        () -> BackgroundPlayback.open(a));
    SettingsScreen.action(
        a,
        content,
        "Import from Pocket Casts",
        "Transfer followed shows with OPML",
        "library",
        a::importGuide);
    SettingsScreen.action(
        a,
        content,
        "Settings",
        "Playback, downloads, appearance and backups",
        "settings",
        () -> a.go("settings"));
    long listened = a.store.prefs.getLong("listened_ms", 0);
    SettingsScreen.action(
        a,
        content,
        "Listening statistics",
        MainActivity.time(listened) + " listened",
        "effects",
        () ->
            a.longText(
                "Listening statistics",
                "Listening time: "
                    + MainActivity.time(listened)
                    + "\nTime saved by faster playback: "
                    + MainActivity.time(
                        Math.max(0, a.store.prefs.getLong("audio_ms", 0) - listened))));
  }

  private static void collection(
      MainActivity a, LinearLayout content, String title, String subtitle, String filter, String icon) {
    SettingsScreen.action(
        a,
        content,
        title,
        subtitle,
        icon,
        () -> {
          a.filter = filter;
          a.go("episodes");
        });
  }

  static void detail(MainActivity a, Episode e) {
    if (e == null) {
      a.toast("Episode unavailable");
      return;
    }
    ScrollView scroll = new ScrollView(a);
    LinearLayout content = a.vertical();
    a.padding(content, 16, a.compact() ? 8 : 16, 16, 24);
    scroll.addView(content);
    a.body.addView(scroll, new FrameLayout.LayoutParams(-1, -1));
    LinearLayout hero = a.horizontal();
    hero.setGravity(Gravity.TOP);
    int art = a.d(a.compact() ? 49 : 76);
    hero.addView(new Cover(a, e.show, e.image), new LinearLayout.LayoutParams(art, art));
    LinearLayout words = a.vertical();
    a.padding(words, 12, 0, 0, 0);
    words.addView(a.heading(e.title, a.compact() ? 19 : 24));
    a.gap(words, 3);
    TextView show = a.text(e.show, 13, MUTED);
    words.addView(show);
    hero.addView(words, new LinearLayout.LayoutParams(0, -2, 1));
    content.addView(hero);
    a.gap(content, a.compact() ? 10 : 16);
    TextView play = a.playButton(e.position > 0 && !e.played
        ? "Resume · " + MainActivity.time(e.position) : "Play episode", () -> a.play(e));
    content.addView(play);
    if (!LocalEpisodes.isLocal(e) && !AudioEngine.adaptive(e)) {
      a.offlineAction = new OfflineAction(a, e, play);
      a.offlineAction.attach(content);
    }
    a.gap(content, 6);
    LinearLayout actions = a.horizontal();
    actions.setBackground(shape(SOFT, 12, a));
    if (!LocalEpisodes.isLocal(e)) actions.addView(
        a.icon("download", "Download episode", () -> a.downloadOptions(e)),
        new LinearLayout.LayoutParams(0, a.d(48), 1));
    actions.addView(
        a.icon("queue", "Add to queue", () -> EpisodeActions.queueMenu(a, e)),
        new LinearLayout.LayoutParams(0, a.d(48), 1));
    actions.addView(
        a.icon(
            "star",
            e.starred ? "Remove star" : "Star episode",
            () -> {
              a.store.flag(e.id, "starred", !e.starred);
              a.render();
            }),
        new LinearLayout.LayoutParams(0, a.d(48), 1));
    actions.addView(
        a.icon("more", "Episode actions", () -> a.episodeMenu(e)),
        new LinearLayout.LayoutParams(0, a.d(48), 1));
    content.addView(actions);
    SettingsScreen.section(a, content, "Show notes");
    String description = MainActivity.plain(e.description);
    TextView notes = a.text(description.isBlank() ? "No show notes available." : description,
        15, description.isBlank() ? MUTED : INK);
    notes.setTextIsSelectable(true);
    notes.setLineSpacing(a.d(4), 1);
    content.addView(notes);
    SettingsScreen.section(a, content, "Episode tools");
    SettingsScreen.action(
        a, content, "Chapters", "Jump to a publisher chapter", () -> a.showChapters(e));
    SettingsScreen.action(
        a, content, "Transcript", "Read the publisher’s transcript", () -> a.showTranscript(e));
    SettingsScreen.action(
        a, content, "Bookmarks", "Save and return to moments", () -> a.bookmarks(e));
    SettingsScreen.action(a, content, "Share episode", "Send an episode link", () -> a.share(e));
    SettingsScreen.action(
        a,
        content,
        "Open podcast",
        e.show,
        () -> {
          Show s = a.store.show(e.feed);
          if (s != null) a.openShow(s);
        });
  }

  private static final class Grid extends BaseAdapter implements UiMemory.Anchors {
    final MainActivity a;
    final List<Show> shows;
    final int columns;

    Grid(MainActivity a, List<Show> shows) {
      this.a = a;
      this.shows = shows;
      columns = a.getResources().getConfiguration().screenWidthDp >= 420 ? 3 : 2;
    }

    @Override
    public int anchorPosition(String anchor) {
      for (int n = 0; n < shows.size(); n++)
        if (anchor.equals("show:" + shows.get(n).url)) return n / columns;
      return -1;
    }

    @Override
    public int getCount() {
      return (shows.size() + columns - 1) / columns;
    }

    @Override
    public Show getItem(int n) {
      return shows.get(n * columns);
    }

    @Override
    public long getItemId(int n) {
      return MainActivity.stableId(getItem(n).url);
    }

    @Override
    public boolean hasStableIds() {
      return true;
    }

    @Override
    public View getView(int position, View recycled, ViewGroup parent) {
      LinearLayout row;
      int size = (a.getResources().getConfiguration().screenWidthDp - 20) / columns - 12;
      if (recycled instanceof LinearLayout) row = (LinearLayout) recycled;
      else {
        row = a.horizontal();
        row.setGravity(Gravity.TOP);
        a.padding(row, 10, 2, 10, 6);
        for (int col = 0; col < columns; col++) {
          LinearLayout cell = a.vertical();
          a.padding(cell, 6, 4, 6, 10);
          cell.setFocusable(true);
          cell.setBackground(touch(a, android.graphics.Color.TRANSPARENT, 12));
          Cover cover = new Cover(a, "", "");
          cover.useClassicPlaceholder();
          cell.addView(cover, new LinearLayout.LayoutParams(-1, a.d(size)));
          TextView name = a.title("", 14);
          name.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
          name.setMaxLines(2);
          name.setEllipsize(TextUtils.TruncateAt.END);
          a.padding(name, 0, 8, 0, 1);
          cell.addView(name, new LinearLayout.LayoutParams(-1, -2));
          TextView author = a.text("", 12, MUTED);
          author.setMaxLines(1);
          author.setEllipsize(TextUtils.TruncateAt.END);
          cell.addView(author, new LinearLayout.LayoutParams(-1, -2));
          row.addView(cell, new LinearLayout.LayoutParams(0, -2, 1));
        }
      }
      row.setTag("show:" + getItem(position).url);
      for (int col = 0; col < columns; col++) {
        LinearLayout cell = (LinearLayout) row.getChildAt(col);
        int at = position * columns + col;
        cell.setVisibility(at < shows.size() ? View.VISIBLE : View.INVISIBLE);
        if (at >= shows.size()) continue;
        Show show = shows.get(at);
        cell.setTag("show-cell:" + show.url);
        cell.setContentDescription("Open " + show.title);
        cell.setOnClickListener(v -> a.openShow(show));
        cell.setOnLongClickListener(
            v -> {
              a.showSettings(show);
              return true;
            });
        ((Cover) cell.getChildAt(0)).bind(show.title, show.image);
        ((TextView) cell.getChildAt(1)).setText(show.title);
        TextView author = (TextView) cell.getChildAt(2);
        author.setText(show.author);
        author.setVisibility(show.author.isEmpty() ? View.GONE : View.VISIBLE);
      }
      return row;
    }
  }
}
