// SPDX-License-Identifier: Apache-2.0
package com.modcron.nodes.rss;

import com.modcron.kit.KitAnswer;
import com.modcron.kit.KitHttp;
import com.modcron.kit.KitRequest;
import com.modcron.node.Logger;
import com.modcron.node.NodeError;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.GZIPInputStream;

/**
 * Fetches a feed once through the kit's client, so the house rules hold: the answer is read up to a
 * cap under the node's working memory, a 429 is waited out, a lost connection or a 5xx is tried
 * again (a GET is safe to repeat), and the address's query is blanked in every error. The kit never
 * follows a redirect (it could leave the service's base address), so this follows them itself, at
 * most {@value #MAX_REDIRECTS}, each to a client of its own origin and never from https to http.
 */
final class FeedFetch implements AutoCloseable {

  /** The redirects followed for one fetch. */
  static final int MAX_REDIRECTS = 5;

  /** Makes the client builder for one origin (the node's, with its waits and working memory). */
  interface Clients {
    KitHttp.Builder builder(String base) throws NodeError;
  }

  /**
   * What a fetch found. {@code answer} is null when the server said nothing changed (304); close
   * the result when its body has been used.
   */
  record Result(
      KitAnswer answer, byte[] body, String contentType, String etag, String lastModified)
      implements AutoCloseable {
    boolean notModified() {
      return answer == null;
    }

    @Override
    public void close() {
      if (answer != null) {
        answer.close();
      }
    }
  }

  private static final String ACCEPT =
      "application/rss+xml, application/atom+xml, application/rdf+xml, application/xml;q=0.9,"
          + " text/xml;q=0.8, */*;q=0.5";

  private final Clients clients;
  private final long maxBytes;
  private final Logger log;
  private final Map<String, KitHttp> open = new HashMap<>();

  FeedFetch(Clients clients, long maxBytes, Logger log) {
    this.clients = clients;
    this.maxBytes = maxBytes;
    this.log = log;
  }

  /**
   * @param etag the validator the server gave last time, or null
   * @param lastModified the other one, or null
   * @throws NodeError in words: the kit's CallFailed for what the service did, or a refusal of a
   *     redirect that goes nowhere, loops or leaves https
   */
  Result fetch(FeedAddress address, String etag, String lastModified) throws NodeError {
    return fetch(address, etag, lastModified, null);
  }

  /**
   * As above, signing in with {@code signIn} (or null) to the host of {@code address} only: a redirect to another
   * host is followed without it.
   */
  Result fetch(FeedAddress address, String etag, String lastModified, FeedSignIn signIn) throws NodeError {
    FeedAddress at = address;
    for (int hop = 0; ; hop++) {
      KitRequest r = KitRequest.get(at.path()).header("Accept", ACCEPT);
      at.query().forEach(r::query);
      at.secrets().forEach(r::secret);
      if (signIn != null && at.base().equals(address.base())) {
        if (!Support.blank(signIn.user())) {
          r.basic(signIn.user(), signIn.password());
          r.secret(signIn.password());
        }
        if (!Support.blank(signIn.token())) {
          r.bearer(signIn.token());
          r.secret(signIn.token());
        }
        if (!Support.blank(signIn.queryName())) {
          r.query(signIn.queryName(), signIn.queryValue());
          r.secret(signIn.queryValue());
        }
      }
      if (!Support.blank(etag)) {
        r.header("If-None-Match", etag);
      }
      if (!Support.blank(lastModified)) {
        r.header("If-Modified-Since", lastModified);
      }
      KitAnswer a = client(at).send(r);
      int status = a.status();
      if (status == 304) {
        a.close();
        return new Result(null, null, null, etag, lastModified);
      }
      if (status >= 300 && status < 400) {
        String location = a.header("location");
        a.close();
        if (Support.blank(location)) {
          throw new MustChange(at.host() + " answered " + status + " (a redirect) with no Location");
        }
        if (hop >= MAX_REDIRECTS) {
          throw new MustChange(
              "The feed moved more than " + MAX_REDIRECTS + " times: its address leads in a circle or"
                  + " a long chain; use the address it ends at");
        }
        FeedAddress to = at.resolve(location);
        if (to == null) {
          throw new MustChange(
              at.host() + " redirected to something that is not an http or https address");
        }
        if (at.https() && !to.https()) {
          throw new MustChange(
              at.host() + " redirected from https to http (" + to.shown() + "): not followed");
        }
        if (status == 301 || status == 308) {
          log.info("The feed has moved for good to " + to.shown() + ": use that address");
        }
        at = to;
        continue;
      }
      byte[] body;
      try {
        body = unpacked(a);
      } catch (NodeError e) {
        a.close();
        throw e;
      }
      return new Result(
          a, body, a.contentType(), a.header("etag"), a.header("last-modified"));
    }
  }

  /** The body, unzipped if the server zipped it though it was not asked to, and still under the cap. */
  private byte[] unpacked(KitAnswer a) throws NodeError {
    byte[] b = a.bytes();
    if (b.length < 2 || (b[0] & 0xff) != 0x1f || (b[1] & 0xff) != 0x8b) {
      return b;
    }
    try (GZIPInputStream in = new GZIPInputStream(new ByteArrayInputStream(b))) {
      ByteArrayOutputStream out = new ByteArrayOutputStream(Math.min(b.length * 4, (int) maxBytes));
      byte[] buf = new byte[8192];
      long total = 0;
      for (int n; (n = in.read(buf)) > 0; ) {
        total += n;
        if (total > maxBytes) {
          throw new MustChange(
              "The feed is larger than " + Support.mib(maxBytes) + " once unzipped: it is not read");
        }
        out.write(buf, 0, n);
      }
      return out.toByteArray();
    } catch (IOException e) {
      throw new NodeError("The feed was sent zipped and could not be unzipped: " + e.getMessage());
    }
  }

  private KitHttp client(FeedAddress at) throws NodeError {
    KitHttp http = open.get(at.base());
    if (http == null) {
      KitHttp.Builder b =
          clients
              .builder(at.base())
              .service(at.host())
              .answerCap(maxBytes)
              .header("User-Agent", "Modcron-Feed/0.1 (+https://github.com/modcron)");
      http = b.build();
      open.put(at.base(), http);
    }
    return http;
  }

  @Override
  public void close() {
    open.values().forEach(KitHttp::close);
    open.clear();
  }
}
