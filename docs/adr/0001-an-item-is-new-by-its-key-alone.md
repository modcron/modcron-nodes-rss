# 0001 An item is new by its key alone; a changed item is not sent again
**Status:** Accepted for now (9 Dec 2026).

**Context:** A feed has no cursor: it lists its latest items and nothing says which the reader has had. Publishers
also edit items after they appear (a fixed typo, a new date, an Atom `updated` that moves with every comment).

**Decision:** Feed In remembers which items it has seen, by key (guid or Atom id, else link, else a hash of title,
date, summary and content), and sends an item once, the first time its key is not in the saved place. An item that
changes later keeps its key and is not sent again. Rejected: sending again whenever `updated` or the content changes (a feed
that stamps every item with the time of the last build would send every item at every look); comparing a
hash of the whole item (the same flood, for feeds that put a counter or a timestamp in the text).

**Consequences:** A correction is never seen by the flow. An item whose key changes (a link with a new tracking
parameter, and no guid) is sent again as a new one. The saved place holds at most 2,500 keys, newest first, so an
item that drops out of a feed and returns later is still known; of a feed only its newest 1,000 items are read.
