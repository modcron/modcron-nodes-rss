// SPDX-License-Identifier: Apache-2.0
package com.modcron.nodes.rss;

import static org.assertj.core.api.Assertions.assertThat;

import com.modcron.kit.testing.PollerMatrix;
import com.modcron.testing.NodeHarness;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/** The kit's poller matrix against Feed In: outage, refused sign-in, stuck, disabled, upgrade. */
class PollerMatrixTest {

  @Test
  void feedInPassesEveryRow() throws Exception {
    List<String> listed = new CopyOnWriteArrayList<>(); // the items the stand-in feed has, oldest first
    AtomicInteger n = new AtomicInteger();
    List<PollerMatrix.Row> rows =
        PollerMatrix.of(FeedIn.class)
            .harness(
                fake ->
                    NodeHarness.of(Site.TestIn.class)
                        .config(Map.of("url", fake.base() + "/feed.xml", "firstLook", "everything")))
            .script(
                fake -> {
                  listed.clear();
                  fake.on(
                      "GET",
                      "/feed.xml",
                      s -> {
                        String[] items = new String[listed.size()];
                        for (int i = 0; i < items.length; i++) { // newest first, as feeds list them
                          items[i] = Site.item("Item " + listed.get(listed.size() - 1 - i), null, listed.get(listed.size() - 1 - i), null);
                        }
                        return com.modcron.kit.testing.FakeService.Answer.status(200, Site.rss(items))
                            .header("Content-Type", "application/rss+xml");
                      });
                })
            .pollCall("GET", "/feed.xml")
            .newItem(fake -> {
              String id = "guid-" + n.incrementAndGet();
              listed.add(id);
              return id;
            })
            .itemId(m -> m.payload().path("id").asString())
            .interval(Duration.ofMinutes(15))
            .noSignIn()
            .run();
    Files.createDirectories(Path.of("target"));
    Files.writeString(Path.of("target", "poller-matrix-feed-in.txt"), PollerMatrix.table(rows));
    assertThat(rows).hasSize(12);
  }
}
