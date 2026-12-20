package app.tempo.podcasts;

import android.view.*;

final class Gestures {
  private Gestures() {}

  static void vertical(View view, Runnable up, Runnable down) {
    GestureDetector detector =
        new GestureDetector(
            view.getContext(),
            new GestureDetector.SimpleOnGestureListener() {
              @Override
              public boolean onDown(MotionEvent event) {
                return true;
              }

              @Override
              public boolean onSingleTapUp(MotionEvent event) {
                view.performClick();
                return true;
              }

              @Override
              public boolean onFling(MotionEvent first, MotionEvent last, float vx, float vy) {
                if (first == null) return false;
                float dx = last.getX() - first.getX(), dy = last.getY() - first.getY();
                if (Math.abs(dy) < Visuals.dp(view.getContext(), 40)
                    || Math.abs(dy) < Math.abs(dx) * 1.3) return false;
                if (dy < 0) up.run();
                else down.run();
                return true;
              }
            });
    view.setOnTouchListener(
        (target, event) -> {
          detector.onTouchEvent(event);
          return true;
        });
  }
}
