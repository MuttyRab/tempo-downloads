package app.tempo.podcasts;

import static app.tempo.podcasts.Visuals.*;

import android.os.*;
import android.view.*;
import android.widget.*;

/** One reversible row action; independent timer commits even if its Activity closes. */
final class UndoBar {
  private static final Handler MAIN = new Handler(Looper.getMainLooper());
  private static Runnable pending;
  private static PopupWindow shown;
  private static Runnable undoAction;

  static void undoCurrent() {
    if (undoAction != null) undoAction.run();
  }

  private UndoBar() {}

  static void show(MainActivity a, String label, Runnable undo) {
    show(a, label, undo, () -> {});
  }

  static void show(MainActivity a, String label, Runnable undo, Runnable commit) {
    if (pending != null) {
      MAIN.removeCallbacks(pending);
      pending.run();
    }
    if (shown != null) shown.dismiss();
    LinearLayout row = a.horizontal();
    a.padding(row, 16, 4, 4, 4);
    row.setBackground(shape(SURFACE, 14, a));
    row.setElevation(a.d(8));
    TextView text = a.text(label, 14, INK);
    text.setMaxLines(2);
    row.addView(text, new LinearLayout.LayoutParams(0, -2, 1));
    TextView action = a.button("Undo", false, () -> {});
    action.setTextColor(ACCENT);
    row.addView(action);
    PopupWindow popup =
        new PopupWindow(
            row,
            Math.max(a.d(180), a.getResources().getDisplayMetrics().widthPixels - a.d(24)),
            -2,
            false);
    shown = popup;
    popup.setElevation(a.d(8));
    popup.setOutsideTouchable(false);
    int bottom = a.bottomBar == null || a.bottomBar.getVisibility() != View.VISIBLE
        ? 0 : a.bottomBar.getHeight();
    popup.showAtLocation(
        a.root,
        Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL,
        0,
        bottom + a.d(12));
    Runnable done =
        () -> {
          popup.dismiss();
          if (shown == popup) {
            shown = null;
            pending = null;
            undoAction = null;
          }
          commit.run();
        };
    pending = done;
    MAIN.postDelayed(done, 6000);
    undoAction =
        () -> {
          MAIN.removeCallbacks(done);
          if (pending == done) pending = null;
          popup.dismiss();
          if (shown == popup) shown = null;
          undoAction = null;
          undo.run();
        };
    action.setOnClickListener(v -> undoCurrent());
    row.announceForAccessibility(label + ". Undo available.");
  }
}
