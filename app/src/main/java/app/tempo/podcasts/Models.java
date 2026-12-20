package app.tempo.podcasts;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;

public final class Models {
  private static final char[] HEX = "0123456789abcdef".toCharArray();

  private Models() {}

  public static String key(String s) {
    try {
      byte[] b = MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
      char[] hex = new char[b.length * 2];
      for (int i = 0; i < b.length; i++) {
        int value = b[i] & 0xff;
        hex[i * 2] = HEX[value >>> 4];
        hex[i * 2 + 1] = HEX[value & 15];
      }
      return new String(hex);
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  public static final class Show {
    public String url = "",
        title = "",
        author = "",
        description = "",
        image = "",
        folder = "",
        etag = "",
        modified = "",
        error = "",
        categories = "",
        language = "";
    public boolean followed;
    public long refreshed;
    public float speed = 0;
    public int skipStart = 0, skipEnd = 0;
    public boolean autoDownload;
  }

  public static final class Episode {
    public String id = "",
        feed = "",
        title = "",
        show = "",
        audio = "",
        image = "",
        description = "",
        mime = "audio/mpeg",
        chapters = "",
        transcript = "",
        inlineChapters = "",
        website = "";
    public long published = 0, duration = 0, position = 0, bytes = 0;
    public boolean played, starred, archived;
    transient boolean offlineOnly;
    public long lastPlayed = 0;
  }

  public static final class Feed {
    public Show show = new Show();
    public List<Episode> episodes = new ArrayList<>();
  }

  public static final class Playlist {
    public String id = "", name = "", kind = "manual", rules = "{}", sort = "manual";
    public long created;
    public int rank;
  }

  public static final class Chapter {
    public String title;
    public long position;

    public Chapter(String title, long position) {
      this.title = title;
      this.position = position;
    }
  }
}
