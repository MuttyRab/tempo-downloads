package app.tempo.podcasts;

import android.os.SystemClock;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DataSpec;
import androidx.media3.datasource.TransferListener;
import java.io.IOException;
import okhttp3.Call;
import okhttp3.EventListener;

/** Watches only the active progressive transport, never downloads or speculative work. */
@UnstableApi
final class StreamWatch extends EventListener implements TransferListener {
  static final class Progress {
    private long since = -1, position, frontier;
    void reset() { since = -1; }

    long waiting(long now, long playhead, long buffered) {
      if (since < 0 || now < since || playhead != position || buffered < frontier
          || buffered - frontier >= 250) {
        position = playhead;
        frontier = buffered;
        since = now;
      }
      return now - since;
    }
  }

  private Call active;
  private long lastUseful;
  private int received;

  @Override public synchronized void callStart(Call call) {
    active = call;
    received = 0;
    lastUseful = SystemClock.elapsedRealtime();
  }

  @Override public synchronized void callEnd(Call call) {
    if (active == call) active = null;
  }

  @Override public void callFailed(Call call, IOException failure) { callEnd(call); }

  @Override public void onTransferInitializing(DataSource source, DataSpec data, boolean network) {}
  @Override public void onTransferStart(DataSource source, DataSpec data, boolean network) {}
  @Override public void onTransferEnd(DataSource source, DataSpec data, boolean network) {}

  @Override public synchronized void onBytesTransferred(
      DataSource source, DataSpec data, boolean network, int bytes) {
    // Ignore keepalive trickles. A large ID3 tag or slow seek that is genuinely
    // advancing by even 512 bytes per interval must not be continually restarted.
    if (network && (received += bytes) >= 512) {
      received = 0;
      lastUseful = SystemClock.elapsedRealtime();
    }
  }

  synchronized boolean inFlight() { return active != null; }

  boolean interruptIfStarved(long now, long threshold) {
    Call stalled;
    synchronized (this) {
      if (active == null || active.isCanceled() || now - lastUseful < threshold) return false;
      stalled = active;
    }
    // Never cancel a replacement request even if the loader advanced concurrently.
    stalled.cancel();
    return true;
  }
}
