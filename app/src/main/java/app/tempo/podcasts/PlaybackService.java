package app.tempo.podcasts;

import static app.tempo.podcasts.Models.*;

import android.app.*;
import android.content.*;
import android.net.*;
import android.os.*;
import android.view.KeyEvent;
import androidx.media3.common.*;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.HttpDataSource;
import androidx.media3.exoplayer.*;
import androidx.media3.exoplayer.audio.*;
import androidx.media3.exoplayer.offline.Download;
import androidx.media3.exoplayer.source.*;
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy;
import androidx.media3.session.*;
import java.util.*;

@androidx.annotation.OptIn(markerClass = UnstableApi.class)
public class PlaybackService extends MediaSessionService {
  private static final long HEADSET_PRESS_WINDOW_MS = 300;
  private static final long MAX_RETRY_DELAY_MS = 30_000;
  private static final long RETRY_WAKE_GRACE_MS = 5_000;
  private static final int[] TIME_SKIP_COMMANDS = {
    Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_PREVIOUS,
    Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM
  };
  public static PlaybackService active;
  public ExoPlayer player;
  private MediaSession session;
  private PodcastLoadControl loadControl;
  private boolean reservingBandwidth;
  private final StreamWatch.Progress streamProgress = new StreamWatch.Progress();
  private boolean progressiveStream;
  private boolean routeChanged;
  private boolean localSourceActive, explicitSeek;
  Player.Listener playbackEvents;
  private PodStore store;
  private AudioEngine engine;
  private ConnectivityManager connectivity;
  private Network validatedDefault;
  private PowerManager.WakeLock recoveryWake;
  private final Handler main = new Handler(Looper.getMainLooper());
  private int headsetPresses;
  private int lastHeadsetDevice;
  private long lastHeadsetPressTime;
  private long uninterruptedSince, lastNetworkStall;
  private final Runnable headsetAction = this::finishHeadsetPresses;
  private String current = "", error = "";
  private long lastSave, lastTick, sleepAt, startedAt, listenedPending, audioPending, lastPreload;
  private long firstAudioMs = -1, bufferEvents;
  private boolean startedForPlayback;
  private boolean sleepAtEnd, preparing, wanted, initializing, destroying, recoveryExpedited;
  private boolean forgettingHistory;
  private long retryAt, recoveryWakeUntil;
  private int retry, skipEndSeconds;
  private android.media.audiofx.LoudnessEnhancer enhancer;

  @Override
  public void onCreate() {
    super.onCreate();
    active = this;
    store = TempoApp.get().store;
    engine = TempoApp.get().audio;
    initializing = true;
    long now = System.currentTimeMillis();
    long deadline = store.prefs.getLong("sleep_deadline", 0);
    sleepAtEnd = store.prefs.getBoolean("sleep_at_end", false);
    if (deadline > now) sleepAt = SystemClock.elapsedRealtime() + deadline - now;
    wanted = canRecover(store.prefs, now);
    if (deadline != 0 && deadline <= now) {
      store.prefs.edit().putBoolean("playback_wanted", false).remove("sleep_deadline").apply();
    }
    PlaybackJournal.record(
        store.prefs,
        wanted ? "Playback service recreated; recovery requested" : "Playback service created");
    PowerManager power = (PowerManager) getSystemService(POWER_SERVICE);
    recoveryWake = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Tempo:connectionRecovery");
    recoveryWake.setReferenceCounted(false);
    loadControl = new PodcastLoadControl();
    player =
        new ExoPlayer.Builder(this)
            .setMediaSourceFactory(
                new DefaultMediaSourceFactory(engine.streaming())
                    .setLoadErrorHandlingPolicy(new DefaultLoadErrorHandlingPolicy(6)))
            .setLoadControl(loadControl)
            .setAudioAttributes(
                new AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
                    .build(),
                true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setSeekBackIncrementMs(store.prefs.getInt("skip_back", 15) * 1000L)
            .setSeekForwardIncrementMs(store.prefs.getInt("skip_forward", 30) * 1000L)
            .build();
    Player sessionPlayer =
        new ForwardingPlayer(player) {
          @Override
          public void pause() {
            setWanted(false);
            super.pause();
          }

          @Override
          public void stop() {
            setWanted(false);
            save();
            super.stop();
          }

          @Override
          public void play() {
            setPlayWhenReady(true);
          }

          @Override
          public void setPlayWhenReady(boolean ready) {
            clearHeadsetPresses();
            setWanted(ready);
            if (ready) {
              updateBandwidthPriority();
              if (player.getPlaybackState() == Player.STATE_IDLE
                  || player.getPlayerError() != null) prepareExplicitPlayback();
              updateForeground();
            }
            super.setPlayWhenReady(ready);
          }

          @Override
          public void seekBack() {
            seekByPreference(false);
          }

          @Override
          public void seekForward() {
            seekByPreference(true);
          }

          @Override
          public boolean isCommandAvailable(int command) {
            if (command == Player.COMMAND_SEEK_TO_NEXT || command == Player.COMMAND_SEEK_TO_PREVIOUS
                || command == Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM
                || command == Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
              return super.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM);
            return super.isCommandAvailable(command);
          }

          @Override
          public Player.Commands getAvailableCommands() {
            Player.Commands.Builder commands = super.getAvailableCommands().buildUpon()
                .removeAll(TIME_SKIP_COMMANDS);
            if (super.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM))
              commands.addAll(TIME_SKIP_COMMANDS);
            return commands.build();
          }

          @Override
          public void seekToNext() {
            seekForward();
          }

          @Override
          public void seekToPrevious() {
            seekBack();
          }

          @Override
          public void seekToNextMediaItem() {
            seekForward();
          }

          @Override
          public void seekToPreviousMediaItem() {
            seekBack();
          }

          @Override
          public long getSeekBackIncrement() {
            return store.prefs.getInt("skip_back", 15) * 1000L;
          }

          @Override
          public long getSeekForwardIncrement() {
            return store.prefs.getInt("skip_forward", 30) * 1000L;
          }
        };
    session =
        // Derive controller event snapshots from the remapped player state. A plain
        // ForwardingPlayer otherwise forwards the underlying command list unchanged.
        new MediaSession.Builder(this, new ForwardingSimpleBasePlayer(sessionPlayer))
            .setBitmapLoader(new CachedNotificationArtwork())
            .setSessionActivity(
                PendingIntent.getActivity(
                    this,
                    0,
                    new Intent(this, MainActivity.class),
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE))
            .setCallback(
                new MediaSession.Callback() {
                  @Override
                  public boolean onMediaButtonEvent(
                      MediaSession session, MediaSession.ControllerInfo controller, Intent intent) {
                    if (controller.getUid() != android.os.Process.myUid() && !controller.isTrusted())
                      return false;
                    KeyEvent key = androidx.core.content.IntentCompat.getParcelableExtra(intent, Intent.EXTRA_KEY_EVENT, KeyEvent.class);
                    return key != null && handleMediaKey(key);
                  }

                  @Override
                  public MediaSession.ConnectionResult onConnect(
                      MediaSession s, MediaSession.ControllerInfo c) {
                    if (c.getUid() == android.os.Process.myUid() || c.isTrusted())
                      return MediaSession.ConnectionResult.accept(
                          MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS,
                          MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS);
                    return MediaSession.ConnectionResult.reject();
                  }
                })
            .build();
    addSession(
        session); // Register even when Android recreates us without an attached UI/controller.
    setShowNotificationForIdlePlayer(SHOW_NOTIFICATION_FOR_IDLE_PLAYER_AFTER_STOP_OR_ERROR);
    player.addListener(
        playbackEvents =
            new Player.Listener() {
              @Override
              public void onIsLoadingChanged(boolean loading) {
                if (!destroying) updateBandwidthPriority();
              }

              @Override
              public void onMediaItemTransition(MediaItem item, int reason) {
                if (destroying || item == null) return;
                current = item.mediaId;
                Uri artwork = item.mediaMetadata.artworkUri;
                Visuals.prioritizeArtwork(PlaybackService.this, artwork == null ? "" : artwork.toString());
                // setPlaybackItem's callers already apply these after the transition.
                if (!initializing) applyShowSettings();
                error = "";
                resetRecoveryBackoff();
                broadcast();
              }

              @Override
              public void onPlaybackStateChanged(int state) {
                if (destroying) return;
                streamProgress.reset();
                if (state == Player.STATE_READY) {
                  updateBandwidthPriority();
                  preparing = false;
                  explicitSeek = false;
                  loadControl.endSeek();
                  loadControl.setRecoveryAttempt(0);
                  error = "";
                  releaseRecoveryWake();
                  cancelRecoveryRetry();
                  if (firstAudioMs < 0 && startedAt > 0)
                    firstAudioMs = SystemClock.elapsedRealtime() - startedAt;
                } else if (state == Player.STATE_BUFFERING) {
                  if (!explicitSeek && !preparing && wanted) {
                    bufferEvents++;
                    lastNetworkStall = SystemClock.elapsedRealtime();
                    PlaybackJournal.record(store.prefs, "Playback buffering; waiting for more audio");
                  }
                  updateBandwidthPriority();
                } else if (state == Player.STATE_ENDED && wanted && player.getPlayWhenReady()) {
                  // A queued terminal event must not undo a later Pause or consume Up next.
                  finishEpisode();
                }
                broadcast();
              }

              @Override
              public void onPlayWhenReadyChanged(boolean ready, int reason) {
                if (initializing || destroying) return;
                setWanted(ready);
                if (!ready) {
                  String cause =
                      reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS
                          ? "Audio focus lost"
                          : reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY
                              ? "Headphones disconnected"
                              : "Playback paused or stopped";
                  PlaybackJournal.record(store.prefs, cause);
                  save();
                }
              }

              @Override
              public void onPlaybackSuppressionReasonChanged(int reason) {
                if (destroying) return;
                if (reason != Player.PLAYBACK_SUPPRESSION_REASON_NONE)
                  PlaybackJournal.record(
                      store.prefs, "Playback temporarily suppressed (" + reason + ")");
              }

              @Override
              public void onAudioSessionIdChanged(int id) {
                if (!destroying) applyBoost();
              }

              @Override
              public void onIsPlayingChanged(boolean playing) {
                if (destroying) return;
                lastTick = SystemClock.elapsedRealtime();
                if (playing) uninterruptedSince = lastTick;
                else {
                  uninterruptedSince = 0;
                  save();
                }
                broadcast();
              }

              @Override
              public void onPlayerError(PlaybackException failure) {
                if (destroying) return;
                save();
                PlaybackJournal.record(store.prefs, "Player error " + failure.errorCode);
                if (localSourceActive || permanentFailure(failure)) {
                  error = "This audio is unavailable or unsupported. Try another episode.";
                  player.pause();
                  setWanted(false);
                  engine.networkPriority(false);
                } else if (wanted) {
                  error = "Connection interrupted. Reconnecting…";
                  engine.networkPriority(true);
                  beginRecoveryWake();
                  scheduleRecovery();
                  updateForeground();
                }
                broadcast();
              }
            });
    Episode saved = store.episode(store.prefs.getString("current", ""));
    if (saved != null) {
      current = saved.id;
      setPlaybackItem(saved, saved.position);
      applyShowSettings();
    } else wanted = false;
    initializing = false;
    connectivity = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
    try {
      connectivity.registerDefaultNetworkCallback(network);
    } catch (RuntimeException ignored) {
      PlaybackJournal.record(store.prefs, "Network callback unavailable; timed retry enabled");
    }
    main.post(tick);
    if (wanted) main.post(this::resumeRecoveredPlayback);
  }

  private void seekByPreference(boolean forward) {
    // An explicit skip takes precedence over a pending headset tap or tap sequence.
    clearHeadsetPresses();
    long offset = store.prefs.getInt(forward ? "skip_forward" : "skip_back", forward ? 30 : 15) * 1000L;
    long end = player.getDuration() > 0 ? player.getDuration() : Long.MAX_VALUE;
    seekTo(Math.max(0, Math.min(end, player.getCurrentPosition() + (forward ? offset : -offset))));
  }

  void seekTo(long positionMs) {
    if (wanted && positionMs > player.getBufferedPosition() && !hasCompletedDownload()) {
      // Reserve the connection before a seek starts loading outside the current buffer.
      reservingBandwidth = true;
      engine.networkPriority(true);
    }
    if (wanted && !localSourceActive && (positionMs > player.getBufferedPosition()
        || positionMs < player.getCurrentPosition())) {
      explicitSeek = true;
      loadControl.beginSeek();
    }
    streamProgress.reset();
    player.seekTo(positionMs);
    if (player.getPlaybackState() != Player.STATE_BUFFERING) {
      explicitSeek = false;
      loadControl.endSeek();
    }
  }

  boolean handleMediaKey(KeyEvent key) {
    int code = key.getKeyCode();
    boolean toggleKey = code == KeyEvent.KEYCODE_HEADSETHOOK
        || code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE;
    boolean forward = code == KeyEvent.KEYCODE_MEDIA_NEXT || code == KeyEvent.KEYCODE_MEDIA_SKIP_FORWARD;
    boolean backward = code == KeyEvent.KEYCODE_MEDIA_PREVIOUS || code == KeyEvent.KEYCODE_MEDIA_SKIP_BACKWARD;
    if (!toggleKey && !forward && !backward) {
      if (key.getAction() == KeyEvent.ACTION_DOWN) clearHeadsetPresses();
      return false;
    }
    if (destroying || player == null || player.getCurrentMediaItem() == null) return false;
    if (key.getAction() != KeyEvent.ACTION_DOWN || key.getRepeatCount() != 0) return true;
    if (!toggleKey) {
      seekByPreference(forward);
    } else {
      long pressedAt = key.getEventTime();
      int device = key.getDeviceId();
      boolean sameDevice = device == lastHeadsetDevice;
      // Android can replay an older toggle after delivering the next press.
      if (sameDevice && pressedAt > 0 && pressedAt <= lastHeadsetPressTime) return true;
      // Input may reach the main thread in a batch while Android or the UI is busy.
      if (headsetPresses > 0
          && (!sameDevice || pressedAt - lastHeadsetPressTime >= HEADSET_PRESS_WINDOW_MS))
        finishHeadsetPresses();
      lastHeadsetDevice = device;
      lastHeadsetPressTime = pressedAt;
      if (++headsetPresses == 3) {
        finishHeadsetPresses();
      } else {
        main.removeCallbacks(headsetAction);
        main.postDelayed(headsetAction, HEADSET_PRESS_WINDOW_MS);
      }
    }
    return true;
  }

  private void finishHeadsetPresses() {
    int presses = headsetPresses;
    clearHeadsetPresses();
    if (destroying || session == null) return;
    if (presses == 1) toggle();
    else if (presses == 2) seekByPreference(true);
    else if (presses == 3) seekByPreference(false);
  }

  private void clearHeadsetPresses() {
    main.removeCallbacks(headsetAction);
    headsetPresses = 0;
  }

  static boolean canRecover(SharedPreferences prefs, long now) {
    long pulse = prefs.getLong("playback_pulse", 0);
    return !prefs.getBoolean(PodStore.HISTORY_RESET_PENDING, false)
        && prefs.getBoolean("recover_playback", true)
        && prefs.getBoolean("playback_wanted", false)
        && now >= pulse
        && (prefs.getLong("sleep_deadline", 0) == 0
            || prefs.getLong("sleep_deadline", 0) > now)
        && now - pulse < 12 * 60 * 60_000L;
  }

  static boolean permanentFailure(PlaybackException e) {
    if (e.errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED
        || e.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED
        || e.errorCode == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED) return true;
    for (Throwable cause = e; cause != null; cause = cause.getCause()) {
      if (cause instanceof HttpDataSource.InvalidResponseCodeException) {
        int code = ((HttpDataSource.InvalidResponseCodeException) cause).responseCode;
        return code == 401 || code == 403 || code == 404 || code == 410;
      }
    }
    return false;
  }

  private void setWanted(boolean value) {
    if (destroying) return;
    wanted = value;
    store
        .prefs
        .edit()
        .putBoolean("playback_wanted", value)
        .putLong("playback_pulse", System.currentTimeMillis())
        .apply();
    if (value && !startedForPlayback && store.prefs.getBoolean("recover_playback", true)) {
      try {
        startedForPlayback = startService(new Intent(this, PlaybackService.class)) != null;
      } catch (IllegalStateException | SecurityException ignored) {
        // A system media controller can resume playback while app starts are restricted.
      }
    }
    if (!value) {
      streamProgress.reset();
      routeChanged = false;
      loadControl.setRecoveryAttempt(0);
      reservingBandwidth = false;
      clearHeadsetPresses();
      cancelRecoveryRetry();
      releaseRecoveryWake();
      engine.networkPriority(false);
    }
  }

  private void resumeRecoveredPlayback() {
    if (!wanted || player == null || player.getCurrentMediaItem() == null) return;
    preparing = true;
    startedAt = SystemClock.elapsedRealtime();
    engine.networkPriority(true);
    if (player.getPlaybackState() == Player.STATE_IDLE) player.prepare();
    updateForeground();
    player.play();
    PlaybackJournal.record(store.prefs, "Resumed saved playback after service recreation");
  }

  @Override
  public int onStartCommand(Intent intent, int flags, int startId) {
    int result = super.onStartCommand(intent, flags, startId);
    if (intent == null && wanted && !player.getPlayWhenReady()) resumeRecoveredPlayback();
    return wanted && store.prefs.getBoolean("recover_playback", true)
        ? START_STICKY : result;
  }

  @Override
  public void onUpdateNotification(MediaSession s, boolean foregroundRequired) {
    if (!destroying) super.onUpdateNotification(s, foregroundRequired || wanted);
  }

  private void updateForeground() {
    if (session == null || destroying) return;
    try {
      onUpdateNotification(session, wanted);
    } catch (IllegalStateException | SecurityException e) {
      PlaybackJournal.record(
          store.prefs, "Android prevented foreground start; open Background playback settings");
    }
  }

  private final ConnectivityManager.NetworkCallback network =
      new ConnectivityManager.NetworkCallback() {
        @Override
        public void onAvailable(Network available) {
          main.post(
              () -> {
                if (destroying || player == null) return;
                PlaybackJournal.record(store.prefs, "Network available");
              });
        }

        @Override
        public void onCapabilitiesChanged(Network changed, NetworkCapabilities capabilities) {
          boolean validated = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
              && capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
          main.post(() -> {
            if (destroying) return;
            if (validated && !changed.equals(validatedDefault)) {
              validatedDefault = changed;
              if (wanted && player != null && player.getPlaybackState() == Player.STATE_BUFFERING)
                routeChanged = true;
              retryOnValidatedConnection();
            } else if (!validated && changed.equals(validatedDefault)) validatedDefault = null;
          });
        }

        @Override
        public void onLost(Network lost) {
          main.post(
              () -> {
                if (lost.equals(validatedDefault)) validatedDefault = null;
                // A later physical handoff gets its own expedited retry.
                recoveryExpedited = false;
                if (!destroying && wanted)
                  PlaybackJournal.record(store.prefs, "Network lost; using buffered audio");
              });
        }
      };

  private void cancelRecoveryRetry() {
    main.removeCallbacks(recover);
    retryAt = 0;
  }

  private void scheduleRecovery() {
    long delay = Math.min(MAX_RETRY_DELAY_MS, 1000L << Math.min(retry++, 5));
    scheduleRecoveryAt(SystemClock.uptimeMillis() + delay);
  }

  private void scheduleRecoveryAt(long uptime) {
    cancelRecoveryRetry();
    if (main.postAtTime(recover, uptime)) retryAt = uptime;
  }

  void retryOnValidatedConnection() {
    if (destroying || !wanted || retryAt == 0 || player == null || player.getPlayerError() == null)
      return;
    long soon = SystemClock.uptimeMillis() + 500;
    if (!recoveryExpedited && retryAt > soon) {
      // One early retry per interruption. Further failures retain their original backoff.
      recoveryExpedited = true;
      scheduleRecoveryAt(soon);
    }
    if (retryAt == 0) return;
    long now = SystemClock.uptimeMillis();
    long wakeUntil = Math.max(now, retryAt) + RETRY_WAKE_GRACE_MS;
    // A held lock may still expire before the pending retry runs.
    if (!recoveryWake.isHeld() || recoveryWakeUntil < wakeUntil)
      acquireRecoveryWake(wakeUntil - now);
  }

  private void resetRecoveryBackoff() {
    retry = 0;
    recoveryExpedited = false;
  }

  private void prepareExplicitPlayback() {
    PlaybackException failure = player.getPlayerError();
    preparing = true;
    cancelRecoveryRetry();
    resetRecoveryBackoff();
    error = "";
    loadControl.setRecoveryAttempt(failure != null && !permanentFailure(failure) ? 1 : 0);
    player.prepare();
  }

  private final Runnable recover =
      () -> {
        retryAt = 0;
        if (destroying || !wanted || player == null || player.getPlayerError() == null) return;
        // Elapsed time can pass the deadline while both main-thread callbacks are asleep.
        if (stopAtSleepDeadline(SystemClock.elapsedRealtime())) return;
        // Media3 retains the timeline and position on prepare after a load error.
        // A stream that has already reached READY can build a deeper reserve after repeat failures.
        loadControl.setRecoveryAttempt(firstAudioMs >= 0 ? retry : 1);
        player.prepare();
        player.play();
        updateForeground();
      };

  private void beginRecoveryWake() {
    if (recoveryWakeUntil == 0 || !recoveryWake.isHeld())
      acquireRecoveryWake(120_000L); // Bound the wake window while the connection is unavailable.
  }

  private void acquireRecoveryWake(long timeoutMs) {
    recoveryWakeUntil = SystemClock.uptimeMillis() + timeoutMs;
    recoveryWake.acquire(timeoutMs);
  }

  private void releaseRecoveryWake() {
    if (recoveryWake != null && recoveryWake.isHeld()) recoveryWake.release();
    recoveryWakeUntil = 0;
  }

  private boolean stopAtSleepDeadline(long now) {
    if (sleepAt <= 0 || now < sleepAt) return false;
    setSleep(0, false);
    player.pause();
    setWanted(false);
    PlaybackJournal.record(store.prefs, "Sleep timer finished");
    broadcast();
    return true;
  }

  private final Runnable tick =
      new Runnable() {
        @Override
        public void run() {
          if (destroying || player == null) return;
          long now = SystemClock.elapsedRealtime();
          if (player.isPlaying() && lastTick > 0) {
            if (uninterruptedSince > 0 && now - uninterruptedSince >= 15_000)
              resetRecoveryBackoff();
            long delta = Math.min(3000, now - lastTick);
            listenedPending += delta;
            audioPending += (long) (delta * player.getPlaybackParameters().speed);
          }
          lastTick = now;
          if (now - lastSave > 5000) {
            save();
            if (wanted)
              store.prefs.edit().putLong("playback_pulse", System.currentTimeMillis()).apply();
            lastSave = now;
          }
          stopAtSleepDeadline(now);
          watchStream(now);
          if (skipEndSeconds > 0 && player.isPlaying()) {
            long durationMs = player.getDuration();
            long skipEndMs = skipEndSeconds * 1000L;
            // A show's outro setting can exceed the length of a trailer or bonus episode.
            if (durationMs > skipEndMs && player.getCurrentPosition() >= durationMs - skipEndMs) {
              player.pause();
              finishEpisode();
            }
          }
          updateBandwidthPriority();
          if (!reservingBandwidth
              && player.getPlaybackState() == Player.STATE_READY
              && now - lastPreload > 15_000) {
            lastPreload = now;
            List<Episode> queued =
                store.episodes("queue", null, null, store.prefs.getInt("preload_count", 4) + 1);
            queued.removeIf(x -> x.id.equals(current));
            engine.preload(queued);
          }
          main.postDelayed(this, player.isPlaying() || sleepAt > 0 ? 1000 : 3000);
        }
      };

  // A stalled TCP body need not produce a player error. Run in the service,
  // independently of UI callbacks, and never infer play intent from buffering.
  private void watchStream(long now) {
    if (!wanted || !progressiveStream || player == null || !player.getPlayWhenReady()
        || player.getPlaybackSuppressionReason() != Player.PLAYBACK_SUPPRESSION_REASON_NONE
        || player.getCurrentMediaItem() == null
        || !current.equals(player.getCurrentMediaItem().mediaId)) {
      streamProgress.reset();
      return;
    }
    if (player.getPlayerError() != null) {
      if (retryAt == 0 && !permanentFailure(player.getPlayerError())) scheduleRecovery();
      return;
    }
    if (player.getPlaybackState() != Player.STATE_BUFFERING) {
      streamProgress.reset();
      routeChanged = false;
      return;
    }
    long age = streamProgress.waiting(now, player.getCurrentPosition(), player.getBufferedPosition());
    long threshold = routeChanged ? 6000 : 15000;
    if (age < threshold) return;
    routeChanged = false;
    if (engine.watch.interruptIfStarved(now, threshold)) {
      // Let the loader continue from the next byte. Do not stop the player,
      // override a pause, discard audio, or issue a second parallel request.
      streamProgress.reset();
      PlaybackJournal.record(store.prefs, "Stalled audio connection interrupted for range retry");
    } else if (age >= 60000 && !player.isLoading() && !engine.watch.inFlight()
        && (player.getCurrentPosition() == 0 || player.isCurrentMediaItemSeekable())
        && connectivity.getActiveNetwork() != null) {
      // No pending loader or socket can deliver the next sample. Stop keeps
      // the timeline and position. prepare retains the current playWhenReady.
      streamProgress.reset();
      preparing = true;
      player.stop();
      if (wanted && player.getPlayWhenReady() && !stopAtSleepDeadline(SystemClock.elapsedRealtime()))
        player.prepare();
      PlaybackJournal.record(store.prefs, "Reprepared stalled stream at the saved playhead");
    }
  }

  private void updateBandwidthPriority() {
    reservingBandwidth = needsAudioData();
    engine.networkPriority(reservingBandwidth);
  }

  private boolean needsAudioData() {
    if (!wanted || player == null) return false;
    MediaItem item = player.getCurrentMediaItem();
    if (item != null && item.mediaId.startsWith("local-")) return false;
    if (hasCompletedDownload()) return false;
    if (player.getPlayerError() != null || player.getPlaybackState() != Player.STATE_READY)
      return true;
    long duration = player.getDuration();
    long buffered = player.getBufferedPosition();
    if (duration > 0 && buffered >= duration - 750) return false;
    // A reserve is not spare bandwidth. Give the active audio load the connection
    // until Media3 stops loading, then allow the bounded background work again.
    if (player.isLoading()) return true;
    // Allow background transfers again after the reserve has recovered, avoiding rapid restarts.
    boolean recentlyStalled = lastNetworkStall != 0
        && SystemClock.elapsedRealtime() - lastNetworkStall < 120_000;
    long reserveMs = reservingBandwidth ? 60_000 : 45_000;
    if (recentlyStalled) reserveMs += 30_000;
    return buffered - player.getCurrentPosition() < reserveMs * player.getPlaybackParameters().speed;
  }

  private boolean hasCompletedDownload() {
    Download local = engine.peekDownload(current);
    return local != null && local.state == Download.STATE_COMPLETED;
  }

  public void play(Episode e) {
    forgettingHistory = false;
    clearHeadsetPresses();
    MediaItem loaded = player.getCurrentMediaItem();
    int state = player.getPlaybackState();
    boolean sameItem = loaded != null && loaded.mediaId.equals(e.id) && state != Player.STATE_ENDED;
    if (e.offlineOnly && !LocalEpisodes.isLocal(e)
        && !engine.readyOffline(e, engine.download(e.id))) {
      if (!wanted) engine.networkPriority(false);
      android.widget.Toast.makeText(this, "Offline copy unavailable", android.widget.Toast.LENGTH_SHORT).show();
      return;
    }
    boolean switchToLocal = sameItem && e.offlineOnly && !localSourceActive;
    long handoff = switchToLocal ? player.getCurrentPosition() : 0;
    if (sameItem && !switchToLocal) {
      // A recycled row can carry a position older than the loaded player.
      if (state == Player.STATE_IDLE) {
        setWanted(true);
        updateBandwidthPriority();
        prepareExplicitPlayback();
        updateForeground();
        player.play();
      } else if (!wanted) toggle();
      store.removeQueue(e.id);
      return;
    }
    engine.networkPriority(true);
    save();
    engine.cancelWarm();
    loadControl.setRecoveryAttempt(0);
    reservingBandwidth = true;
    current = e.id;
    resetRecoveryBackoff();
    uninterruptedSince = 0;
    cancelRecoveryRetry();
    releaseRecoveryWake();
    error = "";
    startedAt = SystemClock.elapsedRealtime();
    firstAudioMs = -1;
    preparing = true;
    long position = switchToLocal ? handoff : e.played ? 0 : e.position;
    Show show = store.show(e.feed);
    if (!switchToLocal && position == 0 && show != null) position = show.skipStart * 1000L;
    initializing = true;
    setPlaybackItem(e, position);
    initializing = false;
    applyShowSettings();
    setWanted(true);
    player.prepare();
    updateForeground();
    player.play();
    store.removeQueue(e.id);
    store.progress(e.id, position, e.duration, false);
    PlaybackJournal.record(store.prefs, "Playback started");
    broadcast();
  }

  public void toggle() {
    clearHeadsetPresses();
    if (player.getCurrentMediaItem() == null) return;
    if (wanted || player.isPlaying()) {
      player.pause();
      setWanted(false);
    } else {
      setWanted(true);
      updateBandwidthPriority();
      if (player.getPlayerError() != null || player.getPlaybackState() == Player.STATE_IDLE) {
        prepareExplicitPlayback();
      } else if (player.getPlaybackState() == Player.STATE_ENDED) {
        player.seekTo(0);
        store.flag(current, "played", false);
      }
      updateForeground();
      player.play();
    }
  }

  private void setPlaybackItem(Episode episode, long position) {
    explicitSeek = false;
    streamProgress.reset();
    routeChanged = false;
    progressiveStream = false;
    localSourceActive = LocalEpisodes.isLocal(episode);
    if (localSourceActive) {
      loadControl.setStreaming(false);
      MediaItem item = engine.item(episode, null).buildUpon()
          .setUri(android.net.Uri.fromFile(LocalEpisodes.file(this, episode))).build();
      var extractors = new androidx.media3.extractor.DefaultExtractorsFactory()
          .setConstantBitrateSeekingEnabled(true);
      var localSource = new androidx.media3.exoplayer.source.ProgressiveMediaSource.Factory(
          androidx.media3.datasource.FileDataSource::new, extractors);
      player.setMediaSource(localSource.createMediaSource(item), position);
      return;
    }
    Download download = engine.download(episode.id);
    if (episode.offlineOnly || engine.readyOffline(episode, download)) {
      localSourceActive = true;
      loadControl.setStreaming(false);
      var extractors = new androidx.media3.extractor.DefaultExtractorsFactory()
          .setConstantBitrateSeekingEnabled(true);
      var cached = new ProgressiveMediaSource.Factory(engine.localReader(), extractors);
      player.setMediaSource(cached.createMediaSource(engine.item(episode, download)), position);
      return;
    }
    progressiveStream = !AudioEngine.adaptive(episode);
    loadControl.setStreaming(download == null || download.state != Download.STATE_COMPLETED);
    player.setMediaItem(engine.item(episode, download), position);
  }

  private void applyShowSettings() {
    Episode e = store.episodeSummary(current);
    Show show = e == null ? null : store.show(e.feed);
    skipEndSeconds = show == null ? 0 : show.skipEnd;
    if (e != null) player.setWakeMode(engine.complete(e) ? C.WAKE_MODE_LOCAL : C.WAKE_MODE_NETWORK);
    float speed = show != null && show.speed > 0 ? show.speed : store.prefs.getFloat("speed", 1f);
    player.setPlaybackParameters(new PlaybackParameters(speed));
    player.setSkipSilenceEnabled(
        store.prefs.getBoolean(
            effectKey(show, "silence"), store.prefs.getBoolean("silence", false)));
  }

  static String effectKey(Show show, String setting) {
    return show == null ? setting : setting + ":" + Models.key(show.url);
  }

  public void settingsChanged() {
    applyShowSettings();
    applyBoost();
  }

  private void applyBoost() {
    try {
      if (enhancer != null) {
        enhancer.release();
        enhancer = null;
      }
      Episode e = store.episodeSummary(current);
      Show show = e == null ? null : store.show(e.feed);
      if (store.prefs.getBoolean(effectKey(show, "boost"), store.prefs.getBoolean("boost", false))
          && player.getAudioSessionId() != C.AUDIO_SESSION_ID_UNSET) {
        enhancer = new android.media.audiofx.LoudnessEnhancer(player.getAudioSessionId());
        enhancer.setTargetGain(600);
        enhancer.setEnabled(true);
      }
    } catch (RuntimeException ignored) {
      if (enhancer != null) {
        enhancer.release();
        enhancer = null;
      }
    }
  }

  public void setSleep(int minutes, boolean end) {
    sleepAt = minutes > 0 ? SystemClock.elapsedRealtime() + minutes * 60_000L : 0;
    sleepAtEnd = end;
    store.prefs.edit()
        .putLong("sleep_deadline", minutes > 0 ? System.currentTimeMillis() + minutes * 60_000L : 0)
        .putBoolean("sleep_at_end", end).apply();
    broadcast();
  }

  public String sleepLabel() {
    return sleepAtEnd
        ? "End of episode"
        : sleepAt > 0
            ? Math.max(1, (sleepAt - SystemClock.elapsedRealtime() + 59_999) / 60_000) + " min left"
            : "Off";
  }

  private void finishEpisode() {
    if (current.isEmpty()) return;
    String finished = current;
    store.flag(finished, "played", true);
    store.removeQueue(finished);
    if (store.prefs.getBoolean("delete_played", false)) {
      Episode e = store.episodeSummary(finished);
      if (e != null && engine.complete(e)) engine.removeDownload(e);
    }
    if (sleepAtEnd) {
      setSleep(0, false);
      player.pause();
      setWanted(false);
      return;
    }
    List<Episode> next = store.episodes("queue", null, null, 1);
    if (!next.isEmpty() && store.prefs.getBoolean("autoplay", true)) play(next.get(0));
    else {
      player.pause();
      setWanted(false);
    }
  }

  private void save() {
    if (store == null) return;
    if (listenedPending > 0 || audioPending > 0) {
      store
          .prefs
          .edit()
          .putLong("listened_ms", store.prefs.getLong("listened_ms", 0) + listenedPending)
          .putLong("audio_ms", store.prefs.getLong("audio_ms", 0) + audioPending)
          .apply();
      listenedPending = audioPending = 0;
    }
    if (forgettingHistory || player == null || current.isEmpty()) return;
    Episode e = store.episodeSummary(current);
    if (e == null || e.played) return;
    store.progress(current, player.getCurrentPosition(), player.getDuration(), false);
  }

  public String error() {
    return error;
  }

  public long firstAudioMs() {
    return firstAudioMs;
  }

  public long bufferEvents() {
    return bufferEvents;
  }

  public String currentId() {
    return current;
  }

  void refreshImportedTitle(String id, String title) {
    if (!id.equals(current) || player == null) return;
    MediaItem item = player.getCurrentMediaItem();
    if (item == null || !id.equals(item.mediaId)) return;
    player.replaceMediaItem(player.getCurrentMediaItemIndex(), item.buildUpon()
        .setMediaMetadata(item.mediaMetadata.buildUpon().setTitle(title).build()).build());
  }

  void detachImportedAudio(String id) {
    if (!id.equals(current)) return;
    setWanted(false);
    cancelRecoveryRetry();
    releaseRecoveryWake();
    current = "";
    error = "";
    player.stop();
    player.clearMediaItems();
    store.prefs.edit().remove("current").apply();
    updateBandwidthPriority();
    updateForeground();
    broadcast();
  }

  public void forgetListeningHistory() {
    save();
    forgettingHistory = true;
    setWanted(false);
    setSleep(0, false);
    engine.cancelWarm();
    player.stop();
    player.clearMediaItems();
    current = "";
    error = "";
    listenedPending = audioPending = 0;
    store.prefs.edit().remove("current").remove("playback_events").apply();
    broadcast();
  }

  public boolean wantsPlayback() {
    return wanted;
  }

  // Coalesce the synchronous state/isPlaying pair during a seek.
  private final Runnable updateUi = () -> {
    if (!destroying) sendBroadcast(new Intent("app.tempo.podcasts.UPDATE").setPackage(getPackageName()));
  };

  private void broadcast() {
    main.removeCallbacks(updateUi);
    main.post(updateUi);
  }

  @Override
  public MediaSession onGetSession(MediaSession.ControllerInfo controllerInfo) {
    return session;
  }

  @Override
  public void onTaskRemoved(Intent rootIntent) {
    save();
    PlaybackJournal.record(
        store.prefs, "Removed from recent apps" + (wanted ? "; continuing playback" : "; paused"));
    if (wanted) updateForeground();
    else stopSelf();
  }

  @Override
  public void onDestroy() {
    destroying = true;
    PlaybackPriority.prioritizeArtwork(null);
    save();
    PlaybackJournal.record(
        store.prefs,
        wanted
            ? "Playback service destroyed while playback requested"
            : "Playback service stopped");
    main.removeCallbacksAndMessages(null);
    if (connectivity != null)
      try {
        connectivity.unregisterNetworkCallback(network);
      } catch (RuntimeException ignored) {
      }
    releaseRecoveryWake();
    engine.networkPriority(false);
    if (enhancer != null) enhancer.release();
    if (session != null) session.release();
    if (player != null) player.release();
    main.removeCallbacksAndMessages(null);
    releaseRecoveryWake();
    player = null;
    active = null;
    super.onDestroy();
  }
}
