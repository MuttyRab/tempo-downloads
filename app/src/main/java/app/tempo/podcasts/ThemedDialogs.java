package app.tempo.podcasts;

import android.app.AlertDialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.view.View;
import android.view.ViewGroup;
import android.widget.*;
import java.lang.ref.WeakReference;

/** Apply the same semantic palette to native menus, choices and editor dialogs. */
final class ThemedDialogs {
  private static WeakReference<AlertDialog> active = new WeakReference<>(null);

  static boolean isOpen() {
    AlertDialog dialog = active.get();
    return dialog != null && dialog.isShowing();
  }

  static AlertDialog.Builder builder(Context context) {
    return new AlertDialog.Builder(context) {
      @Override public AlertDialog create() {
        AlertDialog dialog = super.create();
        active = new WeakReference<>(dialog);
        // Leave callers' show/dismiss listeners intact (including input validation).
        dialog.getWindow().getDecorView().addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
          @Override public void onViewAttachedToWindow(View view) { view.post(() -> apply(dialog)); }
          @Override public void onViewDetachedFromWindow(View view) {}
        });
        return dialog;
      }
      @Override public AlertDialog show() {
        AlertDialog dialog = create();
        dialog.show();
        apply(dialog);
        return dialog;
      }
    };
  }

  private static void apply(AlertDialog dialog) {
    if (!dialog.isShowing()) return;
    Context c = dialog.getContext();
    dialog.getWindow().setBackgroundDrawable(new android.graphics.drawable.InsetDrawable(
        Visuals.shape(Visuals.SURFACE, 20, c), Visuals.dp(c, 4), Visuals.dp(c, 8),
        Visuals.dp(c, 4), Visuals.dp(c, 4)));
    TextView title = dialog.findViewById(c.getResources().getIdentifier("alertTitle", "id", "android"));
    if (title != null) title.setTextColor(Visuals.INK);
    TextView message = dialog.findViewById(android.R.id.message);
    if (message != null) message.setTextColor(Visuals.INK);
    for (int which : new int[] {AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_NEUTRAL}) {
      Button button = dialog.getButton(which);
      if (button != null) button.setTextColor(Visuals.ACCENT);
    }
    ListView list = dialog.getListView();
    if (list != null) {
      list.setBackgroundColor(Visuals.SURFACE);
      list.setOnScrollListener(new AbsListView.OnScrollListener() {
        @Override public void onScrollStateChanged(AbsListView view, int state) {}
        @Override public void onScroll(AbsListView view, int first, int visible, int total) { tintRows(list); }
      });
      tintRows(list);
    }
    tintEditors(dialog.getWindow().getDecorView());
  }

  private static void tintRows(View view) {
    if (view instanceof TextView) ((TextView) view).setTextColor(Visuals.INK);
    if (view instanceof CheckedTextView)
      ((CheckedTextView) view).setCheckMarkTintList(ColorStateList.valueOf(Visuals.ACCENT));
    if (view instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) view;
      for (int i = 0; i < group.getChildCount(); i++) tintRows(group.getChildAt(i));
    }
  }

  static void tintEditor(EditText editor) {
    editor.setTextColor(Visuals.INK);
    editor.setHintTextColor(Visuals.MUTED);
    editor.setHighlightColor(Visuals.SELECTED);
    if (Build.VERSION.SDK_INT >= 29) {
      Drawable cursor = editor.getTextCursorDrawable();
      if (cursor != null) { cursor = cursor.mutate(); cursor.setTint(Visuals.ACCENT); editor.setTextCursorDrawable(cursor); }
      for (Drawable handle : new Drawable[] {editor.getTextSelectHandle(), editor.getTextSelectHandleLeft(), editor.getTextSelectHandleRight()})
        if (handle != null) handle.setTint(Visuals.ACCENT);
    }
  }

  private static void tintEditors(View view) {
    if (view instanceof EditText) tintEditor((EditText) view);
    if (view instanceof Switch) {
      Switch control = (Switch) view;
      int[][] states = {{android.R.attr.state_checked}, {}};
      control.setThumbTintList(new ColorStateList(states, new int[] {Visuals.ON_PRIMARY, Visuals.SURFACE}));
      control.setTrackTintList(new ColorStateList(states, new int[] {Visuals.PRIMARY, Visuals.LINE}));
    }
    if (view instanceof Spinner) {
      Spinner spinner = (Spinner) view;
      spinner.setPopupBackgroundDrawable(Visuals.shape(Visuals.SURFACE, 14, view.getContext()));
      if (spinner.getSelectedView() instanceof TextView)
        ((TextView) spinner.getSelectedView()).setTextColor(Visuals.INK);
    }
    if (view instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) view;
      for (int i = 0; i < group.getChildCount(); i++) tintEditors(group.getChildAt(i));
    }
  }
}
