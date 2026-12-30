// SPDX-License-Identifier: Apache-2.0
package com.modcron.nodes.rss;

import com.modcron.kit.Page;
import com.modcron.kit.PollingTrigger;
import com.modcron.node.DraftView;
import com.modcron.node.Field;
import com.modcron.node.FieldKind;
import com.modcron.node.MemoryLease;
import com.modcron.node.NodeType;
import com.modcron.node.Problem;
import com.modcron.node.TriggerHost;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Feed In: the new items of an RSS 2.0, Atom or RSS 1.0 feed, one Modcron message per item, each
 * once. It looks at the feed every so often (the kit's polling trigger); an item is new when its
 * key (guid, id or link) has not been seen. What has been seen is the saved place, kept together
 * with the feed's validators and saved only after the items were sent, so a restart or an upgrade
 * loses and repeats nothing.
 */
@NodeType(
    id = "feed-in",
    name = "Feed In",
    category = "web",
    icon = "rss",
    takesOutsideInput = true,
    description =
        "Sends one Modcron message for each new item of an RSS 2.0, Atom or RSS 1.0 feed, oldest"
            + " first, each once. An item is told from the others by its guid (Atom: id), else its"
            + " link, else its title and date; an item that changes later is not sent again. On its"
            + " first look it sends nothing and takes what the feed has now as seen (From now), or"
            + " sends everything the feed has (Everything). The place survives restarts and"
            + " upgrades. Each look asks the server whether the feed changed (ETag, Last-Modified)"
            + " so an unchanged feed costs next to nothing. Anyone who can write to the feed's site"
            + " can write the items: do not let a flow act on their text without checking it. A"
            + " trigger has no error output: a feed that cannot be reached, is gone (404), is refused (403),"
            + " is not a feed or is too large raises the node's alarm, and the trigger keeps trying and"
            + " goes on by itself once the cause is gone. A look is never more often than Check every;"
            + " after failures the trigger waits longer, at most 1 minute when the site cannot be"
            + " reached, 5 minutes when a change is needed and 15 minutes when the site answers that"
            + " it cannot serve now, or the check interval if that is longer. Only a refused sign-in"
            + " (401) can end the polling, and only with Check every at 1 or 2 minutes: the trigger"
            + " tries 5 times, spread over about 22 minutes with 1 minute between checks, about 38"
            + " minutes with 2, then ends its polling and its alarm stays."
            + " Correct the Feed sign-in service under Settings › Services and it goes on by itself,"
            + " with no reset; if the sign-in was right all along, reset the node. At 3 minutes or"
            + " more it does not end its polling at all: it tries at each check and the alarm says so."
            + " Triggered by hand, it looks at once."
            + " "
            + Help.ITEM
            + " The message's payload is the item with feed {title, link, description, format, url}."
            + " Formats: "
            + Help.FORMATS
            + Help.NOT_TRIED)
public class FeedIn extends PollingTrigger<FeedIn.Config> {

  /** The values of First look. */
  static final String FROM_NOW = "from now";

  static final String EVERYTHING = "everything";

  public record Config(
      @Field(label = "Feed address", kind = FieldKind.TEXT, required = true, help = Help.URL)
          String url,
      @Field(
              label = "Feed sign-in",
              kind = FieldKind.SERVICE,
              serviceType = "feed-sign-in",
              help = Help.SIGN_IN)
          String signIn,
      @Field(
              label = "Check every (minutes)",
              kind = FieldKind.NUMBER,
              defaultValue = "15",
              help =
                  "How often to look at the feed, in minutes: 1 to 1440. Be kind to the feed's"
                      + " site: most feeds change a few times a day.")
          Integer pollMinutes,
      @Field(
              label = "First look",
              kind = FieldKind.SELECT,
              options = {FROM_NOW, EVERYTHING},
              defaultValue = FROM_NOW,
              help =
                  "What to do with the items the feed already has when the node first looks (or"
                      + " looks at a new address). From now: send none of them, only what comes"
                      + " after. Everything: send all of them, oldest first (up to the newest 1000)."
                      + " It has no effect once the node has a saved place.")
          String firstLook,
      @Field(
              label = "Largest feed (MB)",
              kind = FieldKind.NUMBER,
              defaultValue = "1",
              help = Help.MAX_MIB)
          Integer maxMib) {}

  private volatile FeedFetch fetch;
  private volatile String toldMoved;

  @Override
  public List<Problem> validate(Config c, DraftView draft) {
    List<Problem> problems = new ArrayList<>();
    try {
      FeedAddress.parse(c.url());
    } catch (IllegalArgumentException e) {
      problems.add(Problem.error("url", e.getMessage()));
    }
    if (c.pollMinutes() != null && (c.pollMinutes() < 1 || c.pollMinutes() > 1440)) {
      problems.add(Problem.error("pollMinutes", "From 1 to 1440 minutes."));
    }
    if (c.maxMib() != null && (c.maxMib() < 1 || c.maxMib() > FeedRead.MAX_MIB)) {
      problems.add(Problem.error("maxMib", "From 1 to " + FeedRead.MAX_MIB + " MB."));
    }
    Problem plain = Support.plainHttpSignIn(c.signIn(), c.url());
    if (plain != null) {
      problems.add(plain);
    }
    Problem big = FeedRead.tooLargeFor(c.maxMib(), draft);
    if (big != null) {
      problems.add(big);
    }
    return problems;
  }

  @Override
  protected Duration interval(Config c) {
    int m = c.pollMinutes() == null ? 15 : Math.max(1, Math.min(1440, c.pollMinutes()));
    return Duration.ofMinutes(m);
  }

  @Override
  protected String serviceName(Config c) {
    return "The feed";
  }

  /** What a node with no Feed sign-in chosen signs in with: nothing, which the kit can still compare. */
  private record NoSignIn() {}

  /**
   * The sign-in as it is now, which is what the next poll signs in with. Never null: the kit says
   * {@link #refusedAdvice} only for a trigger that returns something here.
   */
  @Override
  protected Record signsInWith(TriggerHost<Config> host) throws Exception {
    FeedSignIn signIn = FeedSignIn.of(host, host.config().signIn());
    return signIn == null ? new NoSignIn() : signIn;
  }

  @Override
  protected String refusedAdvice(TriggerHost<Config> host, Throwable refusal) {
    return Support.blank(host.config().signIn()) ? "Choose a Feed sign-in in this node's settings." : null;
  }

  @Override
  protected void started(TriggerHost<Config> host) {
    fetch = new FeedFetch(base -> client(host, base), FeedRead.limit(host.config().maxMib()), host.log());
  }

  @Override
  protected void stopping(TriggerHost<Config> host) {
    FeedFetch f = fetch;
    if (f != null) {
      f.close();
    }
  }

  @Override
  protected String describe(JsonNode place) {
    return place == null ? "the first look" : "the " + place.path("seen").size() + " items seen so far";
  }

  @Override
  protected Trouble trouble(Throwable e) {
    return e instanceof MustChange ? Trouble.OPERATOR_MUST_CHANGE : super.trouble(e);
  }

  @Override
  protected Page poll(Poll<Config> poll) throws Exception {
    TriggerHost<Config> host = poll.host();
    Config c = poll.config();
    FeedAddress address;
    try {
      address = FeedAddress.parse(c.url());
    } catch (IllegalArgumentException e) {
      throw new MustChange(e.getMessage());
    }
    String id = address.id();
    JsonNode saved = poll.firstRun() ? null : poll.place();
    Seen seen = Seen.read(saved, id);
    if (seen == null && Seen.saved(saved) && !id.equals(toldMoved)) {
      toldMoved = id;
      host.log().info("The feed address changed: " + address.shown() + " is read as on a first look, not from what the old one had");
    }
    boolean first = seen == null;
    FeedSignIn signIn = FeedSignIn.of(host, c.signIn());
    try (FeedFetch.Result r = fetch.fetch(address, first ? null : seen.etag(), first ? null : seen.lastModified(), signIn)) {
      if (r.notModified()) {
        return Page.last(List.of(), null);
      }
      FeedParser.Parsed feed;
      try (MemoryLease lease = host.memory().reserve(FeedParser.memoryFor(r.body()), FeedRead.MEMORY_WAIT)) {
        feed = FeedParser.parse(r.body(), r.contentType());
      }
      if (feed.listed() > feed.entries().size() && feed.entries().size() >= FeedParser.MAX_ENTRIES) {
        host.log().info("The feed lists " + Support.count(feed.listed(), "item") + ": only the newest " + FeedParser.MAX_ENTRIES + " are read");
      }
      List<FeedParser.Entry> oldestFirst = feed.oldestFirst();
      List<String> keysNow = new ArrayList<>();
      for (FeedParser.Entry e : feed.entries()) {
        keysNow.add(Support.hash(e.key()));
      }
      Seen before = first ? new Seen(id, new java.util.LinkedHashSet<>(), null, null) : seen;
      boolean sendAll = first && EVERYTHING.equals(c.firstLook());
      List<Page.Item> items = new ArrayList<>();
      if (!first || sendAll) {
        ObjectNode about = feed.about(address.shown());
        for (FeedParser.Entry e : oldestFirst) {
          String name = Support.hash(e.key());
          if (before.keys().contains(name)) {
            continue;
          }
          ObjectNode payload = e.payload().deepCopy();
          payload.set("feed", about.deepCopy());
          items.add(Page.Item.of(name, payload));
        }
      }
      if (first) {
        host.log().info(
            "First look at " + address.shown() + " (" + feed.format() + "): it has "
                + Support.count(feed.entries().size(), "item") + "; "
                + (sendAll ? "sending them all" : "none is sent, only what comes after"));
      } else if (!items.isEmpty()) {
        host.log().info(Support.count(items.size(), "new item") + " in " + address.shown());
      }
      return Page.last(items, before.then(keysNow, r.etag(), r.lastModified()).toJson());
    }
  }
}
