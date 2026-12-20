package app.tempo.podcasts;

import static org.junit.Assert.*;

import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import okhttp3.*;
import okhttp3.mockwebserver.*;
import org.junit.*;

public class PriorityNetworkTest {
  @After
  public void unblock() {
    PlaybackPriority.audioNeedsData(false);
  }

  @Test
  public void currentArtworkTakesItsTurnBeforeOrdinaryArtworkAfterAudioUnblocks() throws Exception {
    try (MockWebServer server = new MockWebServer()) {
      server.enqueue(new MockResponse().setBody("playing"));
      server.enqueue(new MockResponse().setBody("browse"));
      server.start();
      ExecutorService workers = Executors.newFixedThreadPool(2);
      String ordinary = server.url("/browse").toString(), current = server.url("/current").toString();
      PlaybackPriority.audioNeedsData(true);
      try {
        Future<String> browse = workers.submit(() -> PlaybackPriority.requestArtwork(
            ordinary, false, new Request.Builder().url(ordinary).build(), r -> r.body().string()));
        PlaybackPriority.prioritizeArtwork(current);
        Future<String> playing = workers.submit(() -> PlaybackPriority.requestArtwork(
            current, true, new Request.Builder().url(current).build(), r -> r.body().string()));
        assertNull(server.takeRequest(150, TimeUnit.MILLISECONDS));
        PlaybackPriority.audioNeedsData(false);
        assertEquals("playing", playing.get(5, TimeUnit.SECONDS));
        assertEquals("/current", server.takeRequest(5, TimeUnit.SECONDS).getPath());
        assertFalse(browse.isDone());
        PlaybackPriority.finishArtwork(current);
        assertEquals("browse", browse.get(5, TimeUnit.SECONDS));
        assertEquals("/browse", server.takeRequest(5, TimeUnit.SECONDS).getPath());
      } finally {
        PlaybackPriority.prioritizeArtwork(null);
        PlaybackPriority.audioNeedsData(false);
        workers.shutdownNow();
      }
    }
  }

  @Test
  public void playingCoverClaimsOneSlotWhenTwoFeedBodiesAreBusy() throws Exception {
    try (MockWebServer server = new MockWebServer()) {
      AtomicInteger feeds = new AtomicInteger();
      CountDownLatch reading = new CountDownLatch(2);
      server.setDispatcher(new okhttp3.mockwebserver.Dispatcher() {
        @Override public MockResponse dispatch(RecordedRequest request) {
          if (request.getPath().equals("/current")) return new MockResponse().setBody("cover");
          if (feeds.incrementAndGet() <= 2) {
            return new MockResponse().setBody("x".repeat(32_000))
                .throttleBody(256, 1, TimeUnit.SECONDS);
          }
          return new MockResponse().setBody("feed retried");
        }
      });
      ExecutorService workers = Executors.newFixedThreadPool(3);
      String cover = server.url("/current").toString();
      try {
        for (String name : new String[] {"/feed-a", "/feed-b"}) {
          workers.submit(() -> PlaybackPriority.request(
              new Request.Builder().url(server.url(name)).build(), response -> {
                reading.countDown();
                return response.body().string();
              }));
        }
        assertTrue(reading.await(5, TimeUnit.SECONDS));
        PlaybackPriority.prioritizeArtwork(cover);
        Future<String> result = workers.submit(() -> PlaybackPriority.requestArtwork(
            cover, true, new Request.Builder().url(cover).build(), r -> r.body().string()));
        assertEquals("cover", result.get(5, TimeUnit.SECONDS));
        assertEquals("The other feed keeps its slot", 2, feeds.get());
        PlaybackPriority.finishArtwork(cover);
        assertNotNull(server.takeRequest(5, TimeUnit.SECONDS));
        assertNotNull(server.takeRequest(5, TimeUnit.SECONDS));
        assertEquals("/current", server.takeRequest(5, TimeUnit.SECONDS).getPath());
        assertNotNull("The interrupted feed retries", server.takeRequest(5, TimeUnit.SECONDS));
      } finally {
        PlaybackPriority.audioNeedsData(true);
        workers.shutdownNow();
        PlaybackPriority.prioritizeArtwork(null);
      }
    }
  }

  @Test
  public void audioCancelsAuxiliaryBodyAndCanProceedWhileAuxiliaryWaits() throws Exception {
    try (MockWebServer server = new MockWebServer()) {
      AtomicInteger calls = new AtomicInteger();
      CountDownLatch reading = new CountDownLatch(1);
      server.setDispatcher(
          new okhttp3.mockwebserver.Dispatcher() {
            public MockResponse dispatch(RecordedRequest r) {
              if (r.getPath().equals("/audio")) return new MockResponse().setBody("audio");
              return calls.incrementAndGet() == 1
                  ? new MockResponse()
                      .setBody("x".repeat(64000))
                      .throttleBody(1024, 1, TimeUnit.SECONDS)
                  : new MockResponse().setBody("complete artwork");
            }
          });
      server.start();
      ExecutorService worker = Executors.newSingleThreadExecutor();
      try {
        Future<String> art =
            worker.submit(
                () ->
                    PlaybackPriority.request(
                        new Request.Builder().url(server.url("/art")).build(),
                        r -> {
                          reading.countDown();
                          return r.body().string();
                        }));
        assertTrue(reading.await(5, TimeUnit.SECONDS));
        PlaybackPriority.audioNeedsData(true);
        try (Response audio =
            Repository.HTTP
                .newCall(new Request.Builder().url(server.url("/audio")).build())
                .execute()) {
          assertEquals("audio", audio.body().string());
        }
        assertEquals(1, calls.get());
        assertFalse(art.isDone());
        PlaybackPriority.audioNeedsData(false);
        assertEquals("complete artwork", art.get(5, TimeUnit.SECONDS));
        assertEquals(2, calls.get());
      } finally {
        PlaybackPriority.audioNeedsData(false);
        worker.shutdownNow();
      }
    }
  }

  @Test
  public void auxiliaryDoesNotConnectBeforeAudioBufferIsReady() throws Exception {
    try (MockWebServer server = new MockWebServer()) {
      server.enqueue(new MockResponse().setBody("catalog"));
      server.start();
      PlaybackPriority.audioNeedsData(true);
      ExecutorService worker = Executors.newSingleThreadExecutor();
      try {
        Future<String> result =
            worker.submit(
                () ->
                    PlaybackPriority.request(
                        new Request.Builder().url(server.url("/catalog")).build(),
                        r -> r.body().string()));
        assertNull(server.takeRequest(250, TimeUnit.MILLISECONDS));
        PlaybackPriority.audioNeedsData(false);
        assertEquals("catalog", result.get(5, TimeUnit.SECONDS));
        assertEquals(1, server.getRequestCount());
      } finally {
        PlaybackPriority.audioNeedsData(false);
        worker.shutdownNow();
      }
    }
  }
}
