package app.tempo.podcasts;

import android.content.Context;
import android.graphics.*;
import android.graphics.drawable.*;
import android.os.*;
import android.util.LruCache;
import android.view.*;
import android.widget.*;
import androidx.core.graphics.ColorUtils;
import java.io.*;
import java.util.concurrent.*;
import okhttp3.*;

public final class Visuals {
  public static int BG, GRADIENT_TOP, GRADIENT_MIDDLE, INK, MUTED, SURFACE, SOFT, LINE, ACCENT, SELECTED, PRIMARY, ON_PRIMARY;
  public static boolean dark;
  static android.app.AlertDialog.Builder dialog(Context context) { return ThemedDialogs.builder(context); }
  static boolean hasOpenDialog() { return ThemedDialogs.isOpen(); }
  private static final int[] COVER_COLORS = {
    0xff2E4A3D, 0xffA04C32, 0xff4B5B74, 0xff927348, 0xff66536E
  };

  private static int coverColor(String show) {
    return COVER_COLORS[Math.floorMod(show.hashCode(), COVER_COLORS.length)];
  }

  static GradientDrawable nowPlayingBackground(String show, Bitmap artwork) {
    return appBackground();
  }

  static GradientDrawable appBackground() {
    return new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
        new int[] {GRADIENT_TOP, GRADIENT_MIDDLE, BG});
  }

  static Drawable miniPlayerBackground(Context context) {
    GradientDrawable panel = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
        new int[] {SELECTED, SOFT});
    panel.setCornerRadius(dp(context, 18));
    panel.setStroke(dp(context, 1), LINE);
    GradientDrawable focus = shape(SELECTED, 18, context);
    focus.setStroke(dp(context, 2), ACCENT);
    StateListDrawable state = new StateListDrawable();
    state.addState(new int[] {android.R.attr.state_focused}, focus);
    state.addState(new int[0], panel);
    return new RippleDrawable(android.content.res.ColorStateList.valueOf((INK & 0xffffff) | 0x18000000),
        state, shape(Color.WHITE, 18, context));
  }

  static int miniPlayerColor(String show) {
    return opaqueBlend(SOFT, ACCENT, dark ? .045f : .025f);
  }

  private static int opaqueBlend(int surface, int cover, float amount) {
    return ColorUtils.setAlphaComponent(ColorUtils.blendARGB(surface, cover, amount), 255);
  }

  public static void theme(Context context, boolean night) {
    dark = night;
    ArtworkTheme.Palette palette = new ArtworkTheme.Palette(ArtworkTheme.base(context), night);
    BG = palette.bg; INK = palette.ink; MUTED = palette.muted;
    GRADIENT_TOP = palette.gradientTop; GRADIENT_MIDDLE = palette.gradientMiddle;
    SURFACE = palette.surface; SOFT = palette.soft; LINE = palette.line;
    ACCENT = palette.accent; SELECTED = palette.selected;
    PRIMARY = palette.primary; ON_PRIMARY = palette.onPrimary;
  }

  public static int dp(Context c, float d) {
    return Math.round(d * c.getResources().getDisplayMetrics().density);
  }

  public static GradientDrawable shape(int color, float radius, Context c) {
    GradientDrawable d = new GradientDrawable();
    d.setColor(color);
    d.setCornerRadius(dp(c, radius));
    return d;
  }

  public static Drawable touch(Context c, int color, float radius) {
    GradientDrawable s = shape(color, radius, c);
    GradientDrawable focus = shape(color, radius, c);
    focus.setStroke(dp(c, 2), color == PRIMARY ? ON_PRIMARY : ACCENT);
    StateListDrawable states = new StateListDrawable();
    states.addState(new int[] {android.R.attr.state_focused}, focus);
    states.addState(new int[] {}, s);
    return new RippleDrawable(
        android.content.res.ColorStateList.valueOf(((color == PRIMARY ? ON_PRIMARY : INK) & 0xffffff) | 0x1C000000),
        states,
        shape(Color.WHITE, radius, c));
  }

  static Drawable insetTouch(Context context, int color, int corner, int horizontal, int vertical) {
    return new InsetDrawable(touch(context, color, corner),
        dp(context, horizontal), dp(context, vertical),
        dp(context, horizontal), dp(context, vertical)) {
      @Override public boolean getPadding(Rect padding) {
        padding.setEmpty();
        return false;
      }
    };
  }

  static Drawable tabBackground(Context context) {
    StateListDrawable state = new StateListDrawable();
    GradientDrawable focus = shape(SELECTED, 16, context);
    focus.setStroke(dp(context, 2), ACCENT);
    state.addState(new int[] {android.R.attr.state_focused}, focus);
    state.addState(new int[] {android.R.attr.state_selected}, shape(SELECTED, 16, context));
    state.addState(new int[0], shape(Color.TRANSPARENT, 16, context));
    return new InsetDrawable(state, dp(context, 3), dp(context, 5), dp(context, 3), dp(context, 5));
  }

  static void navIcon(Icon icon, boolean selected) {
    icon.tint = selected ? ACCENT : INK;
    icon.setBackground(null);
    icon.invalidate();
  }

  public static final class Icon extends View {
    public String name;
    private final Paint p = new Paint(3);
    private final Path path = new Path();
    public int tint;
    public boolean filled;
    public float glyphScale = .48f;
    public float strokeWidth = 1.8f;

    public Icon(Context c, String name, int tint) {
      super(c);
      this.name = name;
      this.tint = tint;
      setFocusable(true);
      setClickable(true);
      setContentDescription(name);
      setBackground(touch(c, Color.TRANSPARENT, 12));
    }

    public void setName(String n) {
      if (n.equals(name)) return;
      name = n;
      invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
      super.onDraw(c);
      c.save();
      float size = Math.min(getWidth(), getHeight()) * glyphScale;
      c.translate((getWidth() - size) / 2, (getHeight() - size) / 2);
      c.scale(size / 24, size / 24);
      p.setColor(tint);
      p.setStrokeWidth(strokeWidth);
      p.setStrokeCap(Paint.Cap.ROUND);
      p.setStrokeJoin(Paint.Join.ROUND);
      p.setStyle(Paint.Style.STROKE);
      path.reset();
      if (name.startsWith("rewind:") || name.startsWith("forward:")) {
        boolean back = name.startsWith("rewind:");
        c.save();
        if (!back) c.scale(-1, 1, 12, 12);
        c.drawArc(3, 4, 21, 22, -130, 290, false, p);
        path.moveTo(3, 3);
        path.lineTo(3, 9);
        path.lineTo(9, 8);
        c.drawPath(path, p);
        c.restore();
        p.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        p.setTextSize(8.5f);
        p.setTextAlign(Paint.Align.CENTER);
        p.setStyle(Paint.Style.FILL);
        c.drawText(name.substring(name.indexOf(':') + 1), 12, 16, p);
        c.restore();
        return;
      }
      switch (name) {
        case "profile":
          c.drawCircle(12, 7, 4, p);
          c.drawArc(3, 13, 21, 29, 180, 180, false, p);
          break;
        case "layout":
          c.drawRoundRect(3, 3, 10, 10, 1, 1, p);
          c.drawRoundRect(14, 3, 21, 10, 1, 1, p);
          c.drawRoundRect(3, 14, 10, 21, 1, 1, p);
          c.drawRoundRect(14, 14, 21, 21, 1, 1, p);
          break;
        case "effects":
          c.drawLine(4, 6, 20, 6, p);
          c.drawLine(4, 12, 20, 12, p);
          c.drawLine(4, 18, 20, 18, p);
          c.drawCircle(8, 6, 2, p);
          c.drawCircle(16, 12, 2, p);
          c.drawCircle(10, 18, 2, p);
          break;
        case "sleep":
          path.moveTo(18, 3);
          path.cubicTo(5, -1, 0, 17, 12, 21);
          path.cubicTo(18, 23, 23, 17, 21, 12);
          path.cubicTo(13, 15, 9, 7, 18, 3);
          c.drawPath(path, p);
          break;
        case "notes":
          c.drawRoundRect(4, 2, 20, 22, 2, 2, p);
          for (int y = 7; y < 20; y += 5) c.drawLine(8, y, 16, y, p);
          break;
        case "play":
          p.setStyle(Paint.Style.FILL);
          path.moveTo(7, 3);
          path.lineTo(21, 12);
          path.lineTo(7, 21);
          path.close();
          c.drawPath(path, p);
          break;
        case "pause":
          p.setStyle(Paint.Style.FILL);
          c.drawRoundRect(5, 3, 9, 21, 1, 1, p);
          c.drawRoundRect(15, 3, 19, 21, 1, 1, p);
          break;
        case "search":
          c.drawCircle(10, 10, 6.5f, p);
          c.drawLine(15, 15, 21, 21, p);
          break;
        case "back":
        case "close":
          if (name.equals("back")) {
            path.moveTo(15, 4);
            path.lineTo(7, 12);
            path.lineTo(15, 20);
          } else {
            path.moveTo(5, 5);
            path.lineTo(19, 19);
            path.moveTo(19, 5);
            path.lineTo(5, 19);
          }
          c.drawPath(path, p);
          break;
        case "more":
          p.setStyle(Paint.Style.FILL);
          for (int y = 5; y <= 19; y += 7) c.drawCircle(12, y, 1.6f, p);
          break;
        case "up":
          path.moveTo(5, 15);
          path.lineTo(12, 8);
          path.lineTo(19, 15);
          c.drawPath(path, p);
          break;
        case "down":
          path.moveTo(5, 8);
          path.lineTo(12, 15);
          path.lineTo(19, 8);
          c.drawPath(path, p);
          break;
        case "chevron":
          path.moveTo(8, 4);
          path.lineTo(16, 12);
          path.lineTo(8, 20);
          c.drawPath(path, p);
          break;
        case "next":
          p.setStyle(Paint.Style.FILL);
          path.moveTo(4, 4);
          path.lineTo(16, 12);
          path.lineTo(4, 20);
          path.close();
          c.drawPath(path, p);
          c.drawRect(18, 4, 21, 20, p);
          break;
        case "download":
          path.moveTo(12, 3);
          path.lineTo(12, 16);
          path.moveTo(7, 11);
          path.lineTo(12, 16);
          path.lineTo(17, 11);
          path.moveTo(4, 17);
          path.lineTo(4, 21);
          path.lineTo(20, 21);
          path.lineTo(20, 17);
          c.drawPath(path, p);
          break;
        case "check":
          path.moveTo(4, 12);
          path.lineTo(9, 17);
          path.lineTo(20, 6);
          c.drawPath(path, p);
          break;
        case "plus":
          c.drawLine(12, 4, 12, 20, p);
          c.drawLine(4, 12, 20, 12, p);
          break;
        case "queue":
          for (int y = 5; y < 20; y += 6) c.drawLine(4, y, 15, y, p);
          c.drawLine(19, 13, 19, 21, p);
          c.drawLine(15, 17, 23, 17, p);
          break;
        case "library":
          c.drawRoundRect(3, 4, 8, 20, 1, 1, p);
          c.drawRoundRect(11, 4, 16, 20, 1, 1, p);
          c.drawLine(19, 4, 22, 20, p);
          break;
        case "clock":
          c.drawCircle(12, 12, 9, p);
          path.moveTo(12, 7);
          path.lineTo(12, 12);
          path.lineTo(15, 14);
          c.drawPath(path, p);
          break;
        case "headphones":
        case "listen":
          c.drawArc(3, 3, 21, 21, 180, 180, false, p);
          c.drawRoundRect(2, 11, 7, 21, 2, 2, p);
          c.drawRoundRect(17, 11, 22, 21, 2, 2, p);
          break;
        case "lists":
          c.drawRoundRect(3, 3, 21, 21, 3, 3, p);
          for (int y = 7; y <= 17; y += 5) {
            c.drawCircle(7, y, .7f, p);
            c.drawLine(11, y, 17, y, p);
          }
          break;
        case "smart":
          c.drawLine(4, 6, 13, 6, p);
          c.drawLine(4, 12, 11, 12, p);
          c.drawLine(4, 18, 9, 18, p);
          c.drawLine(17, 9, 17, 21, p);
          c.drawLine(12, 15, 22, 15, p);
          break;
        case "filter":
          c.drawLine(3, 6, 21, 6, p);
          c.drawLine(6, 12, 18, 12, p);
          c.drawLine(10, 18, 14, 18, p);
          break;
        case "sort":
          c.drawLine(5, 4, 5, 20, p);
          c.drawLine(2, 17, 5, 20, p);
          c.drawLine(5, 20, 8, 17, p);
          c.drawLine(12, 6, 22, 6, p);
          c.drawLine(12, 12, 19, 12, p);
          c.drawLine(12, 18, 16, 18, p);
          break;
        case "archive":
          c.drawRect(3, 4, 21, 8, p);
          c.drawRect(5, 8, 19, 21, p);
          c.drawLine(10, 12, 14, 12, p);
          break;
        case "settings":
          // A continuous toothed silhouette and central hole, rather than sun rays.
          for (int i = 0; i < 48; i++) {
            double angle = -Math.PI / 2 + i * Math.PI / 24;
            float radius = i % 6 == 0 || i % 6 == 5 ? 7.5f : 10f;
            float x = 12 + (float) Math.cos(angle) * radius;
            float y = 12 + (float) Math.sin(angle) * radius;
            if (i == 0) path.moveTo(x, y);
            else path.lineTo(x, y);
          }
          path.close();
          c.drawPath(path, p);
          c.drawCircle(12, 12, 3, p);
          break;
        case "star":
          for (int i = 0; i < 10; i++) {
            double a = -Math.PI / 2 + i * Math.PI / 5;
            float r = i % 2 == 0 ? 10 : 4.6f;
            float x = 12 + (float) Math.cos(a) * r, y = 12 + (float) Math.sin(a) * r;
            if (i == 0) path.moveTo(x, y);
            else path.lineTo(x, y);
          }
          path.close();
          c.drawPath(path, p);
          break;
        default:
          p.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
          p.setTextAlign(Paint.Align.CENTER);
          p.setTextSize(name.length() > 2 ? 10 : 12);
          p.setStyle(Paint.Style.FILL);
          c.drawText(name, 12, 16, p);
      }
      c.restore();
    }
  }

  private static final ExecutorService IMAGES = Executors.newFixedThreadPool(2);
  private static final ExecutorService NOW_PLAYING_IMAGE = Executors.newSingleThreadExecutor();

  static Bitmap cachedArtwork(String url) {
    return BITMAPS.get(artworkUrl(url));
  }

  private static final Handler MAIN = new Handler(Looper.getMainLooper());
  private static final LruCache<String, Bitmap> BITMAPS =
      new LruCache<String, Bitmap>(8 * 1024 * 1024) {
        @Override
        protected int sizeOf(String k, Bitmap b) {
          return b.getByteCount();
        }
      };
  private static final java.util.concurrent.ConcurrentHashMap<String, ArtworkWork>
      LOADING = new java.util.concurrent.ConcurrentHashMap<>();

  static String artworkUrl(String url) {
    if (url == null) return "";
    if (url.contains("mzstatic.com/"))
      return url.replaceAll("/[0-9]+x[0-9]+bb[^/]*\\.(jpg|png|webp)", "/300x300bb.jpg");
    return url.startsWith("http://gpodder.net/") ? url.replace("http://", "https://") : url;
  }

  private static byte[] readImage(InputStream input) throws IOException {
    ByteArrayOutputStream output = new ByteArrayOutputStream();
    byte[] buffer = new byte[8192];
    int count;
    while ((count = input.read(buffer)) != -1) {
      if (output.size() + count > 3 * 1024 * 1024) throw new IOException("Artwork too large");
      output.write(buffer, 0, count);
    }
    return output.toByteArray();
  }

  static Bitmap savedArtwork(Context app, String key) {
    File file = new File(new File(app.getFilesDir(), "artwork"), key);
    Bitmap saved = readArtwork(file);
    if (saved != null) return saved;
    File legacy = new File(new File(app.getCacheDir(), "artwork"), key);
    Bitmap previous = readArtwork(legacy);
    if (previous != null) saveArtwork(app, key, previous);
    return previous;
  }

  private static Bitmap readArtwork(File file) {
    if (!file.isFile()) return null;
    try (InputStream stream = new FileInputStream(file)) {
      return decodeArtwork(readImage(stream));
    } catch (IOException unreadable) {
      return null;
    }
  }

  private static Bitmap decodeArtwork(byte[] data) {
    BitmapFactory.Options options = new BitmapFactory.Options();
    options.inJustDecodeBounds = true;
    BitmapFactory.decodeByteArray(data, 0, data.length, options);
    options.inSampleSize = 1;
    while (options.outWidth / options.inSampleSize > 480
        || options.outHeight / options.inSampleSize > 480) options.inSampleSize *= 2;
    options.inJustDecodeBounds = false;
    options.inPreferredConfig = Bitmap.Config.RGB_565;
    return BitmapFactory.decodeByteArray(data, 0, data.length, options);
  }

  private static void saveArtwork(Context app, String key, Bitmap bitmap) {
    File directory = new File(app.getFilesDir(), "artwork");
    if (!directory.isDirectory() && !directory.mkdirs() && !directory.isDirectory()) return;
    android.util.AtomicFile file = new android.util.AtomicFile(new File(directory, key));
    FileOutputStream output = null;
    try {
      output = file.startWrite();
      if (!bitmap.compress(Bitmap.CompressFormat.WEBP, 85, output))
        throw new IOException("Artwork encoding failed");
      file.finishWrite(output);
    } catch (IOException error) {
      file.failWrite(output);
    }
  }

  static synchronized void prioritizeArtwork(Context context, String rawUrl) {
    String url = artworkUrl(rawUrl);
    ArtworkTheme.select(context, url, BITMAPS.get(url));
    if (url.isEmpty() || BITMAPS.get(url) != null) {
      PlaybackPriority.prioritizeArtwork(null);
      return;
    }
    PlaybackPriority.prioritizeArtwork(url);
    ArtworkWork work = artworkWork(context, url);
    NOW_PLAYING_IMAGE.execute(() -> work.run(true));
  }

  private static ArtworkWork artworkWork(Context context, String url) {
    return LOADING.computeIfAbsent(url, key -> new ArtworkWork(context.getApplicationContext(), key));
  }

  private static final class ArtworkWork {
    final Context app;
    final String url;
    final CompletableFuture<Bitmap> result = new CompletableFuture<>();
    final java.util.concurrent.atomic.AtomicBoolean queued = new java.util.concurrent.atomic.AtomicBoolean();
    final java.util.concurrent.atomic.AtomicBoolean running =
        new java.util.concurrent.atomic.AtomicBoolean();

    ArtworkWork(Context app, String url) {
      this.app = app;
      this.url = url;
    }

    void run(boolean dedicated) {
      if (!running.compareAndSet(false, true)) return;
      android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
      Bitmap value = BITMAPS.get(url);
      boolean deferred = false;
      try {
        String key = Models.key(url);
        if (value == null) value = savedArtwork(app, key);
        if (value == null) {
          android.net.ConnectivityManager network = (android.net.ConnectivityManager)
              app.getSystemService(Context.CONNECTIVITY_SERVICE);
          if (network.isActiveNetworkMetered()
              && !TempoApp.get().store.prefs.getBoolean("artwork_mobile", true)) return;
          byte[] data = PlaybackPriority.requestArtwork(url, dedicated,
              new Request.Builder().url(url)
                  .header("User-Agent", "Tempo/1.2 Android podcast reader")
                  .header("Accept", "image/webp,image/jpeg,image/png").build(),
              response -> {
                if (!response.isSuccessful() || response.body() == null)
                  throw new IOException("Artwork unavailable");
                return readImage(response.body().byteStream());
              });
          value = decodeArtwork(data);
          if (value != null) saveArtwork(app, key, value);
        }
      } catch (PlaybackPriority.ArtworkDeferred ignored) {
        deferred = true;
      } catch (Exception ignored) {
      } finally {
        if (deferred) {
          running.set(false);
          IMAGES.execute(() -> run(false));
        } else {
          if (value != null) {
            BITMAPS.put(url, value);
            ArtworkTheme.imageAvailable(app, url, value);
          }
          synchronized (Visuals.class) {
            LOADING.remove(url, this);
            PlaybackPriority.finishArtwork(url);
          }
          result.complete(value);
        }
      }
    }
  }

  public static final class Cover extends View {
    private final Paint p = new Paint(3);
    private String title, url;
    private Bitmap bitmap;
    private java.util.function.Consumer<Bitmap> artworkReady;
    private final RectF rect = new RectF(), destination = new RectF();
    private final Path clip = new Path();
    private int color;
    private Shader placeholder;
    private boolean classicPlaceholder;
    private final Typeface initialTypeface = Typeface.create("sans-serif-medium", Typeface.NORMAL);

    public Cover(Context c, String title, String url) {
      super(c);
      bind(title, url);
    }

    void useClassicPlaceholder() {
      classicPlaceholder = true;
      invalidate();
    }

    public void bind(String title, String url) {
      String nextTitle = title == null ? "" : title;
      String nextUrl = url == null ? "" : url;
      if (nextTitle.equals(this.title) && nextUrl.equals(this.url)) return;
      this.title = nextTitle;
      this.url = nextUrl;
      color = coverColor(this.title);
      placeholder = null;
      setContentDescription(this.title + " cover");
      bitmap = BITMAPS.get(artworkUrl(this.url));
      invalidate();
      if (isAttachedToWindow() && bitmap == null) load();
    }

    void onArtworkReady(java.util.function.Consumer<Bitmap> callback) {
      artworkReady = callback;
      dispatchArtworkReady();
    }

    private void dispatchArtworkReady() {
      if (bitmap != null && artworkReady != null) artworkReady.accept(bitmap);
    }

    @Override
    protected void onAttachedToWindow() {
      super.onAttachedToWindow();
      if (bitmap == null) load();
    }

    private void load() {
      if (url.isEmpty()) return;
      final String requestUrl = artworkUrl(url);
      bitmap = BITMAPS.get(requestUrl);
      if (bitmap != null) {
        invalidate();
        dispatchArtworkReady();
        return;
      }
      java.lang.ref.WeakReference<Cover> target = new java.lang.ref.WeakReference<>(this);
      ArtworkWork work = artworkWork(getContext(), requestUrl);
      work.result.thenAccept(value -> {
        if (value != null) MAIN.post(() -> {
          Cover view = target.get();
          if (view != null && artworkUrl(view.url).equals(requestUrl)) {
            view.bitmap = value;
            view.invalidate();
            if (view.isAttachedToWindow()) view.dispatchArtworkReady();
          }
        });
      });
      if (work.queued.compareAndSet(false, true)) IMAGES.execute(() -> work.run(false));
    }

    private RectF destinationRect(float left, float top, float right, float bottom) {
      destination.set(left, top, right, bottom);
      return destination;
    }

    private void updatePlaceholder() {
      int width = getWidth(), height = getHeight();
      if (width <= 0 || height <= 0) return;
      placeholder = new RadialGradient(width * .12f, height * .08f, Math.max(width, height) * 1.15f,
          new int[] {androidx.core.graphics.ColorUtils.blendARGB(color, Color.WHITE, .19f),
              color, androidx.core.graphics.ColorUtils.blendARGB(color, Color.BLACK, .22f)},
          new float[] {0f, .48f, 1f}, Shader.TileMode.CLAMP);
    }

    @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
      super.onSizeChanged(width, height, oldWidth, oldHeight);
      placeholder = null;
    }

    @Override
    protected void onDraw(Canvas c) {
      super.onDraw(c);
      rect.set(0, 0, getWidth(), getHeight());
      clip.reset();
      int side = Math.min(getWidth(), getHeight());
      float radius = Math.min(dp(getContext(), classicPlaceholder ? 8 : 14), side * .19f);
      clip.addRoundRect(rect, radius, radius, Path.Direction.CW);
      c.save();
      c.clipPath(clip);
      p.setColor(color);
      c.drawRect(rect, p);
      if (bitmap != null) {
        float scale =
            Math.max(
                getWidth() / (float) bitmap.getWidth(), getHeight() / (float) bitmap.getHeight());
        float w = bitmap.getWidth() * scale, h = bitmap.getHeight() * scale;
        c.drawBitmap(
            bitmap,
            null,
            destinationRect(
                (getWidth() - w) / 2,
                (getHeight() - h) / 2,
                (getWidth() + w) / 2,
                (getHeight() + h) / 2),
            p);
      } else if (classicPlaceholder) {
        p.setShader(null);
        p.setColor(color);
        c.drawRect(rect, p);
        for (int ring = 0; ring < 3; ring++) {
          p.setColor(Color.WHITE);
          p.setAlpha(26);
          c.drawCircle(getWidth() * 1.04f, getHeight() * 1.04f, side * (1.02f - ring * .24f), p);
        }
        p.setColor(0xffFFF8EC);
        p.setTypeface(Typeface.DEFAULT_BOLD);
        p.setTextSize(getWidth() * .35f);
        p.setTextAlign(Paint.Align.LEFT);
        c.drawText(title.isEmpty() ? "T" : title.substring(0, title.offsetByCodePoints(0, 1))
            .toUpperCase(java.util.Locale.ROOT), getWidth() * .12f, getHeight() * .43f, p);
      } else {
        p.setAlpha(255);
        if (placeholder == null) updatePlaceholder();
        p.setShader(placeholder);
        c.drawRect(rect, p);
        p.setShader(null);
        p.setColor(0xffFFF8EC);
        p.setTypeface(initialTypeface);
        p.setTextSize(getWidth() * .35f);
        p.setTextAlign(Paint.Align.CENTER);
        c.drawText(
            title.isEmpty() ? "T" : title.substring(0, title.offsetByCodePoints(0, 1))
                .toUpperCase(java.util.Locale.ROOT),
            getWidth() / 2f, getHeight() / 2f - (p.ascent() + p.descent()) / 2f, p);
      }
      c.restore();
    }
  }
}
