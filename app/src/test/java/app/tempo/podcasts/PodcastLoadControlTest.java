package app.tempo.podcasts;

import static org.junit.Assert.*;

import androidx.media3.common.C;
import androidx.media3.common.Timeline;
import androidx.media3.exoplayer.LoadControl;
import androidx.media3.exoplayer.analytics.PlayerId;
import androidx.media3.exoplayer.source.MediaSource.MediaPeriodId;
import org.junit.Test;

public class PodcastLoadControlTest {
  private final PodcastLoadControl loadControl = new PodcastLoadControl();

  @org.junit.Before
  public void preparePlayer() {
    loadControl.onPrepared(PlayerId.UNSET);
  }

  @Test
  public void streamedPlaybackWaitsForThreeSecondsAtTheChosenSpeedButOfflineIsUnchanged() {
    loadControl.setStreaming(true);
    assertFalse(canStart(700, 1f, false, C.TIME_UNSET));
    assertFalse(canStart(2999, 1f, false, C.TIME_UNSET));
    assertTrue(canStart(3000, 1f, false, C.TIME_UNSET));
    assertFalse(canStart(5999, 2f, false, C.TIME_UNSET));
    assertTrue(canStart(6000, 2f, false, C.TIME_UNSET));
    assertFalse(canStart(3000, 1f, true, 3000));
    assertFalse(canStart(5000, 1f, true, 3000));
    assertTrue(canStart(8000, 1f, true, 3000));
    loadControl.setStreaming(false);
    assertTrue(canStart(700, 1f, false, C.TIME_UNSET));
  }

  @Test
  public void repeatedStallsRequireMorePlayoutTimeAndSeekRestoresFastStartup() {
    assertFalse(canStart(600, 1f, false, C.TIME_UNSET));
    assertTrue(canStart(700, 1f, false, C.TIME_UNSET));

    assertFalse(canStart(4900, 1f, true, 1000));
    assertTrue(canStart(5000, 1f, true, 1000));
    assertFalse(canStart(5000, 1f, true, 9000));
    assertTrue(canStart(12_000, 1f, true, 9000));
    assertFalse(canStart(30_000, 2f, true, 23_000));
    assertTrue(canStart(40_000, 2f, true, 23_000));

    assertTrue(canStart(5000, 1f, true, 70_000, 31_000, "episode"));
    assertTrue(canStart(700, 1f, false, C.TIME_UNSET));
  }

  @Test
  public void slowRefillsStillEscalateWhenOnlyAFewSecondsPlayBetweenStalls() {
    assertTrue(canStart(5000, 1f, true, 1000, 0, "episode"));
    assertFalse(canStart(5000, 1f, true, 39_000, 5000, "episode"));
    assertTrue(canStart(12_000, 1f, true, 39_000, 5000, "episode"));
    assertFalse(canStart(12_000, 1f, true, 82_000, 17_000, "episode"));
    assertTrue(canStart(20_000, 1f, true, 82_000, 17_000, "episode"));
    assertTrue(canStart(5000, 1f, true, 106_000, 49_000, "episode"));
    assertTrue(canStart(5000, 1f, true, 107_000, 51_000, "next episode"));
  }

  @Test
  public void reconnectWaitsForReserveAndExplicitStartReturnsToNormal() {
    loadControl.setRecoveryAttempt(1);
    assertFalse(canStart(5000, 1f, false, C.TIME_UNSET));
    assertTrue(canStart(12_000, 1f, false, C.TIME_UNSET));
    loadControl.setRecoveryAttempt(0);
    assertTrue(canStart(700, 1f, false, C.TIME_UNSET));
  }

  @Test
  public void repeatedReconnectUsesTwentySecondsAtPlaybackSpeed() {
    loadControl.setRecoveryAttempt(2);
    assertFalse(canStart(39_900, 2f, false, C.TIME_UNSET));
    assertTrue(canStart(40_000, 2f, false, C.TIME_UNSET));
    assertFalse(canStart(12_000, 1f, true, 1000));
    assertTrue(canStart(20_000, 1f, true, 1000));
    loadControl.setRecoveryAttempt(0);
    assertTrue(canStart(700, 1f, false, C.TIME_UNSET));
  }

  private boolean canStart(long bufferMs, float speed, boolean rebuffer, long stallMs) {
    return canStart(bufferMs, speed, rebuffer, stallMs, 0, "episode");
  }

  private boolean canStart(long bufferMs, float speed, boolean rebuffer, long stallMs,
      long positionMs, String episode) {
    return loadControl.shouldStartPlayback(new LoadControl.Parameters(
        PlayerId.UNSET, Timeline.EMPTY, new MediaPeriodId(episode), positionMs * 1000,
        bufferMs * 1000, speed, true, rebuffer, C.TIME_UNSET, stallMs));
  }
}
