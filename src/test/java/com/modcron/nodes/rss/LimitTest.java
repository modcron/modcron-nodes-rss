// SPDX-License-Identifier: Apache-2.0
package com.modcron.nodes.rss;

import static org.assertj.core.api.Assertions.assertThat;

import com.modcron.kit.testing.SmallHeap;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * The limit test: on the smallest server (a 128 MB heap, working memory as a server sizes it), two
 * Feed Ins reading feeds of 1,000 items at the default largest size, and a Feed Read asked for the
 * largest feed that can be set, all at once, end in a result or a refusal in words, never an exit.
 */
class LimitTest {

  @Test
  void twoFeedInsAndAFeedReadAtTheirLimitsAtOnceOn512MbHeap() throws Exception {
    SmallHeap.Result r = Heap512.run(600, TwoAtTheLimit.class);
    System.out.println(r.output());
    assertThat(r.outOfMemory()).as(r.output()).isFalse();
    assertThat(r.exitCode()).as(r.output()).isZero();
  }

  /** The smaller-server case: best effort. */
  @Tag("below-floor")
  @Test
  void twoFeedInsAndAFeedReadAtTheirLimitsAtOnceOnA128MbHeap() throws Exception {
    SmallHeap.Result r = SmallHeap.run(TwoAtTheLimit.class);
    System.out.println(r.output());
    assertThat(r.outOfMemory()).as(r.output()).isFalse();
    assertThat(r.exitCode()).as(r.output()).isZero();
  }
}
