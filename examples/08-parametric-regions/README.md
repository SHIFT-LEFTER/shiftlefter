# Parametric regions

Two named locations whose URLs carry values **no feature file types**: an
item page at `/playground/items/<id>` and a docs section whose pages all
live under `/playground/docs/`. The feature never spells an id or a nested
path. It reaches the pages the way a user does and asserts the *region* it
landed on.

## The site

Served by the bundled fixture server (`shiftlefter.demo.fixture.regions`):

| Page | Path | What is on it |
|---|---|---|
| Items | `/playground/items` | a list of ten items, each a link |
| Item | `/playground/items/7` (any id) | `h1[data-testid='heading']` = `Item 7` |
| Docs index | `/playground/docs` | heading `Docs`, a link to the guide |
| Docs child | `/playground/docs/guide/intro` | heading `Intro` |

## The intents

A `:location :path` is a small pattern. Two forms beyond a literal:

- **`:name` — exactly one non-empty segment.** `Item` declares
  `{:web {:path "/playground/items/:id"}}`, so `/playground/items/7` and
  `/playground/items/42` are on Item; `/playground/items` (the list) and
  `/playground/items/7/edit` are not.
- **A trailing `*` — zero or more segments.** `Docs` declares
  `{:web {:path "/playground/docs/*"}}`, so the index `/playground/docs`
  itself and `/playground/docs/guide/intro` are one region.

That is the whole grammar: literal segments, `:name`, a trailing `*`. No
regex, no optional segments, no query routing — a bad spelling is a load
error naming the file. `Items` keeps a literal path (`/playground/items`)
and mounts the self-rooted `ItemLink`, so `Items.item[7].link` is the
seventh link.

## Why navigation to a parametric region is by affordance

Nothing in a feature file fills `:id`. So `opens the browser to Item` is a
**planning error** — the run is held before any browser opens, and the error
names the intent file:

```text
ERROR: Intent "Item" :location :path "/playground/items/:id" has parameter :id
       that nothing fills — navigation to a parametric region is by affordance
       (click the link that leads there); 'should be on Item' still asserts the region
       Declared at: …/sl/glossary/intents/item.edn:9
```

The feature therefore reaches an item the way a user does: it opens `Items`,
clicks `Items.item[7].link`, and only *then* asserts `should be on Item` —
a region assertion on a URL nobody typed. The same holds for a splat: a
trailing `*` names a region, not a page, so the docs scenario opens the
index by its literal path and walks down by clicking.

`should be on exactly '<url>'` is untouched by all this: it compares one URL
part by part — scheme, host, path, and the query as an ordered list of
pairs, so `?a=1&b=2` is not `?b=2&a=1`. The feature keeps one beside the region assertion —
the literal says *which* item; `should be on Item` says only that it is one.

## Run it

> **Vocabulary:** every step here is typed — the subject *and intent*
> glossaries are discovered at the conventional paths in `sl/glossary/`, and
> the config's `:enforcement` block sets the levels (`sl orient --edn` shows
> the effective ones).

This example is a mini-project pulling the framework via `:local/root`.
Run from this directory so the `sl/` project (config, glossary, features)
resolves (needs a real browser — ChromeDriver on PATH or via
`~/.shiftlefter/config.edn`):

```bash
clj -M:demo
```

See the planning error yourself — `sl/counterexample/` holds a feature that
navigates straight to `Item`. It is only ever *planned* (a dry run: nothing
to install, nothing opened):

```bash
clj -M:counterexample
```

The deterministic, CI-able assertions — the surface under both browser
backends, the shipped feature run live under both, and the counterexample's
planning error with its def-site — live in the internal validator at
`test/shiftlefter/examples/parametric_regions_e2e_test.clj`.
