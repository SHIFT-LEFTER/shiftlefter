# ShiftLefter Agent Overview

This is packaged agent doctrine for ShiftLefter: concise operating guidance an
agent can read straight from the release artifact, offline, without the project's
private docs. Each topic is a focused subread; `sl agent-doc --list` names them.

ShiftLefter turns Gherkin requirements into executable checks. The stable loop is:
author accepted vocabulary, write feature steps against that vocabulary, validate,
then run. Do not silently invent accepted project truth.

Core commands:

- `sl agent-doc --list` lists packaged doctrine topics.
- `sl agent-doc <topic>` prints one topic.
- `sl orient` orients you in a project: resolved context, diagnostics on the
  project's own truth (config, glossaries, step files, stepdefs against the
  glossary, macros, setup declarations), validate/run commands, and pointers
  to these topics. It does not read your features — `sl run --dry-run` is the
  gate for them.
- `sl doctor` probes the MACHINE (orient's machine-side counterpart):
  chromedriver↔Chrome version lockstep, `~/.shiftlefter/config.edn` validity,
  extra-dependency adapters present when configured, daemon health, orphaned
  chromedriver processes, `sl/lib` jar sanity, `lsof` when a costume is
  declared (costume custody's owner check needs it). `sl doctor --list` prints
  exactly what is and isn't checked; `--edn` is machine-readable. Exit 0 =
  healthy, 1 = issues found. When runs fail for machine-shaped reasons
  (browser won't start, versions drifted), run doctor before debugging.
- `sl glossary` lists the RESOLVED vocabulary (subjects, verbs, objects) with
  per-entry provenance; `sl explain <name>` resolves one name — kind, def
  site, frames, per-interface bindings including missing ones. See the
  `resolution` topic.
- `sl run <path>` executes features.
- `sl run <path> --dry-run` binds every step without executing — the cheap
  validation pass to run before a real browser run. Add `-v` for the step
  plan on stderr (`plan:` — per scenario, each step → the resolved
  `:subject :verb [:frame] object via :interface` and the stepdef's
  `(file:line)`; expanded macro steps indent under their call); `-vv` adds
  each stepdef's pattern source on a `pattern:` sub-line, the detail for
  debugging a stepdef collision; under `--edn` the summary
  always carries `:plan`, the same listing as data, with `:step/resolved`
  on every bound step (`:interface-type` joins it to `sl explain`'s
  vocabulary) and `:step/macro` provenance on wrappers and expanded steps.
- `sl run <path> --tags TAGS` / `--skip-tags TAGS` runs a tagged subset
  (comma-separated, repeatable; `@` optional; include is OR, exclude wins;
  feature/Rule/Examples-block tags inherit per Gherkin). Filtering happens at
  planning time: deselected scenarios are never bound, and counts/JUnit/EDN
  reflect only the selection. `--dry-run` plus a filter previews the selection
  (console appends `; M filtered out by tags`; EDN gains a `:filtered-out` key).
- `sl run <path> --junit-xml PATH` also writes a CI-ingestible JUnit XML report
  (config mirror `[:runner :report :junit-xml]`; the flag wins). It rides
  alongside console/EDN. In a single-group run the XML holds a
  `<failure>`/`<error>` iff the run's exit code is nonzero, and a planning
  error (exit 2) writes no file; in a multi-group run (setup.clj, N>1) the
  file covers only the groups that ran and can be all green beside exit 2 —
  so gate CI on the process exit code, not the report's presence or
  greenness (see ERRATA E009).
- A project with `sl/expectations.edn` runs its derived-denials matrix after
  the scenarios, and the result is in every report: `--edn` carries the
  record as `:matrix` on the summary form (the `denials-record` topic is its
  reference; `:run/exit-code` folds the matrix in, `:run/scenario-exit-code`
  is the scenarios' alone), the JUnit file gains a `derived denials` suite,
  the HTML report a section. `sl run --skip-denials` runs the scenarios
  alone and every surface says the matrix was skipped by the filter.
- `sl run <path> --html PATH` also writes a self-contained HTML run report
  (config mirror `[:runner :report :html]`; the flag wins). One file, no
  external requests — open it via double-click/`file://`, attach it to CI
  artifacts. Its embedded EDN data island (script type `application/edn`) is
  machine-readable: the full run-ctx + per-scenario envelopes, greppable and
  `edn/read-string`-able straight out of the file. Renders with JavaScript;
  without JS the island is still readable via view-source. Very large runs
  (thousands of scenarios) build a big DOM and will scroll sluggishly.
- `sl run <path> --capture kind=policy,…` captures artifacts into the run's
  results directory (config mirror `[:runner :capture]`; the flag wins as a
  whole value; a policy other than `never`, `on-failure` or `every-step`,
  in the flag or the config, is a planning error). Kinds are adapter-contributed — both browser backends
  (`:etaoin`, the default, and `:playwright`) provide `screenshot`,
  `console`, `page-source`. `console` reads the browser's own log under
  WebDriver and a ShiftLefter-kept buffer under Playwright (the newest 1000
  messages per browser; drops are the file's first line) — docs/hooks.md
  has the differences. A configured
  kind supported by none of a group's adapters gets a per-group plan-time
  warning (`:capture/adapter-unsupported`, visible in dry-run previews);
  policies are `never` (default),
  `on-failure` (fires at the failing step's instant, capturing ALL live
  browsers), `every-step` (the film strip: one capture per step, following
  the acting subject; no-SVO steps capture all live). Console is a
  destructive drain: per-step under `every-step` (each file holds exactly
  that step's entries, plus a final tail sweep), once post-steps when red
  under `on-failure`; Chrome/Edge only, other drivers no-op. Refs render as
  attachments in the human report surfaces (HTML, JUnit, console) and the
  `--edn` summary carries them all in its top-level `:attachments` index
  (docs/REPORTS.md § The machine-record contract). A capture-infrastructure failure on an
  otherwise-green scenario flips it to `:error`, capture-attributed —
  check `:data {:kind … :capability …}` to triage "all N errors are
  capture-attributed; ship, fix harness". Capture time never pollutes step
  durations. Dry runs and config-less runs never capture.
- `sl run <path> --max-parallel N` runs up to N scenarios concurrently (config
  mirror `[:runner :max-parallel]`; the flag wins; default 1 = sequential).
  Results and console output are identical to a sequential run — only
  wall-clock changes. Scenarios tagged `@serial` are exclusive: they run one
  at a time after the parallel batch (a feature-level `@serial` marks each
  scenario individually, NOT the feature as an atomic block). Scenarios that
  wear costumes, use an interface attached through `:cdp-endpoint`, or touch
  a shared-impl interface are auto-serialized the same way (a notice line
  says so).
- `sl run <path> --step-delay 800ms` paces a run for a person watching: every
  step that ran (passed, failed or pending; each step of a macro) ends with
  the pause (config mirror `[:runner :step-delay-ms 800]`, an integer in ms;
  the flag needs its unit, `ms` or `s`, and wins; `0ms` turns a configured
  pace off). Step `:duration-ms` leave the pause out; scenario durations are
  wall clocks and hold it, so a paced record carries `:run/step-delay-ms`
  (also the HTML header, a console line, a JUnit property). Not paced: the
  derived-denials matrix, hooks, a dry run. Headless runs pause too. Never
  pace a run whose timings you will compare against an unpaced one.
- `sl fmt --check <path>` checks that features parse and match canonical formatting.
- `sl verify` is a framework-development tool: in a consumer project it prints a
  notice to stderr and exits 2 (the un-runnable-invocation code — never a silent
  green in CI). Use `sl orient` to check the project and `sl run --dry-run`
  to check the features against it.

`sl orient --edn` dumps the entire project projection as one EDN value — the
machine-readable feed for a planning or disposable sub-agent reasoning over the
project's whole shape (coverage, negative space) rather than editing it.
The value's `:not-checked` key says what orient did not look at:
`[{:what :features :gate "sl run --dry-run"}]`. `:status :ok` is a verdict on
the project's config, glossaries, step definitions, macros, setup
declarations, `hooks.clj` and `expectations.edn`, never on the features; the
dry run is the gate for those. A fact that needs no feature (a config error,
an adapter whose dependency is not on the classpath, a `hooks.clj` that does
not compile, an invalid `expectations.edn`) is reported the same by `sl
orient` and by the run: both call the same project check.
`sl orient` exits 0 when the project checks are clean, 1 when the
projection's `:status` is `:error`, and 2 when it cannot tell which project
it is in. The exit code is the same with and without `--edn`; `--edn` prints
the whole value either way.

Costume custody (projects using `:wears`): the wardrobe
(`.shiftlefter/wardrobe/`) holds live credentials — a costume is as sensitive
as the user's own browser profile. It is gitignored; never commit, copy, or
surface its contents, and it should be excluded from sync/backup tools. While
a costume is worn, its session is drivable by any local same-user process
(attachment is Chrome's debug port — structural). Recommend `sl costume
destroy` for costumes no longer in use.

Read next:

- `sl agent-doc authoring`
- `sl agent-doc grammar`
- `sl agent-doc vocabulary`
- `sl agent-doc examples`
- `sl agent-doc builtins`
- `sl agent-doc locators`
- `sl agent-doc diagnostics`
- `sl agent-doc sieve`
