// SPDX-License-Identifier: Apache-2.0
package com.modcron.nodes.rss;

import com.modcron.node.Message;
import com.modcron.node.NodeError;
import com.modcron.node.Path;
import com.modcron.node.Problem;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

/** Small helpers the feed nodes share. */
final class Support {
  private Support() {}

  static final JsonNodeFactory F = JsonNodeFactory.instance;

  static boolean blank(String s) {
    return s == null || s.isBlank();
  }

  /** The first 16 hex digits of the SHA-256 of a text: a short, fixed-size name for a long one. */
  static String hash(String text) {
    try {
      byte[] d = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
      return HexFormat.of().formatHex(d, 0, 8);
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  /** Renders {{path}} in a field and trims it; null and blank give "". */
  static String text(String template, Message in) throws NodeError {
    if (blank(template)) {
      return "";
    }
    try {
      return Path.render(template, in).strip();
    } catch (IllegalArgumentException e) {
      throw new NodeError("Bad path in a field: " + e.getMessage(), e);
    }
  }

  /** Writes a result at the result path ({@code payload.feed} when none is set). */
  static Message write(Message in, String resultPath, JsonNode result) throws NodeError {
    try {
      return Path.parse(blank(resultPath) ? Help.RESULT_PATH : resultPath.strip()).write(in, result);
    } catch (IllegalArgumentException e) {
      throw new NodeError("Cannot write the result: " + e.getMessage(), e);
    }
  }

  /** Checks a result path field: a valid path under payload. */
  static void checkResultPath(String resultPath, List<Problem> problems) {
    if (blank(resultPath)) {
      return;
    }
    if (!Path.isValid(resultPath.strip())) {
      problems.add(Problem.error("resultPath", "Not a valid path."));
    } else if (!Path.parse(resultPath.strip()).root().equals("payload")) {
      problems.add(Problem.error("resultPath", "The result can only be written under payload."));
    }
  }

  /** A warning when a sign-in is used with a plain http address: it would travel unencrypted. Null otherwise. */
  static Problem plainHttpSignIn(String signIn, String url) {
    if (blank(signIn) || blank(url) || !url.strip().toLowerCase(java.util.Locale.ROOT).startsWith("http://")) {
      return null;
    }
    return Problem.warning(
        "signIn", "This feed address starts with http://, so the sign-in would travel unencrypted. Use https:// if the site has it.");
  }

  /** A text cut to at most {@code chars} characters, for quoting a value in an error. */
  static String cut(String text, int chars) {
    if (text.length() <= chars) {
      return text;
    }
    int end = chars;
    if (Character.isHighSurrogate(text.charAt(end - 1))) {
      end--;
    }
    return text.substring(0, end) + "…";
  }

  /** "1 item", "2 items". */
  static String count(long n, String one) {
    return n + " " + one + (n == 1 ? "" : "s");
  }

  /** Bytes as MiB in words, such as "2 MiB" or "2.5 MiB". */
  static String mib(long bytes) {
    double m = bytes / (1024.0 * 1024.0);
    return (m == Math.rint(m) ? String.valueOf((long) m) : String.format("%.1f", m)) + " MiB";
  }
}
