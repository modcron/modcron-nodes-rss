// SPDX-License-Identifier: Apache-2.0
package com.modcron.nodes.rss;

import static org.assertj.core.api.Assertions.assertThat;

import com.modcron.kit.testing.FakeService.Answer;
import com.modcron.node.Message;
import com.modcron.testing.NodeHarness;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPOutputStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** Feed Read, and what both nodes say when a feed cannot be read. */
class FeedReadTest {
  Site site;

  @BeforeEach
  void site() throws Exception {
    site = new Site();
  }

  @AfterEach
  void close() {
    site.close();
  }

  static final String D1 = "Mon, 01 Dec 2026 10:00:00 GMT";

  /** What Feed Read refuses a message with, in words. */
  String refused(Map<String, ?> config) {
    try (NodeHarness h = site.read(config).start()) {
      h.send("{\"n\":1}");
      return h.nextError().error().what();
    }
  }

  @Test
  void itWritesTheFeedAndItsItemsInTheOrderTheFeedListsThem() {
    site.feed.set(Site.rss(Site.item("Two", "https://example.org/2", "g2", "Tue, 02 Dec 2026 10:00:00 GMT"), Site.item("One", "https://example.org/1", "g1", D1)));
    try (NodeHarness h = site.read(Map.of()).start()) {
      h.send("{\"keep\":\"me\"}");
      Message out = h.next("out");
      JsonNode f = out.payload().path("feed");
      assertThat(f.path("title").asString()).isEqualTo("Test feed");
      assertThat(f.path("format").asString()).isEqualTo("rss_2.0");
      assertThat(f.path("itemsInFeed").asInt()).isEqualTo(2);
      assertThat(f.path("items").get(0).path("title").asString()).isEqualTo("Two");
      assertThat(f.path("items").get(1).path("id").asString()).isEqualTo("g1");
      assertThat(out.payload().path("keep").asString()).isEqualTo("me");
      assertThat(site.fake.seen("GET", "/feed.xml")).hasSize(1);
    }
  }

  @Test
  void theAddressMayComeFromTheMessageAndMostItemsCutsTheList() {
    site.feed.set(Site.rss(Site.item("C", null, "c", null), Site.item("B", null, "b", null), Site.item("A", null, "a", null)));
    try (NodeHarness h = NodeHarness.of(FeedRead.class).config(Map.of("url", "{{payload.where}}", "maxItems", 2, "resultPath", "payload.result")).start()) {
      h.send("{\"where\":\"" + site.url() + "\"}");
      JsonNode r = h.next("out").payload().path("result");
      assertThat(r.path("items")).hasSize(2);
      assertThat(r.path("items").get(0).path("title").asString()).isEqualTo("C");
      assertThat(r.path("itemsInFeed").asInt()).isEqualTo(3);
    }
  }

  @Test
  void simulatedItReadsTheFeedOnceAndSaysSo() {
    site.feed.set(Site.rss(Site.item("One", null, "g1", D1)));
    try (NodeHarness h = site.read(Map.of()).simulating(true).start()) {
      h.send("{}");
      assertThat(h.next("out").payload().path("feed").path("items")).hasSize(1);
      assertThat(site.fake.seen("GET", "/feed.xml")).hasSize(1);
    }
  }

  @Test
  void aMissingFeedIsRefusedInWordsWithItsStatus() {
    site.fake.on("GET", "/gone.xml", s -> Answer.status(404, "No such feed here"));
    String what = refused(Map.of("url", site.fake.base() + "/gone.xml"));
    assertThat(what).contains("404").contains("No such feed here");
  }

  @Test
  void aKeyInTheAddressNeverAppearsInAnyErrorOrLogLine() {
    site.fake.on("GET", "/private.xml", s -> Answer.status(403, "Forbidden: key s3cr3tK3y refused"));
    List<String> words = new ArrayList<>();
    String url = site.fake.base() + "/private.xml?user=ada&token=s3cr3tK3y";
    try (NodeHarness h = site.read(Map.of("url", url)).start()) {
      h.send("{}");
      words.add(h.nextError().error().what());
      words.addAll(h.log());
    }
    assertThat(words.getFirst()).contains("403");
    assertThat(String.join("\n", words)).doesNotContain("s3cr3tK3y");
    // and the key reached the server, so it was a real try
    assertThat(site.fake.seen("GET", "/private.xml").getFirst().q("token")).isEqualTo("s3cr3tK3y");
  }

  /** A feed that answers 401 unless it is signed in to, and says what it was sent. */
  void signedInSite() {
    site.fake.on("GET", "/members.xml", s -> {
      boolean basic = ("Basic " + java.util.Base64.getEncoder().encodeToString("ada:pw-s3cret".getBytes(StandardCharsets.UTF_8))).equals(s.header("Authorization"));
      boolean bearer = "Bearer tok-s3cret".equals(s.header("Authorization"));
      boolean key = "key-s3cret".equals(s.q("key"));
      if (!basic && !bearer && !key) {
        return Answer.status(401, "Sign in please");
      }
      return Answer.status(200, Site.rss(Site.item("Members only", null, "m1", D1))).header("Content-Type", "application/rss+xml");
    });
  }

  @Test
  void aFeedSignInServiceSignsInByPasswordTokenOrKeyAndTheSecretsAreNeverInWords() {
    signedInSite();
    String url = site.fake.base() + "/members.xml";
    List<FeedSignIn> ways = List.of(
        new FeedSignIn("ada", "pw-s3cret", null, null, null),
        new FeedSignIn(null, null, "tok-s3cret", null, null),
        new FeedSignIn(null, null, null, "key", "key-s3cret"));
    for (FeedSignIn way : ways) {
      try (NodeHarness h = site.read(Map.of("url", url, "signIn", "login")).service("login", way).start()) {
        h.send("{}");
        assertThat(h.next("out").payload().path("feed").path("items").get(0).path("title").asString()).isEqualTo("Members only");
        assertThat(String.join("\n", h.log())).doesNotContain("s3cret");
      }
    }
    // without it: refused in words, with no secret in them
    try (NodeHarness h = site.read(Map.of("url", url)).start()) {
      h.send("{}");
      assertThat(h.nextError().error().what()).contains("401").doesNotContain("s3cret");
    }
    // the key is in no address the node shows
    assertThat(site.fake.seen("GET", "/members.xml").stream().filter(x -> x.q("key") != null)).hasSize(1);
  }

  @Test
  void aFeedSignInIsSentOnlyToTheHostOfTheFeedAddressNotWhereARedirectLeads() throws Exception {
    // a second host (another port) that answers whatever it is sent, and notes the Authorization header
    java.util.List<String> got = new java.util.concurrent.CopyOnWriteArrayList<>();
    var other = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
    other.createContext("/feed.xml", ex -> {
      got.add(ex.getRequestHeaders().getFirst("Authorization") + "|" + ex.getRequestURI().getRawQuery());
      byte[] b = Site.rss(Site.item("Elsewhere", null, "e1", D1)).getBytes(StandardCharsets.UTF_8);
      ex.getResponseHeaders().add("Content-Type", "application/rss+xml");
      ex.sendResponseHeaders(200, b.length);
      try (var out = ex.getResponseBody()) {
        out.write(b);
      }
    });
    other.start();
    try {
      site.fake.on("GET", "/moved.xml", s -> Answer.status(302, "").header("Location", "http://127.0.0.1:" + other.getAddress().getPort() + "/feed.xml"));
      var way = new FeedSignIn(null, null, "tok-s3cret", "key", "key-s3cret");
      try (NodeHarness h = site.read(Map.of("url", site.fake.base() + "/moved.xml", "signIn", "login")).service("login", way).start()) {
        h.send("{}");
        assertThat(h.next("out").payload().path("feed").path("items").get(0).path("title").asString()).isEqualTo("Elsewhere");
      }
      assertThat(got).containsExactly("null|null"); // no Authorization, no key
      var first = site.fake.seen("GET", "/moved.xml").getFirst();
      assertThat(first.header("Authorization")).isEqualTo("Bearer tok-s3cret");
      assertThat(first.q("key")).isEqualTo("key-s3cret");
    } finally {
      other.stop(0);
    }
  }

  @Test
  void aFeedSignInThatAsksForTwoWaysOrHalfOfOneIsRefusedInWords() {
    for (FeedSignIn bad : List.of(
        new FeedSignIn("ada", null, null, null, null),
        new FeedSignIn(null, null, null, "key", null),
        new FeedSignIn("ada", "pw", "tok", null, null))) {
      try (NodeHarness h = site.read(Map.of("signIn", "login")).service("login", bad).start()) {
        h.send("{}");
        assertThat(h.nextError().error().what()).startsWith("The Feed sign-in service has");
      }
    }
  }

  @Test
  void aWebPageIsNotAFeedAndSaysSo() {
    site.feed.set("<!DOCTYPE html><html><head><title>Home</title></head><body>Welcome</body></html>");
    assertThat(refused(Map.of())).contains("web page, not a feed");
  }

  @Test
  void textThatIsNotXmlIsNotAFeedAndSaysSo() {
    site.feed.set("{\"items\": []}");
    assertThat(refused(Map.of())).contains("did not give an RSS, Atom or RSS 1.0 feed");
  }

  @Test
  void anEmptyAnswerIsRefused() {
    site.feed.set("");
    assertThat(refused(Map.of())).contains("empty answer");
  }

  @Test
  void wellFormedXmlThatIsNotAFeedIsRefused() {
    site.feed.set("<?xml version=\"1.0\"?><catalog><book>One</book></catalog>");
    assertThat(refused(Map.of())).contains("did not give an RSS, Atom or RSS 1.0 feed");
  }

  @Test
  void aFeedWithMoreNamespacesThanTheLimitIsRefusedInTheNodesWords() {
    StringBuilder declarations = new StringBuilder();
    for (int i = 0; i < 101; i++) declarations.append(" xmlns:n").append(i).append("=\"urn:example:").append(i).append('"');
    site.feed.set(Site.rss(Site.item("One", "https://example.org/1", "g1", D1)).replaceFirst("<rss", "<rss" + declarations));
    assertThat(refused(Map.of()))
        .isEqualTo("This feed declares more than 100 XML namespaces; the node reads at most 100.");
  }

  @Test
  void aFeedWithADoctypeIsRefusedInWordsAndReadsNothingFromTheFileItNames() {
    // well formed, and it names a file on this machine: nothing may be read from it
    site.feed.set("<?xml version=\"1.0\"?><!DOCTYPE rss [<!ENTITY secret SYSTEM \"file:///etc/hostname\">]>"
        + "<rss version=\"2.0\"><channel><title>&secret;</title><link>https://example.org/</link><description>d</description>"
        + "<item><title>&secret;</title><guid>g1</guid></item></channel></rss>");
    String hostname;
    try {
      hostname = java.nio.file.Files.readString(java.nio.file.Path.of("/etc/hostname")).strip();
    } catch (java.io.IOException e) {
      hostname = "no-such-hostname-file";
    }
    String what = refused(Map.of());
    assertThat(what).contains("DOCTYPE").doesNotContain(hostname);
  }

  @Test
  void aFeedLargerThanTheLimitIsRefusedInWordsNotHeld() {
    site.fake.on("GET", "/big.xml", s -> Answer.generated("<?xml version=\"1.0\"?><rss version=\"2.0\"><channel><title>", 2L * 1024 * 1024, "</title></channel></rss>").withLength());
    String what = refused(Map.of("url", site.fake.base() + "/big.xml", "maxMib", 1));
    assertThat(what).containsIgnoringCase("larger than").contains("1");
  }

  /** A stand-in serving exact bytes (the fake serves text), at /raw.xml, for as long as the test runs. */
  static com.sun.net.httpserver.HttpServer raw(byte[] body, String contentType, String encoding) throws Exception {
    var server = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext("/raw.xml", ex -> {
      ex.getResponseHeaders().add("Content-Type", contentType);
      if (encoding != null) {
        ex.getResponseHeaders().add("Content-Encoding", encoding);
      }
      ex.sendResponseHeaders(200, body.length);
      try (var out = ex.getResponseBody()) {
        out.write(body);
      }
    });
    server.start();
    return server;
  }

  static String rawUrl(com.sun.net.httpserver.HttpServer s) {
    return "http://127.0.0.1:" + s.getAddress().getPort() + "/raw.xml";
  }

  @Test
  void aFeedSentZippedThoughNotAskedForIsUnzipped() throws Exception {
    ByteArrayOutputStream zipped = new ByteArrayOutputStream();
    try (GZIPOutputStream z = new GZIPOutputStream(zipped)) {
      z.write(Site.rss(Site.item("Zipped", null, "g1", D1)).getBytes(StandardCharsets.UTF_8));
    }
    var server = raw(zipped.toByteArray(), "application/xml", "gzip");
    try (NodeHarness h = site.read(Map.of("url", rawUrl(server))).start()) {
      h.send("{}");
      assertThat(h.next("out").payload().path("feed").path("items").get(0).path("title").asString()).isEqualTo("Zipped");
    } finally {
      server.stop(0);
    }
  }

  @Test
  void aZippedFeedThatUnzipsPastTheLimitIsRefusedInWords() throws Exception {
    ByteArrayOutputStream zipped = new ByteArrayOutputStream();
    try (GZIPOutputStream z = new GZIPOutputStream(zipped)) {
      z.write("<?xml version=\"1.0\"?><rss version=\"2.0\"><channel><title>".getBytes(StandardCharsets.UTF_8));
      byte[] blank = new byte[1024 * 1024];
      java.util.Arrays.fill(blank, (byte) 'x');
      for (int i = 0; i < 3; i++) {
        z.write(blank);
      }
      z.write("</title></channel></rss>".getBytes(StandardCharsets.UTF_8));
    }
    assertThat(zipped.size()).isLessThan(100_000); // small on the wire, large unzipped
    var server = raw(zipped.toByteArray(), "application/xml", "gzip");
    try {
      assertThat(refused(Map.of("url", rawUrl(server), "maxMib", 1))).contains("larger than 1 MB once unzipped");
    } finally {
      server.stop(0);
    }
  }

  @Test
  void aFeedInAnOtherEncodingIsReadByItsDeclaredEncoding() throws Exception {
    String xml = "<?xml version=\"1.0\" encoding=\"ISO-8859-1\"?><rss version=\"2.0\"><channel><title>Caf\u00e9</title><link>https://example.org/</link><description>d</description>"
        + "<item><title>Cr\u00e8me br\u00fbl\u00e9e</title><guid>g1</guid></item></channel></rss>";
    var server = raw(xml.getBytes(StandardCharsets.ISO_8859_1), "text/xml", null);
    try (NodeHarness h = site.read(Map.of("url", rawUrl(server))).start()) {
      h.send("{}");
      JsonNode f = h.next("out").payload().path("feed");
      assertThat(f.path("title").asString()).isEqualTo("Caf\u00e9");
      assertThat(f.path("items").get(0).path("title").asString()).isEqualTo("Cr\u00e8me br\u00fbl\u00e9e");
    } finally {
      server.stop(0);
    }
  }

  @Test
  void aFeedListingMoreThanFiveThousandItemsIsRefusedInWordsBeforeItIsParsed() {
    StringBuilder b = new StringBuilder("<?xml version=\"1.0\"?><rss version=\"2.0\"><channel><title>t</title><link>https://example.org/</link><description>d</description>");
    for (int i = 0; i < 5001; i++) {
      b.append("<item><guid>g").append(i).append("</guid></item>");
    }
    site.feed.set(b.append("</channel></rss>").toString());
    assertThat(refused(Map.of())).contains("5001 items").contains("not read");
  }

  @Test
  void itemsAreCountedWhateverPrefixOrSpacingTheTagHas() {
    byte[] xml = ("<rss><channel><item>a</item><item x='1'>b</item><x:item>c</x:item><atom:entry/><entry\n>d</entry>"
        + "<itemize>no</itemize><items>no</items><title>item</title></channel></rss>").getBytes(StandardCharsets.UTF_8);
    assertThat(FeedParser.countItems(xml)).isEqualTo(5);
  }

  @Test
  void checkingTheSettingsSaysWhatIsWrong() {
    var v = new FeedRead().validate(new FeedRead.Config("ftp://example.org/feed", null, 5000, 99, "foo.bar"), null);
    assertThat(v).extracting(p -> p.field()).contains("url", "maxItems", "maxMib", "resultPath");
    var in = new FeedIn().validate(new FeedIn.Config("https://user:pw@example.org/feed", null, 0, "from now", 0), null);
    assertThat(in).extracting(p -> p.field()).contains("url", "pollMinutes", "maxMib");
    assertThat(in.getFirst().message()).doesNotContain("pw@").contains("user name or password");
  }

  @Test
  void aLargestFeedMoreThanTheServerCanHoldIsWarnedAboutNotRefused() {
    var draft = new com.modcron.node.DraftView() {
      @Override
      public boolean outputWired(String output) {
        return false;
      }

      @Override
      public boolean reachableDownstream(String id) {
        return false;
      }

      @Override
      public boolean reachableUpstream(String id) {
        return false;
      }

      @Override
      public boolean secretExists(String name) {
        return false;
      }

      @Override
      public boolean variableExists(String name) {
        return false;
      }

      @Override
      public long workingMemory() {
        return 16L << 20;
      }
    };
    var big = FeedRead.tooLargeFor(10, draft);
    assertThat(big).isNotNull();
    assertThat(big.severity()).isEqualTo(com.modcron.node.Severity.WARNING);
    assertThat(big.message()).contains("16 MB").contains("refused in words");
    assertThat(FeedRead.tooLargeFor(1, draft)).isNull();
    assertThat(FeedRead.tooLargeFor(10, null)).isNull();
  }

  @Test
  void aSignInOnAPlainHttpAddressIsWarnedAboutNotRefused() {
    var warn = Support.plainHttpSignIn("login", "http://example.org/feed");
    assertThat(warn).isNotNull();
    assertThat(warn.severity()).isEqualTo(com.modcron.node.Severity.WARNING);
    assertThat(warn.message()).contains("unencrypted");
    assertThat(Support.plainHttpSignIn("login", "https://example.org/feed")).isNull();
    assertThat(Support.plainHttpSignIn(null, "http://example.org/feed")).isNull();
    var in = new FeedIn().validate(new FeedIn.Config("http://example.org/feed", "login", 15, "from now", 1), null);
    assertThat(in).extracting(x -> x.field()).containsExactly("signIn");
  }

  @com.modcron.node.NodeType(id = "feed-read-lease-test", name = "Feed Read", category = "rss")
  public static class LeaseRead extends FeedRead {
    @Override
    com.modcron.node.MemoryLease reserve(com.modcron.node.NodeHost<?> host, long bytes)
        throws com.modcron.node.NodeError {
      return new CountingLease(super.reserve(host, bytes));
    }
  }

  // guards working memory given back before the result was built from the parsed feed
  @Test
  void theFeedsMemoryIsLeftToTheHandlersEnd() {
    site.feed.set(Site.rss(Site.item("One", null, "g1", "Mon, 01 Dec 2026 10:00:00 GMT")));
    CountingLease.CLOSED.set(0);
    try (com.modcron.testing.NodeHarness h =
        com.modcron.testing.NodeHarness.of(LeaseRead.class)
            .config(java.util.Map.of("url", site.url()))
            .start()) {
      h.send("{}");
      h.next("out");
      assertThat(CountingLease.CLOSED.get()).isZero();
    }
  }
}
