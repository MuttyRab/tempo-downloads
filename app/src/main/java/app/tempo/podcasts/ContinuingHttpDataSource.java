package app.tempo.podcasts;

import android.net.Uri;
import androidx.media3.common.C;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DataSpec;
import androidx.media3.datasource.HttpDataSource;
import androidx.media3.datasource.TransferListener;
import java.io.EOFException;
import java.io.IOException;
import java.net.ProtocolException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** A bounded HTTP 206 response can end before the episode does. Keep reading at the next byte. */
@UnstableApi
final class ContinuingHttpDataSource implements DataSource {
  private static final Pattern RANGE = Pattern.compile("bytes (\\d+)-(\\d+)/(\\d+)", Pattern.CASE_INSENSITIVE);
  private final DataSource http;
  private final boolean activePlayback;
  private DataSpec request;
  private long consumed, segmentLeft, remaining, total;
  private String etag;
  private boolean resumedAfterDrop;

  ContinuingHttpDataSource(DataSource http) {
    this(http, false);
  }

  ContinuingHttpDataSource(DataSource http, boolean activePlayback) {
    this.http = http;
    this.activePlayback = activePlayback;
  }

  @Override
  public long open(DataSpec spec) throws IOException {
    request = spec;
    consumed = 0;
    total = C.LENGTH_UNSET;
    etag = null;
    resumedAfterDrop = false;
    remaining = spec.length;
    return openSegment(spec, false);
  }

  private long openSegment(DataSpec spec, boolean continuation) throws IOException {
    long declared = http.open(spec);
    String header = header("Content-Range");
    Matcher match = header == null ? null : RANGE.matcher(header.trim());
    if (match == null || !match.matches()) {
      if (continuation) {
        throw new IOException("Server did not honor the audio continuation range");
      }
      String tag = header("ETag");
      String encoding = header("Content-Encoding");
      // A full response can resume by byte offset when its representation is known.
      if (activePlayback && header == null && http instanceof HttpDataSource source
          && source.getResponseCode() == 200 && spec.position == 0 && spec.length == C.LENGTH_UNSET
          && declared > 0 && "bytes".equalsIgnoreCase(header("Accept-Ranges"))
          && (encoding == null || "identity".equalsIgnoreCase(encoding)) && strongTag(tag)) {
        total = remaining = segmentLeft = declared;
        etag = tag;
        return declared;
      }
      segmentLeft = C.LENGTH_UNSET;
      return declared;
    }
    try {
      long first = Long.parseLong(match.group(1));
      long last = Long.parseLong(match.group(2));
      long length = Long.parseLong(match.group(3));
      String tag = header("ETag");
      if (first != spec.position || last < first || last >= length
          || (continuation && (total != length || (etag != null && !etag.equals(tag))))) {
        throw new IOException("Invalid or changed audio byte range");
      }
      total = length;
      if (!continuation) etag = tag;
      remaining = Math.min(length - first, remaining == C.LENGTH_UNSET ? Long.MAX_VALUE : remaining);
      segmentLeft = last - first + 1;
      return remaining;
    } catch (NumberFormatException invalid) {
      throw new IOException("Invalid audio byte range", invalid);
    }
  }

  private String header(String name) {
    for (Map.Entry<String, List<String>> entry : http.getResponseHeaders().entrySet()) {
      if (name.equalsIgnoreCase(entry.getKey()) && !entry.getValue().isEmpty())
        return entry.getValue().get(0);
    }
    return null;
  }

  @Override
  public int read(byte[] buffer, int offset, int length) throws IOException {
    if (length == 0) return 0;
    if (total == C.LENGTH_UNSET) return http.read(buffer, offset, length);
    if (remaining == 0) return C.RESULT_END_OF_INPUT;
    if (segmentLeft == 0) {
      http.close();
      openSegment(request.subrange(consumed), true);
    }
    int count;
    try {
      count = readSegment(buffer, offset, length);
    } catch (IOException failure) {
      // Continue once at the next unread byte before handing the failure to Media3.
      // Only a strong validator makes it safe to append bytes to cached audio.
      if (!activePlayback || resumedAfterDrop || consumed == 0 || !strongTag(etag)
          || Thread.currentThread().isInterrupted() || !connectionInterrupted(failure)) throw failure;
      resumedAfterDrop = true;
      http.close();
      openSegment(request.subrange(consumed)
          .withAdditionalHeaders(Collections.singletonMap("If-Range", etag)), true);
      count = readSegment(buffer, offset, length);
    }
    consumed += count;
    remaining -= count;
    segmentLeft -= count;
    return count;
  }

  private int readSegment(byte[] buffer, int offset, int length) throws IOException {
    int size = (int) Math.min(length, Math.min(remaining, segmentLeft));
    int count = http.read(buffer, offset, size);
    if (count == C.RESULT_END_OF_INPUT)
      throw new EOFException("Audio connection ended inside a byte range");
    return count;
  }

  private static boolean connectionInterrupted(IOException failure) {
    for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
      if (cause instanceof EOFException || cause instanceof SocketException
          || cause instanceof SocketTimeoutException || cause instanceof ProtocolException) return true;
    }
    return false;
  }

  private static boolean strongTag(String tag) {
    return tag != null && tag.length() >= 2 && tag.startsWith("\"") && tag.endsWith("\"");
  }

  @Override public void addTransferListener(TransferListener listener) { http.addTransferListener(listener); }
  @Override public Uri getUri() { return http.getUri(); }
  @Override public Map<String, List<String>> getResponseHeaders() { return http.getResponseHeaders(); }

  @Override
  public void close() throws IOException {
    try {
      http.close();
    } finally {
      request = null;
      etag = null;
    }
  }
}
