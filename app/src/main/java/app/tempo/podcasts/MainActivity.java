package app.tempo.podcasts;

import static app.tempo.podcasts.Models.*;
import static app.tempo.podcasts.Visuals.*;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.res.Configuration;
import android.graphics.*;
import android.net.Uri;
import android.os.*;
import android.text.*;
import android.text.method.LinkMovementMethod;
import android.view.*;
import android.view.inputmethod.BaseInputConnection;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.media3.common.*;
import androidx.media3.exoplayer.offline.Download;
import androidx.media3.session.*;
import androidx.media3.session.MediaController;
import com.google.common.util.concurrent.ListenableFuture;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.text.*;
import java.util.*;
import org.json.*;

@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
public class MainActivity extends Activity {
  PodStore store;
  Repository repo;
  AudioEngine audio;
  final java.util.concurrent.ExecutorService uiReads =
      java.util.concurrent.Executors.newSingleThreadExecutor();
  private final java.util.concurrent.ExecutorService playbackInit =
      java.util.concurrent.Executors.newSingleThreadExecutor();
  final Map<String, Object> rowSnapshots =
      new LinkedHashMap<String, Object>(16, .75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Object> entry) {
          return size() > 12;
        }
      };
  volatile int dataGeneration;
  boolean playbackConnecting;
  private int playbackConnectionGeneration;
  Runnable reloadContent, pendingRows, refreshSearch;
  boolean listScrolling;
  EpisodeRow revealedQueueRow;
  TextView refreshNotice;
  Episode visibleEpisode;
  String visibleEpisodeId = "";
  Episode pendingPlay;
  AirPodsOnPlay airPodsOnPlay;
  final Handler handler = new Handler(Looper.getMainLooper());
  LinearLayout root, header, mini, nav, bottomBar;
  FrameLayout body;
  ListView list;
  TextView miniTitle, miniMeta, playerTime, playerRemaining, playerStatus;
  Icon miniPlay, playerPlay;
  SeekBar seek;
  final UiMemory uiMemory = new UiMemory();
  final Map<String, String> showQueries =
      new LinkedHashMap<String, String>(32, .75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, String> entry) {
          return size() > 96;
        }
      };
  String renderedKey = null, showOrigin = "library", homeFilter = "inbox";
  boolean feedRefreshPosted = false;
  private View headerRule;
  private LinearLayout miniSlot;
  private String miniEpisodeId;
  private android.content.res.Configuration chromeConfig;
  private int chromeBackground, chromeAccent, appliedArtworkColor;
  boolean keyboardVisible = false, deferredEditorRefresh = false;
  private boolean imeVisibleFromInsets;
  private int bottomSystemInset;
  private final Rect visibleWindow = new Rect();
  private View searchEditorBar;
  String page = "library", previous = "library", feed = "", filter = "inbox", searchText = "";
  boolean busy = false, dragging = false;
  private boolean forcedFeedRefresh, playlistRefreshPending;
  boolean foregroundActive = false;
  String settingsGroup = "", playlistId = "new-releases", searchOrigin = "discover";
  int playlistLimit = 60;
  String queueOrigin = "library";
  androidx.swiperefreshlayout.widget.SwipeRefreshLayout pullRefresh;
  String discoveryTopic = "";
  final Runnable discoveryChanged =
      () -> {
        if (!isFinishing() && !isDestroyed() && page.equals("discover")) requestFeedRefresh();
      };
  final ArrayList<String> showPageStarts = new ArrayList<>();
  String showFilter = "all";
  boolean showSearchVisible = false;
  volatile int searchGeneration = 0;
  String searchScope = "podcasts", localQuery = "";
  int searchLimit = 60;
  boolean searchNotes = false;
  String exportText = "", playerEpisodeId = "";
  private static final int IMPORT_AUDIO = 104;
  private boolean importingAudio;
  private String importAudioMessage = "";
  List<Show> searchResults = new ArrayList<>();
  ListenableFuture<MediaController> controllerFuture;
  MediaController controller;
  final BroadcastReceiver updates =
      new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
          if (ArtworkTheme.CHANGED.equals(i.getAction())) {
            applyArtworkThemeIfSafe();
          } else if (Repository.FEED_UPDATED.equals(i.getAction())) {
            String url = i.getStringExtra("feed");
            if (page.equals("show") && feed.equals(url)
                || page.equals("queue") && i.getBooleanExtra("queue_changed", false)
                || page.equals("listen")
                || page.equals("library")
                || page.equals("playlist")
                || page.equals("playlists")) requestFeedRefresh();
          } else if (i.getBooleanExtra("library", false)
              && (page.equals("playlist") || page.equals("episodes"))) requestFeedRefresh();
          else updatePlayback();
        }
      };

  @Override
  public void onCreate(Bundle state) {
    super.onCreate(state);
    store = TempoApp.get().store;
    repo = TempoApp.get().repository;
    audio = TempoApp.get().audio;
    airPodsOnPlay = new AirPodsOnPlay(getApplicationContext(), store.prefs);
    applyTheme();
    // DecorView receives IME visibility before adjustResize consumes the child insets.
    ViewCompat.setOnApplyWindowInsetsListener(
        getWindow().getDecorView(),
        (view, insets) -> {
          imeVisibleFromInsets = insets.isVisible(WindowInsetsCompat.Type.ime());
          bottomSystemInset = insets.getInsetsIgnoringVisibility(
              WindowInsetsCompat.Type.navigationBars() | WindowInsetsCompat.Type.displayCutout())
              .bottom;
          updateKeyboardVisibility();
          return ViewCompat.onApplyWindowInsets(view, insets);
        });
    searchScope = store.prefs.getString("search_scope", "podcasts");
    if (state != null && state.getLong("historyEpoch", -1) == store.historyEpoch()
        && !store.historyResetPending()) {
      String pendingId = state.getString("pendingPlayId", "");
      if (!pendingId.isEmpty()) pendingPlay = store.episodeSummary(pendingId);
      if (pendingPlay != null) pendingPlay.offlineOnly = state.getBoolean("pendingOffline");
      page = state.getString("page", "library");
      detailId = state.getString("detailId", "");
      detailOrigin = state.getString("detailOrigin", "library");
      feed = state.getString("feed", "");
      filter = state.getString("filter", "inbox");
      ArrayList<String> starts = state.getStringArrayList("showPageStarts");
      if (starts != null) showPageStarts.addAll(starts);
      showFilter = state.getString("showFilter", "all");
      showSearchVisible = state.getBoolean("showSearchVisible", false);
      settingsGroup = state.getString("settingsGroup", "");
      playlistId = state.getString("playlistId", "new-releases");
      playlistLimit = state.getInt("playlistLimit", 60);
      queueOrigin = state.getString("queueOrigin", "library");
      searchOrigin = state.getString("searchOrigin", "discover");
      homeFilter = state.getString("homeFilter", "inbox");
      searchText = state.getString("searchText", "");
      searchScope = state.getString("searchScope", searchScope);
      localQuery = state.getString("localQuery", "");
      searchLimit = state.getInt("searchLimit", 60);
      searchNotes = state.getBoolean("searchNotes", false);
      showOrigin = state.getString("showOrigin", "library");
      uiMemory.decode(state.getString("uiMemory"));
      try {
        JSONObject q = new JSONObject(state.getString("showQueries", "{}"));
        for (Iterator<String> keys = q.keys(); keys.hasNext(); ) {
          String key = keys.next();
          showQueries.put(key, q.optString(key));
        }
        JSONArray results = new JSONArray(state.getString("searchResults", "[]"));
        for (int n = 0; n < results.length(); n++) {
          JSONObject j = results.getJSONObject(n);
          Show s = new Show();
          s.url = j.getString("url");
          s.title = j.optString("title");
          s.author = j.optString("author");
          s.image = j.optString("image");
          searchResults.add(s);
        }
      } catch (JSONException ignored) {
      }
    }
    androidx.core.content.ContextCompat.registerReceiver(
        this, updates, updateFilter(), androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED);
    render();
    handler.postDelayed(
        () -> {
          if (!isDestroyed()) audio.loadDownloadMetadata();
        },
        1800);
    handleIntent(getIntent());
  }

  static final Typeface MEDIUM = Typeface.create("sans-serif-medium", Typeface.NORMAL);

  private void applyTheme() {
    String mode = store.prefs.getString("theme", "light");
    boolean dark =
        mode.equals("dark")
            || mode.equals("system")
                && (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                    == Configuration.UI_MODE_NIGHT_YES;
    theme(this, dark);
    appliedArtworkColor = ArtworkTheme.base(this);
    LauncherIcon.sync(this, mode);
    setTheme(dark ? R.style.Theme_Tempo_Dark : R.style.Theme_Tempo);
    getWindow().setStatusBarColor(GRADIENT_TOP);
    getWindow().setNavigationBarColor(BG);
    getWindow()
        .getDecorView()
        .setSystemUiVisibility(
            dark
                ? 0
                : View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                    | (Build.VERSION.SDK_INT >= 26 ? View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR : 0));
  }

  private void applyArtworkThemeIfSafe() {
    if (appliedArtworkColor == ArtworkTheme.base(this) || !foregroundActive || root == null
        || keyboardVisible || root.findFocus() instanceof EditText || listScrolling || dragging
        || Visuals.hasOpenDialog()) return;
    applyTheme();
    render();
  }

  @Override
  protected void onStart() {
    super.onStart();
    if (pendingPlay != null) audio.networkPriority(true);
    // A library launch should not initialize ExoPlayer and scan audio caches.
    if (PlaybackService.active != null
        || pendingPlay != null
        || !store.prefs.getString("current", "").isEmpty()) connectPlayback();
    handler.post(ticker);
    foregroundActive = true;
    applyArtworkThemeIfSafe();
    handler.postDelayed(liveUpdates, 1000);
  }

  private void connectPlayback() {
    if (controllerFuture != null) {
      if (!controllerFuture.isDone()) return;
      try {
        if (controllerFuture.get().isConnected()) return;
      } catch (Exception ignored) {
        // A failed or cancelled bind must not permanently swallow later Play taps.
      }
      MediaController.releaseFuture(controllerFuture);
      controllerFuture = null;
      controller = null;
    }
    if (playbackConnecting) return;
    playbackConnecting = true;
    int generation = ++playbackConnectionGeneration;
    playbackInit.execute(
        () -> {
          try {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_DEFAULT);
            audio.streaming();
            audio.downloads();
            handler.post(
                () -> {
                  if (isDestroyed() || generation != playbackConnectionGeneration) return;
                  playbackConnecting = false;
                  controllerFuture =
                      new MediaController.Builder(
                              this,
                              new SessionToken(
                                  this, new ComponentName(this, PlaybackService.class)))
                          .buildAsync();
                  ListenableFuture<MediaController> attempt = controllerFuture;
                  attempt.addListener(
                      () -> {
                        if (isDestroyed() || controllerFuture != attempt) {
                          MediaController.releaseFuture(attempt);
                          return;
                        }
                        try {
                          controller = attempt.get();
                          updatePlayback();
                          if (pendingPlay != null) {
                            Episode requested = pendingPlay;
                            pendingPlay = null;
                            startEpisode(requested);
                          }
                        } catch (Exception e) {
                          controllerFuture = null;
                          controller = null;
                          releaseUnusedPlaybackPriority();
                          toast("Couldn’t connect to playback. Tap Play to retry.");
                        }
                      },
                      this::runOnUiThread);
                });
          } catch (Exception failure) {
            handler.post(
                () -> {
                  if (isDestroyed() || generation != playbackConnectionGeneration) return;
                  playbackConnecting = false;
                  releaseUnusedPlaybackPriority();
                  pendingPlay = null;
                  error(failure);
                });
          }
        });
  }

  @Override
  protected void onStop() {
    foregroundActive = false;
    playbackConnectionGeneration++;
    playbackConnecting = false;
    handler.removeCallbacks(liveUpdates);
    handler.removeCallbacks(ticker);
    if (controllerFuture != null) MediaController.releaseFuture(controllerFuture);
    controller = null;
    controllerFuture = null;
    releaseUnusedPlaybackPriority();
    super.onStop();
  }

  @Override
  protected void onDestroy() {
    airPodsOnPlay.clear();
    releaseUnusedPlaybackPriority();
    searchGeneration++;
    dataGeneration++;
    uiReads.shutdownNow();
    playbackInit.shutdownNow();
    handler.removeCallbacksAndMessages(null);
    unregisterReceiver(updates);
    super.onDestroy();
  }

  private void releaseUnusedPlaybackPriority() {
    PlaybackService playback = PlaybackService.active;
    if (pendingPlay != null && (playback == null || !playback.wantsPlayback()))
      audio.networkPriority(false);
  }

  final Runnable liveUpdates =
      new Runnable() {
        public void run() {
          if (!foregroundActive) return;
          if (store.prefs.getBoolean("live_updates", true)
              && !busy
              && !PlaybackPriority.isBlocked()) {
            long last = store.prefs.getLong("foreground_refresh", 0),
                interval = store.prefs.getInt("live_refresh_minutes", 1) * 60000L;
            if (System.currentTimeMillis() - last >= interval) refreshFeeds(false, false);
          }
          handler.postDelayed(this, 15000);
        }
      };

  private IntentFilter updateFilter() {
    IntentFilter f = new IntentFilter("app.tempo.podcasts.UPDATE");
    f.addAction(Repository.FEED_UPDATED);
    f.addAction(ArtworkTheme.CHANGED);
    return f;
  }

  private String screenKey() {
    return page
        + "|"
        + (page.equals("show")
            ? feed + "|" + showFilter + "|" + showOldest() + "|" + showPageStart()
            : page.equals("listen")
                ? homeFilter
                : page.equals("playlist")
                    ? playlistId
                    : page.equals("settings")
                        ? settingsGroup
                        : page.equals("episodes")
                            ? filter
                            : page.equals("player")
                                ? playerEpisodeId
                                : page.equals("search") ? searchScope : "");
  }

  private void requestFeedRefresh() {
    if (feedRefreshPosted) return;
    feedRefreshPosted = true;
    String key = screenKey();
    handler.postDelayed(
        () -> {
          feedRefreshPosted = false;
          if (screenKey().equals(key) && !isFinishing()) {
            if (root != null && root.findFocus() instanceof EditText) deferredEditorRefresh = true;
            else reloadVisibleRows();
          }
        },
        250);
  }

  @Override
  public void onSaveInstanceState(Bundle out) {
    uiMemory.capture(renderedKey, root, list);
    super.onSaveInstanceState(out);
    out.putLong("historyEpoch", store.historyEpoch());
    if (pendingPlay != null) {
      out.putString("pendingPlayId", pendingPlay.id);
      out.putBoolean("pendingOffline", pendingPlay.offlineOnly);
    }
    out.putString("page", page);
    out.putString("detailId", detailId);
    out.putString("detailOrigin", detailOrigin);
    out.putString("feed", feed);
    out.putString("filter", filter);
    out.putStringArrayList("showPageStarts", new ArrayList<>(showPageStarts));
    out.putString("showFilter", showFilter);
    out.putBoolean("showSearchVisible", showSearchVisible);
    out.putString("settingsGroup", settingsGroup);
    out.putString("playlistId", playlistId);
    out.putInt("playlistLimit", playlistLimit);
    out.putString("queueOrigin", queueOrigin);
    out.putString("searchOrigin", searchOrigin);
    out.putString("homeFilter", homeFilter);
    out.putString("showOrigin", showOrigin);
    out.putString("searchText", searchText);
    out.putString("searchScope", searchScope);
    out.putString("localQuery", localQuery);
    out.putInt("searchLimit", searchLimit);
    out.putBoolean("searchNotes", searchNotes);
    out.putString("uiMemory", uiMemory.encode());
    out.putString("showQueries", new JSONObject(showQueries).toString());
    JSONArray results = new JSONArray();
    for (Show s : searchResults)
      try {
        results.put(
            new JSONObject()
                .put("url", s.url)
                .put("title", s.title)
                .put("author", s.author)
                .put("image", s.image));
      } catch (JSONException ignored) {
      }
    out.putString("searchResults", results.toString());
  }

  @Override
  protected void onNewIntent(Intent i) {
    super.onNewIntent(i);
    setIntent(i);
    handleIntent(i);
  }

  private void handleIntent(Intent i) {
    if (Intent.ACTION_SEND.equals(i.getAction())) {
      Uri uri =
          Build.VERSION.SDK_INT >= 33
              ? i.getParcelableExtra(Intent.EXTRA_STREAM, Uri.class)
              : i.getParcelableExtra(Intent.EXTRA_STREAM);
      if (uri != null) importFile(uri, false);
    }
  }

  final Runnable ticker =
      new Runnable() {
        @Override
        public void run() {
          applyArtworkThemeIfSafe();
          updatePlayback();
          handler.postDelayed(this, 1000);
        }
      };

  boolean compact() {
    return getResources().getConfiguration().screenHeightDp < 500;
  }

  int d(float n) {
    return dp(this, n);
  }

  TextView text(String value, float size, int color) {
    TextView t = new TextView(this);
    t.setText(value);
    t.setTextSize(size);
    t.setTextColor(color);
    t.setFontFeatureSettings("kern");
    return t;
  }

  TextView heading(String value, float size) {
    TextView t = title(value, size);
    ViewCompat.setAccessibilityHeading(t, true);
    return t;
  }

  TextView title(String value, float size) {
    TextView t = text(value, size, INK);
    t.setTypeface(size < 18 ? MEDIUM : Typeface.DEFAULT_BOLD);
    if (size >= 20) t.setLetterSpacing(-.022f);
    t.setLineSpacing(0, 1.05f);
    return t;
  }

  LinearLayout vertical() {
    LinearLayout v = new LinearLayout(this);
    v.setOrientation(LinearLayout.VERTICAL);
    return v;
  }

  LinearLayout horizontal() {
    LinearLayout v = new LinearLayout(this);
    v.setOrientation(LinearLayout.HORIZONTAL);
    v.setGravity(Gravity.CENTER_VERTICAL);
    return v;
  }

  void padding(View v, int l, int t, int r, int b) {
    v.setPadding(d(l), d(t), d(r), d(b));
  }

  View line() {
    View v = new View(this);
    v.setBackgroundColor(LINE);
    v.setLayoutParams(new LinearLayout.LayoutParams(-1, 1));
    return v;
  }

  TextView button(String value, boolean primary, Runnable action) {
    TextView b = text(value, 14, primary ? ON_PRIMARY : INK);
    b.setTypeface(MEDIUM);
    b.setGravity(Gravity.CENTER);
    b.setMinHeight(d(48));
    padding(b, 14, 4, 14, 4);
    b.setTag("button:" + value);
    b.setFocusable(true);
    b.setClickable(true);
    b.setBackground(touch(this, primary ? PRIMARY : SOFT, 14));
    b.setOnClickListener(v -> action.run());
    return b;
  }

  TextView playButton(String value, Runnable action) {
    TextView button = button(value, true, action);
    android.content.res.Configuration config = getResources().getConfiguration();
    if (config.screenWidthDp >= 280 || config.fontScale < 1.5f) {
      android.graphics.drawable.Drawable mark = getDrawable(R.drawable.ic_play_button).mutate();
      mark.setTint(ON_PRIMARY);
      android.text.SpannableString label = new android.text.SpannableString(" " + value);
      label.setSpan(new CenteredPlaySpan(mark),
          0, 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
      button.setText(label);
      button.setContentDescription(value);
    }
    return button;
  }

  Icon icon(String name, String desc, Runnable click) {
    Icon i = new Icon(this, name, INK);
    i.setContentDescription(desc);
    i.setTag("action:" + desc);
    i.setLayoutParams(new LinearLayout.LayoutParams(d(44), d(48)));
    i.setOnClickListener(v -> click.run());
    return i;
  }

  void gap(LinearLayout v, int h) {
    View s = new View(this);
    v.addView(s, new LinearLayout.LayoutParams(1, d(h)));
  }

  void go(String p) {
    deferredEditorRefresh = false;
    if (p.equals("search") && !page.equals("search")) searchOrigin = page;
    if (p.equals("queue") && page.equals("player") && previous.equals("queue")) {
      page = "queue";
      render();
      return;
    }
    if (p.equals("queue") && !page.equals("queue")) queueOrigin = page;
    if (!p.equals("player") && !p.equals("queue")) previous = page;
    page = p;
    render();
  }

  void render() {
    uiMemory.capture(renderedKey, root, list);
    dataGeneration++;
    reloadContent = null;
    refreshSearch = null;
    pendingRows = null;
    listScrolling = false;
    closeQueueSwipe();
    refreshNotice = null;
    searchEditorBar = null;
    list = null;
    pullRefresh = null;
    seek = null;
    playerPlay = null;
    offlineAction = null;
    android.content.res.Configuration config = getResources().getConfiguration();
    boolean retainChrome = bottomBar != null && !page.equals("player")
        && chromeBackground == BG && chromeAccent == ACCENT && config.equals(chromeConfig);
    if (root == null) {
      root = vertical();
      root.setFocusableInTouchMode(true);
      setContentView(root);
      root.getViewTreeObserver().addOnGlobalLayoutListener(this::updateKeyboardVisibility);
      ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
        if (Build.VERSION.SDK_INT >= 35) {
          androidx.core.graphics.Insets system =
              insets.getInsets(WindowInsetsCompat.Type.systemBars());
          androidx.core.graphics.Insets ime = insets.getInsets(WindowInsetsCompat.Type.ime());
          v.setPadding(system.left, system.top, system.right, Math.max(system.bottom, ime.bottom));
        }
        updateKeyboardChrome();
        return insets;
      });
    } else if (retainChrome) {
      root.removeViews(0, root.indexOfChild(bottomBar));
    } else root.removeAllViews();
    if (!retainChrome) {
      bottomBar = null;
      miniSlot = null;
      mini = null;
      miniPlay = null;
      miniTitle = null;
      miniMeta = null;
      nav = null;
      miniEpisodeId = null;
    }
    root.setBackground(appBackground());
    root.requestFocus();
    header = new RefreshHeader(this, this::refreshPage);
    padding(header, 16, 0, 8, 0);
    int viewportHeight = getResources().getConfiguration().screenHeightDp;
    header.setMinimumHeight(d(page.equals("player") && viewportHeight < 380
        ? 48 : compact() ? 54 : 62));
    root.addView(header, 0, new LinearLayout.LayoutParams(-1, -2));
    boolean sub =
        page.equals("player")
            || page.equals("queue")
            || page.equals("show")
            || page.equals("episodes")
            || page.equals("imports")
            || page.equals("settings")
            || page.equals("detail")
            || page.equals("playlist")
            || page.equals("search");
    if (sub) {
      padding(header, 4, 0, 8, 0);
      header.addView(
          icon(
              page.equals("player") ? "down" : "back",
              page.equals("player") ? "Minimize player" : "Go back",
              this::back));
    }
    String heading =
        switch (page) {
          case "listen" -> "Tempo";
          case "library" -> "Podcasts";
          case "imports" -> LocalEpisodes.NAME;
          case "discover" -> "Discover";
          case "search" -> searchScope.equals("episodes") ? "Search episodes" : "Find podcasts";
          case "playlists" -> "Playlists";
          case "playlist" ->
              store.playlists.get(playlistId) == null
                  ? "Playlist"
                  : store.playlists.get(playlistId).name;
          case "queue" -> "Up next";
          case "profile" -> "Profile";
          case "detail" -> "Episode";
          case "settings" -> settingsGroup.isEmpty() ? "Settings" : settingsGroup;
          case "player" ->
              getResources().getConfiguration().fontScale > 1.5f
                      && getResources().getConfiguration().screenWidthDp < 280
                  ? "Player"
                  : "Now playing";
          case "show" -> store.show(feed) == null ? "Podcast" : store.show(feed).title;
          case "episodes" ->
              switch (filter) {
                case "downloads" -> "Downloads";
                case "archived" -> "Archived";
                case "starred" -> "Starred";
                case "history" -> "History";
                case "continue" -> "Continue listening";
                default -> "Episodes";
              };
          default -> "Tempo";
        };
    boolean largeText = getResources().getConfiguration().fontScale >= 1.6f;
    boolean narrowTitle = largeText && page.equals("library")
        && getResources().getConfiguration().screenWidthDp < 280;
    TextView headingView = heading(narrowTitle ? "Shows" : heading,
        largeText ? sub ? 16 : 19 : sub ? 21 : compact() ? 24 : 28);
    if (page.equals("library")) {
      headingView.setTextSize(largeText ? 19 : compact() ? 24 : 28);
      headingView.setTypeface(Typeface.DEFAULT_BOLD);
    }
    if (narrowTitle) {
      headingView.setContentDescription(heading);
      if (getResources().getConfiguration().screenWidthDp <= 230) {
        headingView.setTextSize(16);
        headingView.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
      }
    }
    if (page.equals("player")) {
      headingView.setGravity(Gravity.CENTER);
      headingView.setTextSize(largeText ? 13 : 14);
      headingView.setTypeface(MEDIUM);
      headingView.setLetterSpacing(0f);
      headingView.setTextColor(MUTED);
    }
    headingView.setMaxLines(1);
    headingView.setEllipsize(TextUtils.TruncateAt.END);
    if (largeText && sub && getResources().getConfiguration().screenHeightDp >= 370)
      headingView.setMaxLines(2);
    header.addView(headingView, new LinearLayout.LayoutParams(0, -2, 1));
    if (page.equals("listen")) {
      header.addView(icon("search", "Search podcasts", this::findPodcasts));
      header.addView(icon("more", "Library and import options", this::globalMenu));
    } else if (page.equals("library")) {
      header.addView(icon("search", "Search podcasts", this::findPodcasts));
      header.addView(icon("more", "Library options", this::globalMenu));
    } else if (page.equals("profile"))
      header.addView(icon("settings", "Open settings", () -> go("settings")));
    else if (page.equals("search"))
      header.addView(icon("more", "Search options", () -> SearchScreen.options(this)));
    else if (page.equals("discover")) {
      header.addView(icon("search", "Search podcasts", this::findPodcasts));
      header.addView(icon("more", "Discover options", () -> DiscoverScreen.options(this)));
    } else if (page.equals("playlists")) {
      header.addView(icon("plus", "Create playlist", () -> PlaylistScreen.create(this, null)));
      header.addView(icon("queue", "Open Up next", () -> go("queue")));
    } else if (page.equals("playlist"))
      header.addView(icon("more", "Playlist options", () -> PlaylistScreen.options(this)));
    else if (page.equals("queue")) header.addView(icon("more", "Queue options", this::queueMenu));
    else if (page.equals("show"))
      header.addView(icon("more", "Podcast settings", () -> showSettings(store.show(feed))));
    else if (page.equals("player"))
      header.addView(
          icon(
              "more",
              "Episode actions",
              () -> {
                Episode e = currentEpisode();
                if (e != null) episodeMenu(e);
              }));
    headerRule = line();
    if (page.equals("player") || !sub) headerRule.setAlpha(0f);
    root.addView(headerRule, 1);
    refreshNotice = text("", 11, MUTED);
    refreshNotice.setGravity(Gravity.CENTER_VERTICAL);
    padding(refreshNotice, 16, 0, 16, 0);
    refreshNotice.setMinHeight(d(22));
    refreshNotice.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
    refreshNotice.setVisibility(busy ? View.VISIBLE : View.GONE);
    if (busy) refreshNotice.setText("Refreshing shows…");
    root.addView(refreshNotice, 2, new LinearLayout.LayoutParams(-1, -2));
    body = new FrameLayout(this);
    root.addView(body, 3, new LinearLayout.LayoutParams(-1, 0, 1));
    switch (page) {
      case "listen":
        renderListen();
        break;
      case "library":
        renderLibrary();
        break;
      case "imports":
        renderImportedAudio();
        break;
      case "discover":
        DiscoverScreen.render(this);
        break;
      case "search":
        SearchScreen.render(this);
        break;
      case "playlists":
        PlaylistScreen.renderLibrary(this);
        break;
      case "playlist":
        PlaylistScreen.render(this);
        break;
      case "queue":
        renderQueue();
        break;
      case "settings":
        SettingsScreen.render(this);
        break;
      case "profile":
        LibraryScreens.profile(this);
        break;
      case "detail":
        LibraryScreens.detail(this, store.episode(detailId));
        break;
      case "show":
        renderShow();
        break;
      case "episodes":
        renderEpisodes();
        break;
      case "player":
        renderPlayer();
        break;
    }
    if (pullRefresh == null && !page.equals("player") && body.getChildCount() == 1) {
      View content = body.getChildAt(0);
      body.removeView(content);
      attachRefresh(content);
    }
    if (!page.equals("player")) {
      if (!retainChrome) {
        chromeConfig = new android.content.res.Configuration(config);
        chromeBackground = BG;
        chromeAccent = ACCENT;
        bottomBar = vertical();
        root.addView(bottomBar, new LinearLayout.LayoutParams(-1, -2));
        miniSlot = vertical();
        bottomBar.addView(miniSlot, new LinearLayout.LayoutParams(-1, -2));
        renderNav();
      }
      updateSelectedTab();
    }
    renderedKey = screenKey();
    uiMemory.restore(renderedKey, root, list);
    updatePlayback();
    updateKeyboardChrome();
  }

  static long stableId(String value) {
    long hash = 0xcbf29ce484222325L;
    for (int i = 0; i < value.length(); i++) {
      hash ^= value.charAt(i);
      hash *= 0x100000001b3L;
    }
    return hash;
  }

  void setRefreshNotice(boolean active) {
    if (pullRefresh != null) pullRefresh.setRefreshing(false);
    if (refreshNotice != null) {
      refreshNotice.setText(active ? "Refreshing shows…" : "");
      updateKeyboardChrome();
    }
  }

  void reloadVisibleRows() {
    if (reloadContent != null) reloadContent.run();
    else if (listScrolling) pendingRows = this::render;
    else render();
  }

  /**
   * One bounded metadata reader, separate from network jobs. Stale navigation results are ignored.
   */
  <T> void loadRows(
      String key, java.util.concurrent.Callable<T> read, java.util.function.Consumer<T> apply) {
    final boolean initial = reloadContent == null;
    final int generation = ++dataGeneration;
    final ListView target = list;
    reloadContent = () -> loadRows(key, read, apply);
    if (initial && rowSnapshots.containsKey(key)) {
      @SuppressWarnings("unchecked")
      T snapshot = (T) rowSnapshots.get(key);
      apply.accept(snapshot);
    }
    uiReads.execute(
        () -> {
          android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
          try {
            if (generation != dataGeneration) return;
            T rows = read.call();
            handler.post(
                () -> {
                  if (isDestroyed() || generation != dataGeneration || target != list) return;
                  rowSnapshots.put(key, rows);
                  Runnable update =
                      () -> {
                        if (generation != dataGeneration || target != list || isDestroyed()) return;
                        if (!initial) uiMemory.capture(screenKey(), root, list);
                        apply.accept(rows);
                        uiMemory.restoreList(screenKey(), list);
                      };
                  if (listScrolling) pendingRows = update;
                  else update.run();
                });
          } catch (Exception failure) {
            handler.post(
                () -> {
                  if (generation == dataGeneration && !isDestroyed())
                    toast("Saved library unavailable: " + Repository.message(failure));
                });
          }
        });
  }

  View fixedRow(View child) {
    FrameLayout wrapper = new FrameLayout(this);
    wrapper.addView(child, new FrameLayout.LayoutParams(-1, -2));
    return wrapper;
  }

  static void listRowVisible(View view, boolean visible) {
    // A fixed ListView item is measured even when GONE; a parent wrapper collapses its child.
    view.setVisibility(visible ? View.VISIBLE : View.GONE);
  }

  void loadEpisodes(
      ListView target,
      String key,
      java.util.concurrent.Callable<List<Episode>> query,
      TextView more,
      int limit,
      String emptyMessage) {
    TextView notice = text("Loading episodes…", 13, MUTED);
    padding(notice, 16, 12, 16, 12);
    notice.setTag("rows:notice");
    target.addFooterView(fixedRow(notice), null, false);
    EpisodeAdapter adapter = new EpisodeAdapter(List.of());
    target.setAdapter(adapter);
    loadRows(
        key,
        query,
        rows -> {
          adapter.eps.clear();
          adapter.eps.addAll(rows);
          adapter.notifyDataSetChanged();
          notice.setText(emptyMessage);
          listRowVisible(notice, rows.isEmpty());
          if (more != null) listRowVisible(more, rows.size() >= limit);
        });
  }

  ListView newList() {
    ListView l = new ListView(this);
    l.setDivider(null);
    l.setCacheColorHint(Color.TRANSPARENT);
    l.setClipToPadding(false);
    l.setPadding(0, 0, 0, d(12));
    l.setSelector(touch(this, Color.TRANSPARENT, 0));
    l.setItemsCanFocus(true);
    l.setOnScrollListener(
        new AbsListView.OnScrollListener() {
          public void onScroll(AbsListView view, int first, int visible, int total) {}

          public void onScrollStateChanged(AbsListView view, int state) {
            listScrolling = state != SCROLL_STATE_IDLE;
            if (listScrolling) closeQueueSwipe();
            if (!listScrolling && pendingRows != null) {
              Runnable pending = pendingRows;
              pendingRows = null;
              pending.run();
            }
          }
        });
    if (page.equals("player")) body.addView(l, new FrameLayout.LayoutParams(-1, -1));
    else attachRefresh(l);
    list = l;
    return l;
  }

  void setEpisodes(ListView l, List<Episode> episodes) {
    l.setAdapter(new EpisodeAdapter(episodes));
  }

  void addSection(ListView l, String name, String action, Runnable click) {
    LinearLayout h = horizontal();
    padding(h, 16, compact() ? 4 : 14, 8, 2);
    TextView t = heading(name, 19);
    h.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
    if (action != null) {
      TextView b = text(action, 12, ACCENT);
      b.setGravity(Gravity.CENTER);
      padding(b, 10, 0, 10, 0);
      b.setMinHeight(d(40));
      b.setBackground(touch(this, Color.TRANSPARENT, 8));
      b.setFocusable(true);
      b.setOnClickListener(v -> click.run());
      h.addView(b);
    }
    l.addHeaderView(h, null, false);
  }

  void empty(ListView l, String heading, String message, String action, Runnable click) {
    LinearLayout box = vertical();
    padding(box, 16, 18, 16, 20);
    TextView t = heading(heading, 23);
    box.addView(t);
    gap(box, 9);
    TextView desc = text(message, 14, MUTED);
    desc.setLineSpacing(d(3), 1);
    box.addView(desc);
    if (action != null) {
      gap(box, 18);
      box.addView(button(action, true, click));
    }
    l.addHeaderView(box, null, true);
  }

  void renderListen() {
    ListView l = newList();
    List<Show> shows = store.shows();
    if (shows.isEmpty()) {
      LinearLayout welcome = vertical();
      padding(welcome, 16, 18, 16, 20);
      welcome.addView(heading("Add your first podcast", 23));
      gap(welcome, 8);
      welcome.addView(text("Import your followed shows or find a podcast to start listening.",
          14, MUTED));
      gap(welcome, 16);
      welcome.addView(button("Import from Pocket Casts", true, this::importGuide));
      gap(welcome, 8);
      welcome.addView(button("Find a podcast", false, this::findPodcasts));
      l.addHeaderView(welcome, null, true);
      setEpisodes(l, List.of());
      return;
    }
    LinearLayout strip = horizontal();
    padding(strip, 16, 4, 16, 2);
    TextView ready = heading("Latest from your shows", 18);
    strip.addView(ready, new LinearLayout.LayoutParams(0, -2, 1));
    TextView refresh = text(busy ? "Refreshing…" : "Refresh", 12, ACCENT);
    refresh.setMinHeight(d(42));
    refresh.setGravity(Gravity.CENTER);
    refresh.setFocusable(true);
    refresh.setBackground(touch(this, Color.TRANSPARENT, 8));
    refresh.setOnClickListener(v -> refresh());
    strip.addView(refresh);
    if (!compact() || store.episodes("continue", null, null, 1).isEmpty())
      l.addHeaderView(strip, null, false);
    List<Episode> resume = store.episodes("continue", null, null, 1);
    if (!resume.isEmpty()) {
      Episode e = resume.get(0);
      LinearLayout feature = horizontal();
      padding(feature, 12, 10, 4, 10);
      feature.setBackground(touch(this, SOFT, 14));
      Cover cover = new Cover(this, e.show, e.image);
      feature.addView(
          cover, new LinearLayout.LayoutParams(d(compact() ? 52 : 62), d(compact() ? 52 : 62)));
      LinearLayout txt = vertical();
      padding(txt, 12, 0, 0, 0);
      txt.addView(text("Continue listening", 12, MUTED));
      TextView name = title(e.title, 15);
      name.setMaxLines(2);
      name.setEllipsize(TextUtils.TruncateAt.END);
      txt.addView(name);
      txt.addView(text(time(e.position) + " listened", 11, MUTED));
      feature.addView(txt, new LinearLayout.LayoutParams(0, -2, 1));
      feature.addView(icon("play", "Resume " + e.title, () -> play(e)));
      LinearLayout wrap = vertical();
      padding(wrap, 16, 0, 16, 0);
      wrap.addView(feature);
      l.addHeaderView(wrap, null, false);
    }
    addSection(
        l,
        "New episodes",
        homeFilter.equals("inbox") ? "Unplayed ▾" : "All ▾",
        () ->
            Visuals.dialog(this)
                .setTitle("Show episodes")
                .setItems(
                    new String[] {"Unplayed", "All episodes", "Starred", "Downloads"},
                    (x, n) -> {
                      homeFilter =
                          new String[] {"inbox", "all-followed", "starred", "downloads"}[n];
                      render();
                    })
                .show());
    final String selected = homeFilter;
    loadEpisodes(
        l,
        "listen:" + selected,
        () ->
            selected.equals("downloads")
                ? audio.downloaded()
                : store.episodes(selected, null, null, 300),
        null,
        0,
        "All clear for now. Refresh your shows to look for new episodes.");
    audio.preloadLibrary();
  }

  void renderLibrary() {
    LibraryScreens.shows(this);
  }

  void folderFilter() {
    LinkedHashSet<String> folders = new LinkedHashSet<>();
    folders.add("All shows");
    for (Show s : store.shows()) if (!s.folder.isEmpty()) folders.add(s.folder);
    String[] choices = folders.toArray(new String[0]);
    Visuals.dialog(this)
        .setTitle("Folders")
        .setItems(
            choices,
            (x, n) -> {
              List<Show> ss = store.shows();
              if (n > 0) ss.removeIf(s -> !s.folder.equals(choices[n]));
              list.setAdapter(new ShowAdapter(ss));
            })
        .show();
  }

  private void attachRefresh(View content) {
    boolean playlist = page.equals("playlist");
    pullRefresh = new QuietRefreshLayout(this, playlist ? this::refreshPage : null);
    pullRefresh.addView(content, new android.view.ViewGroup.LayoutParams(-1, -1));
    pullRefresh.setOnChildScrollUpCallback((parent, child) ->
        keyboardVisible || (list != null && list.isShown()
            ? list.canScrollVertically(-1) : content.canScrollVertically(-1)));
    if (!playlist) pullRefresh.setOnRefreshListener(this::refreshPage);
    body.addView(pullRefresh, new FrameLayout.LayoutParams(-1, -1));
  }

  private void refreshPage() {
    if (keyboardVisible) return;
    if (pullRefresh != null) pullRefresh.setRefreshing(false);
    if (page.equals("imports")) render();
    else if (page.equals("discover")) DiscoverScreen.reload(this);
    else if (refreshSearch != null) refreshSearch.run();
    else if (page.equals("playlist")) {
      if (busy && !forcedFeedRefresh) playlistRefreshPending = true;
      if (!busy || playlistRefreshPending) toast("Checking for new episodes…");
      refresh();
    } else refresh();
  }

  private static final class RefreshHeader extends LinearLayout {
    private final Runnable refresh;
    private float x, y;
    private boolean pulling;

    RefreshHeader(android.content.Context context, Runnable refresh) {
      super(context);
      this.refresh = refresh;
      setGravity(Gravity.CENTER_VERTICAL);
      setClickable(true);
    }

    @Override public boolean onInterceptTouchEvent(MotionEvent event) {
      switch (event.getActionMasked()) {
        case MotionEvent.ACTION_DOWN:
          x = event.getX();
          y = event.getY();
          pulling = false;
          break;
        case MotionEvent.ACTION_MOVE:
          float dy = event.getY() - y;
          pulling = dy > dp(getContext(), 16) && dy > 1.5f * Math.abs(event.getX() - x);
          return pulling;
      }
      return false;
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
      if (event.getActionMasked() == MotionEvent.ACTION_UP
          && event.getY() - y > dp(getContext(), 56)
          && event.getY() - y > 1.5f * Math.abs(event.getX() - x)) {
        refresh.run();
        return true;
      }
      return super.onTouchEvent(event);
    }
  }

  void renderQueue() {
    ListView l = newList();
    addSection(
        l,
        "UP NEXT",
        "Sort",
        () -> Visuals.dialog(this)
            .setTitle("Sort Up Next")
            .setItems(new String[] {"Newest first", "Oldest first", "Shortest first",
                "Longest first"}, (dialog, order) -> {
              store.sortQueue(order);
              reloadVisibleRows();
            })
            .show());
    loadEpisodes(
        l,
        "queue",
        () -> store.episodes("queue", null, null, 2000),
        null,
        0,
        "To add episodes, open a playlist or swipe an episode right.");
    audio.preloadLibrary();
  }

  void renderEpisodes() {
    ListView l = newList();
    final String selected = filter;
    loadEpisodes(
        l,
        "episodes:" + selected,
        () ->
            selected.equals("downloads")
                ? audio.downloaded()
                : store.episodes(selected, null, null, 1000),
        null,
        0,
        selected.equals("downloads")
            ? "Download episodes to listen without a connection."
            : "Your episodes will appear here as you listen and save.");
  }

  private String showPageStart() {
    return showPageStarts.isEmpty() ? "" : showPageStarts.get(showPageStarts.size() - 1);
  }

  private boolean showOldest() {
    return store.prefs.getBoolean("show_oldest:" + feed, false);
  }

  void renderShow() {
    Show show = store.show(feed);
    ListView l = newList();
    if (show == null) {
      empty(
          l,
          "Show unavailable",
          "Add the feed again to refresh it.",
          "Add RSS feed",
          this::addFeed);
      setEpisodes(l, List.of());
      return;
    }
    boolean small = compact();
    if (!small) {
      LinearLayout hero = horizontal();
      padding(hero, 16, 14, 16, 10);
      hero.addView(
          new Cover(this, show.title, show.image), new LinearLayout.LayoutParams(d(64), d(64)));
      LinearLayout words = vertical();
      padding(words, 12, 0, 0, 0);
      TextView name = title(show.title, 20);
      name.setMaxLines(2);
      name.setEllipsize(TextUtils.TruncateAt.END);
      words.addView(name);
      TextView author = text(show.author, 12, MUTED);
      author.setMaxLines(1);
      author.setEllipsize(TextUtils.TruncateAt.END);
      words.addView(author);
      hero.addView(words, new LinearLayout.LayoutParams(0, -2, 1));
      l.addHeaderView(hero, null, true);
    }
    if (!show.followed) {
      LinearLayout follow = horizontal();
      padding(follow, 16, 6, 16, 6);
      follow.addView(
          button(
              "Follow podcast",
              true,
              () -> {
                show.followed = true;
                store.saveShow(show);
                render();
              }),
          new LinearLayout.LayoutParams(-1, -2));
      l.addHeaderView(follow, null, true);
    }
    if (!show.error.isEmpty()) {
      TextView error = text("Refresh failed. Saved episodes are available.", 12, ACCENT);
      padding(error, 16, 4, 16, 8);
      l.addHeaderView(error, null, true);
    }
    LinearLayout tools = horizontal();
    padding(tools, 16, 2, 6, 2);
    TextView episodeLabel = heading("Episodes", 17);
    tools.addView(episodeLabel, new LinearLayout.LayoutParams(0, -2, 1));
    TextView mode =
        button(
            showFilter.equals("inbox")
                ? "Unplayed ▾"
                : showFilter.equals("starred")
                    ? "Starred ▾"
                    : showFilter.equals("archived") ? "Archived ▾" : "All ▾",
            false,
            () ->
                Visuals.dialog(this)
                    .setTitle("Episodes")
                    .setItems(
                        new String[] {
                          "All episodes", "Unplayed", "Starred", "Archived",
                          showOldest() ? "Sort newest first" : "Sort oldest first"
                        },
                        (x, n) -> {
                          if (n == 4)
                            store.prefs.edit().putBoolean("show_oldest:" + feed, !showOldest()).apply();
                          else showFilter = new String[] {"all", "inbox", "starred", "archived"}[n];
                          showPageStarts.clear();
                          render();
                        })
                    .show());
    padding(mode, 8, 0, 8, 0);
    tools.addView(mode);
    tools.addView(
        icon(
            "search",
            "Search this show",
            () -> {
              showSearchVisible = !showSearchVisible;
              render();
              if (showSearchVisible) {
                EditText field = root.findViewWithTag("input:Search this show");
                if (field != null) field.requestFocus();
              }
            }));
    l.addHeaderView(tools, null, true);
    EditText query = null;
    if (showSearchVisible || !showQueries.getOrDefault(feed, "").isEmpty()) {
      query = searchField("Search this show", showQueries.getOrDefault(feed, ""));
      LinearLayout searchWrap = vertical();
      padding(searchWrap, 16, 6, 16, 6);
      searchWrap.addView(searchBar(query), new LinearLayout.LayoutParams(-1, -2));
      query.setMinHeight(d(48));
      // Keep the editor out of the scrolling episode headers while the IME is open.
      View rows = pullRefresh == null ? l : pullRefresh;
      body.removeView(rows);
      LinearLayout content = vertical();
      content.addView(searchWrap, new LinearLayout.LayoutParams(-1, -2));
      content.addView(rows, new LinearLayout.LayoutParams(-1, 0, 1));
      body.addView(content, new FrameLayout.LayoutParams(-1, -1));
    }
    TextView previousPage = button("Previous page", false, () -> {
      if (showPageStarts.isEmpty()) return;
      showPageStarts.remove(showPageStarts.size() - 1);
      render();
    });
    previousPage.setTag("show:previous");
    l.addHeaderView(fixedRow(previousPage), null, true);
    TextView more = button("Next page", false, () -> {});
    more.setTag("show:next");
    l.addFooterView(fixedRow(more), null, true);
    TextView notice = text("Loading episodes…", 13, MUTED);
    notice.setTag("rows:notice");
    padding(notice, 16, 12, 16, 12);
    l.addFooterView(fixedRow(notice), null, false);
    listRowVisible(previousPage, !showPageStarts.isEmpty());
    listRowVisible(more, false);
    EpisodeAdapter adapter = new EpisodeAdapter(List.of());
    l.setAdapter(adapter);

    final String selectedFeed = feed, selectedFilter = showFilter;
    final boolean oldest = showOldest();
    java.util.function.Consumer<String> loadPage = term -> {
      String start = showPageStart();
      loadRows(
          screenKey() + "|" + term,
          () -> store.showEpisodePage(selectedFeed, selectedFilter, term, oldest, start),
          rows -> {
            int count = Math.min(PodStore.SHOW_PAGE_SIZE, rows.size());
            adapter.eps.clear();
            adapter.eps.addAll(rows.subList(0, count));
            adapter.notifyDataSetChanged();
            boolean hasNext = rows.size() > count;
            listRowVisible(more, hasNext);
            listRowVisible(previousPage, !showPageStarts.isEmpty());
            notice.setText(show.refreshed == 0 && term.isEmpty()
                ? "Loading episodes…" : "No matching episodes");
            listRowVisible(notice, rows.isEmpty());
            if (hasNext) {
              String boundary = PodStore.showCursor(rows.get(count - 1));
              more.setOnClickListener(v -> {
                showPageStarts.add(boundary);
                render();
              });
            }
          });
    };
    loadPage.accept(showQueries.getOrDefault(selectedFeed, ""));
    if (query != null)
      query.addTextChangedListener(watcher(value -> {
        showQueries.put(selectedFeed, value);
        showPageStarts.clear();
        renderedKey = screenKey();
        l.setSelection(0);
        listRowVisible(previousPage, false);
        listRowVisible(more, false);
        ++dataGeneration;
        handler.removeCallbacksAndMessages("show-search");
        handler.postAtTime(
            () -> {
              if (list == l) loadPage.accept(value);
            },
            "show-search",
            android.os.SystemClock.uptimeMillis() + 120);
      }));
  }

  void emptyAfterAdapter(ListView l, String message) {
    TextView hint = text(message, 14, MUTED);
    padding(hint, 18, 18, 18, 18);
    l.addFooterView(hint, null, false);
  }

  EditText searchField(String hint, String value) {
    EditText q = new KeypadEditText(this);
    q.setTag("input:" + hint);
    q.setSingleLine(true);
    q.setTextColor(INK);
    q.setHintTextColor(MUTED);
    q.setTextSize(15);
    ThemedDialogs.tintEditor(q);
    q.setHint(hint);
    q.setContentDescription(hint);
    q.setText(value);
    q.setInputType(android.text.InputType.TYPE_CLASS_TEXT);
    q.setImeOptions(
        EditorInfo.IME_ACTION_SEARCH
            | EditorInfo.IME_FLAG_NO_EXTRACT_UI
            | EditorInfo.IME_FLAG_NO_FULLSCREEN);
    q.setBackground(touch(this, SOFT, 12));
    padding(q, 14, 2, 14, 2);
    q.setOnFocusChangeListener(
        (view, focused) -> {
          updateKeyboardChrome();
          if (focused)
            q.post(
                () ->
                    q.requestRectangleOnScreen(new Rect(0, 0, q.getWidth(), q.getHeight()), true));
          else
            handler.post(
                () -> {
                  if (deferredEditorRefresh
                      && root != null
                      && !(root.findFocus() instanceof EditText)) {
                    deferredEditorRefresh = false;
                    requestFeedRefresh();
                  }
                });
        });
    return q;
  }

  LinearLayout searchBar(EditText query) {
    LinearLayout row = horizontal();
    row.setTag("search:bar");
    searchEditorBar = row;
    row.setBackground(touch(this, SOFT, 12));
    row.setAddStatesFromChildren(true);
    query.setBackgroundColor(Color.TRANSPARENT);
    android.content.res.Configuration config = getResources().getConfiguration();
    if (config.screenWidthDp >= 280 || config.fontScale < 1.5f) {
      Icon magnifier = new Icon(this, "search", MUTED);
      magnifier.setBackground(null);
      magnifier.setFocusable(false);
      magnifier.setClickable(false);
      magnifier.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
      magnifier.glyphScale = .60f;
      row.addView(magnifier, new LinearLayout.LayoutParams(d(32), d(48)));
      padding(query, 2, 2, 0, 2);
    }
    query.setMinHeight(d(48));
    row.addView(query, new LinearLayout.LayoutParams(0, -2, 1));
    Icon clear =
        icon(
            "close",
            "Clear search",
            () -> {
              BaseInputConnection.removeComposingSpans(query.getText());
              query.getText().clear();
              query.setSelection(0);
              query.requestFocus();
              InputMethodManager ime = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
              if (ime != null) ime.restartInput(query);
            });
    clear.setTag("clear:" + query.getTag());
    row.addView(clear, new LinearLayout.LayoutParams(d(48), d(48)));
    Runnable update =
        () -> {
          clear.setEnabled(query.length() > 0);
          clear.setAlpha(query.length() > 0 ? 1f : .35f);
        };
    query.addTextChangedListener(watcher(value -> update.run()));
    update.run();
    query.setOnEditorActionListener(
        (text, action, event) -> {
          boolean enter = event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER;
          if (action != EditorInfo.IME_ACTION_SEARCH
              && action != EditorInfo.IME_ACTION_DONE
              && !enter) return false;
          if (enter && event.getAction() != KeyEvent.ACTION_DOWN) return true;
          InputMethodManager ime = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
          if (ime != null) ime.hideSoftInputFromWindow(query.getWindowToken(), 0);
          query.clearFocus();
          root.requestFocus();
          return true;
        });
    return row;
  }

  private void updateKeyboardVisibility() {
    boolean visible = imeVisibleFromInsets || searchViewportObscured();
    if (keyboardVisible == visible) return;
    keyboardVisible = visible;
    updateKeyboardChrome();
  }

  private boolean searchViewportObscured() {
    if (Build.VERSION.SDK_INT < 30 || root == null || searchEditorBar == null
        || !root.isAttachedToWindow()) return false;
    View focused = root.findFocus();
    boolean searchControlFocused = focused != null && focused.getParent() == searchEditorBar;
    if (!keyboardVisible && !searchControlFocused) return false;

    // Some keyboards resize the visible frame without reporting IME visibility.
    // Once detected, keep the compact layout while the keypad moves to search results.
    return hiddenWindowBottom() >= Math.max(d(64), bottomSystemInset + d(40));
  }

  @androidx.annotation.RequiresApi(30)
  int hiddenWindowBottom() {
    root.getWindowVisibleDisplayFrame(visibleWindow);
    return visibleWindow.isEmpty() ? 0
        : getWindowManager().getCurrentWindowMetrics().getBounds().bottom - visibleWindow.bottom;
  }

  void updateKeyboardChrome() {
    if (root == null || bottomBar == null) return;
    boolean searchOpen = searchEditorBar != null;
    boolean editing = keyboardVisible && (searchOpen || root.findFocus() instanceof EditText);
    int visibility = editing ? View.GONE : View.VISIBLE;
    if (bottomBar.getVisibility() != visibility) bottomBar.setVisibility(visibility);
    int headerVisibility = editing && searchOpen ? View.GONE : View.VISIBLE;
    if (header.getVisibility() != headerVisibility) header.setVisibility(headerVisibility);
    if (headerRule != null) headerRule.setVisibility(headerVisibility);
    if (refreshNotice != null) {
      refreshNotice.setVisibility(!editing && !page.equals("playlist") && !page.equals("playlists")
          && refreshNotice.length() > 0 ? View.VISIBLE : View.GONE);
    }
  }

  interface Changed {
    void changed(String value);
  }

  TextWatcher watcher(Changed changed) {
    return new TextWatcher() {
      @Override
      public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

      @Override
      public void onTextChanged(CharSequence s, int start, int before, int count) {
        changed.changed(s.toString());
      }

      @Override
      public void afterTextChanged(Editable e) {}
    };
  }

  void renderDiscover() {
    SearchScreen.render(this);
  }

  void findPodcasts() {
    searchScope = "podcasts";
    go("search");
  }

  void renderMini(Episode episode) {
    miniSlot.removeAllViews();
    mini = null;
    miniPlay = null;
    miniTitle = null;
    miniMeta = null;
    if (episode == null) return;
    mini = horizontal();
    padding(mini, 8, 3, 2, 3);
    mini.setMinimumHeight(d(54));
    mini.setBackground(miniPlayerBackground(this));
    mini.setFocusable(true);
    mini.setContentDescription("Open now playing: " + episode.title + " · " + episode.show);
    mini.setOnClickListener(
        v -> {
          previous = page;
          page = "player";
          render();
        });
    Cover cover = new Cover(this, episode.show, episode.image);
    cover.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
    boolean narrowMini = getResources().getConfiguration().screenWidthDp <= 230
        && getResources().getConfiguration().fontScale >= 1.6f;
    if (!narrowMini) mini.addView(cover, new LinearLayout.LayoutParams(d(38), d(38)));
    LinearLayout copy = vertical();
    padding(copy, narrowMini ? 0 : 10, 0, 2, 0);
    miniTitle = text(episode.title, 14, INK);
    miniTitle.setTypeface(MEDIUM);
    miniTitle.setMaxLines(1);
    miniTitle.setEllipsize(TextUtils.TruncateAt.END);
    miniMeta = text(episode.show, 12, MUTED);
    miniMeta.setMaxLines(1);
    miniMeta.setEllipsize(TextUtils.TruncateAt.END);
    if (getResources().getConfiguration().screenHeightDp < 380
        && getResources().getConfiguration().fontScale >= 1.5f) miniMeta.setVisibility(View.GONE);
    copy.addView(miniTitle);
    copy.addView(miniMeta);
    mini.addView(copy, new LinearLayout.LayoutParams(0, -2, 1));
    miniPlay = icon("play", "Play or pause", this::toggle);
    mini.addView(miniPlay, new LinearLayout.LayoutParams(d(48), d(48)));
    mini.addView(
        icon("queue", "Open Up next", () -> go("queue")),
        new LinearLayout.LayoutParams(d(44), d(48)));
    LinearLayout.LayoutParams miniLayout = new LinearLayout.LayoutParams(-1, -2);
    miniLayout.setMargins(d(8), d(3), d(8), d(4));
    miniSlot.addView(mini, miniLayout);
    Gestures.vertical(
        mini,
        () -> {
          previous = page;
          page = "player";
          render();
        },
        () -> {});
  }

  void renderNav() {
    bottomBar.addView(line());
    nav = horizontal();
    nav.setGravity(Gravity.TOP);
    nav.setBackgroundColor(BG);
    nav.setMinimumHeight(d(80));
    bottomBar.addView(nav, new LinearLayout.LayoutParams(-1, -2));
    boolean narrow =
        getResources().getConfiguration().screenWidthDp < 360
            || getResources().getConfiguration().fontScale > 1.2f;
    String[][] tabs = {
      {"library", "library", narrow ? "Pods" : "Shows"},
      {"playlists", "lists", narrow ? "Lists" : "Playlists"},
      {"discover", "search", narrow ? "Find" : "Discover"},
      {"profile", "profile", narrow ? "You" : "Profile"}
    };
    for (String[] tab : tabs) {
      boolean selected = selectedTab(tab[0]);
      LinearLayout item = vertical();
      item.setMinimumHeight(d(80));
      padding(item, 2, 6, 2, 6);
      item.setGravity(Gravity.CENTER);
      item.setTag("nav:" + tab[0]);
      item.setFocusable(true);
      item.setContentDescription(tab[2]);
      item.setSelected(selected);
      item.setBackground(tabBackground(this));
      padding(item, 0, 6, 0, 6);
      item.setOnClickListener(v -> {
        if (!page.equals(tab[0])) go(tab[0]);
      });
      Icon i = new Icon(this, tab[1], selected ? ACCENT : INK);
      i.setFocusable(false);
      i.setClickable(false);
      i.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
      i.glyphScale = .86f;
      i.strokeWidth = 2.1f;
      navIcon(i, selected);
      item.addView(i, new LinearLayout.LayoutParams(d(44), d(36)));
      String tabName = switch (tab[0]) {
        case "library" -> "Podcasts";
        case "playlists" -> "Playlists";
        case "discover" -> "Discover";
        default -> "Profile";
      };
      item.setContentDescription(tabName);
      TextView t = text(tab[2], getResources().getConfiguration().screenWidthDp < 280 ? 14 : 15,
          selected ? ACCENT : INK);
      t.setTypeface(Typeface.DEFAULT_BOLD);
      if (getResources().getConfiguration().screenWidthDp < 280
          && getResources().getConfiguration().fontScale >= 1.8f)
        t.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
      if (getResources().getConfiguration().screenWidthDp <= 230
          && getResources().getConfiguration().fontScale >= 1.8f) {
        float tabWidth = d(getResources().getConfiguration().screenWidthDp) / 4f - d(2);
        t.setTextScaleX(Math.min(1f, tabWidth / t.getPaint().measureText(tab[2])));
      }
      t.setGravity(Gravity.CENTER);
      t.setMaxLines(1);
      t.setEllipsize(TextUtils.TruncateAt.END);
      item.addView(t, new LinearLayout.LayoutParams(-1, -2));
      nav.addView(item, new LinearLayout.LayoutParams(0, -2, 1));
    }
  }

  private boolean selectedTab(String tab) {
    return page.equals(tab)
        || (tab.equals("library") && (page.equals("show") || page.equals("listen") || page.equals("imports")))
        || (tab.equals("playlists") && (page.equals("playlist") || page.equals("queue")))
        || (tab.equals("profile") && (page.equals("settings") || page.equals("episodes")))
        || (page.equals("detail") && tab.equals(switch (detailOrigin) {
          case "show", "listen", "imports" -> "library";
          case "episodes" -> "profile";
          default -> detailOrigin;
        }));
  }

  private void updateSelectedTab() {
    for (int index = 0; index < nav.getChildCount(); index++) {
      LinearLayout item = (LinearLayout) nav.getChildAt(index);
      boolean selected = selectedTab(item.getTag().toString().substring(4));
      if (item.isSelected() == selected) continue;
      item.setSelected(selected);
      navIcon((Icon) item.getChildAt(0), selected);
      ((TextView) item.getChildAt(1)).setTextColor(selected ? ACCENT : INK);
    }
  }

  Episode currentEpisode() {
    PlaybackService s = PlaybackService.active;
    String id = s != null ? s.currentId() : store.prefs.getString("current", "");
    if (!id.equals(visibleEpisodeId) || visibleEpisode == null && !id.isEmpty()) {
      visibleEpisodeId = id;
      visibleEpisode = id.isEmpty() ? null : store.episodeSummary(id);
    }
    return visibleEpisode;
  }

  void renderPlayer() {
    PlayerScreen.render(this);
  }

  String speedText() {
    PlaybackService s = PlaybackService.active;
    float v = s == null ? store.prefs.getFloat("speed", 1) : s.player.getPlaybackParameters().speed;
    return String.format(
        Locale.US, "%s×", v == (int) v ? Integer.toString((int) v) : Float.toString(v));
  }

  void refreshDownloadList() {
    if (!page.equals("episodes") || !filter.equals("downloads") || list == null) return;
    android.widget.ListAdapter adapter = list.getAdapter();
    if (adapter instanceof HeaderViewListAdapter)
      adapter = ((HeaderViewListAdapter) adapter).getWrappedAdapter();
    if (!(adapter instanceof EpisodeAdapter)) return;
    EpisodeAdapter episodes = (EpisodeAdapter) adapter;
    for (int i = 0; i < list.getChildCount(); i++) {
      View child = list.getChildAt(i);
      if (child instanceof EpisodeRow) {
        EpisodeRow row = (EpisodeRow) child;
        Download download = audio.peekDownload(row.episode.id);
        if (download != null) {
          String status = downloadStatus(download);
          if (row.episode.starred) status += " · Starred";
          if (!row.meta.getText().toString().equals(status)) row.meta.setText(status);
        }
      }
    }
  }

  private static void setTransportAction(Icon button, boolean pause) {
    button.setName(pause ? "pause" : "play");
    String label = pause ? "Pause" : "Play";
    if (!label.contentEquals(button.getContentDescription())) button.setContentDescription(label);
  }

  OfflineAction offlineAction;

  void updatePlayback() {
    if ("detail".equals(page) && offlineAction != null) offlineAction.refresh();
    refreshDownloadList();
    PlaybackService s = PlaybackService.active;
    Episode e = currentEpisode();
    String episodeId = e == null ? "" : e.id;
    if (miniSlot != null && !episodeId.equals(miniEpisodeId)) {
      miniEpisodeId = episodeId;
      renderMini(e);
    }
    // Match toggle(), including a recoverable error while Media3 is idle.
    boolean pause = s != null && (s.wantsPlayback() || s.player.isPlaying());
    if (miniPlay != null && e != null) setTransportAction(miniPlay, pause);
    if (page.equals("player") && s != null && e != null) {
      if (!playerEpisodeId.equals(e.id)) {
        render();
        return;
      }
      if (playerPlay != null) setTransportAction(playerPlay, pause);
      long pos = s.player.getCurrentPosition(), duration = s.player.getDuration();
      if (duration <= 0) duration = e.duration;
      if (seek != null && !dragging) {
        seek.setProgress(duration > 0 ? (int) Math.min(1000, pos * 1000 / duration) : 0);
        seek.setSecondaryProgress(
            duration > 0
                ? (int) Math.min(1000, s.player.getBufferedPosition() * 1000 / duration)
                : 0);
        if (playerTime != null) playerTime.setText(time(pos));
        if (playerRemaining != null)
          playerRemaining.setText("−" + time(Math.max(0, duration - pos)));
      }
      if (playerStatus != null) {
        String status =
            !s.error().isEmpty()
                ? s.error()
                : s.player.getPlayWhenReady() && s.player.getPlaybackState() == Player.STATE_BUFFERING
                    ? "Connecting…" : "";
        if (pause && s.player.getPlayerError() != null) status = "Reconnecting…";
        if (!status.contentEquals(playerStatus.getText())) playerStatus.setText(status);
        playerStatus.setVisibility(status.isEmpty() ? View.GONE : View.VISIBLE);
      }
    }
  }

  String detailId = "", detailOrigin = "library";

  void openEpisode(Episode e) {
    detailId = e.id;
    detailOrigin = page;
    go("detail");
    // Bind while the listener reads the episode. This neither selects an item nor
    // issues Play, downloads the episode, or changes an existing session.
    if (foregroundActive && PlaybackService.active == null && pendingPlay == null
        && store.prefs.getString("current", "").isEmpty()) connectPlayback();
  }

  void play(Episode e) {
    play(e, () -> {});
  }

  void play(Episode e, Runnable beforePlay) {
    airPodsOnPlay.play(() -> {
      beforePlay.run();
      startEpisode(e);
    });
  }

  private void startEpisode(Episode e) {
    PlaybackService s = PlaybackService.active;
    if (s == null) {
      pendingPlay = e;
      audio.networkPriority(true);
      connectPlayback();
      return;
    }
    s.play(e);
    handler.postDelayed(this::requestNotifications, 1200);
    if (!page.equals("player")) previous = page;
    page = "player";
    render();
  }

  void toggle() {
    PlaybackService s = PlaybackService.active;
    if (s == null) {
      Episode episode = currentEpisode();
      if (episode != null) play(episode);
    } else if (s.wantsPlayback() || s.player.isPlaying()) {
      airPodsOnPlay.clear();
      s.toggle();
      updatePlayback();
    } else if (!s.currentId().isEmpty()) {
      airPodsOnPlay.play(() -> {
        s.toggle();
        updatePlayback();
      });
    }
  }

  void skip(long amount) {
    PlaybackService s = PlaybackService.active;
    if (s != null) {
      long end = s.player.getDuration() > 0 ? s.player.getDuration() : Long.MAX_VALUE;
      s.seekTo(Math.max(0, Math.min(end, s.player.getCurrentPosition() + amount)));
      updatePlayback();
    }
  }

  void next() {
    List<Episode> q = store.episodes("queue", null, null, 1);
    if (!q.isEmpty()) play(q.get(0));
    else toast("Your queue is empty");
  }

  void requestNotifications() {
    if (Build.VERSION.SDK_INT >= 33
        && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
            != android.content.pm.PackageManager.PERMISSION_GRANTED
        && !store.prefs.getBoolean("notification_asked", false)) {
      store.prefs.edit().putBoolean("notification_asked", true).apply();
      requestPermissions(new String[] {Manifest.permission.POST_NOTIFICATIONS}, 40);
    }
  }

  void refresh() {
    refreshFeeds(true, true);
  }

  void refreshFeeds(boolean manual, boolean force) {
    if (busy) {
      setRefreshNotice(true);
      return;
    }
    busy = true;
    forcedFeedRefresh = force;
    setRefreshNotice(true);
    repo.async(
        () -> repo.refreshAll(force),
        (count, error) -> {
          busy = false;
          forcedFeedRefresh = false;
          store.prefs.edit().putLong("foreground_refresh", System.currentTimeMillis()).apply();
          setRefreshNotice(false);
          if (page.equals("playlist")
              || page.equals("playlists")
              || page.equals("library")
              || page.equals("show")
              || page.equals("listen")
              || page.equals("queue")
              || page.equals("episodes")
              || page.equals("detail")) requestFeedRefresh();
          if (manual) {
            if (error != null) error(error);
            else toast(count == 0 ? "No feeds were refreshed"
                : count == 1 ? "Checked 1 show for new episodes" : "Checked " + count + " shows for new episodes");
          }
          if (playlistRefreshPending && !isDestroyed()) {
            playlistRefreshPending = false;
            refresh();
          } else scheduleAutoDownloads();
        });
  }

  void refreshShow(String url) {
    toast("Refreshing feed…");
    repo.async(
        () -> repo.fetch(url, false),
        (s, error) -> {
          if (error != null) error(error);
          else {
            toast("Feed updated");
            if (page.equals("show") && feed.equals(url)) render();
            scheduleAutoDownloads();
          }
        });
  }

  void follow(Show s) {
    Show existing = store.show(s.url);
    if (existing == null) existing = s;
    existing.followed = true;
    store.saveShow(existing);
    toast("Following " + existing.title);
    TempoApp.get().discovery.invalidateProfile();
    repo.async(
        () -> repo.fetch(s.url, false),
        (value, error) -> {
          if (page.equals("show") || page.equals("library") || page.equals("discover"))
            requestFeedRefresh();
        });
  }

  void openShow(Show s) {
    Show existing = store.show(s.url);
    if (existing == null) {
      store.saveShow(s);
      existing = s;
    }
    showOrigin = page.equals("show") ? showOrigin : page;
    if (!feed.equals(s.url)) {
      showPageStarts.clear();
      showFilter = "all";
      showSearchVisible = false;
    }
    feed = s.url;
    go("show");
    if (existing.refreshed == 0
        || existing.followed && System.currentTimeMillis() - existing.refreshed > 60000)
      repo.async(
          () -> repo.fetch(s.url, false),
          (f, error) -> {
            if (page.equals("show") && feed.equals(s.url)) requestFeedRefresh();
          });
  }

  void scheduleAutoDownloads() {
    if (!audio.hasAutomaticDownloadWork() || PlaybackPriority.isBlocked()) return;
    repo.async(
        () -> {
          audio.scheduleAutoDownloads();
          return null;
        },
        (ignored, error) -> {});
  }

  void renderImportedAudio() {
    ListView episodes = newList();
    LinearLayout intro = vertical();
    padding(intro, 16, 8, 16, 12);
    TextView add = button(importingAudio ? "Importing…" : "Add audio files", true, this::pickAudio);
    add.setEnabled(!importingAudio);
    intro.addView(add, new LinearLayout.LayoutParams(-1, -2));
    TextView status = text(importAudioMessage.isEmpty()
        ? "Tempo keeps a copy for offline listening. Your original files stay unchanged."
        : importAudioMessage, 13, MUTED);
    status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
    padding(status, 0, 8, 0, 0);
    intro.addView(status);
    episodes.addHeaderView(intro, null, true);
    loadEpisodes(episodes, "imported-audio",
        () -> store.episodes("all", LocalEpisodes.FEED, null, 10000),
        null, 10000, "No imported audio yet.");
  }

  private void pickAudio() {
    if (importingAudio) return;
    try {
      startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
          .addCategory(Intent.CATEGORY_OPENABLE)
          .setType("*/*")
          .putExtra(Intent.EXTRA_MIME_TYPES, new String[] {"audio/*", "application/ogg", "video/mp4"})
          .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true), IMPORT_AUDIO);
    } catch (ActivityNotFoundException missingPicker) {
      importAudioMessage = "Android Files is unavailable on this phone.";
      render();
    }
  }

  private void importAudio(Collection<Uri> selected) {
    if (importingAudio) return;
    importingAudio = true;
    importAudioMessage = "Copying selected files to Tempo…";
    go("imports");
    repo.async(() -> {
      int added = 0, duplicates = 0, failures = 0;
      String reason = "";
      for (Uri uri : selected) {
        try {
          if (LocalEpisodes.copy(getApplicationContext(), store, uri)) added++;
          else duplicates++;
        } catch (IOException failure) {
          failures++;
          reason = failure.getCause() == null && failure.getMessage() != null
              ? failure.getMessage() : "Tempo couldn’t read that audio.";
        } catch (RuntimeException failure) {
          failures++;
          reason = "Tempo couldn’t read or save that audio.";
        }
      }
      List<String> summary = new ArrayList<>();
      if (added > 0) summary.add(added + " imported");
      if (duplicates > 0) summary.add(duplicates + " already in Tempo");
      if (failures > 0) summary.add(failures + " couldn’t be imported");
      return String.join(" · ", summary) + (failures > 0 ? ". " + reason : "");
    }, (message, problem) -> {
      importingAudio = false;
      if (isFinishing() || isDestroyed()) return;
      importAudioMessage = problem == null ? message : "Tempo couldn’t import these files.";
      rowSnapshots.clear();
      if (page.equals("imports")) render();
      else toast(importAudioMessage);
    });
  }

  void renameImportedAudio(Episode e) {
    if (!LocalEpisodes.isLocal(e)) return;
    EditText title = searchField("Episode title", e.title);
    title.setInputType(android.text.InputType.TYPE_CLASS_TEXT
        | android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
    title.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_EXTRACT_UI
        | EditorInfo.IME_FLAG_NO_FULLSCREEN);
    title.setSelectAllOnFocus(true);
    title.setMinHeight(d(48));
    LinearLayout field = vertical();
    padding(field, 18, 6, 18, 8);
    field.addView(title, new LinearLayout.LayoutParams(-1, -2));
    AlertDialog dialog = Visuals.dialog(this).setTitle("Rename episode").setView(field)
        .setNegativeButton("Cancel", null).setPositiveButton("Save", null).create();
    dialog.setOnShowListener(dlg -> {
      View save = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
      save.setOnClickListener(v -> {
        String name;
        try { name = LocalEpisodes.renameTitle(title.getText().toString()); }
        catch (IllegalArgumentException invalid) {
          title.setError(invalid.getMessage());
          title.requestFocus();
          return;
        }
        if (name.equals(e.title)) { dialog.dismiss(); return; }
        save.setEnabled(false);
        repo.async(() -> store.renameImportedEpisode(e, name), (renamed, problem) -> {
          if (isFinishing() || isDestroyed()) return;
          if (problem != null || !Boolean.TRUE.equals(renamed)) {
            if (dialog.isShowing()) {
              title.setError(problem == null ? "Episode no longer available."
                  : "Couldn’t save the title. Try again.");
              save.setEnabled(true);
            } else toast("Couldn’t save the title.");
            return;
          }
          dialog.dismiss();
          if (pendingPlay != null && e.id.equals(pendingPlay.id)) pendingPlay.title = name;
          visibleEpisode = null;
          miniEpisodeId = null;
          rowSnapshots.clear();
          PlaybackService service = PlaybackService.active;
          if (service != null) service.refreshImportedTitle(e.id, name);
          render();
          toast("Episode renamed");
        });
      });
      title.setOnEditorActionListener((view, action, event) -> {
        if (action != EditorInfo.IME_ACTION_DONE) return false;
        if (save.isEnabled()) save.performClick();
        return true;
      });
      title.requestFocus();
    });
    dialog.show();
  }

  void removeImportedAudio(Episode e) {
    if (!LocalEpisodes.isLocal(e)) return;
    Visuals.dialog(this).setTitle("Remove imported audio?")
        .setMessage("This removes Tempo’s copy and its listening progress. Your original file stays in Files.")
        .setNegativeButton("Cancel", null)
        .setPositiveButton("Remove", (dialog, which) -> {
          if (pendingPlay != null && e.id.equals(pendingPlay.id)) pendingPlay = null;
          PlaybackService service = PlaybackService.active;
          if (service != null) service.detachImportedAudio(e.id);
          if (e.id.equals(store.prefs.getString("current", "")))
            store.prefs.edit().remove("current").putBoolean("playback_wanted", false).apply();
          repo.async(() -> {
            LocalEpisodes.remove(getApplicationContext(), store, e);
            return true;
          }, (removed, problem) -> {
            if (isFinishing() || isDestroyed()) return;
            if (problem != null) error(problem);
            else {
              rowSnapshots.clear();
              toast("Removed from Tempo");
              if (page.equals("detail")) go("imports");
              else render();
            }
          });
        }).show();
  }

  void importGuide() {
    Visuals.dialog(this)
        .setTitle("Bring your shows to Tempo")
        .setMessage(
            "In Pocket Casts, open Profile → Settings → Import & Export OPML → Save file.\n\n"
                + "Then choose that OPML file here. Your followed shows are imported without"
                + " signing in. OPML contains subscriptions; listening history and downloaded files"
                + " stay in Pocket Casts.")
        .setPositiveButton("Choose OPML file", (d, w) -> pick(false))
        .setNegativeButton("Cancel", null)
        .show();
  }

  void pick(boolean backup) {
    Intent i =
        new Intent(Intent.ACTION_OPEN_DOCUMENT)
            .setType("*/*")
            .addCategory(Intent.CATEGORY_OPENABLE);
    startActivityForResult(i, backup ? 102 : 101);
  }

  void export(boolean backup) {
    repo.async(
        () -> backup ? store.backup().toString(2) : FeedParser.exportOpml(store.shows()),
        (text, error) -> {
          if (error != null) {
            error(error);
            return;
          }
          exportText = text;
          Intent i =
              new Intent(Intent.ACTION_CREATE_DOCUMENT)
                  .addCategory(Intent.CATEGORY_OPENABLE)
                  .setType(backup ? "application/json" : "text/x-opml")
                  .putExtra(Intent.EXTRA_TITLE, backup ? "Tempo-backup.json" : "Tempo-shows.opml");
          startActivityForResult(i, 103);
        });
  }

  void deleteListeningHistory() {
    try { store.beginListeningHistoryReset(); }
    catch (RuntimeException problem) { error(problem); return; }
    airPodsOnPlay.clear();
    PlaybackService service = PlaybackService.active;
    if (service != null) service.forgetListeningHistory();
    pendingPlay = null; searchGeneration++; searchText = ""; localQuery = "";
    searchResults.clear(); showQueries.clear(); discoveryTopic = ""; detailId = "";
    visibleEpisode = null; visibleEpisodeId = ""; uiMemory.clear();
    ArtworkTheme.forget(this); TempoApp.get().discovery.forgetListeningProfile();
    repo.async(() -> { store.deleteListeningHistory(); return true; }, (ignored, problem) -> {
      if (problem != null) { error(problem); return; }
      toast("Listening history deleted. Total hours kept.");
      page = "settings"; settingsGroup = "Library & appearance"; render();
    });
  }

  @Override
  protected void onActivityResult(int request, int result, Intent data) {
    super.onActivityResult(request, result, data);
    if (result != RESULT_OK || data == null) return;
    if (request == IMPORT_AUDIO) {
      LinkedHashSet<Uri> selected = new LinkedHashSet<>();
      ClipData clips = data.getClipData();
      if (clips != null)
        for (int i = 0; i < clips.getItemCount(); i++) {
          Uri uri = clips.getItemAt(i).getUri();
          if (uri != null) selected.add(uri);
        }
      if (data.getData() != null) selected.add(data.getData());
      if (!selected.isEmpty()) importAudio(selected);
      return;
    }
    if (data.getData() == null) return;
    Uri uri = data.getData();
    if (request == 101 || request == 102) importFile(uri, request == 102);
    else if (request == 103) {
      String value = exportText;
      repo.async(
          () -> {
            try (OutputStream out = getContentResolver().openOutputStream(uri)) {
              if (out == null) throw new IOException("Cannot open the selected file");
              out.write(value.getBytes(StandardCharsets.UTF_8));
            }
            return true;
          },
          (v, e) -> {
            if (e != null) error(e);
            else toast("Export saved");
          });
    }
  }

  void importFile(Uri uri, boolean backup) {
    toast("Importing…");
    repo.async(
        () -> {
          try (InputStream in = getContentResolver().openInputStream(uri)) {
            if (in == null) throw new IOException("Cannot read this file");
            if (backup) {
              store.restore(new JSONObject(Repository.readBounded(in, 16 * 1024 * 1024)));
              return store.shows().size();
            }
            return repo.importOpml(in);
          }
        },
        (count, error) -> {
          if (error != null) {
            error(error);
            return;
          }
          toast(backup ? "Backup restored" : count + " new shows imported");
          page = "library";
          render();
          refresh();
        });
  }

  void addFeed() {
    input(
        "Add a podcast RSS feed",
        "https://example.com/feed.xml",
        "",
        url -> {
          try {
            String valid = Repository.validUrl(url);
            Show s = store.show(valid);
            if (s == null) {
              s = new Show();
              s.url = valid;
              s.title = android.net.Uri.parse(valid).getHost();
            }
            s.followed = true;
            store.saveShow(s);
            openShow(s);
          } catch (Exception e) {
            error(e);
          }
        });
  }

  void globalMenu() {
    Visuals.dialog(this)
        .setTitle("Your podcast library")
        .setItems(
            new String[] {
              "Add RSS feed",
              "Import from Pocket Casts / OPML",
              "Export followed shows",
              "Back up listening data",
              "Restore listening backup",
              "Refresh all shows",
              "Settings",
              "Library layout & order",
              "Imported audio"
            },
            (x, n) -> {
              switch (n) {
                case 0:
                  addFeed();
                  break;
                case 1:
                  importGuide();
                  break;
                case 2:
                  export(false);
                  break;
                case 3:
                  export(true);
                  break;
                case 4:
                  pick(true);
                  break;
                case 5:
                  refresh();
                  break;
                case 6:
                  go("settings");
                  break;
                case 7:
                  LibraryScreens.options(this);
                  break;
                case 8:
                  go("imports");
                  break;
              }
            })
        .show();
  }

  void queueMenu() {
    Visuals.dialog(this)
        .setTitle("Up next")
        .setItems(
            new String[] {
              "Prepare episode beginnings", "Download queue for offline", "Clear queue",
              "Save next episode offline"
            },
            (x, n) -> {
              List<Episode> q = store.episodes("queue", null, null, 2000);
              if (n == 3) {
                if (q.isEmpty()) { toast("Queue is empty"); return; }
                Episode next = q.get(0);
                openEpisode(next);
                if (offlineAction != null) offlineAction.saveIfNeeded();
                return;
              }
              if (n == 0) {
                audio.preload(q);
                toast("Preparing on your selected network");
              }
              if (n == 1) {
                for (Episode e : q) download(e);
                toast("Queue added to downloads");
              }
              if (n == 2)
                Visuals.dialog(this)
                    .setTitle("Clear the queue?")
                    .setPositiveButton(
                        "Clear",
                        (a, b) -> {
                          for (Episode e : q) store.removeQueue(e.id);
                          render();
                        })
                    .setNegativeButton("Cancel", null)
                    .show();
            })
        .show();
  }

  void episodeMenu(Episode raw) {
    EpisodeActions.menu(this, raw);
  }

  void download(Episode e) {
    try {
      requestNotifications();
      audio.addDownload(e);
    } catch (Exception x) {
      error(x);
    }
  }

  void downloadOptions(Episode e) {
    if (LocalEpisodes.isLocal(e)) { toast("Saved offline in Imported audio"); return; }
    Download dl = audio.peekDownload(e.id);
    if (dl == null) {
      download(e);
      toast(
          store.prefs.getBoolean("wifi_downloads", true)
              ? "Download queued · Wi-Fi only"
              : "Download queued");
      return;
    }
    String status = downloadStatus(dl);
    Visuals.dialog(this)
        .setTitle("Offline episode")
        .setMessage(status + "\n" + AudioEngine.formatBytes(dl.getBytesDownloaded()))
        .setPositiveButton(
            dl.state == Download.STATE_FAILED ? "Retry" : "OK",
            (x, n) -> {
              if (dl.state == Download.STATE_FAILED) download(e);
            })
        .setNeutralButton(
            "Remove download",
            (x, n) -> {
              audio.removeDownload(e);
              toast("Download removed");
            })
        .show();
  }

  String downloadStatus(Download dl) {
    return switch (dl.state) {
      case Download.STATE_COMPLETED -> "Saved offline";
      case Download.STATE_DOWNLOADING ->
          dl.getPercentDownloaded() >= 0
              ? String.format(Locale.US, "Downloading %.0f%%", dl.getPercentDownloaded())
              : "Downloading";
      case Download.STATE_FAILED -> "Download failed; tap to retry";
      case Download.STATE_STOPPED -> "Download paused";
      case Download.STATE_REMOVING -> "Removing download";
      default ->
          audio.downloads().getRequirements().isUnmeteredNetworkRequired()
              ? "Queued · waiting for Wi-Fi"
              : "Queued";
    };
  }

  void episodeNotes(Episode e) {
    Episode full = store.episode(e.id);
    if (full != null) longText(full.title, full.show + "\n\n" + plain(full.description));
  }

  void share(Episode e) {
    if (LocalEpisodes.isLocal(e)) { toast("Share the original audio from Files."); return; }
    Intent send =
        new Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(
                Intent.EXTRA_TEXT,
                e.title + " — " + e.show + "\n" + (e.website.isEmpty() ? e.audio : e.website));
    startActivity(Intent.createChooser(send, "Share episode"));
  }

  void speedMenu() {
    PlayerScreen.effects(this);
  }

  void sleepMenu() {
    PlaybackService s = PlaybackService.active;
    if (s == null) return;
    Visuals.dialog(this)
        .setTitle("Sleep timer · " + s.sleepLabel())
        .setItems(
            new String[] {
              "Off",
              "15 minutes",
              "30 minutes",
              "45 minutes",
              "60 minutes",
              "End of episode",
              "Custom minutes"
            },
            (x, n) -> {
              if (n == 6) {
                number(
                    "Sleep timer",
                    "Minutes",
                    30,
                    1,
                    720,
                    value -> {
                      s.setSleep(value, false);
                      toast("Sleep timer set");
                    });
                return;
              }
              s.setSleep(n == 0 || n == 5 ? 0 : new int[] {0, 15, 30, 45, 60}[n], n == 5);
              toast("Sleep timer: " + s.sleepLabel());
            })
        .show();
  }

  void bookmarks(Episode e) {
    JSONArray marks = store.bookmarks(e.id);
    List<String> entries = new ArrayList<>();
    entries.add("Add bookmark at current position");
    for (int i = 0; i < marks.length(); i++) {
      JSONObject m = marks.optJSONObject(i);
      entries.add(time(m.optLong("position")) + " · " + m.optString("note", "Bookmark"));
    }
    Visuals.dialog(this)
        .setTitle("Bookmarks")
        .setItems(
            entries.toArray(new String[0]),
            (x, n) -> {
              if (n == 0) {
                PlaybackService s = PlaybackService.active;
                long pos =
                    s != null && s.currentId().equals(e.id)
                        ? s.player.getCurrentPosition()
                        : e.position;
                input(
                    "Bookmark at " + time(pos),
                    "Note (optional)",
                    "",
                    note -> {
                      store.bookmark(e.id, pos, note);
                      toast("Bookmark saved");
                    });
              } else {
                JSONObject m = marks.optJSONObject(n - 1);
                Visuals.dialog(this)
                    .setTitle(entries.get(n))
                    .setPositiveButton(
                        "Play here",
                        (a, b) -> {
                          play(e);
                          handler.postDelayed(
                              () -> {
                                if (PlaybackService.active != null)
                                  PlaybackService.active.seekTo(m.optLong("position"));
                              },
                              100);
                        })
                    .setNeutralButton("Delete", (a, b) -> store.deleteBookmark(m.optLong("id")))
                    .setNegativeButton("Cancel", null)
                    .show();
              }
            })
        .show();
  }

  void showChapters(Episode e) {
    toast("Loading chapters…");
    repo.async(
        () -> repo.chapters(e),
        (chapters, error) -> {
          if (error != null) {
            error(error);
            return;
          }
          if (chapters.isEmpty()) {
            toast("The publisher has not supplied chapters");
            return;
          }
          String[] labels = new String[chapters.size()];
          for (int i = 0; i < labels.length; i++)
            labels[i] = time(chapters.get(i).position) + " · " + chapters.get(i).title;
          Visuals.dialog(this)
              .setTitle("Chapters")
              .setItems(
                  labels,
                  (x, n) -> {
                    play(e);
                    handler.postDelayed(
                        () -> {
                          if (PlaybackService.active != null)
                            PlaybackService.active.seekTo(chapters.get(n).position);
                        },
                        100);
                  })
              .show();
        });
  }

  void showTranscript(Episode e) {
    toast("Loading publisher transcript…");
    repo.async(
        () -> repo.transcript(e),
        (value, error) -> {
          if (error != null) error(error);
          else longText("Transcript", plain(value));
        });
  }

  void showSettings(Show s) {
    if (s == null) return;
    Visuals.dialog(this)
        .setTitle(s.title)
        .setItems(
            new String[] {
              s.followed ? "Unfollow this show" : "Follow this show",
              "Playback speed · " + (s.speed == 0 ? "Default" : s.speed + "×"),
              "Skip opening · " + s.skipStart + " sec",
              "Skip ending · " + s.skipEnd + " sec",
              (s.autoDownload ? "Disable" : "Enable") + " automatic downloads",
              "Folder · " + (s.folder.isEmpty() ? "None" : s.folder),
              "Share RSS feed",
              "Autoqueue new episodes · " + (store.autoQueueEnabled(s.url) ? "On" : "Off")
            },
            (x, n) -> {
              switch (n) {
                case 0:
                  s.followed = !s.followed;
                  store.saveShow(s);
                  render();
                  break;
                case 1:
                  Visuals.dialog(this)
                      .setTitle("Speed for this show")
                      .setItems(
                          new String[] {
                            "Use default", "1×", "1.25×", "1.5×", "1.75×", "2×", "2.5×", "3×"
                          },
                          (a, b) -> {
                            s.speed = new float[] {0, 1, 1.25f, 1.5f, 1.75f, 2, 2.5f, 3}[b];
                            store.saveShow(s);
                            if (PlaybackService.active != null)
                              PlaybackService.active.settingsChanged();
                          })
                      .show();
                  break;
                case 2:
                  number(
                      "Skip opening",
                      "Seconds",
                      s.skipStart,
                      0,
                      3600,
                      value -> {
                        s.skipStart = value;
                        store.saveShow(s);
                      });
                  break;
                case 3:
                  number(
                      "Skip ending",
                      "Seconds",
                      s.skipEnd,
                      0,
                      3600,
                      value -> {
                        s.skipEnd = value;
                        store.saveShow(s);
                      });
                  break;
                case 4:
                  s.autoDownload = !s.autoDownload;
                  store.saveShow(s);
                  if (s.autoDownload) {
                    store.prefs.edit().putBoolean("auto_download", true).apply();
                    scheduleAutoDownloads();
                  }
                  toast(
                      s.autoDownload
                          ? "Auto-download enabled for this show"
                          : "Auto-download disabled");
                  break;
                case 5:
                  input(
                      "Show folder",
                      "Folder name",
                      s.folder,
                      value -> {
                        s.folder = value.trim();
                        store.saveShow(s);
                      });
                  break;
                case 6:
                  startActivity(
                      Intent.createChooser(
                          new Intent(Intent.ACTION_SEND)
                              .setType("text/plain")
                              .putExtra(Intent.EXTRA_TEXT, s.url),
                          "Share RSS feed"));
                  break;
                case 7:
                  if (!s.followed) {
                    toast("Follow this show to use autoqueue");
                    break;
                  }
                  boolean enabled = !store.autoQueueEnabled(s.url);
                  store.setAutoQueue(s.url, enabled);
                  toast(enabled ? "New episodes will be added to Up next" : "Autoqueue turned off");
                  break;
              }
            })
        .show();
  }

  void input(
      String heading, String hint, String initial, java.util.function.Consumer<String> result) {
    EditText e = searchField(hint, initial);
    e.setSingleLine(false);
    LinearLayout wrap = vertical();
    padding(wrap, 20, 8, 20, 8);
    wrap.addView(e, new LinearLayout.LayoutParams(-1, -2));
    AlertDialog dialog =
        Visuals.dialog(this)
            .setTitle(heading)
            .setView(wrap)
            .setPositiveButton("Save", null)
            .setNegativeButton("Cancel", null)
            .create();
    dialog.setOnShowListener(
        v ->
            dialog
                .getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(
                    b -> {
                      dialog.dismiss();
                      result.accept(e.getText().toString().trim());
                    }));
    dialog.show();
  }

  interface NumberResult {
    void done(int value);
  }

  void number(String title, String hint, int initial, int min, int max, NumberResult result) {
    EditText e = searchField(hint, Integer.toString(initial));
    e.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
    LinearLayout wrap = vertical();
    padding(wrap, 20, 6, 20, 6);
    wrap.addView(e);
    AlertDialog dialog =
        Visuals.dialog(this)
            .setTitle(title)
            .setView(wrap)
            .setPositiveButton("Save", null)
            .setNegativeButton("Cancel", null)
            .create();
    dialog.setOnShowListener(
        v ->
            dialog
                .getButton(-1)
                .setOnClickListener(
                    b -> {
                      try {
                        int value = Integer.parseInt(e.getText().toString());
                        if (value < min || value > max) throw new NumberFormatException();
                        dialog.dismiss();
                        result.done(value);
                      } catch (Exception x) {
                        e.setError("Enter " + min + "–" + max);
                      }
                    }));
    dialog.show();
  }

  void longText(String heading, String value) {
    ScrollView scroll = new ScrollView(this);
    TextView t = text(value, 15, INK);
    t.setTextIsSelectable(true);
    t.setMovementMethod(LinkMovementMethod.getInstance());
    padding(t, 20, 10, 20, 20);
    t.setLineSpacing(d(4), 1);
    scroll.addView(t);
    Visuals.dialog(this)
        .setTitle(heading)
        .setView(scroll)
        .setPositiveButton("Close", null)
        .show();
  }

  void error(Exception e) {
    Visuals.dialog(this)
        .setTitle("Couldn’t finish that")
        .setMessage(Repository.message(e))
        .setPositiveButton("OK", null)
        .show();
  }

  void toast(String value) {
    Toast.makeText(this, value, Toast.LENGTH_SHORT).show();
  }

  static String plain(String html) {
    if (html == null) return "";
    return Html.fromHtml(html, Html.FROM_HTML_MODE_COMPACT)
        .toString()
        .replace('\uFFFC', ' ')
        .trim();
  }

  public static String time(long ms) {
    if (ms < 0) ms = 0;
    long sec = ms / 1000;
    return sec >= 3600
        ? String.format(Locale.US, "%d:%02d:%02d", sec / 3600, sec / 60 % 60, sec % 60)
        : String.format(Locale.US, "%d:%02d", sec / 60, sec % 60);
  }

  void back() {
    if (revealedQueueRow != null) {
      closeQueueSwipe();
      return;
    }
    if (page.equals("detail")) {
      if (detailOrigin.equals("queue")) {
        page = "queue";
        render();
      } else go(detailOrigin);
      return;
    }
    if (page.equals("search")) {
      go(searchOrigin.equals("search") ? "discover" : searchOrigin);
      return;
    }
    if (page.equals("queue")) {
      page = queueOrigin;
      render();
      return;
    }
    if (page.equals("playlist")) {
      go("playlists");
      return;
    }
    if (page.equals("settings")) {
      if (!settingsGroup.isEmpty()) {
        settingsGroup = "";
        render();
        return;
      }
      go("profile");
      return;
    }
    if (page.equals("player")) {
      page = previous.equals("player") ? "listen" : previous;
      render();
    } else if (page.equals("show")) go(showOrigin.equals("show") ? "library" : showOrigin);
    else if (page.equals("episodes")) go("library");
    else if (!page.equals("library")) go("library");
    else super.onBackPressed();
  }

  @Override
  public void onBackPressed() {
    View focused = root == null ? null : root.findFocus();
    if (keyboardVisible && (searchEditorBar != null || focused instanceof EditText)) {
      InputMethodManager ime = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
      if (ime != null) ime.hideSoftInputFromWindow(root.getWindowToken(), 0);
      if (focused instanceof EditText) {
        focused.clearFocus();
        root.requestFocus();
      }
      return;
    }
    back();
  }

  @Override
  public boolean onKeyDown(int key, KeyEvent event) {
    View focused = getCurrentFocus();
    if (focused instanceof EditText) return super.onKeyDown(key, event);
    if (event.getRepeatCount() > 0) return super.onKeyDown(key, event);
    switch (key) {
      case KeyEvent.KEYCODE_5:
        toggle();
        return true;
      case KeyEvent.KEYCODE_4:
        skip(-store.prefs.getInt("skip_back", 15) * 1000L);
        return true;
      case KeyEvent.KEYCODE_6:
        skip(store.prefs.getInt("skip_forward", 30) * 1000L);
        return true;
      case KeyEvent.KEYCODE_1:
        go("listen");
        return true;
      case KeyEvent.KEYCODE_2:
        go("library");
        return true;
      case KeyEvent.KEYCODE_3:
        go("queue");
        return true;
      case KeyEvent.KEYCODE_0:
        previous = page;
        page = "player";
        render();
        return true;
      case KeyEvent.KEYCODE_STAR:
        speedMenu();
        return true;
      case KeyEvent.KEYCODE_POUND:
        sleepMenu();
        return true;
      case KeyEvent.KEYCODE_MENU:
        if (page.equals("player")) {
          Episode e = currentEpisode();
          if (e != null) episodeMenu(e);
        } else globalMenu();
        return true;
      default:
        return super.onKeyDown(key, event);
    }
  }

  final class EpisodeAdapter extends BaseAdapter {
    final List<Episode> eps;

    EpisodeAdapter(List<Episode> a) {
      eps = new ArrayList<>(a);
    }

    @Override
    public int getCount() {
      return eps.size();
    }

    @Override
    public Episode getItem(int n) {
      return eps.get(n);
    }

    @Override
    public long getItemId(int n) {
      return stableId(getItem(n).id);
    }

    @Override
    public boolean hasStableIds() {
      return true;
    }

    @Override
    public View getView(int pos, View recycled, android.view.ViewGroup parent) {
      EpisodeRow row = recycled instanceof EpisodeRow ? (EpisodeRow) recycled : new EpisodeRow();
      row.bind(eps.get(pos));
      return row;
    }
  }

  void closeQueueSwipe() {
    if (revealedQueueRow == null) return;
    EpisodeRow row = revealedQueueRow;
    revealedQueueRow = null;
    row.resetSwipe();
  }

  private final DateFormat episodeDate = new SimpleDateFormat("MMM d", Locale.getDefault());

  final class EpisodeRow extends LinearLayout {
    FrameLayout art;
    LinearLayout copy;
    TextView show, name, meta;
    Icon action;
    Episode episode;
    LinearLayout swipeContent, queueActions;
    Icon queueFirst, queueLast;
    boolean revealedRemove;
    float downX, downY;
    boolean swiping, verticalDrag;

    EpisodeRow() {
      super(MainActivity.this);
      setOrientation(VERTICAL);
      padding(this, 8, 3, 8, 3);
      setBackground(touch(MainActivity.this, Color.TRANSPARENT, 16));
      setFocusable(true);
      setDescendantFocusability(FOCUS_AFTER_DESCENDANTS);
      LinearLayout row = horizontal();
      swipeContent = row;
      row.setBackground(shape(SURFACE, 16, MainActivity.this));
      padding(row, 8, compact() ? 7 : 9, 4, compact() ? 7 : 9);
      art = new FrameLayout(MainActivity.this);
      int coverWidth = compact() ? 40 : 48;
      int artSize = d(coverWidth);
      row.addView(art, new LinearLayout.LayoutParams(artSize, artSize));
      if (page.equals("show")) art.setVisibility(View.GONE);
      copy = vertical();
      padding(copy, page.equals("show") ? 0 : 10, 0, 2, 0);
      show = text("", 12f, MUTED);
      show.setMaxLines(1);
      show.setEllipsize(TextUtils.TruncateAt.END);
      if (page.equals("show")) show.setVisibility(View.GONE);
      name = title("", 15);
      name.setMaxLines(2);
      name.setEllipsize(TextUtils.TruncateAt.END);
      copy.addView(name);
      copy.addView(show);
      meta = text("", 12f, MUTED);
      meta.setMaxLines(1);
      meta.setEllipsize(TextUtils.TruncateAt.END);
      copy.addView(meta);
      row.addView(copy, new LinearLayout.LayoutParams(0, -2, 1));
      action = icon("play", "Play episode", () -> play(episode));
      action.setBackground(insetTouch(MainActivity.this, SOFT, 20, 5, 7));
      action.setOnLongClickListener(v -> {
        EpisodeActions.queueMenu(MainActivity.this, episode);
        return true;
      });
      row.addView(action);
      if (page.equals("playlist")) {
        Icon queue = icon("queue", "Up Next options",
            () -> EpisodeActions.queueMenu(MainActivity.this, episode));
        row.addView(queue, new LinearLayout.LayoutParams(d(48), d(48)));
      }
      FrameLayout layers = new FrameLayout(MainActivity.this);
      layers.setBackground(shape(SURFACE, 16, MainActivity.this));
      layers.setClipToOutline(true);
      queueActions = horizontal();
      queueActions.setBackgroundColor(SELECTED);
      queueFirst = icon("queue", "Add to front of queue", () -> revealedAction(true));
      queueLast = icon("queue", "Add to end of queue", () -> revealedAction(false));
      queueActions.addView(queueFirst);
      queueActions.addView(queueLast);
      queueActions.setVisibility(INVISIBLE);
      queueActions.setGravity(Gravity.CENTER_VERTICAL);
      layers.addView(queueActions, new FrameLayout.LayoutParams(d(88), -1, Gravity.LEFT));
      layers.addView(row, new FrameLayout.LayoutParams(-1, -2));
      addView(layers);
      View rule = line();
      rule.setAlpha(0f);
      LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, 1);
      p.setMargins(d(page.equals("show") ? 16 : coverWidth + 26), 0, d(16), 0);
      addView(rule, p);
      setOnClickListener(v -> {
        if (revealedQueueRow == this) closeQueueSwipe();
        else openEpisode(episode);
      });
      setOnLongClickListener(
          v -> {
            episodeMenu(episode);
            return true;
          });
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent event) {
      if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
        if (revealedQueueRow != this) closeQueueSwipe();
        downX = event.getX();
        downY = event.getY();
        swiping = false;
        verticalDrag = false;
      } else if (event.getActionMasked() == MotionEvent.ACTION_MOVE && !verticalDrag) {
        float dx = event.getX() - downX, dy = event.getY() - downY;
        if (Math.abs(dy) > d(16) && Math.abs(dy) > Math.abs(dx)) verticalDrag = true;
        else if (Math.abs(dx) > d(20) && Math.abs(dx) > Math.abs(dy) * 1.4) {
          swiping = true;
          getParent().requestDisallowInterceptTouchEvent(true);
          return true;
        }
      }
      return swiping || super.onInterceptTouchEvent(event);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
      if (!swiping && event.getActionMasked() == MotionEvent.ACTION_MOVE && !verticalDrag) {
        float dx = event.getX() - downX, dy = event.getY() - downY;
        if (Math.abs(dx) > d(20) && Math.abs(dx) > Math.abs(dy) * 1.4) {
          swiping = true;
          getParent().requestDisallowInterceptTouchEvent(true);
        }
      }
      if (swiping) {
        float dx = event.getX() - downX;
        swipeContent.setTranslationX(Math.max(-getWidth(), Math.min(getWidth(), dx)));
        setBackgroundColor(dx > 0 ? ACCENT : Visuals.LINE);
        if (event.getActionMasked() == MotionEvent.ACTION_UP
            || event.getActionMasked() == MotionEvent.ACTION_CANCEL) {
          boolean apply =
              event.getActionMasked() == MotionEvent.ACTION_UP
                  && Math.abs(dx) > Math.min(d(72), getWidth() * .28f);
          swiping = false;
          closeQueueSwipe();
          resetSwipe();
          getParent().requestDisallowInterceptTouchEvent(false);
          if (apply) {
            if (dx > 0 && dx < getWidth() * .55f)
              revealQueueActions();
            else if (dx > 0 && page.equals("queue"))
              EpisodeActions.queue(MainActivity.this, episode,
                  store.prefs.getString("swipe_queue", "next").equals("next"));
            else if (dx > 0 || page.equals("queue"))
              EpisodeActions.swipeQueue(MainActivity.this, episode);
            else EpisodeActions.swipeLeft(MainActivity.this, episode);
          }
          setPressed(false);
        }
        return true;
      }
      return super.onTouchEvent(event);
    }

    private void revealQueueActions() {
      boolean inQueue = page.equals("queue");
      boolean remove = !inQueue && store.isQueued(episode.id);
      revealedRemove = remove;
      queueFirst.setName(remove ? "close" : "up");
      queueFirst.setContentDescription(remove ? "Remove from queue"
          : inQueue ? "Move to top" : "Add to front of queue");
      queueLast.setName("down");
      queueLast.setContentDescription(inQueue ? "Move to bottom" : "Add to end of queue");
      queueLast.setVisibility(remove ? GONE : VISIBLE);
      queueActions.setVisibility(VISIBLE);
      revealedQueueRow = this;
      swipeContent.setTranslationX(d(remove ? 44 : 88));
    }

    private void revealedAction(boolean first) {
      closeQueueSwipe();
      if (first && revealedRemove)
        EpisodeActions.removeFromQueue(MainActivity.this, episode);
      else EpisodeActions.queue(MainActivity.this, episode, first);
    }

    private void resetSwipe() {
      swipeContent.setTranslationX(0);
      queueActions.setVisibility(INVISIBLE);
      setBackground(touch(MainActivity.this, Color.TRANSPARENT, 0));
    }

    void bind(Episode e) {
      if (revealedQueueRow == this) closeQueueSwipe();
      episode = e;
      setTag("episode:" + e.id);
      action.setTag("episode-play:" + e.id);
      if (art.getChildCount() == 0)
        art.addView(
            new Cover(MainActivity.this, e.show, e.image), new FrameLayout.LayoutParams(-1, -1));
      else ((Cover) art.getChildAt(0)).bind(e.show, e.image);
      show.setText(e.show);
      name.setText(e.title);
      name.setTextColor(e.played ? MUTED : INK);
      Download dl = audio.peekDownload(e.id);
      String desc =
          dl != null
              ? downloadStatus(dl)
              : e.archived
                  ? "Archived"
                  : e.played
                      ? "Played"
                      : e.position > 0
                          ? time(Math.max(0, e.duration - e.position)) + " left"
                          : e.duration > 0 ? Math.max(1, e.duration / 60_000) + " min" : "Episode";
      if (dl == null && !e.played && audio.headPrepared(e)) desc += " · Start cached";
      if (dl == null && e.published > 0)
        desc +=
            " · "
                + episodeDate.format(e.published);
      if (e.starred) desc += " · Starred";
      meta.setText(desc);
      action.setContentDescription("Play " + e.title);
      setContentDescription(
          e.show
              + ", "
              + e.title
              + ", "
              + desc
              + ". Open episode details. Long press for actions.");
    }
  }

  final class ShowAdapter extends BaseAdapter {
    final List<Show> shows;

    ShowAdapter(List<Show> ss) {
      shows = ss;
    }

    @Override
    public int getCount() {
      return shows.size();
    }

    @Override
    public Show getItem(int n) {
      return shows.get(n);
    }

    @Override
    public long getItemId(int n) {
      return stableId(shows.get(n).url);
    }

    @Override
    public boolean hasStableIds() {
      return true;
    }

    @Override
    public View getView(int n, View recycled, android.view.ViewGroup parent) {
      Show s = shows.get(n);
      LinearLayout row;
      if (recycled instanceof LinearLayout) row = (LinearLayout) recycled;
      else {
        row = horizontal();
        padding(row, 16, 9, 12, 9);
        row.addView(
            new Cover(MainActivity.this, "", ""), new LinearLayout.LayoutParams(d(48), d(48)));
        LinearLayout copy = vertical();
        padding(copy, 12, 0, 0, 0);
        TextView name = title("", 15);
        name.setMaxLines(2);
        name.setEllipsize(TextUtils.TruncateAt.END);
        copy.addView(name);
        TextView author = text("", 11, MUTED);
        author.setMaxLines(1);
        author.setEllipsize(TextUtils.TruncateAt.END);
        copy.addView(author);
        row.addView(copy, new LinearLayout.LayoutParams(0, -2, 1));
        Icon arrow = icon("chevron", "Open podcast", () -> {});
        arrow.tint = MUTED;
        row.addView(arrow);
        row.setFocusable(true);
        row.setBackground(insetTouch(MainActivity.this, SURFACE, 16, 8, 3));
      }
      row.setTag("show:" + s.url);
      ((Cover) row.getChildAt(0)).bind(s.title, s.image);
      LinearLayout copy = (LinearLayout) row.getChildAt(1);
      ((TextView) copy.getChildAt(0)).setText(s.title);
      ((TextView) copy.getChildAt(1)).setText(!s.folder.isEmpty() ? s.folder : s.author);
      View arrow = row.getChildAt(2);
      arrow.setContentDescription("Open " + s.title);
      arrow.setOnClickListener(v -> openShow(s));
      row.setOnClickListener(v -> openShow(s));
      row.setOnLongClickListener(
          v -> {
            showSettings(store.show(s.url));
            return true;
          });
      return row;
    }
  }
}
