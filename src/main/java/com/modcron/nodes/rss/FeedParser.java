// SPDX-License-Identifier: Apache-2.0
package com.modcron.nodes.rss;

import com.modcron.node.NodeError;
import com.rometools.rome.feed.synd.SyndCategory;
import com.rometools.rome.feed.synd.SyndContent;
import com.rometools.rome.feed.synd.SyndEnclosure;
import com.rometools.rome.feed.synd.SyndEntry;
import com.rometools.rome.feed.synd.SyndFeed;
import com.rometools.rome.feed.synd.SyndLink;
import com.rometools.rome.feed.synd.SyndPerson;
import com.rometools.rome.io.SyndFeedInput;
import com.rometools.rome.io.XmlReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.Set;
import org.jdom2.Element;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Reads an RSS 2.0, Atom or RSS 1.0 feed with Rome (Apache-2.0) into plain entries. External
 * entities are never read: a feed with a DOCTYPE declaration is refused, as Rome is told to. The
 * size is bounded before it gets here (the fetch's cap), and the entries kept are bounded too.
 */
final class FeedParser {
  private FeedParser() {}

  /** The most entries kept of one feed: the newest, when it has more. */
  static final int MAX_ENTRIES = 1000;

  /** The most items a feed may list: Rome holds a feed's every item while it reads it, about 2 KiB each. */
  static final int MAX_LISTED = 5000;

  /**
   * What reading this feed holds at once in the server's working memory, measured on a small heap:
   * about 4 times its size, and about 2 KiB for each item it lists, which Rome holds whole whatever
   * is kept (the entries kept are bounded too).
   *
   * @throws NodeError in words if the feed lists more than {@value #MAX_LISTED} items
   */
  static long memoryFor(byte[] body) throws NodeError {
    long items = countItems(body);
    if (items > MAX_LISTED) {
      throw new MustChange(
          "The feed lists " + Support.count(items, "item") + ": a feed of more than " + MAX_LISTED
              + " items is not read, as reading it would hold too much of the server's memory");
    }
    return 4L * body.length + 2048L * items + (1L << 20);
  }

  /** The items a feed lists, counted without parsing it: the starts of every item (RSS) and entry (Atom) element. */
  static long countItems(byte[] b) {
    long n = 0;
    for (int i = 0; i < b.length - 5; i++) {
      if (b[i] != '<') {
        continue;
      }
      int j = i + 1;
      int colon = j; // skip a namespace prefix, such as atom:entry
      while (colon < b.length && colon - j < 32 && isNameByte(b[colon])) {
        colon++;
      }
      if (colon < b.length && b[colon] == ':' && colon > j) {
        j = colon + 1;
      }
      if (starts(b, j, "item") && ends(b, j + 4) || starts(b, j, "entry") && ends(b, j + 5)) {
        n++;
      }
    }
    return n;
  }

  private static boolean isNameByte(byte c) {
    return c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c >= '0' && c <= '9' || c == '_' || c == '-';
  }

  private static boolean starts(byte[] b, int at, String word) {
    if (at + word.length() > b.length) {
      return false;
    }
    for (int k = 0; k < word.length(); k++) {
      if (b[at + k] != word.charAt(k)) {
        return false;
      }
    }
    return true;
  }

  private static boolean ends(byte[] b, int at) {
    return at < b.length && (b[at] == '>' || b[at] == '/' || b[at] == ' ' || b[at] == '\n' || b[at] == '\r' || b[at] == '\t');
  }

  /** The Content module's namespace, which RSS feeds put the full text of an item in ({@code content:encoded}). */
  private static final String CONTENT_NS = "http://purl.org/rss/1.0/modules/content/";

  /** One entry of a feed: the key that tells it from the others, its date, and its payload. */
  record Entry(String key, Instant date, ObjectNode payload) {}

  /** A feed read: what it says of itself and its entries in the order it lists them. */
  record Parsed(String format, String title, String link, String description, List<Entry> entries, int listed) {
    /** How the feed says of itself, as a payload. */
    ObjectNode about(String address) {
      ObjectNode f = Support.F.objectNode();
      f.put("title", title);
      f.put("link", link);
      f.put("description", description);
      f.put("format", format);
      f.put("url", address);
      return f;
    }

    /** The entries oldest first, ready to be sent in that order. */
    List<Entry> oldestFirst() {
      List<Entry> e = new ArrayList<>(entries);
      java.util.Collections.reverse(e); // most feeds list the newest first
      if (e.stream().allMatch(x -> x.date() != null)) {
        e.sort(Comparator.comparing(Entry::date)); // stable: ties keep the reversed order
      }
      return e;
    }
  }

  /**
   * @param body the feed as it came
   * @param contentType the answer's Content-Type, which may name the characters' encoding
   * @throws NodeError in words if it is not a feed that can be read
   */
  static Parsed parse(byte[] body, String contentType) throws NodeError {
    if (body.length == 0) {
      throw new NodeError("The address gave an empty answer, not a feed");
    }
    String head = new String(body, 0, Math.min(body.length, 512), StandardCharsets.ISO_8859_1).toLowerCase(Locale.ROOT);
    boolean xml = head.stripLeading().startsWith("<?xml") || head.contains("<rss") || head.contains("<feed") || head.contains("<rdf:rdf");
    if (!xml && (head.contains("<html") || head.contains("<!doctype html"))) {
      throw new NodeError("The address gave a web page, not a feed (it may name the page that links the feed)");
    }
    SyndFeed feed;
    try (Reader in = new XmlReader(new ByteArrayInputStream(body), contentType, true)) {
      SyndFeedInput input = new SyndFeedInput();
      input.setAllowDoctypes(false); // no DOCTYPE, so no entity, internal or external, is ever expanded
      feed = input.build(in);
    } catch (IOException e) {
      throw new NodeError("The feed could not be read: " + words(e), e);
    } catch (com.rometools.rome.io.FeedException e) {
      Matcher tooMany = TOO_MANY_NAMESPACES.matcher(String.valueOf(e.getMessage()));
      if (tooMany.find()) {
        String limit = tooMany.group(1);
        throw new MustChange("This feed declares more than " + limit + " XML namespaces; the node reads at most " + limit + ".", e);
      }
      throw new NodeError("The address did not give an RSS, Atom or RSS 1.0 feed: " + words(e), e);
    } catch (IllegalArgumentException e) {
      throw new NodeError("The address did not give an RSS, Atom or RSS 1.0 feed: " + words(e), e);
    } catch (RuntimeException e) {
      throw new NodeError("The feed could not be read: " + words(e), e);
    }
    return of(feed);
  }

  // ROME's own refusal tells the reader to edit its properties file, which a user of the node cannot do
  private static final Pattern TOO_MANY_NAMESPACES = Pattern.compile("declares more than (\\d+) distinct namespaces");

  private static String words(Throwable e) {
    String m = e.getMessage();
    if (m != null && m.toLowerCase(Locale.ROOT).contains("doctype")) {
      return "it has a DOCTYPE declaration, which is not read (external entities are off)";
    }
    return m == null || m.isBlank() ? e.getClass().getSimpleName() : Support.cut(m.strip().replaceAll("\\s+", " "), 300);
  }

  private static Parsed of(SyndFeed feed) {
    List<Entry> entries = new ArrayList<>();
    Set<String> keys = new LinkedHashSet<>();
    List<SyndEntry> listed = feed.getEntries();
    for (SyndEntry e : listed) {
      Entry entry = entry(e);
      if (entry != null && keys.add(entry.key())) { // the same key twice in one feed: the first wins
        entries.add(entry);
      }
    }
    if (entries.size() > MAX_ENTRIES) {
      // keep the newest: by date when every entry has one, else the first listed
      List<Entry> sorted = new ArrayList<>(entries);
      if (sorted.stream().allMatch(x -> x.date() != null)) {
        sorted.sort(Comparator.comparing(Entry::date).reversed());
        entries = new ArrayList<>(sorted.subList(0, MAX_ENTRIES));
      } else {
        entries = new ArrayList<>(entries.subList(0, MAX_ENTRIES));
      }
    }
    return new Parsed(
        feed.getFeedType(),
        text(feed.getTitle()),
        text(feed.getLink()),
        text(feed.getDescription()),
        entries,
        listed.size());
  }

  private static Entry entry(SyndEntry e) {
    String title = text(e.getTitle());
    String link = text(e.getLink());
    Instant published = instant(e.getPublishedDate());
    Instant updated = instant(e.getUpdatedDate());
    String summary = e.getDescription() == null ? null : text(e.getDescription().getValue());
    String summaryType = e.getDescription() == null ? null : text(e.getDescription().getType());
    String content = null;
    String contentType = null;
    for (SyndContent c : e.getContents()) {
      if (c.getValue() != null && !c.getValue().isBlank()) {
        content = c.getValue();
        contentType = text(c.getType());
        break;
      }
    }
    if (content == null) {
      for (Object o : e.getForeignMarkup()) {
        if (o instanceof Element el && el.getName().equals("encoded") && CONTENT_NS.equals(el.getNamespaceURI())) {
          String t = el.getText();
          if (!t.isBlank()) {
            content = t;
            contentType = "html";
            break;
          }
        }
      }
    }
    String uri = text(e.getUri());
    String key = uri != null ? uri : link;
    if (key == null) {
      // no guid, no id, no link: a name made from what the item says, so it is still told apart
      String said = (title == null ? "" : title) + "\n" + (published != null ? published : updated != null ? updated : "")
          + "\n" + (summary == null ? "" : summary) + "\n" + (content == null ? "" : content);
      if (said.isBlank()) {
        return null; // nothing to say, nothing to send
      }
      key = "hash:" + Support.hash(said);
    }
    ObjectNode p = Support.F.objectNode();
    p.put("id", key);
    p.put("title", title);
    p.put("link", link);
    ArrayNode links = p.putArray("links");
    for (SyndLink l : e.getLinks()) {
      if (l.getHref() != null) {
        ObjectNode o = links.addObject();
        o.put("href", l.getHref());
        o.put("rel", l.getRel());
        o.put("type", l.getType());
      }
    }
    p.put("summary", summary);
    p.put("summaryType", summaryType);
    p.put("content", content);
    p.put("contentType", contentType);
    p.put("published", published == null ? null : published.toString());
    p.put("updated", updated == null ? null : updated.toString());
    ArrayNode authors = p.putArray("authors");
    for (SyndPerson a : e.getAuthors()) {
      String n = text(a.getName());
      if (n != null) {
        authors.add(n);
      }
    }
    if (authors.isEmpty() && text(e.getAuthor()) != null) {
      authors.add(text(e.getAuthor()));
    }
    ArrayNode categories = p.putArray("categories");
    for (SyndCategory c : e.getCategories()) {
      if (text(c.getName()) != null) {
        categories.add(text(c.getName()));
      }
    }
    ArrayNode enclosures = p.putArray("enclosures");
    for (SyndEnclosure en : e.getEnclosures()) {
      if (en.getUrl() != null) {
        ObjectNode o = enclosures.addObject();
        o.put("url", en.getUrl());
        o.put("type", en.getType());
        if (en.getLength() > 0) {
          o.put("length", en.getLength());
        } else {
          o.putNull("length");
        }
      }
    }
    return new Entry(key, published != null ? published : updated, p);
  }

  private static Instant instant(Date d) {
    return d == null ? null : d.toInstant().truncatedTo(ChronoUnit.SECONDS);
  }

  /** A trimmed text, or null when there is none. */
  private static String text(String s) {
    if (s == null) {
      return null;
    }
    String t = s.strip();
    return t.isEmpty() ? null : t;
  }
}
