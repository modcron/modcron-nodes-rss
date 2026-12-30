// SPDX-License-Identifier: Apache-2.0
package com.modcron.nodes.rss;

import static org.assertj.core.api.Assertions.assertThat;

import com.modcron.kit.PollingTrigger;
import com.modcron.node.Context;
import com.modcron.node.Message;
import com.modcron.testing.NodeHarness;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.JsonNode;

class FeedInTest {
  Site site;

  static final String D1 = "Mon, 01 Dec 2026 10:00:00 GMT";
  static final String D2 = "Tue, 02 Dec 2026 10:00:00 GMT";
  static final String D3 = "Wed, 03 Dec 2026 10:00:00 GMT";

  @BeforeEach
  void site() throws Exception {
    site = new Site();
  }

  @AfterEach
  void close() {
    site.close();
  }

  static List<String> titles(NodeHarness h) {
    return h.received("out").stream().map(m -> m.payload().path("title").asString()).toList();
  }

  /** One more look: the clock moves a whole interval and the poll it sets off is waited for. */
  static void look(NodeHarness h) {
    Rounds.advance(h, Duration.ofMinutes(15));
  }

  Map<String, Object> everything() {
    return Map.of("firstLook", "everything");
  }

  @Test
  void firstLookFromNowSendsNothingAndLaterItemsAreSentOnce() {
    site.feed.set(Site.rss(Site.item("Two", "https://example.org/2", "g2", D2), Site.item("One", "https://example.org/1", "g1", D1)));
    try (NodeHarness h = Rounds.started(site.in(Map.of()))) {
      assertThat(titles(h)).isEmpty();
      assertThat(h.log()).anyMatch(l -> l.contains("none is sent, only what comes after"));
      look(h);
      assertThat(titles(h)).isEmpty();
      site.feed.set(Site.rss(Site.item("Three", "https://example.org/3", "g3", D3), Site.item("Two", "https://example.org/2", "g2", D2), Site.item("One", "https://example.org/1", "g1", D1)));
      look(h);
      look(h);
      assertThat(titles(h)).containsExactly("Three");
    }
  }

  @Test
  void firstLookEverythingSendsOldestFirstWhateverOrderTheFeedListsThem() {
    site.feed.set(Site.rss(Site.item("Three", "https://example.org/3", "g3", D3), Site.item("One", "https://example.org/1", "g1", D1), Site.item("Two", "https://example.org/2", "g2", D2)));
    try (NodeHarness h = Rounds.started(site.in(everything()))) {
      assertThat(titles(h)).containsExactly("One", "Two", "Three");
    }
  }

  @Test
  void anItemWithNoGuidIsToldByItsLink() {
    site.feed.set(Site.rss(Site.item("A", "https://example.org/a", null, D1)));
    try (NodeHarness h = Rounds.started(site.in(everything()))) {
      assertThat(titles(h)).containsExactly("A");
      assertThat(h.received("out").getFirst().payload().path("id").asString()).isEqualTo("https://example.org/a");
      site.feed.set(Site.rss(Site.item("B", "https://example.org/b", null, D2), Site.item("A", "https://example.org/a", null, D1)));
      look(h);
      assertThat(titles(h)).containsExactly("A", "B");
    }
  }

  @Test
  void anItemWithNeitherGuidNorLinkIsToldByItsTitleAndDate() {
    String same = Site.item("Same title", null, null, D1);
    String other = Site.item("Other title", null, null, D1);
    site.feed.set(Site.rss(same, other));
    try (NodeHarness h = Rounds.started(site.in(everything()))) {
      assertThat(titles(h)).containsExactlyInAnyOrder("Same title", "Other title");
      assertThat(h.received("out").getFirst().payload().path("id").asString()).startsWith("hash:");
      look(h);
      look(h);
      assertThat(titles(h)).hasSize(2); // each once, though the feed is read again
    }
  }

  @Test
  void anItemThatChangesLaterIsNotSentAgain() {
    site.feed.set(Site.rss(Site.item("Original title", "https://example.org/a", "g1", D1)));
    try (NodeHarness h = Rounds.started(site.in(everything()))) {
      assertThat(titles(h)).containsExactly("Original title");
      site.feed.set(Site.rss(Site.item("Corrected title", "https://example.org/a", "g1", D2)));
      look(h);
      look(h);
      assertThat(titles(h)).containsExactly("Original title");
    }
  }

  @Test
  void theSameGuidTwiceInOneFeedIsOneItem() {
    site.feed.set(Site.rss(Site.item("First", "https://example.org/a", "g1", D2), Site.item("Again", "https://example.org/a2", "g1", D1)));
    try (NodeHarness h = Rounds.started(site.in(everything()))) {
      assertThat(titles(h)).containsExactly("First");
    }
  }

  @Test
  void oddDateFormatsAreReadOrLeftNullAndNeverStopAnItem() {
    site.feed.set(Site.rss(
        Site.item("Zone name", null, "g1", "Mon, 01 Dec 2026 10:00:00 EST"),
        Site.item("No seconds", null, "g2", "Mon, 01 Dec 2026 10:00 GMT"),
        Site.item("Two digit year", null, "g3", "Mon, 01 Dec 26 10:00:00 +0100"),
        Site.item("Offset", null, "g4", "Mon, 01 Dec 2026 10:00:00 +0530"),
        Site.item("W3C", null, "g5", "2026-12-01T10:00:00Z"),
        Site.item("Not a date", null, "g6", "last Tuesday, probably"),
        Site.item("Empty date", null, "g7", "")));
    try (NodeHarness h = Rounds.started(site.in(everything()))) {
      assertThat(titles(h)).hasSize(7);
      Map<String, JsonNode> byTitle = new java.util.HashMap<>();
      h.received("out").forEach(m -> byTitle.put(m.payload().path("title").asString(), m.payload()));
      assertThat(byTitle.get("Zone name").path("published").asString()).isEqualTo("2026-12-01T15:00:00Z");
      assertThat(byTitle.get("Offset").path("published").asString()).isEqualTo("2026-12-01T04:30:00Z");
      assertThat(byTitle.get("W3C").path("published").asString()).isEqualTo("2026-12-01T10:00:00Z");
      assertThat(byTitle.get("Not a date").path("published").isNull()).isTrue();
      assertThat(byTitle.get("Empty date").path("published").isNull()).isTrue();
      // whatever Rome made of the others, it is a date or null, never an error
      for (String t : List.of("No seconds", "Two digit year")) {
        JsonNode p = byTitle.get(t).path("published");
        assertThat(p.isNull() || p.asString().endsWith("Z")).isTrue();
      }
    }
  }

  @Test
  void whenSomeItemsHaveNoDateTheFeedsOwnOrderIsKept() {
    site.feed.set(Site.rss(Site.item("Newest", null, "g3", null), Site.item("Middle", null, "g2", D2), Site.item("Oldest", null, "g1", null)));
    try (NodeHarness h = Rounds.started(site.in(everything()))) {
      assertThat(titles(h)).containsExactly("Oldest", "Middle", "Newest"); // reversed, as the feed lists newest first
    }
  }

  @Test
  void anAtomFeedIsReadAndToldByItsIds() {
    site.feed.set(Site.atom(
        Site.entry("Second post", "tag:example.org,2026:2", "2026-12-02T10:00:00Z"),
        Site.entry("First post", "tag:example.org,2026:1", "2026-12-01T10:00:00+01:00"),
        Site.entry("No date post", "tag:example.org,2026:0", null)));
    try (NodeHarness h = Rounds.started(site.in(everything()))) {
      List<Message> got = h.received("out");
      assertThat(got).hasSize(3);
      JsonNode first = got.stream().filter(m -> m.payload().path("title").asString().equals("First post")).findFirst().get().payload();
      assertThat(first.path("id").asString()).isEqualTo("tag:example.org,2026:1");
      assertThat(first.path("updated").asString()).isEqualTo("2026-12-01T09:00:00Z");
      assertThat(first.path("link").asString()).isEqualTo("https://example.org/First-post");
      assertThat(first.path("summary").asString()).isEqualTo("About First post");
      assertThat(first.path("feed").path("title").asString()).isEqualTo("Atom feed");
      assertThat(first.path("feed").path("format").asString()).isEqualTo("atom_1.0");
      look(h);
      assertThat(titles(h)).hasSize(3);
    }
  }

  @Test
  void anRss1FeedIsReadAndToldByItsAboutAddress() {
    site.feed.set(Site.rdf(
        new String[] {"Older", "https://example.org/older", "2026-12-01"},
        new String[] {"Newer", "https://example.org/newer", "2026-12-02T08:00:00Z"},
        new String[] {"Undated", "https://example.org/undated", null}));
    try (NodeHarness h = Rounds.started(site.in(everything()))) {
      assertThat(titles(h)).containsExactlyInAnyOrder("Older", "Newer", "Undated");
      JsonNode newer = h.received("out").stream().filter(m -> m.payload().path("title").asString().equals("Newer")).findFirst().get().payload();
      assertThat(newer.path("id").asString()).isEqualTo("https://example.org/newer");
      assertThat(newer.path("published").asString()).isEqualTo("2026-12-02T08:00:00Z");
      assertThat(newer.path("feed").path("format").asString()).isEqualTo("rss_1.0");
    }
  }

  @Test
  void theFullTextOfAnRssItemComesFromContentEncoded() {
    site.feed.set("<?xml version=\"1.0\"?><rss version=\"2.0\" xmlns:content=\"http://purl.org/rss/1.0/modules/content/\" xmlns:dc=\"http://purl.org/dc/elements/1.1/\">"
        + "<channel><title>T</title><link>https://example.org/</link><description>d</description>"
        + "<item><title>Full</title><guid>g1</guid><description>short</description>"
        + "<content:encoded><![CDATA[<p>The <b>whole</b> story</p>]]></content:encoded>"
        + "<dc:creator>Ada</dc:creator><category>a</category><category>b</category>"
        + "<enclosure url=\"https://example.org/a.mp3\" length=\"123\" type=\"audio/mpeg\"/></item></channel></rss>");
    try (NodeHarness h = Rounds.started(site.in(everything()))) {
      JsonNode p = h.received("out").getFirst().payload();
      assertThat(p.path("summary").asString()).isEqualTo("short");
      assertThat(p.path("content").asString()).isEqualTo("<p>The <b>whole</b> story</p>");
      assertThat(p.path("authors").get(0).asString()).isEqualTo("Ada");
      assertThat(p.path("categories")).hasSize(2);
      assertThat(p.path("enclosures").get(0).path("url").asString()).isEqualTo("https://example.org/a.mp3");
      assertThat(p.path("enclosures").get(0).path("length").asLong()).isEqualTo(123);
      assertThat(p.path("enclosures").get(0).path("type").asString()).isEqualTo("audio/mpeg");
    }
  }

  @Test
  void aRestartOrAnUpgradeLosesAndRepeatsNothing() {
    site.feed.set(Site.rss(Site.item("One", null, "g1", D1)));
    try (NodeHarness h = Rounds.started(site.in(everything()))) {
      assertThat(titles(h)).containsExactly("One");
      h.restart(); // as a server restart or an upgrade does: node context stays
      Rounds.quiet();
      site.feed.set(Site.rss(Site.item("Two", null, "g2", D2), Site.item("One", null, "g1", D1)));
      look(h);
      look(h);
      assertThat(titles(h)).containsExactly("One", "Two");
      JsonNode place = h.context(Context.Level.NODE).get(PollingTrigger.PLACE_KEY);
      assertThat(place.path("v").asInt()).isEqualTo(1);
      assertThat(place.path("seen")).hasSize(2);
    }
  }

  @Test
  void aNewAddressIsAFirstLookNotAFloodFromTheOldPlace() throws Exception {
    site.feed.set(Site.rss(Site.item("One", null, "g1", D1)));
    try (NodeHarness h = Rounds.started(site.in(Map.of()))) {
      assertThat(h.context(Context.Level.NODE).get(PollingTrigger.PLACE_KEY).path("seen")).hasSize(1);
    }
    // another address (same feed here) is not read from the place of the first one
    try (Site other = new Site()) {
      other.feed.set(Site.rss(Site.item("Elsewhere", null, "x1", D1)));
      NodeHarness.Builder b = other.in(Map.of());
      try (NodeHarness h = Rounds.started(b)) {
        assertThat(titles(h)).isEmpty();
        assertThat(h.log()).anyMatch(l -> l.contains("First look at"));
      }
    }
  }

  @Test
  void anUnchangedFeedIsAskedAboutNotFetched() {
    site.feed.set(Site.rss(Site.item("One", null, "g1", D1)));
    site.etag.set("\"v1\"");
    try (NodeHarness h = Rounds.started(site.in(everything()))) {
      assertThat(titles(h)).containsExactly("One");
      look(h);
      look(h);
      var seen = site.fake.seen("GET", "/feed.xml");
      assertThat(seen.getFirst().header("If-None-Match")).isNull();
      assertThat(seen.get(1).header("If-None-Match")).isEqualTo("\"v1\"");
      assertThat(titles(h)).containsExactly("One");
      // the feed changes and the validator with it
      site.feed.set(Site.rss(Site.item("Two", null, "g2", D2), Site.item("One", null, "g1", D1)));
      site.etag.set("\"v2\"");
      look(h);
      assertThat(titles(h)).containsExactly("One", "Two");
      look(h);
      assertThat(site.fake.seen("GET", "/feed.xml").getLast().header("If-None-Match")).isEqualTo("\"v2\"");
    }
  }

  @Test
  void lastModifiedIsUsedWhenThereIsNoEtag() {
    site.feed.set(Site.rss(Site.item("One", null, "g1", D1)));
    site.lastModified.set("Wed, 03 Dec 2026 10:00:00 GMT");
    try (NodeHarness h = Rounds.started(site.in(everything()))) {
      look(h);
      assertThat(site.fake.seen("GET", "/feed.xml").getLast().header("If-Modified-Since")).isEqualTo("Wed, 03 Dec 2026 10:00:00 GMT");
      assertThat(titles(h)).containsExactly("One");
    }
  }

  @Test
  void aMovedFeedIsFollowedFromTheOldAddress() {
    site.fake.on("GET", "/old.xml", s -> com.modcron.kit.testing.FakeService.Answer.status(301, "").header("Location", "/feed.xml"));
    site.feed.set(Site.rss(Site.item("One", null, "g1", D1)));
    try (NodeHarness h = Rounds.started(site.in(Map.of("url", site.fake.base() + "/old.xml", "firstLook", "everything")))) {
      assertThat(titles(h)).containsExactly("One");
      assertThat(h.log()).anyMatch(l -> l.contains("has moved for good"));
    }
  }

  // the next tests guard: a trigger that stopped after five failures, or called a setting that
  // cannot be used an outage

  /** Looks well past five failures and returns the alarm that stands. */
  private static String stillTrying(NodeHarness h) {
    for (int i = 0; i < 8; i++) {
      Rounds.advance(h, Duration.ofMinutes(20));
    }
    assertThat(h.report().crashes()).isZero();
    assertThat(h.alarm()).isNotNull();
    return h.alarm().text();
  }

  @Test
  void redirectsThatNeverEndAskForAnotherAddressAndNeverStopTheTrigger() {
    site.fake.on("GET", "/a.xml", s -> com.modcron.kit.testing.FakeService.Answer.status(302, "").header("Location", "/b.xml"));
    site.fake.on("GET", "/b.xml", s -> com.modcron.kit.testing.FakeService.Answer.status(302, "").header("Location", "/a.xml"));
    try (NodeHarness h = Rounds.started(site.in(Map.of("url", site.fake.base() + "/a.xml")))) {
      assertThat(stillTrying(h)).contains("needs a change by an operator").contains("moved more than 5 times");
      assertThat(site.fake.seen("GET", "/a.xml").size()).isLessThanOrEqualTo(36); // 9 looks
    }
  }

  @ParameterizedTest(name = "{0}")
  @CsvSource({"gone, 404", "not allowed, 403"})
  void aFeedThatIsRefusedIsTriedUntilItIsBack(String row, int status) {
    site.fake.on("GET", "/x.xml", s -> com.modcron.kit.testing.FakeService.Answer.status(status, "no"));
    try (NodeHarness h = Rounds.started(site.in(Map.of("url", site.fake.base() + "/x.xml", "firstLook", "everything")))) {
      assertThat(stillTrying(h)).contains("needs a change by an operator").contains(Integer.toString(status));
      site.fake.on("GET", "/x.xml", s -> com.modcron.kit.testing.FakeService.Answer.status(200, Site.rss(Site.item("Back", null, "g1", D1))));
      Rounds.advance(h, Duration.ofMinutes(20));
      assertThat(titles(h)).containsExactly("Back");
      assertThat(h.alarm()).isNull();
    }
  }

  @Test
  void aRedirectThatSaysNowhereAsksForAChange() {
    site.fake.on("GET", "/n.xml", s -> com.modcron.kit.testing.FakeService.Answer.status(302, ""));
    try (NodeHarness h = Rounds.started(site.in(Map.of("url", site.fake.base() + "/n.xml")))) {
      assertThat(stillTrying(h)).contains("needs a change by an operator").contains("no Location");
    }
  }

  @Test
  void aSignInServiceWithHalfASignInAsksForAChange() {
    site.feed.set(Site.rss(Site.item("One", null, "g1", D1)));
    try (NodeHarness h =
        Rounds.started(
            site.in(Map.of("signIn", "s"))
                .service("s", new FeedSignIn("ada", null, null, null, null)))) {
      assertThat(stillTrying(h)).contains("needs a change by an operator").contains("but not both");
    }
  }

  @Test
  void aFeedOfTooManyItemsAsksForAChange() {
    String[] items = new String[FeedParser.MAX_LISTED + 1];
    java.util.Arrays.setAll(items, i -> "<item><guid>g" + i + "</guid></item>");
    site.feed.set(Site.rss(items));
    try (NodeHarness h = Rounds.started(site.in(Map.of("maxMib", 2)))) {
      assertThat(stillTrying(h)).contains("needs a change by an operator").contains("The feed lists");
    }
  }

  // guards a feed the released nodes read: ROME 2.2.0 on its own refuses more than 100 namespaces
  @Test
  void aFeedWithManyNamespacesIsStillRead() {
    StringBuilder declarations = new StringBuilder();
    for (int i = 0; i < 150; i++) {
      declarations.append(" xmlns:n").append(i).append("=\"urn:example:").append(i).append('"');
    }
    site.feed.set(Site.rss(Site.item("One", null, "g1", D1)).replaceFirst("<rss", "<rss" + declarations));
    try (NodeHarness h = Rounds.started(site.in(everything()))) {
      assertThat(titles(h)).containsExactly("One");
      assertThat(h.alarm()).isNull();
    }
  }

  /** A feed that lets only this password in. */
  private void privateFeed(String password) {
    String basic = "Basic " + java.util.Base64.getEncoder().encodeToString(("ada:" + password).getBytes(java.nio.charset.StandardCharsets.UTF_8));
    site.fake.on("GET", "/p.xml", s -> basic.equals(s.header("Authorization"))
        ? com.modcron.kit.testing.FakeService.Answer.status(200, Site.rss(Site.item("One", null, "g1", D1))).header("Content-Type", "application/rss+xml")
        : com.modcron.kit.testing.FakeService.Answer.status(401, "no"));
  }

  private static FeedSignIn ada(String password) {
    return new FeedSignIn("ada", password, null, null, null);
  }

  // guards a stopped trigger that stays stopped after the password was put right, or sends the old one again
  @Test
  void aRefusedSignInStopsAndACorrectedOneIsTriedByItself() {
    privateFeed("right");
    Map<String, Object> config = new java.util.HashMap<>(everything());
    config.put("url", site.fake.base() + "/p.xml");
    config.put("signIn", "s");
    config.put("pollMinutes", 1);
    NodeHarness.Builder b = site.in(config).service("s", ada("wrong"));
    try (NodeHarness h = Rounds.started(b)) {
      for (int i = 0; i < 20; i++) {
        Rounds.advance(h, Duration.ofMinutes(20));
      }
      assertThat(site.fake.seen("GET", "/p.xml")).hasSize(5);
      assertThat(h.alarm().text()).contains("refused the sign-in 5 times");
      b.service("s", ada("right"));
      Rounds.advance(h, Duration.ofMinutes(1));
      Rounds.until(() -> h.received("out").size() == 1);
      Rounds.quiet();
      assertThat(site.fake.seen("GET", "/p.xml")).hasSize(6);
      assertThat(h.alarm()).isNull();
    }
  }

  // guards an alarm that asks to sign in again a service that the node does not have
  @Test
  void aRefusedFeedWithNoSignInChosenSaysToChooseOne() {
    site.fake.on("GET", "/p.xml", s -> com.modcron.kit.testing.FakeService.Answer.status(401, "no"));
    Map<String, Object> config = Map.of("url", site.fake.base() + "/p.xml", "pollMinutes", 1);
    try (NodeHarness h = Rounds.started(site.in(config))) {
      assertThat(h.awaitAlarm().text()).startsWith("The feed refused the sign-in. Choose a Feed sign-in");
      for (int i = 0; i < 20; i++) {
        Rounds.advance(h, Duration.ofMinutes(20));
      }
      assertThat(site.fake.seen("GET", "/p.xml")).hasSize(5);
      String alarm = h.alarm().text();
      assertThat(alarm).startsWith("The feed refused the sign-in 5 times. Choose a Feed sign-in");
      assertThat(alarm.indexOf("reset the node")).isBetween(0, 180);
    }
  }

  // guards a trigger that stops where 0.1.0 went on for ever
  @Test
  void atTheDefaultIntervalARefusedSignInIsStillTried() {
    privateFeed("right");
    try (NodeHarness h =
        Rounds.started(
            site.in(Map.of("url", site.fake.base() + "/p.xml", "signIn", "s")).service("s", ada("wrong")))) {
      for (int i = 0; i < 20; i++) {
        Rounds.advance(h, Duration.ofMinutes(20));
      }
      assertThat(site.fake.seen("GET", "/p.xml").size()).isGreaterThan(6);
      assertThat(h.alarm().text()).contains("still being refused");
    }
  }
}
