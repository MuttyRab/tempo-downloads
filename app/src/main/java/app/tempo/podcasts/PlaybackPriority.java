package app.tempo.podcasts;

import java.io.IOException;
import java.util.*;
import okhttp3.*;

/** Audio has its own client. Every non-audio HTTP body stays cancellable until fully consumed. */
public final class PlaybackPriority {
  private PlaybackPriority() {}

  private static final Object LOCK = new Object();
  private static final Set<Transfer> ACTIVE = new HashSet<>();
  private static final int MAX_TRANSFERS = 2;
  private static volatile boolean blocked;
  private static String priorityArtwork;
  private static final OkHttpClient AUX =
      Repository.HTTP.newBuilder().dispatcher(new Dispatcher()).build();

  private static final class Transfer {
    final Call call;
    final String artwork;
    volatile boolean yielded;

    Transfer(Call call, String artwork) {
      this.call = call;
      this.artwork = artwork;
    }
  }

  public interface Reader<T> {
    T read(Response response) throws Exception;
  }

  public static boolean isBlocked() {
    return blocked;
  }

  public static void audioNeedsData(boolean needs) {
    List<Transfer> cancel = new ArrayList<>();
    synchronized (LOCK) {
      if (blocked == needs) return;
      blocked = needs;
      if (needs) {
        for (Transfer transfer : ACTIVE) {
          transfer.yielded = true;
          cancel.add(transfer);
        }
      } else LOCK.notifyAll();
    }
    for (Transfer transfer : cancel) transfer.call.cancel();
  }

  public static void awaitAudio() throws IOException {
    synchronized (LOCK) {
      while (blocked)
        try {
          LOCK.wait();
        } catch (InterruptedException error) {
          Thread.currentThread().interrupt();
          throw new IOException("Work interrupted", error);
        }
    }
  }

  static void prioritizeArtwork(String url) {
    List<Transfer> cancel = new ArrayList<>();
    synchronized (LOCK) {
      priorityArtwork = url;
      if (url != null) {
        for (Transfer transfer : ACTIVE) {
          if (transfer.artwork != null && !url.equals(transfer.artwork)) {
            transfer.yielded = true;
            cancel.add(transfer);
          }
        }
      }
      LOCK.notifyAll();
    }
    for (Transfer transfer : cancel) transfer.call.cancel();
  }

  static void finishArtwork(String url) {
    synchronized (LOCK) {
      if (url.equals(priorityArtwork)) {
        priorityArtwork = null;
        LOCK.notifyAll();
      }
    }
  }

  static final class ArtworkDeferred extends IOException {}

  static <T> T requestArtwork(String url, boolean dedicated, Request request, Reader<T> reader)
      throws Exception {
    return request(request, reader, url, dedicated);
  }

  private static boolean canTransfer(String artwork) {
    if (blocked || ACTIVE.size() >= MAX_TRANSFERS) return false;
    if (priorityArtwork == null || priorityArtwork.equals(artwork)) return true;
    if (artwork != null) return false;
    // One metadata transfer can run alongside the current cover.
    for (Transfer transfer : ACTIVE) if (transfer.artwork == null) return false;
    return true;
  }

  // Called under LOCK only when a cover actually needs the network.
  private static void makeRoomForCover(String artwork) {
    if (blocked || artwork == null || !artwork.equals(priorityArtwork)
        || ACTIVE.size() < MAX_TRANSFERS) return;
    for (Transfer transfer : ACTIVE) {
      if (transfer.yielded || transfer.artwork != null) return;
    }
    Transfer feed = ACTIVE.iterator().next();
    feed.yielded = true;
    feed.call.cancel();
  }

  public static <T> T request(Request request, Reader<T> reader) throws Exception {
    return request(request, reader, null, false);
  }

  private static <T> T request(Request request, Reader<T> reader, String artwork, boolean dedicated)
      throws Exception {
    for (; ; ) {
      Transfer transfer;
      try {
        synchronized (LOCK) {
          while (true) {
            if (dedicated && !artwork.equals(priorityArtwork)) throw new ArtworkDeferred();
            if (canTransfer(artwork)) break;
            makeRoomForCover(artwork);
            LOCK.wait();
          }
          transfer = new Transfer(AUX.newCall(request), artwork);
          ACTIVE.add(transfer);
        }
      } catch (InterruptedException error) {
        Thread.currentThread().interrupt();
        throw new IOException("Work interrupted", error);
      }
      try (Response response = transfer.call.execute()) {
        return reader.read(response);
      } catch (Exception error) {
        if (!transfer.yielded) throw error;
      } finally {
        synchronized (LOCK) {
          ACTIVE.remove(transfer);
          LOCK.notifyAll();
        }
      }
    }
  }
}
