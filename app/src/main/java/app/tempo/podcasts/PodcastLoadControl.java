package app.tempo.podcasts;

import androidx.media3.common.C;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.common.util.Util;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.source.MediaSource.MediaPeriodId;
import androidx.media3.exoplayer.upstream.DefaultAllocator;

/** Keep offline starts fast and give streams enough audio to ride out short slowdowns. */
@UnstableApi
final class PodcastLoadControl extends DefaultLoadControl {
  private static final long REBUFFER_WINDOW_US = 30_000_000;
  private static final long STREAM_START_US = 3_000_000;
  private static final long[] RESUME_BUFFER_US = {5_000_000, 12_000_000, 20_000_000};
  private final java.util.function.LongSupplier elapsedMs;
  private final Runway runway = new Runway();
  private volatile boolean seeking;
  void beginSeek() { seeking = true; }
  void endSeek() { seeking = false; }

  // Observe useful playout gained per elapsed second while filling. Reset
  // between items and seeks so a jump in media time cannot look like bandwidth.
  static final class Runway {
    private MediaPeriodId period;
    private long sampleMs, frontierUs, initialPosition, floorUs, stall;
    private double rate, deviation;
    private float speed;
    private int samples;
    long floor(Parameters p, long now) {
      if (!p.playWhenReady || p.bufferedDurationUs <= 0) {
        period = null;
        return 0;
      }
      if (!p.mediaPeriodId.equals(period) || speed != p.playbackSpeed
          || p.playbackPositionUs != initialPosition || p.lastRebufferRealtimeMs != stall
          || p.bufferedDurationUs < frontierUs) {
        samples = 0;
        rate = deviation = 0;
        floorUs = 0;
        stall = p.lastRebufferRealtimeMs;
        period = p.mediaPeriodId;
        speed = p.playbackSpeed;
        initialPosition = p.playbackPositionUs;
        sampleMs = now;
        frontierUs = p.bufferedDurationUs;
      }
      long elapsed = now - sampleMs;
      if (elapsed >= 800) {
        double ratio = Math.min(4, Util.getPlayoutDurationForMediaDuration(
            p.bufferedDurationUs - frontierUs, speed) / (1000.0 * elapsed));
        if (samples++ == 0) rate = ratio;
        else {
          deviation = .65 * deviation + .35 * Math.abs(ratio - rate);
          rate = .65 * rate + .35 * ratio;
        }
        frontierUs = p.bufferedDurationUs;
        sampleMs = now;
        if (samples >= 2) {
          double safe = rate - .5 * deviation;
          if (safe < .95) floorUs = 8_000_000;
          else if (safe < 1.12) floorUs = Math.max(floorUs, 5_000_000);
          else if (safe > 1.35 && deviation < .2) floorUs = 0;
        }
      }
      return floorUs;
    }
  }

  private long refillStartedMs;
  private boolean burstRefill;
  private long lastStallMs = C.TIME_UNSET;
  private long lastStallPositionUs;
  private MediaPeriodId lastStallPeriod;
  private int stalls;
  private volatile long recoveryBufferUs;
  private volatile boolean streaming;

  PodcastLoadControl() {
    this(() -> System.nanoTime() / 1_000_000L);
  }

  PodcastLoadControl(java.util.function.LongSupplier elapsedMs) {
    super(new DefaultAllocator(true, C.DEFAULT_BUFFER_SEGMENT_SIZE),
        60_000, 300_000, 700, 5000, 12 * 1024 * 1024, false, 0, false);
    this.elapsedMs = elapsedMs;
  }

  void setRecoveryAttempt(int attempt) {
    recoveryBufferUs = attempt <= 0 ? 0 : RESUME_BUFFER_US[Math.min(attempt, RESUME_BUFFER_US.length - 1)];
  }

  void setStreaming(boolean streaming) {
    this.streaming = streaming;
    seeking = false;
  }

  @Override
  public boolean shouldStartPlayback(Parameters parameters) {
    long bufferUs = 0;
    if (parameters.targetLiveOffsetUs == C.TIME_UNSET) {
      long recoveryUs = recoveryBufferUs;
      bufferUs = Math.max(recoveryUs, streaming ? STREAM_START_US : 0);
      // Intentional seek gets the original 3 s startup reserve. Only genuine
      // rebuffering and failed connections can carry over a larger requirement.
      if (streaming && (!seeking || parameters.rebuffering))
        bufferUs = Math.max(bufferUs, runway.floor(parameters, elapsedMs.getAsLong()));
      if (parameters.rebuffering) {
        long stallMs = parameters.lastRebufferRealtimeMs;
        boolean samePeriod = parameters.mediaPeriodId.equals(lastStallPeriod);
        if (stallMs != C.TIME_UNSET && (stallMs != lastStallMs || !samePeriod)) {
          // Time spent waiting for audio does not count toward a stable stretch of playback.
          long progressUs = parameters.playbackPositionUs - lastStallPositionUs;
          boolean consecutive = samePeriod && stallMs >= lastStallMs && progressUs >= 0
              && Util.getPlayoutDurationForMediaDuration(progressUs, parameters.playbackSpeed)
                  < REBUFFER_WINDOW_US;
          stalls = consecutive ? Math.min(stalls + 1, RESUME_BUFFER_US.length) : 1;
          refillStartedMs = -1;
          burstRefill = false;
          lastStallMs = stallMs;
          lastStallPositionUs = parameters.playbackPositionUs;
          lastStallPeriod = parameters.mediaPeriodId;
        }
        bufferUs = Math.max(bufferUs, RESUME_BUFFER_US[Math.max(0, stalls - 1)]);
        // A short cellular burst can trip the five-second resume threshold and
        // disappear immediately. Measure only after bytes start coming back.
        // Latch until this refill ends. A steady trickle keeps the normal floor.
        if (streaming && stalls == 1 && parameters.bufferedDurationUs > 0) {
          long now = elapsedMs.getAsLong();
          if (refillStartedMs < 0) refillStartedMs = now;
          long reserve = Util.getPlayoutDurationForMediaDuration(
              parameters.bufferedDurationUs, parameters.playbackSpeed);
          if (reserve >= 5_000_000 && now - refillStartedMs <= 2_500) burstRefill = true;
          if (burstRefill) bufferUs = Math.max(bufferUs, 8_000_000);
        }
      } else if (recoveryUs == 0) {
        // A fresh start or user seek begins a new sequence of stalls.
        lastStallMs = C.TIME_UNSET;
        lastStallPeriod = null;
        stalls = 0;
      }
    }
    // Keep Media3's allocation safeguard for unusually high bitrate streams.
    long playoutUs = Util.getPlayoutDurationForMediaDuration(
        parameters.bufferedDurationUs, parameters.playbackSpeed);
    return super.shouldStartPlayback(parameters)
        && (playoutUs >= bufferUs || getAllocator().getTotalBytesAllocated() >= 12 * 1024 * 1024);
  }
}
