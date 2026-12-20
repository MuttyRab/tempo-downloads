package app.tempo.podcasts;

import static app.tempo.podcasts.Models.*;

import android.util.Xml;
import java.io.*;
import java.net.URI;
import java.text.SimpleDateFormat;
import java.util.*;
import org.json.*;
import org.xmlpull.v1.XmlPullParser;

public final class FeedParser {
  private FeedParser() {}

  public interface Batch {
    void available(Feed feed) throws Exception;
  }

  public static Feed parse(InputStream in, String url) throws Exception {
    return parse(in, url, null);
  }

  public static Feed parse(InputStream in, String url, Batch observer) throws Exception {
    XmlPullParser p = Xml.newPullParser();
    p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true);
    p.setInput(in, null);
    Feed f = new Feed();
    f.show.url = url;
    Episode e = null;
    String guid = "";
    int itemDepth = -1, imageDepth = -1;
    JSONArray chapters = new JSONArray();
    int event;
    List<Episode> pending = new ArrayList<>();
    boolean publishedFirst = false;
    boolean recognized = false, rootClosed = false;
    while ((event = p.next()) != XmlPullParser.END_DOCUMENT) {
      if (event == XmlPullParser.DOCDECL)
        throw new IOException("Document declarations are not supported");
      if (event == XmlPullParser.START_TAG) {
        String tag = p.getName().toLowerCase(Locale.ROOT),
            ns = p.getNamespace() == null ? "" : p.getNamespace().toLowerCase(Locale.ROOT);
        if (p.getDepth() == 1 && (tag.equals("rss") || tag.equals("feed") || tag.equals("rdf")))
          recognized = true;
        if (tag.equals("item") || tag.equals("entry")) {
          e = new Episode();
          e.feed = url;
          guid = "";
          itemDepth = p.getDepth();
          chapters = new JSONArray();
        } else if (e != null) {
          switch (tag) {
            case "title":
              e.title = readText(p);
              break;
            case "guid":
            case "id":
              guid = readText(p);
              break;
            case "description":
            case "summary":
            case "encoded":
            case "content":
              String desc = readText(p);
              if (desc.length() > e.description.length()) e.description = desc;
              break;
            case "enclosure":
              String type = attr(p, "type");
              String media = attr(p, "url");
              if (!media.isEmpty()
                  && (type.isEmpty()
                      || type.startsWith("audio/")
                      || type.equals("application/octet-stream")
                      || type.equals("application/vnd.apple.mpegurl"))) {
                e.audio = resolve(url, media);
                if (!type.isEmpty()) e.mime = type;
                try {
                  e.bytes = Long.parseLong(attr(p, "length"));
                } catch (Exception ignored) {
                }
              }
              break;
            case "link":
              String rel = attr(p, "rel"), href = attr(p, "href");
              if (rel.equals("enclosure")) {
                String t = attr(p, "type");
                if (t.isEmpty()
                    || t.startsWith("audio/")
                    || t.equals("application/vnd.apple.mpegurl")) {
                  e.audio = resolve(url, href);
                  if (!t.isEmpty()) e.mime = t;
                }
              } else if (rel.isEmpty() || rel.equals("alternate")) {
                e.website = resolve(url, href.isEmpty() ? readText(p) : href);
              }
              break;
            case "pubdate":
            case "published":
            case "updated":
              e.published = date(readText(p));
              break;
            case "duration":
              e.duration = duration(readText(p));
              break;
            case "image":
            case "thumbnail":
              String image = attr(p, "href");
              if (image.isEmpty()) image = attr(p, "url");
              if (!image.isEmpty()) e.image = resolve(url, image);
              break;
            case "chapters":
              if (!attr(p, "url").isEmpty()) e.chapters = resolve(url, attr(p, "url"));
              break;
            case "chapter":
              String start = attr(p, "start"), title = attr(p, "title");
              if (!start.isEmpty())
                chapters.put(
                    new JSONObject()
                        .put("title", title)
                        .put("startTime", duration(start) / 1000.0));
              break;
            case "transcript":
              String t = attr(p, "type");
              if (e.transcript.isEmpty() || t.equals("text/plain") || t.equals("text/vtt"))
                e.transcript = resolve(url, attr(p, "url"));
              break;
          }
        } else {
          switch (tag) {
            case "title":
              if (f.show.title.isEmpty()) f.show.title = readText(p);
              break;
            case "author":
            case "managingeditor":
            case "creator":
              String a = readText(p);
              if (!a.isEmpty()) f.show.author = a;
              break;
            case "name":
              if (f.show.author.isEmpty()) f.show.author = readText(p);
              break;
            case "description":
            case "summary":
            case "subtitle":
              String d = readText(p);
              if (d.length() > f.show.description.length()) f.show.description = d;
              break;
            case "image":
            case "thumbnail":
              String im = attr(p, "href");
              if (im.isEmpty()) im = attr(p, "url");
              if (!im.isEmpty()) f.show.image = resolve(url, im);
              else imageDepth = p.getDepth();
              break;
            case "url":
              if (imageDepth > 0) f.show.image = resolve(url, readText(p));
              break;
            case "category":
              String category = attr(p, "text");
              if (category.isEmpty()) category = readText(p);
              if (!category.isEmpty() && !f.show.categories.contains(category))
                f.show.categories += (f.show.categories.isEmpty() ? "" : " | ") + category;
              break;
            case "language":
              f.show.language = readText(p);
              break;
            case "logo":
            case "icon":
              if (f.show.image.isEmpty()) f.show.image = resolve(url, readText(p));
              break;
          }
        }
      } else if (event == XmlPullParser.END_TAG) {
        if (p.getDepth() == 1 && recognized) rootClosed = true;
        if (e != null && p.getDepth() == itemDepth) {
          if (!e.audio.isEmpty()) {
            e.id = key(url + "|" + (guid.isEmpty() ? e.audio : guid));
            if (e.title.isEmpty()) e.title = "Untitled episode";
            e.inlineChapters = chapters.toString();
            f.episodes.add(e);
            pending.add(e);
            if (observer != null && recognized && (!publishedFirst || pending.size() >= 10)) {
              Feed batch = new Feed();
              batch.show = copyShow(f.show);
              batch.episodes = new ArrayList<>(pending);
              normalize(batch);
              observer.available(batch);
              pending.clear();
              publishedFirst = true;
            }
          }
          e = null;
          itemDepth = -1;
        }
        if (p.getDepth() == imageDepth) imageDepth = -1;
      }
    }
    if (!recognized) throw new IOException("This is not an RSS or Atom podcast feed");
    if (!rootClosed)
      throw new IOException(
          "The feed ended before it finished loading. Available episodes have been kept.");
    normalize(f);
    if (observer != null && !pending.isEmpty()) {
      Feed batch = new Feed();
      batch.show = copyShow(f.show);
      batch.episodes = new ArrayList<>(pending);
      observer.available(batch);
    }
    return f;
  }

  private static Show copyShow(Show source) {
    Show s = new Show();
    s.url = source.url;
    s.title = source.title;
    s.author = source.author;
    s.description = source.description;
    s.image = source.image;
    s.categories = source.categories;
    s.language = source.language;
    return s;
  }

  private static void normalize(Feed f) {
    if (f.show.title.isEmpty()) f.show.title = URI.create(f.show.url).getHost();
    for (Episode ep : f.episodes) {
      ep.show = f.show.title;
      if (ep.image.isEmpty()) ep.image = f.show.image;
    }
  }

  public static List<Show> opml(InputStream in) throws Exception {
    XmlPullParser p = Xml.newPullParser();
    p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false);
    p.setInput(in, null);
    LinkedHashMap<String, Show> map = new LinkedHashMap<>();
    boolean valid = false;
    int event;
    while ((event = p.next()) != XmlPullParser.END_DOCUMENT) {
      if (event == XmlPullParser.DOCDECL)
        throw new IOException("Document declarations are not supported");
      if (event == XmlPullParser.START_TAG) {
        String n = p.getName();
        if (n.equalsIgnoreCase("opml")) valid = true;
        if (n.equalsIgnoreCase("outline")) {
          String url = attr(p, "xmlUrl");
          if (url.isEmpty()) url = attr(p, "xmlurl");
          if (!url.isEmpty()) {
            try {
              url = Repository.validUrl(url);
            } catch (Exception ignored) {
              continue;
            }
            Show s = new Show();
            s.url = url;
            s.title = attr(p, "title");
            if (s.title.isEmpty()) s.title = attr(p, "text");
            if (s.title.isEmpty()) s.title = url;
            s.followed = true;
            map.put(url, s);
            if (map.size() > 3000)
              throw new IOException("Please import fewer than 3,000 shows at once");
          }
        }
      }
    }
    if (!valid) throw new IOException("Select an OPML file exported from your podcast app");
    return new ArrayList<>(map.values());
  }

  public static String exportOpml(List<Show> shows) {
    StringBuilder b =
        new StringBuilder(
            "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                + "<opml version=\"2.0\"><head><title>Tempo subscriptions</title></head><body>\n");
    for (Show s : shows)
      b.append("<outline type=\"rss\" text=\"")
          .append(escape(s.title))
          .append("\" title=\"")
          .append(escape(s.title))
          .append("\" xmlUrl=\"")
          .append(escape(s.url))
          .append("\"/>\n");
    return b.append("</body></opml>\n").toString();
  }

  private static String escape(String s) {
    return s.replace("&", "&amp;")
        .replace("\"", "&quot;")
        .replace("<", "&lt;")
        .replace(">", "&gt;");
  }

  private static String attr(XmlPullParser p, String n) {
    String v = p.getAttributeValue(null, n);
    return v == null ? "" : v.trim();
  }

  private static String readText(XmlPullParser p) throws Exception {
    int d = p.getDepth();
    StringBuilder s = new StringBuilder();
    while (p.next() != XmlPullParser.END_DOCUMENT) {
      if (p.getEventType() == XmlPullParser.END_TAG && p.getDepth() == d) break;
      if (p.getEventType() == XmlPullParser.TEXT || p.getEventType() == XmlPullParser.CDSECT) {
        if (s.length() < 1_000_000) s.append(p.getText());
      }
    }
    return s.toString().trim();
  }

  static String resolve(String base, String val) {
    if (val.isEmpty()) return "";
    try {
      URI u = URI.create(base).resolve(val.trim());
      return "https".equalsIgnoreCase(u.getScheme()) || "http".equalsIgnoreCase(u.getScheme())
          ? u.toString()
          : "";
    } catch (Exception e) {
      return "";
    }
  }

  public static long duration(String v) {
    try {
      String[] p = v.trim().split(":");
      double n = 0;
      for (String x : p) n = n * 60 + Double.parseDouble(x);
      return Math.max(0, (long) (n * 1000));
    } catch (Exception e) {
      return 0;
    }
  }

  public static long date(String s) {
    String[] formats = {
      "EEE, dd MMM yyyy HH:mm:ss Z",
      "EEE, d MMM yyyy HH:mm:ss Z",
      "dd MMM yyyy HH:mm:ss Z",
      "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
      "yyyy-MM-dd'T'HH:mm:ssXXX",
      "yyyy-MM-dd'T'HH:mm:ss'Z'",
      "yyyy-MM-dd"
    };
    for (String f : formats)
      try {
        SimpleDateFormat p = new SimpleDateFormat(f, Locale.US);
        p.setTimeZone(TimeZone.getTimeZone("UTC"));
        Date d = p.parse(s.trim());
        if (d != null) return d.getTime();
      } catch (Exception ignored) {
      }
    return 0;
  }
}
