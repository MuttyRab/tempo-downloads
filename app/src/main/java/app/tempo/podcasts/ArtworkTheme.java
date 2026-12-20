package app.tempo.podcasts;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import androidx.core.graphics.ColorUtils;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/** Local, bounded artwork sampling. No HTTP, bitmap decoding, or audio-cache work. */
final class ArtworkTheme {
  static final String CHANGED = "app.tempo.podcasts.ARTWORK_THEME_CHANGED";
  private static final String PREFS = "tempo_artwork_theme";
  private static final int DEFAULT = 0xff6a7785;
  private static volatile String selected = "";
  private static final AtomicReference<Job> pending = new AtomicReference<>();
  private static final AtomicBoolean running = new AtomicBoolean();
  private static final java.util.concurrent.ExecutorService worker =
      Executors.newSingleThreadExecutor(r -> { Thread t = new Thread(r, "tempo-artwork-color"); t.setDaemon(true); return t; });
  private record Job(Context context, String url, Bitmap bitmap) {}

  static int base(Context context) {
    return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        .getInt("color", DEFAULT);
  }

  static void forget(Context context) {
    selected = "";
    pending.set(null);
    context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply();
  }

  static void select(Context context, String url, Bitmap cached) {
    selected = url;
    if (cached != null) imageAvailable(context, url, cached);
  }

  static void imageAvailable(Context context, String url, Bitmap bitmap) {
    if (bitmap == null || !url.equals(selected) || url.isEmpty()) return;
    Context app = context.getApplicationContext();
    if (Models.key(url).equals(app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("key", ""))) return;
    pending.set(new Job(app, url, bitmap));
    schedule();
  }

  private static void schedule() {
    if (!running.compareAndSet(false, true)) return;
    worker.execute(() -> {
      android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
      try {
        for (Job job; (job = pending.getAndSet(null)) != null;) {
          if (!job.url.equals(selected)) continue;
          int color = dominant(job.bitmap);
          if (!job.url.equals(selected)) continue;
          int previous = base(job.context);
          job.context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
              .putInt("color", color).putString("key", Models.key(job.url)).apply();
          if (previous != color) job.context.sendBroadcast(new Intent(CHANGED).setPackage(job.context.getPackageName()));
        }
      } finally {
        running.set(false);
        if (pending.get() != null) schedule();
      }
    });
  }

  static int dominant(Bitmap bitmap) {
    int[] count = new int[4096], red = new int[4096], green = new int[4096], blue = new int[4096];
    int total = 0, allR = 0, allG = 0, allB = 0;
    for (int y = 0; y < 24; y++) for (int x = 0; x < 24; x++) {
      int pixel = bitmap.getPixel(Math.min(bitmap.getWidth() - 1, (2 * x + 1) * bitmap.getWidth() / 48),
          Math.min(bitmap.getHeight() - 1, (2 * y + 1) * bitmap.getHeight() / 48));
      if (Color.alpha(pixel) < 200) continue;
      int r = Color.red(pixel), g = Color.green(pixel), b = Color.blue(pixel);
      total++; allR += r; allG += g; allB += b;
      double[] lab = oklab(pixel);
      if (lab[0] < .15 || lab[0] > .94) continue;
      int bucket = (r >> 4) << 8 | (g >> 4) << 4 | (b >> 4);
      count[bucket]++; red[bucket] += r; green[bucket] += g; blue[bucket] += b;
    }
    int best = -1; double bestScore = -1;
    for (int i = 0; i < count.length; i++) if (count[i] > 0) {
      int color = Color.rgb(red[i] / count[i], green[i] / count[i], blue[i] / count[i]);
      double[] lab = oklab(color);
      double score = count[i] * (.25 + Math.min(1, Math.hypot(lab[1], lab[2]) / .15));
      if (score > bestScore) { best = color; bestScore = score; }
    }
    return bestScore >= 0 ? best : total > 0 ? Color.rgb(allR / total, allG / total, allB / total) : DEFAULT;
  }

  static final class Palette {
    final int bg, gradientTop, gradientMiddle, ink, muted, surface, soft, line, accent, selected, primary, onPrimary;
    Palette(int color, boolean night) {
      double[] lab = oklab(color);
      double chroma = Math.hypot(lab[1], lab[2]);
      double hue = Math.atan2(lab[2], lab[1]);
      double tint = chroma < .015 ? 0 : Math.min(.045, Math.max(.025, chroma * .35));
      double accentChroma = Math.min(.15, chroma < .015 ? 0 : Math.max(.07, chroma));
      bg = lch(night ? .18 : .985, tint * .35, hue);
      gradientTop = lch(night ? .34 : .92, tint * 1.6, hue);
      gradientMiddle = lch(night ? .25 : .97, tint * .7, hue);
      surface = lch(night ? .25 : .995, tint * .6, hue);
      soft = lch(night ? .30 : .95, tint * .7, hue);
      line = lch(night ? .42 : .84, tint * .6, hue);
      selected = lch(night ? .37 : .90, tint * 1.3, hue);
      ink = lch(night ? .97 : .22, tint * .12, hue);
      muted = readable(night ? .83 : .39, tint * .25, hue, night, soft, gradientTop);
      accent = readable(night ? .87 : .41, accentChroma, hue, night, selected, gradientTop);
      double lightness = night ? .55 : .49;
      int fill = lch(lightness, accentChroma, hue);
      while (ColorUtils.calculateContrast(Color.WHITE, fill) < 4.5 && lightness > .2) {
        lightness -= .01;
        fill = lch(lightness, accentChroma, hue);
      }
      primary = fill;
      onPrimary = Color.WHITE;
    }
  }

  private static int readable(double l, double c, double hue, boolean night, int a, int b) {
    int color = lch(l, c, hue);
    while ((ColorUtils.calculateContrast(color, a) < 4.5 || ColorUtils.calculateContrast(color, b) < 4.5)
        && l > .05 && l < .98) {
      l += night ? .01 : -.01;
      color = lch(l, c, hue);
    }
    return color;
  }

  private static double linear(int channel) {
    double v = channel / 255.0;
    return v <= .04045 ? v / 12.92 : Math.pow((v + .055) / 1.055, 2.4);
  }

  static double[] oklab(int color) {
    double r = linear(Color.red(color)), g = linear(Color.green(color)), b = linear(Color.blue(color));
    double l = Math.cbrt(.4122214708 * r + .5363325363 * g + .0514459929 * b);
    double m = Math.cbrt(.2119034982 * r + .6806995451 * g + .1073969566 * b);
    double s = Math.cbrt(.0883024619 * r + .2817188376 * g + .6299787005 * b);
    return new double[] {.2104542553 * l + .793617785 * m - .0040720468 * s,
        1.9779984951 * l - 2.428592205 * m + .4505937099 * s,
        .0259040371 * l + .7827717662 * m - .808675766 * s};
  }

  private static int lch(double lightness, double chroma, double hue) {
    double r = 0, g = 0, b = 0;
    for (int i = 0; i < 12; i++) {
      double a = chroma * Math.cos(hue), c = chroma * Math.sin(hue);
      double l = Math.pow(lightness + .3963377774 * a + .2158037573 * c, 3);
      double m = Math.pow(lightness - .1055613458 * a - .0638541728 * c, 3);
      double s = Math.pow(lightness - .0894841775 * a - 1.291485548 * c, 3);
      r = 4.0767416621 * l - 3.3077115913 * m + .2309699292 * s;
      g = -1.2684380046 * l + 2.6097574011 * m - .3413193965 * s;
      b = -.0041960863 * l - .7034186147 * m + 1.707614701 * s;
      if (Math.min(r, Math.min(g, b)) >= 0 && Math.max(r, Math.max(g, b)) <= 1) break;
      chroma *= .8;
    }
    return Color.rgb(srgb(r), srgb(g), srgb(b));
  }

  private static int srgb(double value) {
    double v = Math.max(0, Math.min(1, value));
    return (int) Math.round(255 * (v <= .0031308 ? 12.92 * v : 1.055 * Math.pow(v, 1 / 2.4) - .055));
  }
}
