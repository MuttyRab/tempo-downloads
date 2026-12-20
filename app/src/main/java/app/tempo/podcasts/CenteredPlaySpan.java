package app.tempo.podcasts;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.drawable.Drawable;
import android.text.style.ReplacementSpan;

/** Scale with the label's actual font and center against its baseline metrics. */
final class CenteredPlaySpan extends ReplacementSpan {
  private final Drawable drawable;
  CenteredPlaySpan(Drawable drawable) { this.drawable = drawable; }
  private int side(Paint paint) { return Math.round(paint.getTextSize() * .85f); }
  @Override public int getSize(Paint paint, CharSequence text, int start, int end, Paint.FontMetricsInt metrics) {
    if (metrics != null) {
      Paint.FontMetricsInt font = paint.getFontMetricsInt();
      metrics.ascent = font.ascent; metrics.descent = font.descent;
      metrics.top = font.top; metrics.bottom = font.bottom;
    }
    return side(paint) + Math.round(paint.getTextSize() * .3f);
  }
  @Override public void draw(Canvas canvas, CharSequence text, int start, int end, float x,
      int top, int baseline, int bottom, Paint paint) {
    Paint.FontMetricsInt font = paint.getFontMetricsInt();
    int size = side(paint);
    drawable.setBounds(0, 0, size, size);
    canvas.save();
    canvas.translate(x, baseline + (font.ascent + font.descent - size) / 2f);
    drawable.draw(canvas);
    canvas.restore();
  }
}
