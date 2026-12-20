package app.tempo.podcasts;

import static app.tempo.podcasts.Models.*;
import static app.tempo.podcasts.Visuals.*;

import android.app.AlertDialog;
import android.os.Process;
import android.view.*;
import android.widget.*;
import java.util.*;
import java.util.concurrent.*;

/** Local queries have their own reader: network refreshes cannot starve episode search. */
final class SearchScreen {
  private SearchScreen() {}

  private static final ExecutorService READS =
      Executors.newSingleThreadExecutor(
          task -> {
            Thread thread =
                new Thread(
                    () -> {
                      Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
                      task.run();
                    },
                    "Tempo-episode-search");
            thread.setDaemon(true);
            return thread;
          });

  static void options(MainActivity a) {
    Visuals.dialog(a)
        .setTitle("Search options")
        .setItems(
            new String[] {
              "Find podcasts",
              "Search saved episodes",
              "Search show notes · " + (a.searchNotes ? "On" : "Off"),
              "Add RSS feed",
              "Import from Pocket Casts"
            },
            (dialog, which) -> {
              if (which == 3) {
                a.addFeed();
                return;
              }
              if (which == 4) {
                a.importGuide();
                return;
              }
              a.searchScope = which == 0 ? "podcasts" : "episodes";
              if (which == 2) a.searchNotes = !a.searchNotes;
              a.searchLimit = 60;
              a.store.prefs.edit().putString("search_scope", a.searchScope).apply();
              a.render();
            })
        .show();
  }

  static void render(MainActivity a) {
    boolean local = a.searchScope.equals("episodes");
    LinearLayout frame = a.vertical();
    a.padding(frame, 0, 8, 0, 0);
    a.body.addView(frame, new FrameLayout.LayoutParams(-1, -1));
    EditText query =
        a.searchField(
            local ? "Search saved episodes" : "Show name or RSS feed URL",
            local ? a.localQuery : a.searchText);
    query.setMinHeight(a.d(48));
    LinearLayout.LayoutParams field = new LinearLayout.LayoutParams(-1, -2);
    field.setMargins(a.d(16), 0, a.d(16), 0);
    frame.addView(a.searchBar(query), field);
    FrameLayout results = new FrameLayout(a);
    frame.addView(results, new LinearLayout.LayoutParams(-1, 0, 1));
    ListView list = new ListView(a);
    list.setDivider(null);
    list.setItemsCanFocus(true);
    list.setCacheColorHint(android.graphics.Color.TRANSPARENT);
    list.setClipToPadding(false);
    list.setPadding(0, a.d(6), 0, a.d(12));
    results.addView(list, new FrameLayout.LayoutParams(-1, -1));
    a.list = list;
    ScrollView emptyScroll = new ScrollView(a);
    LinearLayout empty = a.vertical();
    a.padding(empty, 16, 14, 16, 14);
    emptyScroll.addView(empty);
    results.addView(emptyScroll, new FrameLayout.LayoutParams(-1, -1));
    TextView message =
        a.text(
            local
                ? "Search the episodes saved in Tempo. No connection needed."
                : "Search for a show, or paste its RSS feed URL.",
            14,
            MUTED);
    message.setLineSpacing(a.d(3), 1);
    empty.addView(message);
    a.gap(empty, 10);
    empty.addView(
        a.button(
            local ? "Find podcasts instead" : "Search your saved episodes",
            false,
            () -> {
              a.searchScope = local ? "podcasts" : "episodes";
              a.store.prefs.edit().putString("search_scope", a.searchScope).apply();
              a.render();
            }));
    list.setEmptyView(emptyScroll);
    if (local) local(a, list, query, message);
    else directory(a, list, query, message);
  }

  private static void local(MainActivity a, ListView list, EditText query, TextView message) {
    MainActivity.EpisodeAdapter adapter = a.new EpisodeAdapter(Collections.emptyList());
    TextView more =
        a.button(
            "Load more results",
            false,
            () -> {
              a.searchLimit = Math.min(2000, a.searchLimit + 60);
              a.render();
            });
    more.setVisibility(View.GONE);
    list.addFooterView(more, null, false);
    list.setAdapter(adapter);
    final Runnable[] pending = {null};
    final boolean[] restoreInitial = {true};
    MainActivity.Changed search =
        value -> {
          a.localQuery = value;
          int generation = ++a.searchGeneration, limit = Math.min(2000, a.searchLimit);
          boolean notes = a.searchNotes;
          if (pending[0] != null) a.handler.removeCallbacks(pending[0]);
          if (value.trim().isEmpty()) {
            adapter.eps.clear();
            adapter.notifyDataSetChanged();
            more.setVisibility(View.GONE);
            message.setText("Search the episodes saved in Tempo. No connection needed.");
            return;
          }
          message.setText("Searching your library…");
          pending[0] =
              () ->
                  READS.execute(
                      () -> {
                        if (generation != a.searchGeneration) return;
                        List<Episode> found;
                        Exception failure = null;
                        try {
                          found =
                              a.store.searchEpisodes(value, Math.min(2000, limit + 1), 0, notes);
                        } catch (Exception error) {
                          found = Collections.emptyList();
                          failure = error;
                        }
                        List<Episode> matches = found;
                        Exception error = failure;
                        a.handler.post(
                            () -> {
                              if (!current(a, generation, "episodes")) return;
                              adapter.eps.clear();
                              adapter.eps.addAll(
                                  matches.subList(0, Math.min(limit, matches.size())));
                              adapter.notifyDataSetChanged();
                              more.setVisibility(matches.size() > limit ? View.VISIBLE : View.GONE);
                              if (restoreInitial[0]) {
                                restoreInitial[0] = false;
                                View focus = a.getCurrentFocus();
                                if (focus == null || focus == a.root)
                                  a.uiMemory.restore(a.renderedKey, a.root, list);
                                else a.uiMemory.restoreList(a.renderedKey, list);
                              }
                              message.setText(
                                  error != null
                                      ? "Couldn’t search the library: " + Repository.message(error)
                                      : "No saved episodes match. Try a title or show name, or"
                                          + " enable show notes in Search options.");
                            });
                      });
          a.handler.postDelayed(pending[0], 150);
        };
    query.addTextChangedListener(
        a.watcher(
            value -> {
              a.searchLimit = 60;
              restoreInitial[0] = false;
              search.changed(value);
            }));
    a.refreshSearch = () -> search.changed(query.getText().toString());
    if (!a.localQuery.trim().isEmpty()) search.changed(a.localQuery);
  }

  private static void directory(MainActivity a, ListView list, EditText query, TextView message) {
    list.setAdapter(a.new ShowAdapter(a.searchResults));
    MainActivity.Changed search =
        value -> {
          a.searchText = value;
          int generation = ++a.searchGeneration;
          if (value.trim().length() < 2) {
            a.searchResults = new ArrayList<>();
            list.setAdapter(a.new ShowAdapter(a.searchResults));
            message.setText("Search for a show, or paste its RSS feed URL.");
            return;
          }
          message.setText("Searching podcasts…");
          a.handler.postDelayed(
              () -> {
                if (!current(a, generation, "podcasts")) return;
                a.repo.async(
                    () -> a.repo.search(value),
                    (found, error) -> {
                      if (!current(a, generation, "podcasts")) return;
                      if (error != null) {
                        message.setText(Repository.message(error));
                        return;
                      }
                      a.searchResults = found;
                      list.setAdapter(a.new ShowAdapter(found));
                      message.setText("No podcasts found. Try the RSS feed URL.");
                    });
              },
              400);
        };
    query.addTextChangedListener(a.watcher(search));
    a.refreshSearch = () -> search.changed(query.getText().toString());
    if (a.searchResults.isEmpty() && a.searchText.trim().length() >= 2)
      search.changed(a.searchText);
  }

  private static boolean current(MainActivity a, int generation, String scope) {
    return !a.isDestroyed()
        && !a.isFinishing()
        && a.page.equals("search")
        && a.searchScope.equals(scope)
        && a.searchGeneration == generation;
  }
}
