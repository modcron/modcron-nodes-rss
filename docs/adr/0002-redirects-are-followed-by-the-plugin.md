# 0002 Redirects are followed by the plugin, not the client
**Status:** Accepted (9 Dec 2026).

**Context:** The kit's HTTP client never follows a redirect, because one could leave the service's base address.
Feeds move often: http to https, a new host, a feed service in front. A feed that cannot follow a redirect is a feed that is broken for good.

**Decision:** Feed In and Feed Read follow up to 5 redirects themselves, with a client for each origin, only for
a GET, never from https to http, and each hop is checked as the first address is (http or https, a host, no user name or password). A permanent redirect (301, 308) is said in the node log, once a look, so the address can be updated. Rejected:
letting the JDK follow them (leaves the kit's rules: the proxy, secrets, caps, and the downgrade check); refusing them (breaks most real feeds).

**Consequences:** A feed address's query is not sent to another host by a redirect unless the redirect's own address says so. The query's values are blanked in errors by every hop.
