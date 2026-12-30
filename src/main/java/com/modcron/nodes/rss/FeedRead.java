// SPDX-License-Identifier: Apache-2.0
package com.modcron.nodes.rss;

import com.modcron.kit.KitHttp;
import com.modcron.node.DraftView;
import com.modcron.node.Field;
import com.modcron.node.FieldKind;
import com.modcron.node.MemoryLease;
import com.modcron.node.Message;
import com.modcron.node.NodeError;
import com.modcron.node.NodeHost;
import com.modcron.node.NodeType;
import com.modcron.node.Outputs;
import com.modcron.node.Problem;
import com.modcron.node.ProcessNode;
import java.util.ArrayList;
import java.util.List;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Feed Read: fetches a feed once and parses it, for each Modcron message. The feed, with its items in
 * the order the feed lists them (newest first, as most feeds do), is written to the result path. It
 * remembers nothing between messages: for what is new since last time, use Feed In.
 */
@NodeType(
    id = "feed-read",
    name = "Feed Read",
    category = "web",
    icon = "rss",
    simulateSafe = true,
    description =
        "Fetches an RSS 2.0, Atom or RSS 1.0 feed once for each Modcron message and writes it to"
            + " the result path (payload.feed unless set) as {title, link, description, format, url,"
            + " items}, the items in the order the feed lists them, up to Most items. It remembers"
            + " nothing: for each new item once, use Feed In. The address may use {{payload...}}"
            + " paths; anything a stranger can write into it is a feed address the server will"
            + " fetch, so check it first. A feed that cannot be fetched or read goes to the error"
            + " output in words, such as 'example.org answered 404 Not Found'. Simulated, it"
            + " fetches the feed once (a read changes nothing) and never waits to try again."
            + " "
            + Help.ITEM
            + " Formats: "
            + Help.FORMATS
            + Help.NOT_TRIED)
public class FeedRead implements ProcessNode<FeedRead.Config> {

  /** The largest feed that can be asked for: the client's answer cap. */
  static final int MAX_MIB = 10;

  static final int MAX_ITEMS = FeedParser.MAX_ENTRIES;

  public record Config(
      @Field(
              label = "Feed address",
              kind = FieldKind.TEXT,
              required = true,
              templates = true,
              help = Help.URL + " May use {{payload.path}}.")
          String url,
      @Field(
              label = "Feed sign-in",
              kind = FieldKind.SERVICE,
              serviceType = "feed-sign-in",
              help = Help.SIGN_IN)
          String signIn,
      @Field(
              label = "Most items",
              kind = FieldKind.NUMBER,
              defaultValue = "100",
              help = "The most items written: 1 to " + MAX_ITEMS + ". The feed's first items, as it lists them.")
          Integer maxItems,
      @Field(
              label = "Largest feed (MB)",
              kind = FieldKind.NUMBER,
              defaultValue = "1",
              help = Help.MAX_MIB)
          Integer maxMib,
      @Field(
              label = "Result path",
              kind = FieldKind.PATH,
              defaultValue = Help.RESULT_PATH,
              help = "Where the feed is written. Must be under payload.")
          String resultPath) {}

  /** The largest feed, in bytes. */
  static long limit(Integer mib) {
    int m = mib == null ? 1 : Math.max(1, Math.min(MAX_MIB, mib));
    return (long) m * 1024 * 1024;
  }

  /** How long a feed waits for working memory to read it: other nodes may hold the share for a while. */
  static final java.time.Duration MEMORY_WAIT = java.time.Duration.ofSeconds(30);

  /**
   * A warning when the largest feed is more than the server's working memory can hold to read it (the
   * feed's own bytes, about 4 times that to parse it, and a little over); null when it can or is not known.
   */
  static Problem tooLargeFor(Integer maxMib, DraftView draft) {
    long share = draft == null ? 0 : draft.workingMemory();
    if (share <= 0) {
      return null;
    }
    long need = 5 * limit(maxMib) + (1L << 20);
    if (need <= share) {
      return null;
    }
    return Problem.warning(
        "maxMib",
        "A feed of " + Support.mib(limit(maxMib)) + " needs about " + Support.mib(need)
            + " of working memory to read, and this server has " + Support.mib(share)
            + ": a feed that large will be refused in words. Lower it, or give the server more memory.");
  }

  @Override
  public List<Problem> validate(Config c, DraftView draft) {
    List<Problem> problems = new ArrayList<>();
    if (Support.blank(c.url())) {
      problems.add(Problem.error("url", "There is no feed address"));
    } else if (c.url().contains("{{")) {
      try {
        for (String p : com.modcron.node.Path.templatePaths(c.url())) {
          if (!com.modcron.node.Path.isValid(p)) {
            problems.add(Problem.error("url", "Not a valid path: {{" + p + "}}"));
          }
        }
      } catch (IllegalArgumentException e) {
        problems.add(Problem.error("url", e.getMessage()));
      }
    } else {
      try {
        FeedAddress.parse(c.url());
      } catch (IllegalArgumentException e) {
        problems.add(Problem.error("url", e.getMessage()));
      }
    }
    if (c.maxItems() != null && (c.maxItems() < 1 || c.maxItems() > MAX_ITEMS)) {
      problems.add(Problem.error("maxItems", "From 1 to " + MAX_ITEMS + "."));
    }
    if (c.maxMib() != null && (c.maxMib() < 1 || c.maxMib() > MAX_MIB)) {
      problems.add(Problem.error("maxMib", "From 1 to " + MAX_MIB + " MB."));
    }
    Problem plain = Support.plainHttpSignIn(c.signIn(), c.url());
    if (plain != null) {
      problems.add(plain);
    }
    Problem big = tooLargeFor(c.maxMib(), draft);
    if (big != null) {
      problems.add(big);
    }
    Support.checkResultPath(c.resultPath(), problems);
    return problems;
  }

  MemoryLease reserve(NodeHost<?> host, long bytes) throws NodeError {
    return host.memory().reserve(bytes, MEMORY_WAIT);
  }

  @Override
  public Outputs onMessage(Message in, NodeHost<Config> host) throws Exception {
    Config c = host.config();
    String text = Support.text(c.url(), in);
    FeedAddress address;
    try {
      address = FeedAddress.parse(text);
    } catch (IllegalArgumentException e) {
      throw new NodeError(e.getMessage());
    }
    int most = c.maxItems() == null ? 100 : Math.max(1, Math.min(MAX_ITEMS, c.maxItems()));
    try (FeedFetch fetch =
            new FeedFetch(base -> KitHttp.of(host, base), limit(c.maxMib()), host.log());
        FeedFetch.Result r = fetch.fetch(address, null, null, FeedSignIn.of(host, c.signIn()))) {
      // not closed here: the result is built from the parsed feed, so the memory stays counted
      // until the handler returns, which gives it back
      reserve(host, FeedParser.memoryFor(r.body()));
      FeedParser.Parsed feed = FeedParser.parse(r.body(), r.contentType());
      ObjectNode out = feed.about(address.shown());
      ArrayNode items = out.putArray("items");
      for (FeedParser.Entry e : feed.entries()) {
        if (items.size() >= most) {
          break;
        }
        items.add(e.payload());
      }
      out.put("itemsInFeed", feed.listed());
      return Outputs.to("out", Support.write(in, c.resultPath(), out));
    }
  }
}
