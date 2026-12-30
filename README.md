# modcron-nodes-rss

RSS and Atom plugin for [Modcron](https://github.com/modcron): **Feed In**, a trigger that sends each new item of a feed once, and **Feed Read**, which fetches and parses a feed once. The words it uses are in [GLOSSARY.md](GLOSSARY.md); the decisions behind its less obvious rules are in [docs/adr/](docs/adr/).

**Status: beta.** It has **not yet been tried against real feeds**: its tests run against stand-in sites serving well-formed feeds with the oddities real ones have (no guid, changed items, odd dates, other encodings, moved feeds), and no real site is called by them. Try it on a feed of your own and tell us what you find.

| | |
|---|---|
| Plugin id | `modcron-nodes-rss` |
| Node types | `feed-in` (trigger), `feed-read` |
| Service types | `feed-sign-in` (optional) |
| Palette group | Web (`web`) |
| Needs | Modcron Node API 0.5 or newer (`host.httpClient(TlsTrust)`, `host.simulating()`) |
| Formats | RSS 2.0 (and 0.9x), Atom 1.0, RSS 1.0 (RDF) |

## Feed In

One Modcron message per new item, oldest first, each once. It looks at the feed every *Check every* minutes.

| Field | Meaning |
|---|---|
| Feed address | `http://` or `https://`. A moved feed is followed (up to 5 redirects, never from https to http). A user name or password in the address is refused. Put nothing secret in the address (it is saved in the node's settings): use *Feed sign-in*. |
| Feed sign-in | Optional. A **Feed sign-in** service (`feed-sign-in`): a user name and password, a bearer token, or a key sent as a query parameter (name, and its value as a secret), kept in the server's encrypted secrets file and added at call time. Sent only to the host named in the address, never to the host a redirect leads to. |
| Check every (minutes) | 1 to 1440; default 15 |
| First look | **From now** (default): the items the feed already has are taken as seen and none is sent. **Everything**: all of them are sent, oldest first (the newest 1,000 at most). It has no effect once the node has a saved place; a new address is a first look again. |
| Largest feed (MB) | 1 to 10; default 1. A larger feed is refused in words. |

**New items.** An item is told from the others by its **guid** (Atom: `id`), else its **link**, else a short name made from its title, date, summary and content. It is sent the first time its key is not in what the node has seen. An item that changes later (same key) is **not** sent again ([why](docs/adr/0001-an-item-is-new-by-its-key-alone.md)). The place is saved only after the items were sent, and survives restarts and upgrades. Each look sends the feed's `ETag` and `Last-Modified` back, so an unchanged feed costs a 304 and nothing more.

**Trouble.** Feed In keeps trying, with the node's alarm on, when a feed cannot be reached, is gone (404) or refused (403), is not a feed, or is too large; it goes on by itself once the cause is gone. Only a refused sign-in (401) can end the polling, and only with *Check every* at 1 or 2 minutes: Feed In tries 5 times, spread over about 22 minutes with 1 minute between checks, about 38 minutes with 2, then ends its polling and its alarm stays. Correct the Feed sign-in service under **Settings › Services** and it goes on by itself, with no reset; if the sign-in was right all along, reset the node. At 3 minutes or more it does not end its polling at all: it tries at each check and the alarm says so.

**The message.** The payload is the item, with the feed it came from:

```json
{ "id": "tag:example.org,2026:42", "title": "Hello", "link": "https://example.org/hello",
  "links": [{"href": "https://example.org/hello", "rel": "alternate", "type": "text/html"}],
  "summary": "A short text", "summaryType": "text/plain",
  "content": "<p>The whole text</p>", "contentType": "html",
  "published": "2026-12-09T08:30:00Z", "updated": null,
  "authors": ["Ada"], "categories": ["news"],
  "enclosures": [{"url": "https://example.org/a.mp3", "type": "audio/mpeg", "length": 123}],
  "feed": {"title": "Example", "link": "https://example.org/", "description": "…", "format": "atom_1.0", "url": "https://example.org/feed.xml"} }
```

- `id` is the item's key as the feed gave it (`hash:…` when the feed gave none).
- Dates are UTC, or `null` when the feed has none or one that cannot be read (Rome reads RFC 822 dates in their usual variants, and W3C/ISO 8601).
- `summary` and `content` are as the feed has them: often **HTML**, never cleaned. For RSS, `content` is `content:encoded` when the feed has it.
- Items with dates are sent oldest first; when some have none, the feed's own order is reversed (most feeds list the newest first).

**Marked as taking outside input**: anyone who can write to the feed's site writes the items. Do not let a flow act on an item's text unchecked.

## Feed Read

Fetches a feed once for each Modcron message and writes it to the *Result path* (default `payload.feed`) as `{title, link, description, format, url, itemsInFeed, items}`, the items in the order the feed lists them, up to *Most items* (default 100, at most 1,000). It remembers nothing. The address may use `{{payload.path}}` (anything a stranger can write there is an address your server will fetch). Errors go to the error output in words: `example.org answered 404 Not Found`, `The address gave a web page, not a feed`. **Simulated**, it fetches the feed once (a read changes nothing) and never waits to try again.

## Limits and safety

- **External entities are off.** The parser is [Rome](https://github.com/rometools/rome) (Apache-2.0), told to refuse any DOCTYPE, so no entity is ever read ([why](docs/adr/0003-a-feed-with-a-doctype-is-refused.md)). Old RSS 0.91 feeds that carry one are refused in words.
- **Size is bounded.** A feed is read up to *Largest feed* (also when it was sent zipped), counted in the server's working memory. A feed of more than 5,000 items is refused. Reading holds about 4 times the feed's size plus 2 KB for each item in working memory. On a server with little working memory a feed too large for it is refused in words ("asked for … of working memory …"), and it can be read on a larger server.
- **House rules.** Calls go through the plugin kit's client: a 429 is waited out, a lost connection or a 5xx is tried again (a read is safe to repeat), answers are capped, the server's outbound proxy and trust are used.
- **Redirects** are followed by the plugin itself, up to 5, and never from https to http ([why](docs/adr/0002-redirects-are-followed-by-the-plugin.md)).
- **Not in this version:** Atom/RSS `updated` as a reason to send an item again, RSS 0.91 feeds with a DOCTYPE, and feeds of more than 5,000 items.

## How it is built

- **On the plugin kit** ([modcron-plugin-kit](https://github.com/modcron/modcron-plugin-kit), Apache-2.0): `KitHttp` for calls, `PollingTrigger` for Feed In, `FakeService`, `PollerMatrix` and `SmallServer` for tests. The kit, Rome (Apache-2.0), JDOM 2 (a licence like Apache's) and the SLF4J API with its no-op logger (MIT) are **shaded into the jar and relocated** under `com.modcron.nodes.rss`, so nothing is shared with the server or another plugin. See [NOTICE](NOTICE).
- **One jar**: `target/modcron-nodes-rss-<version>.jar`. Its manifest carries the plugin descriptor (`Modcron-Plugin-Id`, `-Name`, `-Version`, `-Repository`); the Node API version it was built for is recorded by the Node API's annotation processor.

## Build

Needs Java 26 or newer and Maven. **This repository cannot be built from outside yet:** it compiles against the Modcron Node API (`com.modcron:modcron-node-api`) and the plugin kit, and its tests run on the Modcron engine and test harness, none of which is published yet.

```
mvn verify     # compile, test, package, then check the finished jar (FeedParserJarIT)
```

The tests include the kit's poller matrix against Feed In, and a limit test in a Java process of its own. They take a few minutes.

## Licence

Apache License 2.0, see [LICENSE](LICENSE) and [NOTICE](NOTICE). Copyright 2026 Luumo Factory Limited.
