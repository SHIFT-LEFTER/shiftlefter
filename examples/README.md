# ShiftLefter examples — the on-ramp

Ten self-contained example projects, ordered as a learning path. The arc
follows ShiftLefter's two layers. **01 is the parser layer**: any Gherkin file,
no config, no step definitions. **From 02 on, every step is typed** — it binds
to a built-in or a `defstep` and is validated against the project glossary at
planning time, before anything runs. There is no mode to pick: a suite whose
steps bind to nothing is a planning result (exit 2), not a way of running.

## Running the examples

Two kinds of run command, depending on the example:

- **`sl …`** — examples 01–03, 07 and 09 use the installed CLI. The release zip puts
  `sl` on your PATH; **in a checkout of this repo, substitute `bin/sl`**
  (it runs the built jar — build once with `clojure -T:build uberjar`).
- **`clj -M:demo`** — examples 04–06 and 08 are mini-projects that pull the
  framework via `:local/root` and stand up their own fixture server. Run
  from the example's directory so its `sl/` project resolves.

Browser examples need a local ChromeDriver matching your Chrome. It is
found via PATH **or** `~/.shiftlefter/config.edn` (`:chromedriver-path`) —
see the root README's CLI section.

## The path

| # | Example | Teaches | Run | Needs |
|---|---------|---------|-----|-------|
| 01 | [`01-validate-and-format/`](01-validate-and-format/) | Parse, validate, and canonically format any Gherkin — a CI gate with zero setup | `sl fmt --check <file>` | nothing |
| 02 | [`02-browser-zero-code/`](02-browser-zero-code/) | A real browser test with zero custom stepdefs; `setup.clj` starts the bundled app it drives — fully offline | `sl run sl/features/` | ChromeDriver |
| 02b | [`02b-browser-multi-actor/`](02b-browser-multi-actor/) | Alice and Bob in separate browser sessions; the glossary declares who exists — fully offline | `sl run sl/features/` | ChromeDriver |
| 03 | [`03-custom-steps/`](03-custom-steps/) | Your first `defstep` — patterns, captures, context flow | `sl run sl/features/` | nothing |
| 04 | [`04-sms-2fa/`](04-sms-2fa/) | Cross-interface: browser + mock SMS in one scenario; `setup.clj` orchestration | `clj -M:demo` | ChromeDriver |
| 05 | [`05-nested-self-rooted/`](05-nested-self-rooted/) | Nested intent addressing — a self-rooted component mounted in two regions | `clj -M:demo` | ChromeDriver |
| 06 | [`06-nested-parent-anchored/`](06-nested-parent-anchored/) | Nested intent addressing — parent-anchored collections (the reused-card pattern) | `clj -M:demo` | ChromeDriver |
| 07 | [`07-custom-capture-kind/`](07-custom-capture-kind/) | Extend the framework: your adapter contributes a capture kind — evidence lands in the envelope and report | `sl run sl/features/` | nothing |
| 08 | [`08-parametric-regions/`](08-parametric-regions/) | Parametric named locations — `:name` segments and a trailing splat; `should be on Item` on a URL nobody typed, reached by affordance | `clj -M:demo` | ChromeDriver |
| 09 | [`09-derived-denials/`](09-derived-denials/) | Derived denials — declare who is allowed where once; every denial derived and checked in a browser as each user type; a three-role site built to be broken on purpose, one edit per verdict — fully offline | `sl run` | ChromeDriver |

Suggested order: top to bottom. 01–03 need no Clojure knowledge; 04 is
where you first write orchestration code of your own (02/02b ship a small
ready-made `setup.clj` you can read but don't need to touch); 05–06 and 08
are the intent-addressing deep end; 07 is the extend-the-framework
capstone — and, browser-free, it runs with nothing installed; 09 is the
access-control capstone, a declaration the run turns into a matrix of
denials and checks for you.

## Reference (not part of the path)

- [`svo-demo/`](svo-demo/) — a file-structure reference for SVO validation
  and for migrating **legacy plain-name steps** (`When Alice clicks …`) to
  the `:type/instance` model the path examples teach. The dry-run works in
  place (`sl run --dry-run sl/features/`); the stepdefs are deliberate stubs,
  so there's no browser demo to run — see its README.
