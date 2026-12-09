# Glossary

The words the RSS plugin uses in its code, help texts, errors and docs. Modcron's own words (node, trigger, flow,
alarm, simulated, working memory) mean what the Modcron Node API says they mean. The plugin kit's words (saved place,
outage, stuck, no resend once sent, answer cap, try) mean what the [plugin kit's glossary](https://github.com/modcron/modcron-plugin-kit/blob/main/GLOSSARY.md) says.

**Feed** — A web address that lists items, in RSS 2.0 (and 0.9x), Atom 1.0 or RSS 1.0 (RDF). _Avoid_: channel, stream, subscription.

**Feed sign-in** — The optional service (`feed-sign-in`) that holds what a feed that is not public asks for: a user name and password, a bearer token, or a query parameter and its secret value. It is sent only to the host of the feed address. _Avoid_: account, credentials (for the service).

**Feed address** — The http or https address of a feed. A key in its query is kept out of logs and errors. _Avoid_: feed URL, link (a feed's `link` is the website it belongs to).

**First look** — What Feed In does with the items a feed already has when it first looks at it (or looks at a new
address): From now (send none, take them as seen) or Everything (send them all, oldest first). It has no effect once
there is a saved place. _Avoid_: first run, initial sync, backfill.

**Item** — One entry of a feed (an RSS `item`, an Atom `entry`), and the Modcron message Feed In sends for it. _Avoid_: post, article, entry (except for Atom's own element).

**Item key** — What tells an item from the others in a feed: its guid (Atom: id), else its link, else a short name made from its title,
date, summary and content (`hash:…`). Two items with one key are one item: the first listed wins. _Avoid_: item id (the payload's `id` is the key as the feed gave it).

**Look** — One request for a feed by Feed In: the kit's poll. A look at an unchanged feed is a conditional request the server answers with 304. _Avoid_: check, fetch (for Feed In's repeated looks).

**Seen** — The item keys Feed In has sent or passed over, as short hashes, newest first, at most 2,500: its saved place, with the feed address it belongs to and the server's validators (ETag, Last-Modified). An item is new when its key is not in it. An item that changes later (same key) is not new. _Avoid_: cursor, checkpoint, history.
