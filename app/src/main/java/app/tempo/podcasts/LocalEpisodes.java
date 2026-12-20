package app.tempo.podcasts;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.net.Uri;
import android.provider.OpenableColumns;
import java.io.*;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;

/** Copies selected audio to private offline storage; original documents are never changed. */
final class LocalEpisodes {
  static final String FEED = "tempo-local:imported";
  static final String NAME = "Imported audio";
  private static final long RESERVED_BYTES = 32L * 1024 * 1024;

  private LocalEpisodes() {}

  static boolean isLocal(Models.Episode e) {
    return e != null && FEED.equals(e.feed) && e.id.matches("local-[0-9a-f]{64}");
  }

  static File file(Context context, Models.Episode episode) {
    if (!isLocal(episode)) throw new IllegalArgumentException("Not an imported episode");
    return new File(new File(context.getFilesDir(), "imported-audio"), episode.id);
  }

  static synchronized boolean copy(Context context, PodStore store, Uri uri) throws IOException {
    if (uri == null || !"content".equals(uri.getScheme()))
      throw new IOException("Choose an audio file from Android Files.");
    ContentResolver resolver = context.getContentResolver();
    String name = "Audio episode";
    try (Cursor row = resolver.query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
      if (row != null && row.moveToFirst() && row.getString(0) != null) name = row.getString(0);
    } catch (RuntimeException ignored) {
      // Some document providers do not expose a display name.
    }
    try (InputStream input = resolver.openInputStream(uri)) {
      if (input == null) throw new IOException("Tempo couldn’t read this file.");
      return copy(context, store, name, input);
    }
  }

  static synchronized boolean copy(Context context, PodStore store, String name, InputStream input)
      throws IOException {
    File directory = new File(context.getFilesDir(), "imported-audio");
    if (!directory.isDirectory() && !directory.mkdir()) throw new IOException("Can’t create offline storage.");
    File temp = File.createTempFile("import-", ".part", directory);
    try {
      MessageDigest digest;
      try { digest = MessageDigest.getInstance("SHA-256"); }
      catch (NoSuchAlgorithmException e) { throw new AssertionError(e); }
      long bytes = 0;
      long budget = Math.max(0, directory.getUsableSpace() - RESERVED_BYTES);
      try (DigestInputStream in = new DigestInputStream(input, digest);
          FileOutputStream out = new FileOutputStream(temp)) {
        byte[] buffer = new byte[64 * 1024];
        int count;
        while ((count = in.read(buffer)) != -1) {
          if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("Import interrupted.");
          bytes += count;
          if (bytes > budget) throw new IOException("Free some storage before importing audio.");
          out.write(buffer, 0, count);
        }
      }
      if (bytes == 0) throw new IOException("This audio file is empty.");
      StringBuilder identifier = new StringBuilder("local-");
      for (byte b : digest.digest()) {
        identifier.append(Character.forDigit((b >>> 4) & 15, 16));
        identifier.append(Character.forDigit(b & 15, 16));
      }
      Models.Episode e = new Models.Episode();
      e.id = identifier.toString();
      e.feed = FEED;
      File saved = file(context, e);
      Models.Episode existing = store.episode(e.id);
      if (existing != null && saved.isFile()) return false;

      MediaExtractor extractor = new MediaExtractor();
      try {
        extractor.setDataSource(temp.getAbsolutePath());
        boolean hasAudio = false;
        for (int i = 0; i < extractor.getTrackCount(); i++) {
          MediaFormat f = extractor.getTrackFormat(i);
          String mime = f.getString(MediaFormat.KEY_MIME);
          if (mime != null && mime.startsWith("audio/")) {
            hasAudio = true;
            if (f.containsKey(MediaFormat.KEY_DURATION))
              e.duration = Math.max(e.duration, f.getLong(MediaFormat.KEY_DURATION) / 1000);
          }
        }
        if (!hasAudio) throw new IOException("No playable audio was found.");
      } catch (IOException | RuntimeException problem) {
        throw new IOException("This file is not readable audio.", problem);
      } finally { extractor.release(); }

      e.title = title(name);
      e.show = NAME;
      // Playback constructs the path from the content ID. Never trust a path from backup.
      e.audio = e.id;
      e.mime = "";
      e.bytes = bytes;
      e.published = System.currentTimeMillis();
      if (!temp.renameTo(saved)) throw new IOException("Tempo couldn’t save this file.");
      try {
        store.saveImportedEpisode(e);
      } catch (RuntimeException problem) {
        if (existing == null) saved.delete();
        throw problem;
      }
      return true;
    } finally { temp.delete(); }
  }

  static String title(String name) {
    String t = name == null ? "" : name.replaceAll("[\\p{Cntrl}]", "").trim();
    int dot = t.lastIndexOf('.');
    if (dot > 0 && t.substring(dot + 1).toLowerCase(Locale.ROOT)
        .matches("mp3|mp4|m4a|m4b|aac|wav|flac|ogg|oga|opus|webm|3gp")) t = t.substring(0, dot).trim();
    if (t.codePointCount(0, t.length()) > 240) t = t.substring(0, t.offsetByCodePoints(0, 240));
    return t.isEmpty() ? "Audio episode" : t;
  }

  static String renameTitle(String input) {
    String title = input == null ? "" : input.replaceAll("[\\p{Cntrl}]", "")
        .replaceAll("^[\\p{Z}]+|[\\p{Z}]+$", "").trim();
    if (title.isEmpty()) throw new IllegalArgumentException("Enter a title.");
    if (title.codePointCount(0, title.length()) > 240)
      throw new IllegalArgumentException("Use 240 characters or fewer.");
    return title;
  }

  static synchronized void remove(Context context, PodStore store, Models.Episode e) throws IOException {
    File saved = file(context, e);
    if (saved.exists() && !saved.delete()) throw new IOException("Tempo couldn’t remove this copy.");
    store.removeImportedEpisode(e);
  }
}
