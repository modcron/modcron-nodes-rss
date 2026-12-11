// SPDX-License-Identifier: Apache-2.0
package com.modcron.nodes.rss;

/** Texts the feed nodes share. */
final class Help {
  private Help() {}

  /** Where Feed Read writes the feed when no result path is set. */
  static final String RESULT_PATH = "payload.feed";

  static final String URL =
      "The feed's address, starting http:// or https://. A feed that moved is followed up to "
          + FeedFetch.MAX_REDIRECTS
          + " times (never from https to http). Put nothing secret in the address: for a feed that needs a"
          + " user name and password, a token or a key, use Feed sign-in.";

  static final String SIGN_IN =
      "Optional. A Feed sign-in service: a user name and password, a bearer token, or a key sent as a"
          + " query parameter, kept in the server's encrypted secrets file and never saved in the feed address. Use it for"
          + " anything secret in a feed's address. It is sent only to the host named in the address, never"
          + " to a host a redirect leads to.";

  static final String MAX_MIB =
      "The largest feed read, in MiB: 1 to 10. A larger feed is refused in words. Reading a feed"
          + " holds about 4 times its size, and 2 KiB for each item it lists, in the server's"
          + " working memory while it is read; a feed of more than 5000 items is refused.";

  static final String FORMATS =
      "RSS 2.0 (and the older RSS 0.9x), Atom 1.0 and RSS 1.0 (RDF). A feed with a DOCTYPE"
          + " declaration is refused: external entities are never read.";

  static final String ITEM =
      "Each item is {id, title, link, links, summary, summaryType, content, contentType,"
          + " published, updated, authors, categories, enclosures}. id is the item's guid (Atom:"
          + " id), else its link, else a short name made from its title and date. Dates are UTC,"
          + " such as 2026-12-09T08:30:00Z, or null when the feed has none or one that cannot be"
          + " read. summary and content are as the feed has them: often HTML.";

  static final String NOT_TRIED =
      " Not yet tried against real feeds: it has been tested against stand-in feeds only.";
}
