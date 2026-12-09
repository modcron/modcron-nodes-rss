// SPDX-License-Identifier: Apache-2.0
package com.modcron.nodes.rss;

import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * A feed's address cut the way the kit's client wants it: the base address (scheme, host, port), the
 * path and the query pairs. What follows the {@code ?} may be a private feed's key, so it is kept
 * out of everything written in words ({@link #shown()}) and given to the client as secrets.
 */
record FeedAddress(String base, String path, Map<String, String> query, String rawQuery) {

  /**
   * @throws IllegalArgumentException in words if the text is not an http or https address of a host
   */
  static FeedAddress parse(String text) {
    if (text == null || text.isBlank()) {
      throw new IllegalArgumentException("There is no feed address");
    }
    String t = text.strip();
    URI u;
    try {
      u = new URI(t);
    } catch (URISyntaxException e) {
      throw new IllegalArgumentException(
          "'" + Support.cut(t.replaceAll("\\?.*", "?…"), 60) + "' is not an address");
    }
    String scheme = u.getScheme() == null ? "" : u.getScheme().toLowerCase(Locale.ROOT);
    if (!scheme.equals("http") && !scheme.equals("https")) {
      throw new IllegalArgumentException(
          "A feed address starts with http:// or https://, not '" + Support.cut(scheme, 20) + "'");
    }
    if (u.getHost() == null || u.getHost().isBlank()) {
      throw new IllegalArgumentException("The feed address names no host");
    }
    if (u.getRawUserInfo() != null) {
      throw new IllegalArgumentException(
          "A feed address with a user name or password in it is not read (it would be kept in the"
              + " node's settings and logs); put a key in the query instead, or use a feed that"
              + " needs none");
    }
    String host = u.getHost().toLowerCase(Locale.ROOT);
    String base = scheme + "://" + host + (u.getPort() >= 0 ? ":" + u.getPort() : "");
    String path = u.getRawPath() == null || u.getRawPath().isEmpty() ? "/" : u.getRawPath();
    Map<String, String> query = new LinkedHashMap<>();
    String raw = u.getRawQuery();
    if (raw != null && !raw.isEmpty()) {
      for (String pair : raw.split("&")) {
        if (pair.isEmpty()) {
          continue;
        }
        int eq = pair.indexOf('=');
        String name = eq < 0 ? pair : pair.substring(0, eq);
        String value = eq < 0 ? "" : pair.substring(eq + 1);
        try {
          query.put(
              URLDecoder.decode(name, StandardCharsets.UTF_8),
              URLDecoder.decode(value, StandardCharsets.UTF_8));
        } catch (IllegalArgumentException bad) {
          throw new IllegalArgumentException("The feed address has a badly encoded query");
        }
      }
    }
    return new FeedAddress(base, path, query, raw);
  }

  /** The address in words: the query is hidden ("?…"), as it may hold a key. */
  String shown() {
    return base + path + (rawQuery == null || rawQuery.isEmpty() ? "" : "?…");
  }

  /** The host and port, for the client's name in errors and log lines. */
  String host() {
    return base.substring(base.indexOf("://") + 3);
  }

  boolean https() {
    return base.startsWith("https://");
  }

  /** A short name for this address, saved with a place so that another address is not read from it. */
  String id() {
    return Support.hash(base + path + "?" + (rawQuery == null ? "" : rawQuery));
  }

  /** What in the address is secret: each query name and value (and the whole query). */
  Set<String> secrets() {
    Set<String> s = new LinkedHashSet<>();
    if (rawQuery != null && !rawQuery.isEmpty()) {
      s.add(rawQuery);
      query.forEach(
          (k, v) -> {
            if (!v.isEmpty()) {
              s.add(v);
            }
          });
    }
    return s;
  }

  /** The address a redirect's Location names, from this one; null when it is not an address. */
  FeedAddress resolve(String location) {
    try {
      URI target = new URI(base + path + (rawQuery == null ? "" : "?" + rawQuery)).resolve(location.strip());
      return parse(target.toString());
    } catch (URISyntaxException | IllegalArgumentException e) {
      return null;
    }
  }
}
