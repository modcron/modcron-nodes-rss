# 0003 A feed with a DOCTYPE declaration is refused
**Status:** Accepted (9 Dec 2026).

**Context:** A feed is XML from a stranger's server. A DOCTYPE can declare entities that read files or addresses on the server that parses it, or that expand into gigabytes. A few old feeds (RSS 0.91) still carry one.

**Decision:** Rome is told to refuse any DOCTYPE (`allowDoctypes` off), so no entity, internal or external, is ever read, and the refusal is said in words. Rejected: allowing DOCTYPEs with external entities off (leaves entity expansion, and depends on settings of the XML library that differ between versions).

**Consequences:** RSS 0.91 feeds with their DOCTYPE are not read; RSS 2.0, Atom and RSS 1.0 are, as none needs one. The plugin lists no feed as supported that needs it.
