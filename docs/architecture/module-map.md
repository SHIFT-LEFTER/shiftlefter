<!-- GENERATED — DO NOT EDIT. Derived from the internal source
     notes/architecture/module-map.md (development repo) by
     scripts/derive-arch-docs.bb. Edit the source, then re-run:
     bb scripts/derive-arch-docs.bb -->

# Module Map — checked against the actual require graph (2026-08-18; re-extracted 2026-08-26)

Arrows below are EXTRACTED from `(:require …)` forms across
`src/shiftlefter/**/*.clj` — **481 require edges** at the 2026-11-24
re-extraction (distinct `shiftlefter.*` → `shiftlefter.*` pairs, require
forms only; freshness-guarded by the test suite, which re-runs the
extraction and fails when this stamp disagrees with the code) — not drawn
from memory. Raw edge list: regenerate with the one-liner in § Method.
Re-stamped 2026-11-24 (sl-900i, +7 over 474): `interrupt` (new, a leaf:
the one test for "this throw is an interrupt") is required by
`browser.errors`, `denials.observe`, `denials.executor`, `denials.session`,
`runner.core`, `stepengine.exec.step-loop` and `stepengine.exec.cleanup` —
every broad catch on a run's path asks it before treating a throw as a
failure.
Re-stamped 2026-11-24 (sl-lmdi, +2 over 471): `denials.executor` and
`denials.record` require `denials.planner` for `sessionless-types`, the
types with no session anywhere that each gives a session row of its own —
the bounds' `:unprovisionable` now names every gap type, so the two no
longer read it.

Re-stamped 2026-11-24 (sl-gv9l, +1 over 471): `denials.session` requires
`runner.cause-chain` — a login function whose namespace will not load says
why through the shared loader error (sl-35tc).
Re-stamped 2026-11-24 (sl-aeyv, +7 over 464): `runner.project-checks`
(new: the group-1 project check, hooks.clj and expectations.edn, the one
call the run and `sl orient` make) requires `denials.circumstance`,
`denials.executor`, `denials.expectations`, `denials.planner`,
`runner.hooks`, `stepengine.macros`, `svo.glossary` and `text` (+8);
`runner.core` requires it and drops `denials.circumstance`,
`stepengine.macros` and `svo.glossary` (+1 −3); `project-projection`
requires it (+1).
Re-stamped 2026-11-24 (section GE, +2 over 462): `readiness` requires
`browser.url-match` (sl-bfmd: one address reader, `authority`), and
`runner.step-loader` requires `runner.cause-chain` (sl-35tc: one
loader-error builder).
Re-stamped 2026-11-24 (sl-8j8g, +1 over 461): `runner.core` requires
`costume` — the run's end releases what the run wore (`costume/end-run!`,
then the worn-by locks), so an attach goes with its lock.
Re-stamped 2026-11-24 (sl-ev84, +5 over 456): `spec-keys` (new: the
closed-key walk, read off each `s/keys` spec; it requires only `text`) is
required by `config`, `adapters.registry`, `denials.expectations` and
`intent.loader` — +5 with its own edge to `text`; `edn-lines` gains no
`shiftlefter.*` edge (its one-form reader uses clojure.edn).
Re-stamped 2026-11-24 (sl-a8j1, +5 over 451): `costume.names` (new, a
leaf with no requires: the one costume-name rule, since a costume's name
is its folder in the wardrobe) is required by `costume.wardrobe`,
`costume`, `core`, `config` (a `:costumes` key) and `svo.glossary` (a
`:wears`) — a leaf so config and the glossary, near the bottom of the
stack, need not pull in the wardrobe.
Re-stamped 2026-11-22 (sl-5tam, +2 over 449): `denials.observe` and
`denials.executor` require `intent.resolve` (its `join-base`, the one join
of a base URL and an app path: the matrix navigates to a door and judges
the address it lands on through the same join).
Re-stamped 2026-11-20 (sl-s6lj, +1 over 448): `denials.expectations-spec`
(new: the expectations.edn spec — refusal-class signatures by kind, and
the one class-slot rule) is required by `denials.expectations`.
Re-stamped 2026-11-20 (merge of main 379a7213, 448): both branches were
stamped 446 from different edges (+2 each over 444); the merged code has
both, so 448.
Re-stamped 2026-11-20 (sl-urgg, +2 over 444): `demo.fixture.choices` (new,
one select whose options catch a loose match, the proof surface for
`selects X from Y` meaning the same option on both backends) requires
`demo.fixture.{handler,pages}` like every fixture page.
Re-stamped 2026-11-20 (sl-nh14 and sl-omb7, +3 over 441): `denials.plan-view`
and `runner.report.junit` require `denials.verdict` (its `type-text`, the
one helper that keeps a subject type's namespace on every surface), and
`denials.observe` requires `edn-lines` (the refusal classes in file order).
Re-stamped 2026-11-20 (sl-jbuz and sl-d7ob, +2 over 439): `denials.session`
requires `stepengine.exec.provisioning` (a login whose browser could not
be started is told from a failed login by the provisioning error type),
and `denials.expectations` requires `svo.glossary` (the costume a login
recipe's persona wears, said before any browser starts).
Re-stamped 2026-11-20 (sl-zmch, +1 over 438): `denials.executor` requires
`stepengine.exec.abort` — the matrix reads the run's abort request, so a
stopped run opens no further session.
Re-stamped 2026-11-19 (sl-3j7c, +6 over 432): `costume.custody` (new: who
opened a costume's Chrome, its identity check, the worn-by lock) requires
`browser.chrome` and `costume.wardrobe`, and is required by `costume`,
`core` and `runner.core`; `costume` and `config` now read
`adapters.registry` (the costume attach is the adapter's), and `costume` no
longer requires `webdriver.etaoin.session`.
Re-stamped 2026-11-19 (sl-jmks, +2 over 430): `demo.fixture.twins` (new, two
of everything, the proof surface for a single-element step whose locator
matches two) requires `demo.fixture.{handler,pages}` like every fixture page.
Re-stamped 2026-11-18 (sl-zpau, +2 over 426): `demo.fixture.frames` (new, the
nested-frames page, the proof surface for frame switching on both backends)
requires `demo.fixture.{handler,pages}` like every fixture page.
Re-stamped 2026-11-18 (sl-fgh0, +2 over 424): `demo.fixture.timers` (new, the
page whose alert fires from a timer after the click returned, the proof
surface for the Playwright dialog pump) requires `demo.fixture.{handler,pages}`
like every fixture page.
Re-stamped 2026-11-18 (sl-rl57, +2 over 422): `demo.fixture.spa` (new, the
single-page-app page whose address moves after a click, the proof surface for
capture from the page address) requires `demo.fixture.{handler,pages}` like
every fixture page.
Re-stamped 2026-11-15 (sl-93gh, +2 over 419): `demo.fixture.access` (new,
the three-role access page set for derived denials) requires
`demo.fixture.{handler,pages}` like every fixture page.
Re-stamped 2026-11-15 (sl-c809, +1 over 418): `denials.record` gains
`step` — the record's `:error-class` value set IS the step/adapter
contract's `step/error-classes`, one literal, so a login the app never
answered carries the same `:observation` the navigation step classifies.
Re-stamped 2026-11-15 (sl-beaw, +6 over 412): the derived-denials RESULT
AS DATA — one new pure namespace `denials.record` (THE RECORD, the
`:matrix` section every surface is a view of; requires `denials.verdict`
for the vacuity words); `denials.result-view` now reads the record
(`denials.record`); `denials.executor` gains `denials.record` (the abort
record with the top of the stack); `runner.core` gains `denials.record`
(the matrix now executes inside the report stage, before :run-end);
`runner.report.console` and `runner.report.junit` each gain
`denials.result-view` (the console block and the JUnit suite render the
record in the console's words). No report writer reaches the executor or
the browser.
Re-stamped 2026-11-14 (sl-5ns1, +23 over 389): the derived-denials
EXECUTOR, slice one — four new `denials.*` namespaces: `denials.session`
(the one "authenticated as type T" fn; requires `adapters.registry`,
`capabilities.ctx`, `stepengine.compile`, `stepengine.exec`),
`denials.observe` (one look: `browser.{errors,intent,protocol,url-match}`,
`intent.loader`), `denials.settle` (pure, no edges), `denials.verdict`
(pure, no edges), `denials.executor` (`browser.{errors,protocol}`,
`capabilities.ctx`, `denials.{observe,session,settle,verdict}`,
`intent.loader`, `step`) and `denials.result-view`
(`denials.{plan-view,settle,verdict}`); `runner.core` gains
`denials.executor` and `denials.result-view`. The denials family reaches
the browser only through `browser.protocol` and the adapter registry —
law 1 (etaoin contained to webdriver) holds.
Re-stamped 2026-11-13 (sl-snuc, +3 over 386): the type → default-instance
rule moved from `stepengine.bind` into `config` (`default-instance`,
`instance-named`), so `stepengine.bind`, `denials.expectations` and
`denials.planner` each gain the `config` edge — the subjects glossary's
keyed `:session` resolves by the binder's rule.
Re-stamped 2026-11-13 (sl-xl0c, −1 over 387): `denials.planner` no longer
reads the suite (the allowed set is declared), so it drops
`runner.tag-disposition` and `svo.glossary` and gains `edn-lines` (the
`:allowed` page order comes from the file's own text) — net −1.
Re-stamped 2026-11-13 (sl-8c3l, +1 over 386): `browser.prune` (new — the
shared nearest-enclosing-instance pruning kernel: the one fused script both
adapters run, the JSON locator arguments and the script-error decoder;
requires `browser.locators`); `webdriver.etaoin.browser` and
`webdriver.playwright.browser` each gain `browser.prune` and drop
`browser.locators` (the CSS gate they used it for is gone) — net +1.
Re-stamped the same day (sl-afs9, +2 over the 314 the basis change
measured): `stepengine.exec` and `stepengine.exec.step-loop` now require
`shiftlefter.step` for the shared `error-classes` literal — the guard's
first live catch.
Re-stamped 2026-11-02 (sl-lqhv, +15 over 371): the `denials.*` family
(new — `expectations` requires `edn-lines` and `intent.{loader,resolve}`;
`planner` requires `browser.url-match`, `intent.{loader,resolve}`,
`runner.tag-disposition` and `svo.glossary`; `plan-view` requires
`denials.circumstance`), and `runner.core` requires the four `denials.*`
namespaces plus `stepengine.macros` and `svo.glossary` for the
expectations stage.
Re-stamped 2026-11-02 (sl-5va3, +2 over 369): `demo.fixture.regions` (new,
the item and docs page families behind the fixture router's path-param
dispatch, example 08) requires `demo.fixture.{handler,pages}` like every
fixture page.
Re-stamped 2026-10-25 (sl-cjpk, +2 over 355): `demo.fixture.forms` (new,
the prefilled-field page that proves `fills` replaces and `types … into`
appends) requires `demo.fixture.{handler,pages}` like every fixture page.
Re-stamped 2026-10-25 (sl-oyyy, +2 over 357): `demo.fixture.keys` (new, the
keyboard page that proves `presses` reaches the page when nothing is
focused) requires `demo.fixture.{handler,pages}` like every fixture page.
Re-stamped 2026-10-23 (sl-37b2, +14 over 341): the declared-identity
read. `intent.identity` (new, JDK-only like `intent.shape`: the closed
ARIA role set, load validation, the compare and lift rules) is required
by `intent.loader`, `stepengine.exec.step-loop` (the per-step lift),
`runner.report.{edn,console}` (the run-level aggregate) and
`browser.identity`; `browser.identity` (new: the one resolve-path helper
and the two backend readers) requires `browser.{errors,protocol}`,
`intent.{identity,loader,resolve}` and `step`, and is required by
`stepdefs.browser` and both `webdriver.{etaoin,playwright}.browser`
adapters (one-line protocol delegations) — the whole feature excises
along those edges (sl-37b2 pin g).
Re-stamped 2026-10-19 (sl-ectw, +5 over 325): the declared-shape
feature. `intent.loader → intent.shape` (the new shape analyzer, JDK-only
so the intent layer never reaches back into the engine);
`stepengine.bindings → intent.{loader,resolve}` (the matcher-slot
classifier resolves `Intent.element` refs to the element's `:shape` —
engine → language, the lawful direction, same as `stepengine.bind →
intent.state`); `stepengine.exec.step-loop → intent.state` (the exec
normalizer reads the same registry the lint read at plan time — the
shared-classifier doctrine, plan and run cannot disagree); and
`svo.bindings-lint → svo.extract` (placeholder → capture index, in-layer).
No new cycle: `intent.*` requires nothing under `stepengine` or `svo`.

## The intended shape (the laws as practiced)

```mermaid
graph TD
    CLI["core / repl / resolution / doctor / orient<br/>(invocation surfaces)"]
    RUNNER["runner/*<br/>(orchestration: discover,<br/>lifecycle, report)"]
    ENGINE["stepengine/*<br/>(compile, bind, registry,<br/>exec: step loop, provisioning)"]
    SVO["svo/* + intent/*<br/>(language layer: glossary,<br/>validate, frames, intents)"]
    GHERKIN["gherkin/*<br/>(parser/pickler — leaf)"]
    ADAPTERS["adapters/* (registry contract)<br/>webdriver/* · sms/*<br/>(the ONLY etaoin home)"]
    CAPS["capabilities/ctx · step<br/>(shared ctx substrate)"]
    CONFIG["config · config.user · text<br/>(config-language + text substrate)"]

    CLI --> RUNNER --> ENGINE --> SVO --> GHERKIN
    ENGINE --> ADAPTERS
    ENGINE --> CAPS
    CLI --> SVO
    RUNNER --> SVO
    CLI --> CONFIG
    RUNNER --> CONFIG
    ENGINE --> CONFIG
    SVO -. "text substrate only" .-> CONFIG
    SVO -. "vocabulary/grammar defs only" .-> ENGINE
```

Laws checked: (1) etaoin contained to the webdriver layer; (2) svo never
reaches up into stepengine/runner — EXCEPT engine-owned
vocabulary/grammar definitions; (3) gherkin is a leaf;
(4) stepengine never reaches up into runner — passes unrestated since
the config extraction (2026-08-26): the config-accessor exception
dissolved when `runner.config` moved to the neutral `shiftlefter.config`
address, so the one
formerly-excepted edge now points down into substrate. The dotted
SVO→CONFIG arrow is the language layer consuming ONLY the cluster's
`shiftlefter.text` did-you-mean substrate (`svo/{validate,bindings_lint}
→ text`); no svo namespace requires `shiftlefter.config` itself — the
`svo/validate → shiftlefter.config` row the earlier token grep produced
was a docstring mention, not a require, and the require-only edge list
does not carry it (the freshness guard pins that row as its live
anti-flap fixture).

## Verdict

**Sane.** No dependency cycles (the Clojure loader would refuse them), the
hub shape is as intended (invocation surfaces fan into runner; runner
orchestrates the engine; the engine consumes the language layer), gherkin
is a clean leaf (law 3 passes with zero violations).

## Method

The raw edge list, `source-ns -> target-ns`, from the repo root:

```bash
clojure -M -e "(require 'shiftlefter.arch-doc.freshness)
  (run! (fn [[a b]] (println a \"->\" b))
        (shiftlefter.arch-doc.freshness/require-edges \"src/shiftlefter\"))"
```

The extraction (`src/shiftlefter/arch_doc/freshness.clj`) reads each
file's `ns` form as data and walks its `(:require …)` specs (bare symbols,
`[lib :as x]` vectors, prefix lists), keeping `shiftlefter.*` targets — so
a docstring or comment that names a namespace is not an edge. The same
code runs inside the test suite (`shiftlefter.arch-doc.freshness-test`),
which compares the live edge count to the bold stamp in the header above
and fails naming the remedy: update the stamp (count and date), re-run
the extraction, regenerate this page. The earlier method — a
`grep -o "shiftlefter\.[a-z0-9.-]*"` over each file — counted qualified
names in prose and each file's own `ns` line too; its 525 rows
(2026-08-26) against 314 real edges (2026-08-30) is that noise, not a
relocation, and it is retired so a re-stamp cannot quote it again.

Cluster-level aggregate: `awk` the first path segment of each side, count
distinct arrows. Re-run after any relocation to verify the arrows moved.

## How this page stays true

This page is a mechanical projection of a live-maintained internal source,
regenerated — never hand-edited — by the derivation pipeline and
drift-guarded by the test suite: a hand edit here fails a test, and so
does a page that no longer matches its source.
