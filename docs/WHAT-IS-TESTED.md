# What is actually tested

This page is the map of ShiftLefter's test surfaces: what each one checks,
where it runs, and what it needs. It is written so that **no number on it is
typed by hand**. The blocks between `<!-- gen:… -->` markers are rendered from
the same vars the tests assert against, `bin/gen-what-is-tested` refills them,
and a unit test fails while the committed page is stale. Current suite totals
are not repeated here; they live in the [CHANGELOG](../CHANGELOG.md) Stats
block of the latest release, which is the maintained number.

## The locator playground — the headline

The strongest single statement of what the web locator layer does and does
not do is the **locator playground**: four fixture pages inside the bundled
fixture server (`/playground/locators`, `/elements`, `/nesting`, `/wild`),
each listing its cases in a support matrix, the whole matrix also served as
EDN at `/playground/matrix.edn`. A *case* is one control reached by one
strategy, declared with one of four support values. The matrix is the same
Clojure value whether you read the page, the EDN, or the var
(`shiftlefter.demo.fixture.playground/cases`), and a unit test asserts all
three agree. Verification metadata (`data-sl-*` attributes) marks every
exhibited element; nothing is ever located by it.

**The four support values**, with how many cases carry each today:

<!-- gen:matrix-counts -->
| Support | Meaning | Cases |
|---|---|---|
| `supported` | promised and asserted by the gated self-check | 74 |
| `planned` | a named bead (:ref) will promise it; exhibited with today's workaround; never asserted | 4 |
| `unsupported` | we say it does not work; exhibited only | 7 |
| `incidental` | may resolve by accident of the implementation; unpromised, unblocked, unasserted | 1 |

Total: 86 cases across 4 pages.
<!-- /gen:matrix-counts -->

The vocabulary is deliberately closed. *Supported* is the only word that
makes a promise, and the promise is mechanical: a gated self-check
(`test/shiftlefter/demo/fixture/playground_e2e_test.clj`) resolves every
supported case by its own binding to its own element on **both** browser
backends, the WebDriver one and the Playwright one. *Planned* names the bead
that will make the promise, exhibits today's workaround, and asserts nothing.
*Unsupported* is a statement, not a gap we forgot. *Incidental* is a thing
that happens to work, which we neither promise nor block nor assert.

**What each bucket holds:**

<!-- gen:matrix-buckets -->
- **supported** (74)
  - locators: 12 cases — strategies: css-attr, css-class, id, structural, testid, xpath
  - elements: 43 cases — strategies: testid
  - nesting: 19 cases — strategies: address
- **planned** (4)
  - locators: `submit.role-name` (sl-l8d), `submit.text` (sl-l8d), `email.label` (sl-l8d)
  - wild: `text-only` (sl-l8d)
- **unsupported** (7)
  - wild: `shadow-open`, `shadow-closed`, `iframe`, `canvas`, `virtualized`, `hover-only`, `cross-page`
- **incidental** (1)
  - nesting: `devices.deepest.name`
<!-- /gen:matrix-buckets -->

Read the buckets with these facts beside them:

- **Two nesting levels are the promise.** An indexed instance that is itself
  a collection root, then an index and an element inside it
  (`UserManagement.accounts[-1].logins[-1].ip`) resolves on both backends and
  is asserted there. The one incidental case is the third level: it resolves
  today by the same walk, and nothing says it must.
- **Role, accessible name, label and visible text** are not binding kinds that
  ship. Their playground rows carry the XPath an author would write today,
  and the survival table below shows what that workaround costs.
- **The shadow DOM differs by backend.** Playwright pierces an open shadow
  root and the WebDriver backend does not, so the case stays unsupported: a
  locator that works on one backend only is not a promise.
- **The elements page** has one of every control kind, each tagged with the
  role and accessible name Chrome actually computes for it. A gated check on
  both backends reads every tagged pair through the framework's own identity
  read, the same operation a declared `:role`/`:name` on an intent element
  triggers on every resolution, so the page says what the browser says and
  the check is the one that ships.

### What survives what, measured

[Choosing web locators](LOCATORS.md) ranks strategies by what they survive.
The locators page makes that table executable: a `?change=` query renders the
same two controls after one kind of change (a CSS reskin, a copy edit, a
locale switch, a restructure, an id-and-class rename), and the self-check
resolves every case under every change and asserts that the **measured**
outcome equals the **declared** one, on both backends. This is the declared
table; the tests `survival-table-etaoin` and `survival-table-playwright` are
what make it a measurement rather than prose.

<!-- gen:survival -->
| Case | Support | reskin | copy | i18n | restructure | rename |
|---|---|---|---|---|---|---|
| `submit.testid` | supported | survives | survives | survives | survives | survives |
| `submit.role-name` | planned | survives | breaks | breaks | survives | survives |
| `submit.text` | planned | survives | breaks | breaks | survives | survives |
| `submit.id` | supported | survives | survives | survives | survives | breaks |
| `submit.css-attr` | supported | survives | survives | survives | survives | survives |
| `submit.css-class` | supported | breaks | survives | survives | survives | breaks |
| `submit.structural` | supported | survives | survives | survives | breaks | survives |
| `submit.xpath` | supported | survives | survives | survives | breaks | survives |
| `email.testid` | supported | survives | survives | survives | survives | survives |
| `email.label` | planned | survives | breaks | breaks | survives | survives |
| `email.id` | supported | survives | survives | survives | survives | breaks |
| `email.css-attr` | supported | survives | survives | survives | survives | survives |
| `email.css-class` | supported | breaks | survives | survives | survives | breaks |
| `email.structural` | supported | survives | survives | survives | breaks | survives |
| `email.xpath` | supported | survives | breaks | breaks | breaks | survives |
<!-- /gen:survival -->

To run the playground checks yourself (each needs its browser; both self-skip
without it):

```bash
SHIFTLEFTER_LIVE_WEBDRIVER=1  ./bin/kaocha e2e --focus shiftlefter.demo.fixture.playground-e2e-test
SHIFTLEFTER_LIVE_PLAYWRIGHT=1 ./bin/kaocha e2e --focus shiftlefter.demo.fixture.playground-e2e-test
```

## The rest of the map

One line each, pointing at the page or test that owns the detail. Suites are
split by test metadata (`tests.edn`): a tagged `deftest` joins its suite with
no registry to maintain.

- **Unit suite** — `./bin/kaocha unit`: everything not tagged `^:e2e` or
  `^:daemon`. Parser, pickler, planner, runner, reporters, config, the
  resolver walked against stub browsers, the fixture server, and the drift
  guards below. The count is the CHANGELOG Stats line.
- **Live-browser checks** — `^:e2e`, gated by `SHIFTLEFTER_LIVE_WEBDRIVER`
  (plus a running ChromeDriver) and `SHIFTLEFTER_LIVE_PLAYWRIGHT=1`. The
  worked examples' validators, the playground self-check, and the adapters'
  live tests, all against the bundled fixture server on loopback. A pin fails
  the suite if a gated test ever fetches a non-loopback host.
- **Daemon suite** — `^:daemon`, opt-in (`./bin/kaocha daemon`): the warm
  path end to end through `bin/sl`, spawning real daemon JVMs. Needs a built
  jar and self-skips without one. See [The ShiftLefter daemon](daemon.md).
- **Gherkin compliance** — the official Cucumber corpus, fetched at a pinned
  commit; the next section.
- **Fuzz** — [Fuzz testing](FUZZ.md): generated valid Gherkin must parse,
  mutated Gherkin must fail gracefully. The mutation mode reads the same
  compliance corpus and self-skips without it.
- **Goldens** — `test/fixtures/golden/`: console and report output driven
  through the Reporter protocol is compared byte for byte against frozen
  files (`shiftlefter.runner.report-golden-test`). A separate smoke test
  executes the shipped HTML report renderer under node and jsdom, so a
  client-side error cannot blank a report while the counts stay perfect; it
  self-skips without node.
- **The nested-pruning script, executed** — the JavaScript that decides
  which matches belong to a nested collection member runs in the unit suite
  under node and jsdom (`shiftlefter.browser.prune-kernel-test`): the
  pruning rule, the three Playwright wrappers agreeing with one another,
  and what a `:members :current` member is when the page changes. It
  self-skips without node. What needs a real Playwright and browser (the registered
  selector engine, navigation, iframes, the staleness table for both
  modes) is in the live-browser checks.
- **Drift guards** — generated artifacts are compared with a fresh
  generation in the unit suite: `docs/AGENT.md` and its generated topics
  (`builtins`, `examples`), `docs/architecture/`, and this page.
- **Release guards** — every closed bead carrying the current release label
  must own a CHANGELOG entry or an explicit no-entry line
  (`changelog-guard-test`); the version in `build.clj` and the installer must
  agree (`version-agreement-guard-test`).

## Derived denials: what the matrix shows

The derived-denials matrix (declare who may reach each page and control
you want to test; every denial derived and checked in a browser as each
kind of user) has its own page, [Derived denials](derived-denials.md), whose last section is
the ruled statement of what the result does and does not show. Its test
surfaces: the executor and the runner over an in-memory fake application
(`test/shiftlefter/denials/`, `test/shiftlefter/runner/denials_*_test.clj`,
in the unit suite — every record a run produces is held to the record's
spec there), the live two-backend cases against the bundled fixture server
(`test/shiftlefter/runner/denials_live_e2e_test.clj` on a small temp project, and
`test/shiftlefter/examples/derived_denials_e2e_test.clj` on the shipped example
`examples/09-derived-denials` — one case per answer the matrix can give,
every planning error, each asserting on the record; gated like every live
test), and the
Conduit acceptance records in the sibling proofs repository (hand-run; a
human starts the application).

## The Cucumber compliance corpus: fetched, not vendored

ShiftLefter's Gherkin parser is checked against the Cucumber project's own
conformance data, the `testdata/` directory of the `cucumber/gherkin`
repository. That corpus is **not in this tree**, and that is deliberate.

<!-- gen:corpus-pin -->
- Upstream: `https://github.com/cucumber/gherkin.git`
- Pinned commit: `33693f4b5a76bb86dee61d0b287d6f2c700813e4` (the tag `v42.0.1`; `shiftlefter.gherkin.compliance/corpus-snapshot`)
- Fetched into: `compliance/gherkin` (gitignored; the clone's own `testdata/` is read in place, no copy is made)
<!-- /gen:corpus-pin -->

**Why it is fetched rather than vendored.** The files are upstream's test
data, maintained in upstream's repository; they are not ours, and this tree
should not carry a copy of someone else's corpus. Vendoring was considered
and rejected when the cold-clone behavior was fixed: the corpus is
upstream's, it is megabytes of fixtures, and the fetch already existed. A
pinned fetch gives the same reproducibility as a vendored copy without the
copy: the fetch always checks the clone out at one named commit, so the
published compliance count is the same on every machine, and the pin only
moves when the parser is deliberately advanced to a newer upstream. The last
such move, from the v37-era snapshot to `v42.0.1`, taught the parser steps
that carry both a data table and a doc string, and took the corpus from 46
good and 11 bad files to the numbers below.

**What the suite checks when the corpus is present.** For every *good*
feature file, ShiftLefter's tokens, AST and pickles projections must match
Cucumber's expected output exactly; for every *bad* file, the parser must
reject it. At the pinned commit that is 50 good files, all of which must
fully pass, and 12 bad files, all of which must be rejected. Those two
numbers are asserted, not described, by `run-compliance-test` in
`test/shiftlefter/gherkin/compliance_test.clj`; if the corpus ever shifts,
that test is what goes red.

**What happens without it.** A fresh clone of this repository runs the unit
suite green with the compliance and fuzz-corpus tests reported as *pending*,
each naming `bin/compliance` as the command that fetches their prerequisite.
A clone sitting at any other commit than the pin reports pending the same
way, naming the pin. Neither case is ever a silent pass or a red for a
missing prerequisite.

**How to run it:**

```bash
bin/compliance          # clone (first time), check out the pin, run the suite, write reports/compliance/latest/
./bin/kaocha unit       # run-compliance-test now runs for real instead of pending
```
