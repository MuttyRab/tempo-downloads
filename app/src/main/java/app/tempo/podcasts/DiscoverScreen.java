package app.tempo.podcasts;

import static app.tempo.podcasts.Models.*;
import static app.tempo.podcasts.Visuals.*;

import android.app.AlertDialog;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;
import java.util.*;

final class DiscoverScreen {
  private DiscoverScreen() {}

  static void render(MainActivity a) {
    DiscoveryRepository repository = TempoApp.get().discovery;
    DiscoveryRepository.Snapshot data = repository.snapshot;
    ListView list = a.newList();
    LinearLayout search = a.horizontal();
    search.setMinimumHeight(a.d(48));
    search.setBackground(insetTouch(a, SURFACE, 16, 12, 2));
    a.padding(search, 16, 0, 16, 0);
    search.setContentDescription("Search podcasts");
    search.setFocusable(true);
    search.setOnClickListener(view -> a.findPodcasts());
    Icon searchIcon = new Icon(a, "search", MUTED);
    searchIcon.setFocusable(false);
    searchIcon.setClickable(false);
    searchIcon.setBackground(null);
    searchIcon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
    search.addView(searchIcon, new LinearLayout.LayoutParams(a.d(36), a.d(36)));
    search.addView(a.text("Search podcasts", 14, MUTED), new LinearLayout.LayoutParams(0, -2, 1));
    list.addHeaderView(search, null, true);
    HorizontalScrollView browse = new HorizontalScrollView(a);
    browse.setHorizontalScrollBarEnabled(false);
    LinearLayout chips = a.horizontal();
    a.padding(chips, 12, 2, 12, 2);
    browse.addView(chips);
    List<String> topics = new ArrayList<>();
    topics.add("");
    for (String[] entry : Recommender.TOPICS) topics.add(entry[0]);
    for (String topic : topics) {
      TextView chip =
          a.button(
              topic.isEmpty() ? "For you" : topic,
              topic.equals(a.discoveryTopic),
              () -> {
                a.discoveryTopic = topic;
                if (!topic.isEmpty()) repository.topic(topic, false, a.discoveryChanged);
                a.render();
              });
      boolean selected = topic.equals(a.discoveryTopic);
      chip.setTextColor(selected ? ACCENT : INK);
      chip.setBackground(insetTouch(a, selected ? SELECTED : SOFT, 18, 0, 5));
      LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
      lp.setMargins(a.d(3), 0, a.d(3), 0);
      chips.addView(chip, lp);
    }
    list.addHeaderView(browse, null, false);
    List<Object> rows = new ArrayList<>();
    Set<String> followed = new HashSet<>();
    followed.addAll(repository.profile.followed);
    Set<String> hidden = hidden(a);
    boolean personal = a.store.prefs.getBoolean("recommendations", true);
    List<Show> candidates = new ArrayList<>(data.related);
    candidates.addAll(data.hot);
    candidates.addAll(data.community);
    List<Show> recommended =
        personal ? Recommender.rank(repository.profile, candidates, followed, hidden) : List.of();
    if (!a.discoveryTopic.isEmpty()) {
      rows.add(a.discoveryTopic);
      add(rows, repository.topicResults(a.discoveryTopic), followed, hidden, 24);
      if (rows.size() == 1) rows.add(repository.topicLoading(a.discoveryTopic)
          ? "Finding podcasts…"
          : repository.topicFailed(a.discoveryTopic) ? "Couldn't load this topic. Pull to retry."
          : "No more podcasts in this topic.");
    } else {
      Set<String> seen = new HashSet<>(followed);
      if (!recommended.isEmpty()) {
        rows.add(repository.profile.fromListening ? "Picked for you" : "Based on your shows");
        for (Show show : recommended.subList(0, Math.min(12, recommended.size()))) {
          rows.add(show);
          seen.add(Recommender.key(show.url));
        }
      }
      addSection(rows, "Trending podcasts", data.hot, seen, hidden, 20);
      addSection(rows, "Community favorites", data.community, seen, hidden, 20);
    }
    if (a.discoveryTopic.isEmpty() && rows.isEmpty()) {
      LinearLayout empty = a.vertical();
      a.padding(empty, 16, 16, 16, 16);
      empty.addView(a.title("Discover podcasts", 19));
      a.gap(empty, 8);
      empty.addView(
          a.text(
              PlaybackPriority.isBlocked()
                  ? "The player has the connection. Discovery resumes when your audio buffer is"
                      + " ready."
                  : repository.loading
                      ? "Loading public podcast catalogs…"
                      : data.error.isEmpty()
                          ? "Open a topic or search for a show. Public catalogs load as your"
                              + " connection allows."
                          : data.error,
              14,
              MUTED));
      list.addHeaderView(empty, null, false);
      rows.clear();
    } else if (a.discoveryTopic.isEmpty() && !data.error.isEmpty()) {
      TextView note = a.text(data.error, 12, MUTED);
      a.padding(note, 18, 10, 18, 10);
      list.addHeaderView(note, null, false);
    }
    TextView privacy =
        a.text(
            "Ranked on your device · No listening history uploaded\n"
                + "fyyd + open-source gPodder · Pull down to update",
            11,
            MUTED);
    a.padding(privacy, 18, 16, 18, 16);
    list.addFooterView(privacy, null, false);
    Map<Show, String> subtitles = new IdentityHashMap<>();
    Set<Show> personalShows = new HashSet<>(recommended);
    list.setAdapter(
        new BaseAdapter() {
          public int getCount() {
            return rows.size();
          }

          public Object getItem(int n) {
            return rows.get(n);
          }

          public long getItemId(int n) {
            Object item = rows.get(n);
            return (item instanceof Show ? ((Show) item).url : item.toString()).hashCode();
          }

          public int getViewTypeCount() {
            return 2;
          }

          public int getItemViewType(int n) {
            return getItem(n) instanceof String ? 0 : 1;
          }

          public boolean isEnabled(int n) {
            return getItem(n) instanceof Show;
          }

          public View getView(int n, View recycled, ViewGroup parent) {
            Object value = getItem(n);
            if (value instanceof String) {
              TextView section = recycled instanceof TextView ? (TextView) recycled : a.heading("", 19);
              section.setText((String) value);
              a.padding(section, 16, 14, 16, 4);
              return section;
            }
            Show show = (Show) value;
            LinearLayout row;
            if (recycled instanceof LinearLayout) row = (LinearLayout) recycled;
            else {
              row = a.horizontal();
              a.padding(row, 16, 8, 8, 8);
              row.setBackground(insetTouch(a, SURFACE, 16, 8, 3));
              row.setFocusable(true);
              row.addView(new Cover(a, "", ""), new LinearLayout.LayoutParams(a.d(48), a.d(48)));
              LinearLayout copy = a.vertical();
              a.padding(copy, 12, 0, 0, 0);
              TextView title = a.title("", 15);
              title.setMaxLines(a.getResources().getConfiguration().fontScale >= 1.6f ? 3 : 2);
              title.setEllipsize(TextUtils.TruncateAt.END);
              copy.addView(title);
              a.gap(copy, 3);
              TextView subtitle = a.text("", 12, MUTED);
              subtitle.setMaxLines(2);
              subtitle.setEllipsize(TextUtils.TruncateAt.END);
              copy.addView(subtitle);
              row.addView(copy, new LinearLayout.LayoutParams(0, -2, 1));
              Icon follow = a.icon("plus", "Follow podcast", () -> {});
              follow.setBackground(insetTouch(a, SOFT, 20, 5, 7));
              row.addView(follow);
            }
            row.setTag("discover:" + show.url);
            ((Cover) row.getChildAt(0)).bind(show.title, show.image);
            LinearLayout copy = (LinearLayout) row.getChildAt(1);
            ((TextView) copy.getChildAt(0)).setText(show.title);
            String detail = subtitles.computeIfAbsent(show, candidate ->
                personalShows.contains(candidate) && a.discoveryTopic.isEmpty()
                    ? Recommender.reason(repository.profile, candidate)
                    : candidate.author.isEmpty()
                        ? MainActivity.plain(candidate.description) : candidate.author);
            ((TextView) copy.getChildAt(2)).setText(detail);
            View follow = row.getChildAt(2);
            follow.setContentDescription("Follow " + show.title);
            follow.setOnClickListener(v -> a.follow(show));
            row.setOnClickListener(v -> a.openShow(show));
            row.setOnLongClickListener(
                v -> {
                  Visuals.dialog(a)
                      .setTitle(show.title)
                      .setItems(
                          new String[] {
                            "Follow podcast", "Why this podcast?", "Not interested", "Share podcast"
                          },
                          (d, which) -> {
                            switch (which) {
                              case 0:
                                a.follow(show);
                                break;
                              case 1:
                                a.longText(
                                    "Why this podcast?",
                                    Recommender.reason(repository.profile, show)
                                        + "\n\n"
                                        + "Discovery uses public fyyd and gPodder results. The"
                                        + " ranking happens on this device.");
                                break;
                              case 2:
                                Set<String> hiddenNow = hidden(a);
                                hiddenNow.add(Recommender.key(show.url));
                                a.store
                                    .prefs
                                    .edit()
                                    .putStringSet("discover_hidden", hiddenNow)
                                    .apply();
                                a.render();
                                break;
                              case 3:
                                a.startActivity(
                                    android.content.Intent.createChooser(
                                        new android.content.Intent(
                                                android.content.Intent.ACTION_SEND)
                                            .setType("text/plain")
                                            .putExtra(
                                                android.content.Intent.EXTRA_TEXT,
                                                show.title + "\n" + show.url),
                                        "Share podcast"));
                                break;
                            }
                          })
                      .show();
                  return true;
                });
            return row;
          }
        });
    a.setRefreshNotice(repository.loading);
    repository.load(false, a.discoveryChanged);
  }

  private static Set<String> hidden(MainActivity a) {
    return new HashSet<>(a.store.prefs.getStringSet("discover_hidden", Collections.emptySet()));
  }

  private static void add(
      List<Object> rows, List<Show> shows, Set<String> followed, Set<String> hidden, int limit) {
    Set<String> seen = new HashSet<>();
    int count = 0;
    for (Show show : shows)
      if (!followed.contains(Recommender.key(show.url))
          && !hidden.contains(Recommender.key(show.url))
          && seen.add(Recommender.key(show.url))) {
        rows.add(show);
        if (++count >= limit) break;
      }
  }

  private static void addSection(List<Object> rows, String heading, List<Show> shows,
      Set<String> seen, Set<String> hidden, int limit) {
    List<Object> items = new ArrayList<>();
    add(items, shows, seen, hidden, limit);
    if (items.isEmpty()) return;
    rows.add(heading);
    rows.addAll(items);
    for (Object item : items) seen.add(Recommender.key(((Show) item).url));
  }

  static void reload(MainActivity a) {
    DiscoveryRepository repository = TempoApp.get().discovery;
    if (a.discoveryTopic.isEmpty()) repository.load(true, a.discoveryChanged);
    else repository.topic(a.discoveryTopic, true, a.discoveryChanged);
    if (a.pullRefresh != null) a.pullRefresh.setRefreshing(!PlaybackPriority.isBlocked());
    a.toast(
        PlaybackPriority.isBlocked()
            ? "Discovery refresh waits for the audio buffer"
            : "Updating discovery");
  }

  static void options(MainActivity a) {
    Visuals.dialog(a)
        .setTitle("Discover")
        .setItems(
            new String[] {
              "Refresh catalogs", "Back to all recommendations", "Discovery & privacy settings"
            },
            (d, n) -> {
              if (n == 0) reload(a);
              else if (n == 1) {
                a.discoveryTopic = "";
                reload(a);
              } else {
                a.settingsGroup = "Refresh & discovery";
                a.go("settings");
              }
            })
        .show();
  }
}
