package app.tempo.podcasts;

import static org.junit.Assert.*;

import androidx.media3.common.C;
import androidx.media3.database.StandaloneDatabaseProvider;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DataSpec;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.datasource.cache.CacheDataSource;
import androidx.media3.datasource.cache.ContentMetadata;
import androidx.media3.datasource.cache.ContentMetadataMutations;
import androidx.media3.datasource.cache.NoOpCacheEvictor;
import androidx.media3.datasource.cache.SimpleCache;
import androidx.media3.datasource.okhttp.OkHttpDataSource;
import androidx.test.core.app.ApplicationProvider;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.util.Arrays;
import java.util.Random;
import java.util.concurrent.TimeUnit;
import okhttp3.OkHttpClient;
import okhttp3.mockwebserver.Dispatcher;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import okhttp3.mockwebserver.SocketPolicy;
import okio.Buffer;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30, application = android.app.Application.class)
@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
public class ContinuingHttpDataSourceTest {
  @Rule public TemporaryFolder temp = new TemporaryFolder();
  private final DataSource.Factory raw = new OkHttpDataSource.Factory(new OkHttpClient());
  private final DataSource.Factory fixed = () -> new ContinuingHttpDataSource(raw.createDataSource());

  @Test
  public void cachedPrefixIsNotMistakenForFullEpisode() throws Exception {
    byte[] audio = new byte[160_000];
    new Random(916).nextBytes(audio);
    try (MockWebServer server = cappedServer(audio, false)) {
      DataSpec spec = new DataSpec.Builder().setUri(server.url("/episode.mp3").toString())
          .setKey("episode").build();
      StandaloneDatabaseProvider db = new StandaloneDatabaseProvider(ApplicationProvider.getApplicationContext());
      SimpleCache old = new SimpleCache(temp.newFolder(), new NoOpCacheEvictor(), db);
      SimpleCache fresh = new SimpleCache(temp.newFolder(), new NoOpCacheEvictor(), db);
      try {
        DataSource before = new CacheDataSource.Factory().setCache(old)
            .setUpstreamDataSourceFactory(raw).createDataSource();
        assertEquals(32_000, readAll(before, spec).length);
        assertEquals(32_000, ContentMetadata.getContentLength(old.getContentMetadata("episode")));
        old.applyContentMetadataMutations("episode",
            new ContentMetadataMutations().remove(ContentMetadata.KEY_CONTENT_LENGTH));
        assertTrue(old.isCached("episode", 0, 32_000));
        AudioEngine.discardLengthlessTemporarySpans(old);
        assertTrue(old.getCachedSpans("episode").isEmpty());
        assertArrayEquals(audio, readAll(new CacheDataSource.Factory().setCache(old)
            .setUpstreamDataSourceFactory(fixed).createDataSource(), spec));

        CacheDataSource.Factory after = new CacheDataSource.Factory().setCache(fresh)
            .setUpstreamDataSourceFactory(fixed);
        assertArrayEquals(Arrays.copyOf(audio, 48_000),
            readAll(after.createDataSource(), spec.subrange(0, 48_000)));
        assertEquals(C.LENGTH_UNSET, ContentMetadata.getContentLength(fresh.getContentMetadata("episode")));
        assertArrayEquals(audio, readAll(after.createDataSource(), spec));
        assertEquals(audio.length, ContentMetadata.getContentLength(fresh.getContentMetadata("episode")));
        assertArrayEquals(Arrays.copyOfRange(audio, 41_234, 121_234),
            readAll(after.createDataSource(), spec.subrange(41_234, 80_000)));
      } finally {
        fresh.release();
        old.release();
        db.close();
      }
    }
  }

  @Test
  public void brokenContinuationIsRetryableAndNotSilentEndOfAudio() throws Exception {
    try (MockWebServer server = cappedServer(new byte[90_000], true)) {
      DataSpec spec = new DataSpec.Builder().setUri(server.url("/episode.mp3").toString()).build();
      IOException failure = assertThrows(IOException.class, () -> readAll(fixed.createDataSource(), spec));
      assertTrue(failure.getMessage().contains("changed audio byte range"));
    }
  }

  @Test
  public void ordinaryAudioResponseStillWorks() throws Exception {
    try (MockWebServer server = new MockWebServer()) {
      server.enqueue(new MockResponse().setBody("plain audio response fixture"));
      server.start(InetAddress.getByName("127.0.0.1"), 0);
      DataSpec spec = new DataSpec.Builder().setUri(server.url("/episode.mp3").toString()).build();
      assertEquals("plain audio response fixture",
          new String(readAll(fixed.createDataSource(), spec), java.nio.charset.StandardCharsets.UTF_8));
      assertEquals(1, server.getRequestCount());
    }
  }

  @Test
  public void activePlaybackContinuesDroppedBodyFromNextByte() throws Exception {
    byte[] audio = new byte[64_000];
    new Random(118).nextBytes(audio);
    try (MockWebServer server = interruptedServer(audio, "\"episode-v1\"")) {
      DataSpec spec = new DataSpec.Builder().setUri(server.url("/episode.mp3").toString()).build();
      assertArrayEquals(audio, readAll(new ContinuingHttpDataSource(raw.createDataSource(), true), spec));
      assertEquals(2, server.getRequestCount());
      server.takeRequest();
      RecordedRequest continuation = server.takeRequest();
      assertEquals("bytes=32000-", continuation.getHeader("Range"));
      assertEquals("\"episode-v1\"", continuation.getHeader("If-Range"));
    }
  }

  @Test
  public void activePlaybackContinuesTimedOutBodyFromNextByte() throws Exception {
    byte[] audio = new byte[64_000];
    new Random(120).nextBytes(audio);
    String validator = "\"episode-v1\"";
    try (MockWebServer server = new MockWebServer()) {
      server.enqueue(new MockResponse().setResponseCode(206)
          .setHeader("Content-Range", "bytes 0-63999/64000")
          .setHeader("ETag", validator)
          .setBody(new Buffer().write(audio))
          .throttleBody(32_000, 2, TimeUnit.SECONDS));
      server.enqueue(new MockResponse().setResponseCode(206)
          .setHeader("Content-Range", "bytes 32000-63999/64000")
          .setHeader("ETag", validator)
          .setBody(new Buffer().write(audio, 32_000, 32_000)));
      server.start(InetAddress.getByName("127.0.0.1"), 0);
      DataSpec spec = new DataSpec.Builder().setUri(server.url("/episode.mp3").toString()).build();
      DataSource source = new DefaultHttpDataSource.Factory().setReadTimeoutMs(500).createDataSource();

      assertArrayEquals(audio, readAll(new ContinuingHttpDataSource(source, true), spec));
      assertEquals(2, server.getRequestCount());
      server.takeRequest();
      RecordedRequest continuation = server.takeRequest();
      assertEquals("bytes=32000-", continuation.getHeader("Range"));
      assertEquals(validator, continuation.getHeader("If-Range"));
    }
  }

  @Test
  public void droppedFullResponseContinuesFromNextByteOnRangeCapableServer() throws Exception {
    byte[] audio = new byte[64_000];
    new Random(119).nextBytes(audio);
    MockResponse fullResponse = new MockResponse().setResponseCode(200)
        .setHeader("Accept-Ranges", "bytes");
    try (MockWebServer server = interruptedServer(audio, "\"episode-v1\"", fullResponse)) {
      DataSpec spec = new DataSpec.Builder().setUri(server.url("/episode.mp3").toString()).build();
      assertArrayEquals(audio, readAll(new ContinuingHttpDataSource(raw.createDataSource(), true), spec));
      assertEquals(2, server.getRequestCount());
      assertNull(server.takeRequest().getHeader("Range"));
      RecordedRequest continuation = server.takeRequest();
      assertEquals("bytes=32000-", continuation.getHeader("Range"));
      assertEquals("\"episode-v1\"", continuation.getHeader("If-Range"));
    }
  }

  @Test
  public void droppedFullResponseWithoutAdvertisedRangesUsesNormalRecovery() throws Exception {
    try (MockWebServer server = interruptedServer(
        new byte[64_000], "\"episode-v1\"", new MockResponse().setResponseCode(200))) {
      DataSpec spec = new DataSpec.Builder().setUri(server.url("/episode.mp3").toString()).build();
      assertThrows(IOException.class,
          () -> readAll(new ContinuingHttpDataSource(raw.createDataSource(), true), spec));
      assertEquals(1, server.getRequestCount());
    }
  }

  @Test
  public void droppedBodyWithChangedValidatorFailsInsteadOfMixingAudio() throws Exception {
    try (MockWebServer server = interruptedServer(new byte[64_000], "\"episode-v2\"")) {
      DataSpec spec = new DataSpec.Builder().setUri(server.url("/episode.mp3").toString()).build();
      IOException failure = assertThrows(IOException.class,
          () -> readAll(new ContinuingHttpDataSource(raw.createDataSource(), true), spec));
      assertTrue(failure.getMessage().contains("changed audio byte range"));
      assertEquals(2, server.getRequestCount());
    }
  }

  @Test
  public void backgroundTransferDoesNotReopenAnInterruptedBody() throws Exception {
    try (MockWebServer server = interruptedServer(new byte[64_000], "\"episode-v1\"")) {
      DataSpec spec = new DataSpec.Builder().setUri(server.url("/episode.mp3").toString()).build();
      assertThrows(IOException.class, () -> readAll(fixed.createDataSource(), spec));
      assertEquals(1, server.getRequestCount());
    }
  }

  private static MockWebServer interruptedServer(byte[] audio, String continuationTag)
      throws IOException {
    return interruptedServer(audio, continuationTag, new MockResponse().setResponseCode(206)
        .setHeader("Content-Range", "bytes 0-63999/64000"));
  }

  private static MockWebServer interruptedServer(byte[] audio, String continuationTag,
      MockResponse initial) throws IOException {
    MockWebServer server = new MockWebServer();
    server.enqueue(initial
        .setHeader("ETag", "\"episode-v1\"")
        .setBody(new Buffer().write(audio))
        .setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY));
    server.enqueue(new MockResponse().setResponseCode(206)
        .setHeader("Content-Range", "bytes 32000-63999/64000")
        .setHeader("ETag", continuationTag)
        .setBody(new Buffer().write(audio, 32_000, 32_000)));
    server.start(InetAddress.getByName("127.0.0.1"), 0);
    return server;
  }

  private static byte[] readAll(DataSource source, DataSpec spec) throws IOException {
    try {
      source.open(spec);
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      byte[] buffer = new byte[8192];
      for (int n; (n = source.read(buffer, 0, buffer.length)) != C.RESULT_END_OF_INPUT;)
        out.write(buffer, 0, n);
      return out.toByteArray();
    } finally {
      source.close();
    }
  }

  private static MockWebServer cappedServer(byte[] audio, boolean broken) throws IOException {
    MockWebServer server = new MockWebServer();
    server.setDispatcher(new Dispatcher() {
      @Override public MockResponse dispatch(RecordedRequest request) {
        String range = request.getHeader("Range");
        String[] parts = range == null ? new String[] {"0",""} : range.substring(6).split("-", -1);
        int start = Integer.parseInt(parts[0]);
        int end = Math.min(audio.length - 1, start + 31_999);
        if (parts.length > 1 && !parts[1].isEmpty()) end = Math.min(end, Integer.parseInt(parts[1]));
        if (start >= audio.length) return new MockResponse().setResponseCode(416);
        return new MockResponse().setResponseCode(206)
            .setHeader("Content-Range", "bytes " + (broken && start > 0 ? start - 1 : start)
                + "-" + end + "/" + audio.length)
            .setHeader("ETag", "\"episode-v1\"")
            .setBody(new Buffer().write(audio, start, end - start + 1));
      }
    });
    server.start(InetAddress.getByName("127.0.0.1"), 0);
    return server;
  }
}
