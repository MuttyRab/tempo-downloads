package app.tempo.podcasts;

import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.media3.exoplayer.offline.Download;

/** Completion never initiates playback. Only an explicit Play action does. */
@androidx.annotation.OptIn(markerClass=androidx.media3.common.util.UnstableApi.class)
final class OfflineAction {
  private final MainActivity screen;
  private final Models.Episode episode;
  private final TextView play, action, status;
  private final CharSequence normal;
  private Download checked;
  private boolean ready, busy;

  OfflineAction(MainActivity a, Models.Episode e, TextView play) {
    screen = a;
    episode = e;
    this.play = play;
    normal = play.getText();
    action = a.button("Save offline", false, () -> select(false));
    action.setTag("offline:action");
    status = a.text("", 12, Visuals.MUTED);
    status.setTag("offline:status");
    status.setGravity(android.view.Gravity.CENTER);
  }

  void attach(LinearLayout parent) {
    screen.gap(parent, 4);
    parent.addView(action);
    parent.addView(status);
    refresh();
  }

  void saveIfNeeded() { select(true); }

  private void select(boolean justSave) {
    if (busy) return;
    busy = true;
    action.setEnabled(false);
    // Capture the visible action. A download changing state while queued
    // must never turn Save or Cancel into Play (or remove a finished copy).
    String intent = justSave ? "Save offline" : action.getText().toString();
    screen.repo.io.execute(() -> {
      try {
        Download d = screen.audio.download(episode.id);
        if (intent.equals("Play offline") && screen.audio.readyOffline(episode, d)) {
          Models.Episode fresh = screen.store.episodeSummary(episode.id);
          if (fresh == null) return;
          fresh.offlineOnly = true;
          screen.handler.post(() -> {
            if (screen.offlineAction == this && screen.foregroundActive) screen.play(fresh);
          });
        } else if (intent.equals("Cancel save")) {
          if (d != null && d.state != Download.STATE_COMPLETED && d.state != Download.STATE_REMOVING)
            screen.audio.removeDownload(episode);
        } else if ((d == null || d.state == Download.STATE_FAILED)
            && !screen.audio.preparing(episode.id)) {
          screen.audio.addDownload(episode);
        }
      } catch (RuntimeException failure) {
        screen.handler.post(() -> {
          if (screen.offlineAction == this) screen.toast("Couldn’t prepare offline audio");
        });
      } finally {
        screen.handler.post(() -> {
          busy = false;
          if (screen.offlineAction == this) refresh();
        });
      }
    });
  }

  void refresh() {
    Download d = screen.audio.peekDownload(episode.id);
    if (checked != d) {
      checked = d;
      ready = screen.audio.readyOffline(episode, d);
    }
    boolean waiting = screen.audio.preparing(episode.id) || d != null && !ready
        && d.state != Download.STATE_FAILED && d.state != Download.STATE_COMPLETED;
    String label = ready ? "Play offline" : waiting ? "Cancel save" : d == null ? "Save offline"
        : d.state == Download.STATE_FAILED ? "Retry save" : "Check Downloads";
    String message = ready ? "Ready offline" : d != null && d.state == Download.STATE_COMPLETED
        ? "Offline copy incomplete" : d != null ? screen.downloadStatus(d)
        : waiting ? "Queued" : "Save the whole episode first to avoid network pauses.";
    if (!label.contentEquals(action.getText())) action.setText(label);
    if (!message.contentEquals(status.getText())) status.setText(message);
    action.setEnabled(!busy && (d != null || !waiting) && !"Check Downloads".equals(label));
    CharSequence text = waiting ? "Play now" : normal;
    if (!text.toString().contentEquals(play.getText())) play.setText(text);
    String description = waiting ? "Play now by streaming" : normal.toString().trim();
    if (!description.equals(play.getContentDescription())) play.setContentDescription(description);
  }
}
