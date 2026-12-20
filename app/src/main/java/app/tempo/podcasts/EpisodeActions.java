package app.tempo.podcasts;

import static app.tempo.podcasts.Models.*;

import android.app.Dialog;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.view.*;
import android.widget.*;
import java.util.*;

final class EpisodeActions {
  private EpisodeActions() {}

  static void menu(MainActivity a, Episode raw) {
    Episode stored = a.store.episode(raw.id);
    final Episode e = stored == null ? raw : stored;
    List<String> labels = new ArrayList<>();
    List<Runnable> actions = new ArrayList<>();
    add(labels, actions, "Play episode", () -> a.play(e));
    if (LocalEpisodes.isLocal(e))
      add(labels, actions, "Rename episode", () -> a.renameImportedAudio(e));
    add(labels, actions, "Add to queue", () -> queueMenu(a, e));
    add(labels, actions, "Add to playlist", () -> PlaylistScreen.addTo(a, e));
    add(
        labels,
        actions,
        e.starred ? "Unstar episode" : "Star episode",
        () -> {
          a.store.flag(e.id, "starred", !e.starred);
          a.render();
        });
    add(
        labels,
        actions,
        e.played ? "Mark unplayed" : "Mark played",
        () -> {
          a.store.flag(e.id, "played", !e.played);
          a.render();
        });
    add(labels, actions, e.archived ? "Unarchive episode" : "Archive episode", () -> archive(a, e));
    if (LocalEpisodes.isLocal(e))
      add(labels, actions, "Remove Tempo’s copy", () -> a.removeImportedAudio(e));
    else add(
        labels,
        actions,
        a.audio.peekDownload(e.id) == null ? "Download for offline" : "Download options",
        () -> a.downloadOptions(e));
    add(labels, actions, "Episode notes", () -> a.episodeNotes(e));
    add(labels, actions, "Bookmarks", () -> a.bookmarks(e));
    add(labels, actions, "Chapters", () -> a.showChapters(e));
    add(labels, actions, "Transcript", () -> a.showTranscript(e));
    if (!LocalEpisodes.isLocal(e)) {
      add(labels, actions, "Share episode", () -> a.share(e));
      add(labels, actions, "Show settings", () -> a.showSettings(a.store.show(e.feed)));
    }
    if (a.store.isQueued(e.id)) {
      add(
          labels,
          actions,
          "Move up in Up next",
          () -> {
            a.store.moveQueue(e.id, -1);
            a.render();
          });
      add(
          labels,
          actions,
          "Move down in Up next",
          () -> {
            a.store.moveQueue(e.id, 1);
            a.render();
          });
      add(labels, actions, "Remove from Up next", () -> removeFromQueue(a, e));
    }
    if (a.page.equals("playlist")) {
      Playlist p = a.store.playlists.get(a.playlistId);
      if (p != null && p.kind.equals("manual")) {
        add(
            labels,
            actions,
            "Move up in playlist",
            () -> {
              a.store.playlists.move(p.id, e.id, -1);
              a.render();
            });
        add(
            labels,
            actions,
            "Move down in playlist",
            () -> {
              a.store.playlists.move(p.id, e.id, 1);
              a.render();
            });
        add(
            labels,
            actions,
            "Remove from playlist",
            () -> {
              a.store.playlists.remove(p.id, e.id);
              a.render();
            });
      }
    }
    sheet(a, "Episode actions", e.title, labels.toArray(new String[0]), n -> actions.get(n).run());
  }

  private static void sheet(MainActivity a, String title, String subtitle, String[] labels,
      java.util.function.IntConsumer action) {
    Dialog dialog = new Dialog(a);
    dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
    ScrollView scroll = new ScrollView(a);
    LinearLayout rows = a.vertical();
    a.padding(rows, 0, 10, 0, 12);
    scroll.addView(rows);
    TextView heading = a.heading(title, 20);
    a.padding(heading, 16, 8, 16, 6);
    rows.addView(heading);
    if (!subtitle.isEmpty()) {
      TextView episode = a.text(subtitle, 13, Visuals.MUTED);
      episode.setMaxLines(2);
      episode.setEllipsize(android.text.TextUtils.TruncateAt.END);
      a.padding(episode, 16, 0, 16, 6);
      rows.addView(episode);
    }
    rows.addView(a.line());
    for (int i = 0; i < labels.length; i++) {
      int index = i;
      if (!subtitle.isEmpty() && (i == 3 || i == 7)) rows.addView(a.line());
      TextView row = a.text(labels[i], 15, Visuals.INK);
      row.setTag("sheet:action:" + i);
      row.setGravity(Gravity.CENTER_VERTICAL);
      row.setMinimumHeight(a.d(48));
      a.padding(row, 16, 8, 16, 8);
      row.setBackground(Visuals.insetTouch(a, Color.TRANSPARENT, 10, 6, 2));
      row.setFocusable(true);
      row.setOnClickListener(v -> {
        dialog.dismiss();
        action.accept(index);
      });
      rows.addView(row);
    }
    scroll.setBackground(Visuals.shape(Visuals.SURFACE, 20, a));
    scroll.setClipToOutline(true);
    dialog.setContentView(scroll);
    dialog.setCanceledOnTouchOutside(true);
    Window window = dialog.getWindow();
    window.setGravity(Gravity.BOTTOM);
    window.setDimAmount(.36f);
    WindowManager.LayoutParams attributes = window.getAttributes();
    attributes.y = a.d(8);
    window.setAttributes(attributes);
    window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
    int width = Math.min(a.d(480), a.getResources().getDisplayMetrics().widthPixels - a.d(16));
    int height = a.root.getHeight();
    if (height <= 0) height = a.getResources().getDisplayMetrics().heightPixels;
    scroll.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
        View.MeasureSpec.makeMeasureSpec(height * 4 / 5, View.MeasureSpec.AT_MOST));
    int measuredHeight = scroll.getMeasuredHeight();
    dialog.show();
    window.setLayout(width, measuredHeight);
  }

  private static void add(
      List<String> labels, List<Runnable> actions, String name, Runnable action) {
    labels.add(name);
    actions.add(action);
  }

  static void queueMenu(MainActivity a, Episode e) {
    boolean alreadyQueued = a.store.isQueued(e.id);
    boolean inQueue = a.page.equals("queue");
    String[] actions = inQueue
        ? new String[] {"Move to top", "Move to bottom", "Remove from queue"}
        : alreadyQueued
            ? new String[] {"Play next", "Play last", "Remove from queue"}
            : new String[] {"Play next", "Play last"};
    sheet(a, alreadyQueued || inQueue ? "Up Next" : "Add to queue", "", actions, n -> {
      if (n == 2) removeFromQueue(a, e);
      else queue(a, e, n == 0);
    });
  }

  static void queue(MainActivity a, Episode e, boolean next) {
    a.store.enqueue(e.id, next);
    a.audio.preload(List.of(e));
    a.toast(next ? "Added to front of queue" : "Added to end of queue");
    if (a.page.equals("queue")) a.render();
  }

  static void removeFromQueue(MainActivity a, Episode e) {
    int position = a.store.queuePosition(e.id);
    if (position < 0) return;
    a.store.removeQueue(e.id);
    a.render();
    UndoBar.show(a, "Removed from Up next", () -> {
      a.store.restoreQueuePosition(e.id, position);
      a.render();
    });
  }

  static void swipeQueue(MainActivity a, Episode e) {
    if (a.store.isQueued(e.id)) {
      removeFromQueue(a, e);
    } else {
      boolean next = a.store.prefs.getString("swipe_queue", "next").equals("next");
      a.store.enqueue(e.id, next);
      a.audio.preload(List.of(e));
      a.render();
      UndoBar.show(
          a,
          next ? "Playing next" : "Playing last",
          () -> {
            a.store.removeQueue(e.id);
            a.render();
          });
    }
  }

  static void archive(MainActivity a, Episode raw) {
    Episode e = a.store.episodeSummary(raw.id);
    if (e == null) return;
    int queueAt = a.store.queuePosition(e.id);
    a.store.flag(e.id, "archived", !e.archived);
    a.render();
    UndoBar.show(
        a,
        e.archived ? "Episode unarchived" : "Episode archived",
        () -> {
          a.store.flag(e.id, "archived", e.archived);
          if (queueAt >= 0) a.store.restoreQueuePosition(e.id, queueAt);
          a.render();
        },
        () -> {
          if (!e.archived && a.store.prefs.getBoolean("delete_archived", false)) {
            Episode current = a.currentEpisode();
            if (current == null || !current.id.equals(e.id)) a.audio.removeDownload(e);
          }
        });
  }

  static void swipeLeft(MainActivity a, Episode e) {
    if (a.store.prefs.getString("swipe_left", "archive").equals("archive")) {
      archive(a, e);
      return;
    }
    boolean old = e.starred;
    a.store.flag(e.id, "starred", !old);
    a.render();
    UndoBar.show(
        a,
        old ? "Episode unstarred" : "Episode starred",
        () -> {
          a.store.flag(e.id, "starred", old);
          a.render();
        });
  }
}
