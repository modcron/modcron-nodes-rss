// SPDX-License-Identifier: Apache-2.0
package com.modcron.nodes.rss;

import com.modcron.kit.Sleeper;
import com.modcron.kit.testing.FakeService;
import com.modcron.kit.testing.FakeService.Answer;
import com.modcron.node.NodeType;
import com.modcron.testing.NodeHarness;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

/**
 * A stand-in for a website that serves a feed, on the kit's {@link FakeService}: the feed is
 * whatever text the test puts in {@link #feed}, at {@code /feed.xml}. The feeds are well formed,
 * with the oddities real feeds have. No real site is ever called.
 */
final class Site implements AutoCloseable {
  final FakeService fake;
  final AtomicReference<String> feed = new AtomicReference<>("");
  final AtomicReference<String> etag = new AtomicReference<>();
  final AtomicReference<String> lastModified = new AtomicReference<>();

  Site() throws IOException {
    fake = FakeService.start();
    fake.on("GET", "/feed.xml", this::serve);
  }

  private Answer serve(FakeService.Seen s) {
    String e = etag.get();
    String m = lastModified.get();
    if (e != null && e.equals(s.header("If-None-Match"))) {
      return Answer.status(304, "").header("ETag", e);
    }
    if (m != null && m.equals(s.header("If-Modified-Since"))) {
      return Answer.status(304, "");
    }
    Answer a = Answer.status(200, feed.get()).header("Content-Type", "application/rss+xml; charset=utf-8");
    if (e != null) {
      a = a.header("ETag", e);
    }
    if (m != null) {
      a = a.header("Last-Modified", m);
    }
    return a;
  }

  String url() {
    return fake.base() + "/feed.xml";
  }

  @Override
  public void close() {
    fake.close();
  }

  // ---------------------------------------------------------------- feeds

  /** An RSS 2.0 item. */
  static String item(String title, String link, String guid, String pubDate) {
    return "<item><title>" + title + "</title>"
        + (link == null ? "" : "<link>" + link + "</link>")
        + (guid == null ? "" : "<guid isPermaLink=\"false\">" + guid + "</guid>")
        + (pubDate == null ? "" : "<pubDate>" + pubDate + "</pubDate>")
        + "<description>About " + title + "</description></item>";
  }

  /** An RSS 2.0 feed of these items, as listed (newest first, as most feeds do). */
  static String rss(String... items) {
    return "<?xml version=\"1.0\" encoding=\"UTF-8\"?><rss version=\"2.0\"><channel><title>Test feed</title>"
        + "<link>https://example.org/</link><description>A feed</description>"
        + String.join("", items) + "</channel></rss>";
  }

  /** An Atom entry. */
  static String entry(String title, String id, String updated) {
    return "<entry><title>" + title + "</title>"
        + (id == null ? "" : "<id>" + id + "</id>")
        + "<link href=\"https://example.org/" + title.replace(' ', '-') + "\"/>"
        + (updated == null ? "" : "<updated>" + updated + "</updated>")
        + "<summary>About " + title + "</summary></entry>";
  }

  static String atom(String... entries) {
    return "<?xml version=\"1.0\" encoding=\"utf-8\"?><feed xmlns=\"http://www.w3.org/2005/Atom\">"
        + "<title>Atom feed</title><id>urn:feed</id><updated>2026-12-01T00:00:00Z</updated>"
        + "<link href=\"https://example.org/\"/>" + String.join("", entries) + "</feed>";
  }

  /** An RSS 1.0 (RDF) feed with these items: {title, link, date}. */
  static String rdf(String[]... items) {
    StringBuilder b = new StringBuilder("<?xml version=\"1.0\"?><rdf:RDF xmlns:rdf=\"http://www.w3.org/1999/02/22-rdf-syntax-ns#\""
        + " xmlns=\"http://purl.org/rss/1.0/\" xmlns:dc=\"http://purl.org/dc/elements/1.1/\">"
        + "<channel rdf:about=\"https://example.org/\"><title>RDF feed</title><link>https://example.org/</link>"
        + "<description>An RDF feed</description></channel>");
    for (String[] i : items) {
      b.append("<item rdf:about=\"").append(i[1]).append("\"><title>").append(i[0]).append("</title><link>")
          .append(i[1]).append("</link>");
      if (i[2] != null) {
        b.append("<dc:date>").append(i[2]).append("</dc:date>");
      }
      b.append("</item>");
    }
    return b.append("</rdf:RDF>").toString();
  }

  // ---------------------------------------------------------------- harnesses

  /** Feed In for tests: its calls do not wait in real time. */
  @NodeType(id = "feed-in-test", name = "Feed In", category = "rss")
  public static class TestIn extends FeedIn {
    @Override
    public Sleeper waits() {
      return d -> {};
    }
  }

  /** A harness for Feed In (the test subclass) looking at this site's feed. */
  NodeHarness.Builder in(Map<String, ?> config) {
    Map<String, Object> c = new HashMap<>(config);
    c.putIfAbsent("url", url());
    return NodeHarness.of(TestIn.class).config(c);
  }

  /** A harness for Feed Read of this site's feed. */
  NodeHarness.Builder read(Map<String, ?> config) {
    Map<String, Object> c = new HashMap<>(config);
    c.putIfAbsent("url", url());
    return NodeHarness.of(FeedRead.class).config(c);
  }
}
