package app.tempo.podcasts;

import static app.tempo.podcasts.Models.*;
import static app.tempo.podcasts.Visuals.*;

import android.app.AlertDialog;
import android.content.res.ColorStateList;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;

/** Familiar podcast controls, sized for the F21 instead of squeezed desktop controls. */
final class PlayerScreen {
  private PlayerScreen() {}

  static void render(MainActivity a) {
    Episode e = a.currentEpisode();
    a.playerEpisodeId = e == null ? "" : e.id;
    if (e == null) {
      ListView l = a.newList();
      a.empty(
          l,
          "Ready when you are",
          "Choose an episode from a show or Up next.",
          "Find a podcast",
          () -> a.go("discover"));
      a.setEpisodes(l, java.util.List.of());
      return;
    }
    int width = a.getResources().getConfiguration().screenWidthDp;
    int height = a.getResources().getConfiguration().screenHeightDp;
    boolean landscape = width > height, shortScreen = height < 550, tiny = height < 380;
    float font = a.getResources().getConfiguration().fontScale;
    boolean largestTextOnNarrowScreen = width <= 280 && font >= 1.6f;
    a.root.setBackground(nowPlayingBackground(e.show, cachedArtwork(e.image)));
    Cover playerCover = null;
    PlayerSheet frame = new PlayerSheet(a, a::back);
    int side = tiny ? 12 : width <= 320 ? 14 : 20;
    a.padding(frame, side, tiny ? 2 : 6, side, tiny ? 4 : 10);
    a.body.addView(frame, new FrameLayout.LayoutParams(-1, -1));
    // Details can scroll independently. Transport never gains a fourth horizontal control.
    ScrollView details = new ScrollView(a);
    frame.details(details);
    details.setFillViewport(false);
    details.setVerticalScrollBarEnabled(false);
    details.setTag("player:details");
    LinearLayout content = a.vertical();
    details.addView(content, new ScrollView.LayoutParams(-1, -2));
    if (landscape) {
      frame.setOrientation(LinearLayout.HORIZONTAL);
      frame.addView(details, new LinearLayout.LayoutParams(0, -1, .38f));
    } else frame.addView(details, new LinearLayout.LayoutParams(-1, 0, 1));
    if (!shortScreen) {
      LinearLayout art = a.horizontal();
      art.setGravity(Gravity.CENTER);
      int metadataSpace = font >= 1.6f ? 455 : 412;
      int size = Math.min(336, Math.min(width - 2 * side - 16, height - metadataSpace));
      Cover artwork = new Cover(a, e.show, e.image);
      playerCover = artwork;
      Gestures.vertical(artwork, () -> a.go("queue"), a::back);
      artwork.setTag("player:cover");
      art.addView(artwork, new LinearLayout.LayoutParams(a.d(size), a.d(size)));
      content.addView(art);
      a.gap(content, height >= 650 ? 24 : 12);
    }
    LinearLayout hero = a.horizontal();
    if (shortScreen) {
      hero.setGravity(Gravity.TOP);
      if (!tiny) a.padding(hero, 2, 4, 2, 4);
    }
    boolean thumbnail = shortScreen && !landscape && !largestTextOnNarrowScreen;
    if (thumbnail) {
      Cover artwork = new Cover(a, e.show, e.image);
      playerCover = artwork;
      Gestures.vertical(artwork, () -> a.go("queue"), a::back);
      int thumb = tiny ? 40 : width <= 260 || font >= 1.6f ? 46 : 66;
      artwork.setTag("player:cover");
      hero.addView(artwork, new LinearLayout.LayoutParams(a.d(thumb), a.d(thumb)));
    }
    if (playerCover != null) {
      playerCover.onArtworkReady(bitmap -> {
        if (a.page.equals("player") && e.id.equals(a.playerEpisodeId))
          a.root.setBackground(nowPlayingBackground(e.show, bitmap));
      });
    }
    LinearLayout words = a.vertical();
    if (thumbnail) a.padding(words, 12, 0, 0, 0);
    TextView title = a.title(e.title, tiny || largestTextOnNarrowScreen ? 15 : shortScreen ? 18 : height < 650 ? 21 : 26);
    title.setTag("player:episode-title");
    title.setMaxLines(tiny && font >= 1.6f ? 1 : shortScreen ? 2 : 3);
    title.setEllipsize(TextUtils.TruncateAt.END);
    title.setOnClickListener(v -> a.openEpisode(e));
    words.addView(title);
    TextView show = a.text(e.show, 13, MUTED);
    show.setMaxLines(1);
    show.setEllipsize(TextUtils.TruncateAt.END);
    a.padding(show, 0, 3, 0, 0);
    show.setOnClickListener(
        v -> {
          Show s = a.store.show(e.feed);
          if (s != null) a.openShow(s);
        });
    words.addView(show);
    hero.addView(words, new LinearLayout.LayoutParams(0, -2, 1));
    content.addView(hero);
    if (shortScreen && font >= 1.5f) show.setVisibility(View.GONE);
    a.playerStatus = a.text("", tiny ? 10 : 11, MUTED);
    a.playerStatus.setEllipsize(TextUtils.TruncateAt.END);
    a.playerStatus.setMaxLines(1);
    a.playerStatus.setGravity(Gravity.CENTER);
    a.padding(a.playerStatus, 4, 0, 4, 0);
    a.playerStatus.setTag("player:connection-status");
    a.playerStatus.setVisibility(View.GONE);
    words.addView(a.playerStatus);
    LinearLayout controls = a.vertical();
    controls.setGravity(Gravity.BOTTOM);
    if (landscape) {
      a.padding(controls, 12, 0, 0, 0);
      frame.addView(controls, new LinearLayout.LayoutParams(0, -1, .62f));
    } else frame.addView(controls, new LinearLayout.LayoutParams(-1, -2));
    a.seek = new SeekBar(a);
    a.seek.setContentDescription("Episode playback position");
    a.seek.setMax(1000);
    a.seek.setProgressTintList(ColorStateList.valueOf(ACCENT));
    a.seek.setSecondaryProgressTintList(ColorStateList.valueOf(
        androidx.core.graphics.ColorUtils.blendARGB(LINE, ACCENT, .34f)));
    a.seek.setProgressBackgroundTintList(ColorStateList.valueOf(LINE));
    a.seek.setThumbTintList(ColorStateList.valueOf(ACCENT));
    a.seek.setOnSeekBarChangeListener(
        new SeekBar.OnSeekBarChangeListener() {
          @Override
          public void onProgressChanged(SeekBar bar, int progress, boolean user) {
            PlaybackService s = PlaybackService.active;
            if (user && s != null && s.player.getDuration() > 0) {
              a.playerTime.setText(MainActivity.time(s.player.getDuration() * progress / 1000));
              a.playerRemaining.setText(
                  "−" + MainActivity.time(s.player.getDuration() * (1000 - progress) / 1000));
              if (!a.dragging) s.seekTo(s.player.getDuration() * progress / 1000);
            }
          }

          @Override
          public void onStartTrackingTouch(SeekBar bar) {
            a.dragging = true;
          }

          @Override
          public void onStopTrackingTouch(SeekBar bar) {
            PlaybackService s = PlaybackService.active;
            if (s != null && s.player.getDuration() > 0)
              s.seekTo(s.player.getDuration() * bar.getProgress() / 1000);
            a.dragging = false;
          }
        });
    controls.addView(a.seek, new LinearLayout.LayoutParams(-1, a.d(tiny ? 28 : 40)));
    LinearLayout times = a.horizontal();
    a.playerTime = a.text("0:00", tiny ? 10 : 12, MUTED);
    a.playerRemaining = a.text("−" + MainActivity.time(e.duration), tiny ? 10 : 12, MUTED);
    a.playerTime.setFontFeatureSettings("tnum");
    a.playerRemaining.setFontFeatureSettings("tnum");
    a.playerRemaining.setGravity(Gravity.END);
    a.playerTime.setMaxLines(1);
    a.playerRemaining.setMaxLines(1);
    times.setTag("player:time-labels");
    times.addView(a.playerTime, new LinearLayout.LayoutParams(0, -2, 1));
    times.addView(a.playerRemaining, new LinearLayout.LayoutParams(0, -2, 1));
    a.padding(times, 8, 0, 8, 0);
    controls.addView(times);
    LinearLayout transport = a.horizontal();
    transport.setGravity(Gravity.CENTER);
    transport.setTag("player:transport");
    int back = a.store.prefs.getInt("skip_back", 15),
        forward = a.store.prefs.getInt("skip_forward", 30);
    Icon rewind =
        a.icon(
            "rewind:" + back,
            "Rewind " + back + " seconds",
            () -> a.skip(-a.store.prefs.getInt("skip_back", 15) * 1000L));
    rewind.glyphScale = .72f;
    transport.addView(rewind, new LinearLayout.LayoutParams(0, a.d(56), 1));
    a.playerPlay = a.icon("play", "Play or pause", a::toggle);
    a.playerPlay.tint = ON_PRIMARY;
    a.playerPlay.glyphScale = .55f;
    a.playerPlay.setBackground(touch(a, PRIMARY, 40));
    transport.addView(
        a.playerPlay, new LinearLayout.LayoutParams(a.d(tiny ? 56 : 64), a.d(tiny ? 56 : 64)));
    Icon advance =
        a.icon(
            "forward:" + forward,
            "Forward " + forward + " seconds",
            () -> a.skip(a.store.prefs.getInt("skip_forward", 30) * 1000L));
    advance.glyphScale = .72f;
    transport.addView(advance, new LinearLayout.LayoutParams(0, a.d(56), 1));
    controls.addView(transport, new LinearLayout.LayoutParams(-1, a.d(tiny ? 58 : 76)));
    LinearLayout tools = a.horizontal();
    tools.setGravity(Gravity.TOP);
    tools.setBackground(shape(SOFT, 14, a));
    tools.setTag("player:tools");
    String[] names = {"effects", "sleep", "notes", "queue"};
    String[] labels = {"Effects", "Sleep", "Notes", "Queue"};
    for (int n = 0; n < names.length; n++) {
      final int index = n;
      LinearLayout tool = a.vertical();
      tool.setGravity(Gravity.CENTER);
      a.padding(tool, 0, tiny ? 2 : 4, 0, tiny ? 2 : 4);
      tool.setMinimumHeight(a.d(tiny ? 48 : 56));
      tool.setFocusable(true);
      tool.setTag("tool:" + labels[n]);
      tool.setContentDescription(
          n == 0 ? "Playback effects, " + a.speedText() : n == 3 ? "Open Up next" : labels[n]);
      tool.setBackground(touch(a, android.graphics.Color.TRANSPARENT, 10));
      tool.setOnClickListener(
          v -> {
            switch (index) {
              case 0:
                a.speedMenu();
                break;
              case 1:
                a.sleepMenu();
                break;
              case 2:
                a.episodeNotes(e);
                break;
              case 3:
                a.go("queue");
                break;
            }
          });
      Icon icon = new Icon(a, names[n], INK);
      icon.glyphScale = .84f;
      icon.setClickable(false);
      icon.setFocusable(false);
      icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
      tool.addView(icon, new LinearLayout.LayoutParams(a.d(tiny ? 18 : 21), a.d(tiny ? 18 : 21)));
      TextView label = a.text(labels[n], tiny || font >= 1.6f ? 10 : 11, INK);
      label.setTypeface(MainActivity.MEDIUM);
      label.setMaxLines(1);
      label.setEllipsize(TextUtils.TruncateAt.END);
      label.setGravity(Gravity.CENTER);
      if (!largestTextOnNarrowScreen) tool.addView(label, new LinearLayout.LayoutParams(-1, -2));
      LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
      lp.setMargins(a.d(1), 0, a.d(1), 0);
      tools.addView(tool, lp);
    }
    controls.addView(tools);
    // At extreme font sizes in a very short window, allow the details to collapse, not the buttons.
    if (tiny && font > 1.5f) {
      show.setVisibility(View.GONE);
    }
  }

  static void effects(MainActivity a) {
    Episode episode = a.currentEpisode();
    Show show = episode == null ? null : a.store.show(episode.feed);
    ScrollView scroll = new ScrollView(a);
    LinearLayout content = a.vertical();
    a.padding(content, 20, 6, 20, 18);
    scroll.addView(content);
    TextView intro = a.text("Speed, silence trimming, and voice boost in one place.", 14, MUTED);
    content.addView(intro);
    a.gap(content, 12);
    Spinner scope = new Spinner(a);
    String[] scopes =
        show == null
            ? new String[] {"All podcasts"}
            : new String[] {"All podcasts", "This podcast"};
    ArrayAdapter<String> adapter =
        new ArrayAdapter<>(a, android.R.layout.simple_spinner_dropdown_item, scopes);
    scope.setAdapter(adapter);
    scope.setContentDescription("Playback effects scope");
    scope.setMinimumHeight(a.d(48));
    content.addView(scope);
    TextView speed = a.button("Speed", false, () -> {});
    content.addView(speed);
    Switch silence = new Switch(a), boost = new Switch(a);
    silence.setText("Trim silence");
    boost.setText("Voice boost");
    for (Switch control : new Switch[] {silence, boost}) {
      control.setTextColor(INK);
      control.setTextSize(15);
      control.setMinHeight(a.d(56));
      content.addView(control, new LinearLayout.LayoutParams(-1, -2));
    }
    Runnable sync =
        () -> {
          boolean custom = scope.getSelectedItemPosition() == 1;
          String sk = custom ? PlaybackService.effectKey(show, "silence") : "silence",
              bk = custom ? PlaybackService.effectKey(show, "boost") : "boost";
          float value = custom && show.speed > 0 ? show.speed : a.store.prefs.getFloat("speed", 1);
          speed.setText("Playback speed  ·  " + value + "×");
          silence.setOnCheckedChangeListener(null);
          boost.setOnCheckedChangeListener(null);
          silence.setChecked(
              a.store.prefs.getBoolean(sk, a.store.prefs.getBoolean("silence", false)));
          boost.setChecked(a.store.prefs.getBoolean(bk, a.store.prefs.getBoolean("boost", false)));
          silence.setOnCheckedChangeListener(
              (v, on) -> {
                a.store.prefs.edit().putBoolean(sk, on).apply();
                changed();
              });
          boost.setOnCheckedChangeListener(
              (v, on) -> {
                a.store.prefs.edit().putBoolean(bk, on).apply();
                changed();
              });
        };
    scope.setOnItemSelectedListener(
        new AdapterView.OnItemSelectedListener() {
          @Override
          public void onItemSelected(AdapterView<?> p, View v, int at, long id) {
            sync.run();
          }

          @Override
          public void onNothingSelected(AdapterView<?> p) {}
        });
    speed.setOnClickListener(
        v -> {
          float[] speeds = {.5f, .75f, 1f, 1.1f, 1.25f, 1.5f, 1.75f, 2f, 2.5f, 3f};
          String[] labels = new String[speeds.length];
          for (int n = 0; n < labels.length; n++) labels[n] = speeds[n] + "×";
          Visuals.dialog(a)
              .setTitle("Playback speed")
              .setItems(
                  labels,
                  (d, n) -> {
                    if (scope.getSelectedItemPosition() == 1) {
                      show.speed = speeds[n];
                      a.store.saveShow(show);
                    } else a.store.prefs.edit().putFloat("speed", speeds[n]).apply();
                    changed();
                    sync.run();
                  })
              .show();
        });
    if (show != null) {
      a.gap(content, 8);
      content.addView(
          a.button(
              "Use defaults for this podcast",
              false,
              () -> {
                show.speed = 0;
                a.store.saveShow(show);
                a.store
                    .prefs
                    .edit()
                    .remove(PlaybackService.effectKey(show, "silence"))
                    .remove(PlaybackService.effectKey(show, "boost"))
                    .apply();
                changed();
                sync.run();
              }));
      if (show.speed > 0
          || a.store.prefs.contains(PlaybackService.effectKey(show, "silence"))
          || a.store.prefs.contains(PlaybackService.effectKey(show, "boost")))
        scope.setSelection(1);
    }
    sync.run();
    AlertDialog dialog =
        Visuals.dialog(a)
            .setTitle("Playback effects")
            .setView(scroll)
            .setPositiveButton("Done", null)
            .create();
    dialog.setOnDismissListener(
        d -> {
          if (a.page.equals("player")) a.render();
        });
    dialog.show();
  }

  private static void changed() {
    if (PlaybackService.active != null) PlaybackService.active.settingsChanged();
  }
}
