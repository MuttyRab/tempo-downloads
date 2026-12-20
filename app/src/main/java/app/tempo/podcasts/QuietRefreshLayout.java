package app.tempo.podcasts;

import android.content.Context;
import android.view.MotionEvent;
import android.view.View;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

/** Retain the familiar pull gesture without drawing an indicator on top of episode artwork. */
final class QuietRefreshLayout extends SwipeRefreshLayout {
  private final Runnable playlistPull;
  private float downX, downY;
  private boolean watching, captured;

  QuietRefreshLayout(Context context, Runnable playlistPull) {
    super(context);
    this.playlistPull = playlistPull;
    setProgressViewOffset(false, -1, 1);
  }

  @Override public boolean onInterceptTouchEvent(MotionEvent event) {
    return playlistPull == null && super.onInterceptTouchEvent(event);
  }

  @Override public boolean dispatchTouchEvent(MotionEvent event) {
    if (playlistPull == null) return super.dispatchTouchEvent(event);
    int action = event.getActionMasked();
    if (action == MotionEvent.ACTION_DOWN) {
      downX = event.getX();
      downY = event.getY();
      captured = false;
      watching = !canChildScrollUp();
    } else if (action == MotionEvent.ACTION_POINTER_DOWN) {
      watching = false;
    } else if (action == MotionEvent.ACTION_MOVE && watching && !captured) {
      float dx = Math.abs(event.getX() - downX), dy = event.getY() - downY;
      int slop = android.view.ViewConfiguration.get(getContext()).getScaledTouchSlop();
      if (dy < -slop || dx > slop && dx > Math.abs(dy)) watching = false;
      else if (dy > slop && dy > dx * 1.4f) {
        captured = true;
        MotionEvent cancel = MotionEvent.obtain(event);
        cancel.setAction(MotionEvent.ACTION_CANCEL);
        super.dispatchTouchEvent(cancel);
        cancel.recycle();
      }
    }
    if (!captured) return super.dispatchTouchEvent(event) || watching;
    if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
      boolean commit = action == MotionEvent.ACTION_UP && watching
          && event.getY() - downY >= Visuals.dp(getContext(), 46)
          && event.getY() - downY > Math.abs(event.getX() - downX) * 1.4f;
      watching = false;
      captured = false;
      if (commit) playlistPull.run();
    }
    return true;
  }

  @Override
  public void setRefreshing(boolean refreshing) {
    super.setRefreshing(false);
  }

  @Override
  protected void onLayout(boolean changed, int l, int t, int r, int b) {
    super.onLayout(changed, l, t, r, b);
    for (int i = 0; i < getChildCount(); i++) {
      View child = getChildAt(i);
      if (child instanceof android.widget.ImageView) child.setAlpha(0);
    }
  }
}
