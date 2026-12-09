// SPDX-License-Identifier: Apache-2.0
package com.modcron.nodes.rss;

import com.modcron.kit.testing.FakeService;
import com.modcron.kit.testing.FakeService.Answer;
import com.modcron.kit.testing.SmallServer;
import com.modcron.node.Field;
import com.modcron.node.Message;
import com.modcron.node.NodeHost;
import com.modcron.node.NodeType;
import com.modcron.node.Outputs;
import com.modcron.node.ProcessNode;
import com.modcron.node.TriggerHost;
import com.modcron.node.TriggerNode;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.node.ObjectNode;

/**
 * The limit test's work, run by {@link LimitTest} in a JVM of its own at 128 MB, the smallest
 * server: in a real engine with working memory sized as a server sizes it ({@link SmallServer}),
 * three at once: two Feed Ins, each reading a feed of 1,000 items at the default largest size (1
 * MiB), looking again every minute as a server too busy to read one does, and a Feed Read asked to read a feed at the largest size that can be set (10 MiB). Each must
 * end in a result or a refusal in words, never an exit. Exits 0 when both Feed Ins sent all 1,000
 * items once, in order, and Feed Read gave a result or said in words why not; 1 otherwise.
 */
public final class TwoAtTheLimit {
  static final int ITEMS = 1_000;

  private TwoAtTheLimit() {}

  /** Sends one Modcron message at start. */
  @NodeType(id = "rss-limit-once", name = "Once", category = "triggers")
  public static class Once implements TriggerNode<Once.Config> {
    public record Config(@Field String note) {}

    @Override
    public void start(TriggerHost<Config> host) {
      Thread.ofVirtual().start(() -> host.emit("out", host.newMessage(host.json().objectNode())));
    }
  }

  /** Puts an error's words in the payload, for the sink, which keeps payloads only. */
  @NodeType(id = "rss-limit-words", name = "Words", category = "general")
  public static class Words implements ProcessNode<Words.Config> {
    public record Config(@Field String note) {}

    @Override
    public Outputs onMessage(Message in, NodeHost<Config> host) {
      String what = in.error() == null ? "(no error)" : in.error().what();
      return Outputs.to("out", in.withPayload(host.json().objectNode().put("refused", what)));
    }
  }

  /** A feed of 1,000 items of about this many bytes each (newest first, as feeds list them). */
  static Answer feed(String name, int itemBytes) {
    String filler = "x".repeat(itemBytes);
    StringBuilder b = new StringBuilder("<?xml version=\"1.0\"?><rss version=\"2.0\"><channel><title>" + name
        + "</title><link>https://example.org/</link><description>d</description>");
    for (int i = ITEMS; i >= 1; i--) {
      b.append("<item><title>").append(name).append(' ').append(i).append("</title><guid>").append(name).append('-')
          .append(i).append("</guid><description>").append(filler).append("</description></item>");
    }
    return Answer.status(200, b.append("</channel></rss>").toString()).header("Content-Type", "application/rss+xml");
  }

  public static void main(String[] args) throws Exception {
    System.out.println("Heap: " + (Runtime.getRuntime().maxMemory() >> 20) + " MB");
    boolean ok;
    try (FakeService fake = FakeService.start()) {
      Answer a = feed("a", 950); // ~1 MB: the default largest
      Answer b = feed("b", 950);
      Answer c = feed("c", 10_400); // ~10 MB: the largest that can be set
      System.out.println("Feeds of " + (a.body().length >> 10) + " KiB, " + (b.body().length >> 10) + " KiB and "
          + (c.body().length >> 10) + " KiB");
      fake.on("GET", "/a.xml", s -> a);
      fake.on("GET", "/b.xml", s -> b);
      fake.on("GET", "/c.xml", s -> c);
      try (SmallServer server = SmallServer.start(FeedIn.class, FeedRead.class, Once.class, Words.class)) {
        System.out.println("Working memory: " + (server.workBytes() >> 20) + " MiB");
        server.node("a", "feed-in", Map.of("url", fake.base() + "/a.xml", "firstLook", "everything", "pollMinutes", 1)).toSink("a", "out");
        server.node("b", "feed-in", Map.of("url", fake.base() + "/b.xml", "firstLook", "everything", "pollMinutes", 1)).toSink("b", "out");
        server.node("once", "rss-limit-once", Map.of());
        server.node("read", "feed-read", Map.of("url", fake.base() + "/c.xml", "maxMib", 10, "maxItems", 100));
        server.node("words", "rss-limit-words", Map.of());
        server.wire("once", "out", "read").toSink("read", "out");
        server.wire("read", "error", "words").toSink("words", "out");
        server.deploy(); // all start at once
        server.awaitArrived(2 * ITEMS + 1, Duration.ofSeconds(240));
        List<SmallServer.Arrived> arrived = server.arrived();
        long fromA = 0;
        long fromB = 0;
        long nextA = ITEMS; // each Feed In sends oldest first: its titles are numbered from 1 up
        boolean inOrder = true;
        long lastA = 0;
        long lastB = 0;
        String read = "nothing";
        boolean readOk = false;
        for (SmallServer.Arrived m : arrived) {
          ObjectNode p = m.payload() instanceof ObjectNode o ? o : null;
          if (p == null) {
            continue;
          }
          String id = p.path("id").asString("");
          if (id.startsWith("a-")) {
            long n = Long.parseLong(id.substring(2));
            inOrder &= n == ++lastA;
            fromA++;
          } else if (id.startsWith("b-")) {
            long n = Long.parseLong(id.substring(2));
            inOrder &= n == ++lastB;
            fromB++;
          } else if (p.has("refused")) {
            read = "refused in words: " + p.path("refused").asString();
            readOk = true; // a refusal in words is an outcome; an exit is not
          } else if (p.has("feed")) {
            read = "a result of " + p.path("feed").path("items").size() + " items";
            readOk = true;
          }
        }
        System.out.println("Feed In a sent " + fromA + " of " + ITEMS + ", Feed In b " + fromB + " of " + ITEMS
            + (inOrder ? ", in order" : ", NOT in order"));
        System.out.println("Feed Read of the 10 MiB feed gave " + read);
        ok = fromA == ITEMS && fromB == ITEMS && inOrder && readOk;
      }
    }
    System.exit(ok ? 0 : 1);
  }
}
