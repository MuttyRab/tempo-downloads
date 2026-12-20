package app.tempo.podcasts;

import static app.tempo.podcasts.Models.*;

import java.util.*;

/** Original, local topic ranking. Never transmits a listening event or feed URL. */
final class Recommender {
  static final String[][] TOPICS = {
    {
      "Technology", "technology tech software computing gadgets artificial intelligence programming"
    },
    {"News", "news politics political journalism current affairs world news"},
    {"Science", "science physics biology astronomy chemistry research"},
    {"History", "history historical ancient civilization"},
    {"Business", "business entrepreneurship startups marketing economics finance investing"},
    {"Comedy", "comedy funny humor humour comedians"},
    {"Health", "health fitness wellness medicine medical nutrition"},
    {"Society & Culture", "society culture philosophy relationships psychology"},
    {"Arts", "arts books literature design creative writing"},
    {"Music", "music musicians songs songwriting singing"},
    {"Sports", "sports football basketball baseball soccer hockey"},
    {"True Crime", "true crime criminal murder investigation"},
    {"Education", "education learning teaching language lessons"},
    {"Kids & Family", "kids family parenting children"},
    {"Religion & Spirituality", "religion spirituality faith theology"},
    {"Judaism", "judaism jewish torah talmud gemara halacha parsha shiur"}
  };

  static final class Profile {
    final Map<String, Double> weights = new LinkedHashMap<>();
    final Set<String> followed = new HashSet<>();
    boolean fromListening;

    List<String> top(int count) {
      List<String> result = new ArrayList<>(weights.keySet());
      result.sort((x, y) -> Double.compare(weights.get(y), weights.get(x)));
      return result.subList(0, Math.min(count, result.size()));
    }
  }

  static Profile profile(PodStore store) {
    Profile result = new Profile();
    Map<String, Show> shows = new HashMap<>();
    for (Show show : store.shows()) {
      shows.put(show.url, show);
      result.followed.add(key(show.url));
    }
    for (Episode episode : store.episodes("history", null, null, 200)) {
      if (!episode.played && episode.position < 30000) continue;
      Show show = store.show(episode.feed);
      String text =
          episode.title
              + " "
              + (show == null
                  ? episode.show
                  : show.title + " " + show.categories + " " + show.description);
      double age = Math.max(0, System.currentTimeMillis() - episode.lastPlayed) / 86400000d;
      double weight = (episode.played ? 3 : 2) * (episode.starred ? 1.5 : 1) / (1 + age / 30);
      add(result, text, weight);
      result.fromListening = true;
    }
    for (Show show : shows.values())
      add(result, show.title + " " + show.categories + " " + show.description, .35);
    return result;
  }

  private static void add(Profile profile, String text, double weight) {
    for (String topic : topics(text))
      profile.weights.put(topic, profile.weights.getOrDefault(topic, 0d) + weight);
  }

  static Set<String> topics(String text) {
    String normalized =
        " "
            + text.toLowerCase(Locale.ROOT)
                .replaceAll("<[^>]*>", " ")
                .replaceAll("[^\\p{L}\\p{N}]+", " ")
            + " ";
    Set<String> result = new LinkedHashSet<>();
    for (String[] topic : TOPICS) {
      if (normalized.contains(
          " " + topic[0].toLowerCase(Locale.ROOT).replace('&', ' ').replaceAll(" +", " ") + " ")) {
        result.add(topic[0]);
        continue;
      }
      for (String word : topic[1].split(" "))
        if (word.length() > 2 && normalized.contains(" " + word + " ")) {
          result.add(topic[0]);
          break;
        }
    }
    return result;
  }

  static double score(Profile profile, Show show) {
    double score = 0;
    for (String topic : topics(show.title + " " + show.categories + " " + show.description))
      score += profile.weights.getOrDefault(topic, 0d);
    return score;
  }

  static String reason(Profile profile, Show show) {
    Set<String> matches = topics(show.title + " " + show.categories + " " + show.description);
    for (String topic : profile.top(TOPICS.length))
      if (matches.contains(topic))
        return (profile.fromListening ? "From your listening: " : "Related to followed shows: ")
            + topic;
    return "Explore a different perspective";
  }

  static List<Show> rank(
      Profile profile, List<Show> candidates, Set<String> followed, Set<String> hidden) {
    List<Show> result = new ArrayList<>();
    Map<Show, Double> scores = new IdentityHashMap<>();
    Set<String> seen = new HashSet<>();
    for (Show show : candidates) {
      String key = key(show.url);
      if (!followed.contains(key)
          && !hidden.contains(key)
          && seen.add(key)) {
        double score = score(profile, show);
        if (score > 0) {
          scores.put(show, score);
          result.add(show);
        }
      }
    }
    result.sort((a, b) -> Double.compare(scores.get(b), scores.get(a)));
    return result;
  }

  static String key(String url) {
    try {
      okhttp3.HttpUrl parsed = okhttp3.HttpUrl.get(url);
      String path = parsed.encodedPath();
      while (path.endsWith("/")) path = path.substring(0, path.length() - 1);
      return parsed.host().toLowerCase(Locale.ROOT)
          + path
          + (parsed.encodedQuery() == null ? "" : "?" + parsed.encodedQuery());
    } catch (Exception ignored) {
      return url;
    }
  }

  static boolean validTopic(String value) {
    for (String[] topic : TOPICS) if (topic[0].equals(value)) return true;
    return false;
  }
}
