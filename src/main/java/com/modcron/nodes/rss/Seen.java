// SPDX-License-Identifier: Apache-2.0
package com.modcron.nodes.rss;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Feed In's saved place. A feed has no cursor, so the place is what has been seen: a short name
 * (a hash) for the key of each item sent or passed over, newest first, at most {@value #MAX}; the
 * address it belongs to (so a new address is read as a first run, not from another feed's place);
 * and the validators the server gave (ETag, Last-Modified) for a conditional request. It is saved
 * together, only after the items of its page were sent. Version 1.
 */
record Seen(String address, Set<String> keys, String etag, String lastModified) {

  /** Names kept: twice the most entries read, so an item that drops out of a feed is not sent again if it returns. */
  static final int MAX = 2 * FeedParser.MAX_ENTRIES + 500;

  /**
   * The place as saved, or null when it is not one this version wrote for this address (none, another
   * address, or a shape it does not know).
   */
  static Seen read(JsonNode place, String address) {
    if (place == null || !place.isObject() || place.path("v").asInt() != 1) {
      return null;
    }
    if (!address.equals(place.path("address").asString(""))) {
      return null;
    }
    Set<String> keys = new LinkedHashSet<>();
    for (JsonNode k : place.path("seen")) {
      keys.add(k.asString());
    }
    return new Seen(
        address, keys, place.path("etag").asString(null), place.path("lastModified").asString(null));
  }

  /** Whether a place was saved at all, whatever it says (for words about why it is not used). */
  static boolean saved(JsonNode place) {
    return place != null && !place.isNull() && !place.isMissingNode();
  }

  /** The place after a look: the keys of the feed now, then those seen before that it no longer lists, up to the most kept. */
  Seen then(List<String> keysNow, String etagNow, String lastModifiedNow) {
    Set<String> next = new LinkedHashSet<>(keysNow);
    for (String k : keys) {
      if (next.size() >= MAX) {
        break;
      }
      next.add(k);
    }
    List<String> kept = new ArrayList<>(next);
    return new Seen(address, new LinkedHashSet<>(kept.subList(0, Math.min(kept.size(), MAX))), etagNow, lastModifiedNow);
  }

  ObjectNode toJson() {
    ObjectNode o = Support.F.objectNode();
    o.put("v", 1);
    o.put("address", address);
    ArrayNode a = o.putArray("seen");
    keys.forEach(a::add);
    if (etag != null) {
      o.put("etag", etag);
    }
    if (lastModified != null) {
      o.put("lastModified", lastModified);
    }
    return o;
  }
}
