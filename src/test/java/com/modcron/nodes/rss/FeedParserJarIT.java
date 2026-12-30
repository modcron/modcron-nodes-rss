// SPDX-License-Identifier: Apache-2.0
package com.modcron.nodes.rss;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.File;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Checks the finished jar (run by failsafe after packaging): with nothing but the jar and the
 * Node API's and Jackson's own classes (what a server provides), the relocated Rome reads RSS 2.0,
 * Atom and RSS 1.0, and none of Rome, JDOM or SLF4J is there under its own name.
 */
class FeedParserJarIT {

  /** Loads from the jar first and from the test's classpath only what a server provides. */
  static final class Isolated extends URLClassLoader {
    Isolated(URL jar) {
      super(new URL[] {jar}, ClassLoader.getPlatformClassLoader());
    }

    @Override
    protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
      if (name.startsWith("com.modcron.node.") && !name.startsWith("com.modcron.nodes.")
          || name.startsWith("tools.jackson.")
          || name.startsWith("com.fasterxml.jackson.annotation.")) {
        return FeedParserJarIT.class.getClassLoader().loadClass(name);
      }
      return super.loadClass(name, resolve);
    }
  }

  static File jar() {
    File[] jars = new File("target").listFiles((d, n) -> n.startsWith("modcron-nodes-rss-") && n.endsWith(".jar") && !n.startsWith("original-"));
    assertThat(jars).isNotNull().hasSize(1);
    return jars[0];
  }

  Object parse(ClassLoader loader, String xml) throws Exception {
    Class<?> parser = loader.loadClass("com.modcron.nodes.rss.FeedParser");
    Method m = parser.getDeclaredMethod("parse", byte[].class, String.class);
    m.setAccessible(true);
    try {
      return m.invoke(null, xml.getBytes(StandardCharsets.UTF_8), "application/xml");
    } catch (java.lang.reflect.InvocationTargetException e) {
      throw (Exception) e.getCause();
    }
  }

  @Test
  void theRelocatedParserReadsEveryFormat() throws Exception {
    try (Isolated loader = new Isolated(jar().toURI().toURL())) {
      for (String[] c : List.of(
          new String[] {Site.rss(Site.item("One", "https://example.org/1", "g1", "Mon, 01 Dec 2026 10:00:00 GMT")), "rss_2.0"},
          new String[] {Site.atom(Site.entry("One", "urn:1", "2026-12-01T10:00:00Z")), "atom_1.0"},
          new String[] {Site.rdf(new String[] {"One", "https://example.org/1", "2026-12-01"}), "rss_1.0"})) {
        Object parsed = parse(loader, c[0]);
        Method format = parsed.getClass().getDeclaredMethod("format");
        format.setAccessible(true);
        assertThat(format.invoke(parsed)).isEqualTo(c[1]);
        Method entries = parsed.getClass().getDeclaredMethod("entries");
        entries.setAccessible(true);
        assertThat((List<?>) entries.invoke(parsed)).hasSize(1);
      }
      // the refusal of a DOCTYPE holds in the jar too
      Exception refused = null;
      try {
        parse(loader, "<?xml version=\"1.0\"?><!DOCTYPE rss [<!ENTITY a \"b\">]><rss version=\"2.0\"><channel><title>&a;</title></channel></rss>");
      } catch (Exception e) {
        refused = e;
      }
      assertThat(refused).isNotNull().hasMessageContaining("DOCTYPE");
    }
  }

  /** ROME refuses a feed past a number of namespaces; a feed with many, up to that number, still reads. */
  @Test
  void aFeedWithAHundredNamespacesStillReads() throws Exception {
    StringBuilder declarations = new StringBuilder();
    for (int i = 0; i < 100; i++) declarations.append(" xmlns:n").append(i).append("=\"urn:example:").append(i).append('"');
    String feed = Site.rss(Site.item("One", "https://example.org/1", "g1", "Mon, 01 Dec 2026 10:00:00 GMT"))
        .replaceFirst("<rss", "<rss" + declarations);
    assertThat(feed).contains("xmlns:n99=");
    try (Isolated loader = new Isolated(jar().toURI().toURL())) {
      Object parsed = parse(loader, feed);
      Method entries = parsed.getClass().getDeclaredMethod("entries");
      entries.setAccessible(true);
      assertThat((List<?>) entries.invoke(parsed)).hasSize(1);
    }
  }

  /** The jar's own limit, not the test classpath's: one namespace past it is refused in the node's words. */
  @Test
  void aFeedWithAHundredAndOneNamespacesIsRefusedByTheJar() throws Exception {
    StringBuilder declarations = new StringBuilder();
    for (int i = 0; i < 101; i++) declarations.append(" xmlns:n").append(i).append("=\"urn:example:").append(i).append('"');
    String feed = Site.rss(Site.item("One", "https://example.org/1", "g1", "Mon, 01 Dec 2026 10:00:00 GMT"))
        .replaceFirst("<rss", "<rss" + declarations);
    try (Isolated loader = new Isolated(jar().toURI().toURL())) {
      org.assertj.core.api.Assertions.assertThatThrownBy(() -> parse(loader, feed))
          .hasMessage("This feed declares more than 100 XML namespaces; the node reads at most 100.");
    }
  }

  @Test
  void noLibraryIsInTheJarUnderItsOwnName() throws Exception {
    try (java.util.zip.ZipFile z = new java.util.zip.ZipFile(jar())) {
      List<String> names = z.stream().map(java.util.zip.ZipEntry::getName).toList();
      assertThat(names).noneMatch(n -> n.startsWith("com/rometools/") || n.startsWith("org/jdom2/")
          || n.startsWith("org/slf4j/") || n.startsWith("com/modcron/kit/"));
      assertThat(names).contains("META-INF/LICENSE", "META-INF/NOTICE", "META-INF/modcron/node-types", "META-INF/modcron/node-api-version");
      assertThat(names).noneMatch(n -> n.endsWith(".jar"));
    }
  }

  /** What the libraries ask to travel with them: their licence texts, in the jar. */
  @Test
  void theBundledLibrariesLicenceTextsAreInTheJar() throws Exception {
    try (java.util.zip.ZipFile z = new java.util.zip.ZipFile(jar())) {
      for (var e :
          java.util.Map.of(
                  "META-INF/LICENSES/JDOM2-LICENSE.txt", "Jason Hunter",
                  "META-INF/LICENSES/SLF4J-LICENSE.txt", "QOS.ch",
                  "META-INF/LICENSES/Rome-Apache-2.0.txt", "Apache License")
              .entrySet()) {
        var entry = z.getEntry(e.getKey());
        assertThat(entry).as(e.getKey()).isNotNull();
        String text = new String(z.getInputStream(entry).readAllBytes(), StandardCharsets.UTF_8);
        assertThat(text).as(e.getKey()).contains(e.getValue());
      }
      String notice =
          new String(z.getInputStream(z.getEntry("META-INF/NOTICE")).readAllBytes(), StandardCharsets.UTF_8);
      assertThat(notice).contains("JDOM", "SLF4J", "Rome", "META-INF/LICENSES/");
    }
  }
}
