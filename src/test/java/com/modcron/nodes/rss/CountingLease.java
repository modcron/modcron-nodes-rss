// SPDX-License-Identifier: Apache-2.0
package com.modcron.nodes.rss;

import com.modcron.node.Attachment;
import com.modcron.node.MemoryLease;
import com.modcron.node.Overloaded;
import java.util.concurrent.atomic.AtomicInteger;

/** A lease that counts how often the node gives it back. */
final class CountingLease implements MemoryLease {
  static final AtomicInteger CLOSED = new AtomicInteger();
  private final MemoryLease lease;

  CountingLease(MemoryLease lease) {
    this.lease = lease;
  }

  @Override
  public long bytes() {
    return lease.bytes();
  }

  @Override
  public void grow(long more) throws Overloaded {
    lease.grow(more);
  }

  @Override
  public Attachment attachment(String name, String contentType, byte[] bytes) {
    return lease.attachment(name, contentType, bytes);
  }

  @Override
  public void close() {
    CLOSED.incrementAndGet();
    lease.close();
  }
}
