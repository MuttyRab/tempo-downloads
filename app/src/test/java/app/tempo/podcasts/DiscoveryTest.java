package app.tempo.podcasts;

import static app.tempo.podcasts.Models.*;
import static org.junit.Assert.*;

import android.app.Application;
import androidx.test.core.app.ApplicationProvider;
import java.util.*;
import org.json.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = Application.class)
public class DiscoveryTest {
  @Test
  public void providerContractsKeepSmallArtworkAndRejectNonHttpFeeds() throws Exception {
    List<Show> shows =
        DiscoveryRepository.parseFyyd(
            new JSONObject(
                "{\"data\":[{\"title\":\"Science"
                    + " Talk\",\"xmlURL\":\"https://example.com/feed\",\"imgURL\":\"https://example.com/large.jpg\",\"smallImageURL\":\"https://example.com/small.jpg\",\"description\":\"<p>Physics</p>\"},{\"title\":\"Bad\",\"xmlURL\":\"file:///bad\"}]}"));
    assertEquals(1, shows.size());
    assertEquals("https://example.com/small.jpg", shows.get(0).image);
    assertEquals("Physics", shows.get(0).description);
    List<Show> community =
        DiscoveryRepository.parseGpodder(
            new JSONArray(
                "[{\"title\":\"Community\",\"url\":\"https://example.com/community\",\"scaled_logo_url\":\"https://example.com/art.jpg\"}]"));
    assertEquals("https://example.com/art.jpg", community.get(0).image);
    DiscoveryRepository.Snapshot cached = new DiscoveryRepository.Snapshot();
    cached.hot = shows;
    cached.community = community;
    cached.updated = 1234;
    DiscoveryRepository.Snapshot restored =
        DiscoveryRepository.decode(DiscoveryRepository.encode(cached));
    assertEquals(1234, restored.updated);
    assertEquals(shows.get(0).image, restored.hot.get(0).image);
  }

  @Test
  public void rankingUsesLocalListeningAndExcludesHiddenFollowedAndDuplicates() {
    Application c = ApplicationProvider.getApplicationContext();
    c.deleteDatabase("tempo.db");
    try (PodStore store = new PodStore(c)) {
      Feed feed = new Feed();
      feed.show.url = "https://private.example.com/token-do-not-upload";
      feed.show.title = "Science and Physics";
      feed.show.followed = true;
      Episode e = new Episode();
      e.id = "heard";
      e.feed = feed.show.url;
      e.title = "Quantum physics";
      e.audio = "https://example.com/audio.mp3";
      feed.episodes.add(e);
      store.mergeFeed(feed);
      store.progress(e.id, 60000, 600000, false);
      Recommender.Profile profile = Recommender.profile(store);
      assertTrue(profile.fromListening);
      assertTrue(profile.top(2).contains("Science"));
      for (String topic : profile.top(2)) {
        assertTrue(Recommender.validTopic(topic));
        assertFalse(topic.contains("token"));
      }
      Show match = new Show();
      match.title = "Science";
      match.url = "https://example.com/science";
      Show hidden = new Show();
      hidden.title = "Science hidden";
      hidden.url = "https://example.com/hidden";
      Show followed = new Show();
      followed.title = "Science followed";
      followed.url = feed.show.url;
      Show comedy = new Show();
      comedy.title = "Comedy Hour";
      comedy.url = "https://example.com/comedy";
      assertEquals(
          List.of(match),
          Recommender.rank(
              profile,
              List.of(comedy, match, hidden, followed, match),
              Set.of(Recommender.key(feed.show.url)),
              Set.of(Recommender.key(hidden.url))));
      assertTrue(Recommender.reason(profile, match).contains("listening"));
    }
  }

  @Test
  public void coldLibraryDoesNotClaimPersonalRecommendations() {
    Application c = ApplicationProvider.getApplicationContext();
    c.deleteDatabase("tempo.db");
    try (PodStore store = new PodStore(c)) {
      Recommender.Profile profile = Recommender.profile(store);
      assertFalse(profile.fromListening);
      assertTrue(profile.weights.isEmpty());
      Show show = new Show();
      show.url = "https://example.com/rss";
      show.title = "Technology";
      assertTrue(Recommender.rank(profile, List.of(show), Set.of(), Set.of()).isEmpty());
    }
  }
}
