package app.tempo.podcasts;

import android.content.Context;
import android.view.*;
import android.view.animation.DecelerateInterpolator;
import android.widget.*;

/** Dragging the details moves the sheet without affecting playback or transport controls. */
final class PlayerSheet extends LinearLayout {
  private float downX, downY, startOffset;
  private boolean tracking, dragging, dismissing;
  private ScrollView details;
  private final Runnable minimize;
  private final int slop;

  PlayerSheet(Context context, Runnable minimize) {
    super(context);
    this.minimize = minimize;
    slop = ViewConfiguration.get(context).getScaledTouchSlop();
    setOrientation(VERTICAL);
  }

  void details(ScrollView view) {
    details = view;
  }

  @Override
  public boolean onInterceptTouchEvent(MotionEvent event) {
    if (dismissing) return true;
    if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
      downX = event.getRawX();
      downY = event.getRawY();
      float x = event.getX(), y = event.getY();
      dragging = false;
      // Only the details region: never steal a seekbar, volume, or transport touch.
      tracking =
          details != null
              && y >= details.getTop()
              && y < details.getBottom()
              && x >= details.getLeft()
              && x < details.getRight()
              && details.getScrollY() == 0;
    } else if (event.getActionMasked() == MotionEvent.ACTION_MOVE && tracking) {
      float dx = event.getRawX() - downX, dy = event.getRawY() - downY;
      if (dy > slop * 2 && dy > Math.abs(dx) * 1.4f) {
        animate().cancel();
        startOffset = getTranslationY();
        dragging = true;
        ViewParent parent = getParent();
        if (parent != null) parent.requestDisallowInterceptTouchEvent(true);
        moveTo(dy);
        return true;
      }
      if (dy < -slop || Math.abs(dx) > slop * 2) tracking = false;
    }
    return dragging;
  }

  private void moveTo(float dy) {
    // Raw coordinates are screen-relative. Local coordinates shift when we translate
    // the sheet itself, which used to make subsequent moves pull against the finger.
    setTranslationY(Math.max(0, Math.min(getHeight() * .65f, startOffset + dy)));
  }

  @Override
  public boolean onTouchEvent(MotionEvent event) {
    if (dismissing) return true;
    if (!dragging) return super.onTouchEvent(event);
    float dy = event.getRawY() - downY;
    switch (event.getActionMasked()) {
      case MotionEvent.ACTION_MOVE -> moveTo(dy);
      case MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> {
        boolean committed =
            event.getActionMasked() == MotionEvent.ACTION_UP
                && dy > Math.min(Visuals.dp(getContext(), 64), getHeight() * .22f);
        dragging = false;
        tracking = false;
        ViewParent parent = getParent();
        if (parent != null) parent.requestDisallowInterceptTouchEvent(false);
        if (committed) {
          dismissing = true;
          // Never snap back before building the destination. Finish from the
          // current visual position, then replace the sheet exactly once.
          animate().translationY(getHeight()).setDuration(110)
              .setInterpolator(new DecelerateInterpolator())
              .withEndAction(() -> {
                if (parent != null && getParent() == parent) minimize.run();
              }).start();
        } else {
          animate().translationY(0).setDuration(140)
              .setInterpolator(new DecelerateInterpolator()).start();
        }
      }
      default -> { }
    }
    return true;
  }

  @Override
  protected void onDetachedFromWindow() {
    animate().cancel();
    super.onDetachedFromWindow();
  }
}
