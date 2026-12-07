# The Execution Lifecycle

Every run is two phases: PLAN, then EXECUTE. `sl run --dry-run` is phase one
exposed — the same plan every run computes, stopped before anything executes.

## The plan phase

Guarantees (structural truth): every structural name resolves; every step is
a known frame; every consumed `{binding}` has a producer; every matcher
compiles; each scenario's hook firing list is resolved from its `@hook=`
tags (and printed under `--dry-run`); plan-shape lints run (a `setup.clj`
group matching no features = error, duplicate group labels = error, the same
feature in two groups = warning). Tag filtering happens at planning time —
deselected scenarios are never bound. Planning does not promise any
assertion passes.

**Derived denials, the plan half.** A project with `sl/expectations.edn`
beside its config (a sibling, fixed name, like `setup.clj`) declares who
is allowed at which page and what should happen to everyone else who
arrives there: a page-keyed `:allowed` section (`"Editor" #{:member
:admin}`, `:any` for every declared subject type, `#{}` for nobody), a
mandatory fail-closed `:default`, the project's own denial classes with
their browser-observable signatures, and sparse rows for what differs from
the default (a graded class for a page × type). A control may be a key in
`:allowed` too (`"Nav.newArticle" #{:member}`): who is shown it is declared,
and everyone else gets a refusal check by the `:element` default. The
allowed set is declared, never read off the scenarios: a scenario's
subject label says who the agent is in the world, not what the system
recognizes the session as, so the planner never reads a feature file. The
plan phase validates the file (an unknown page, subject or class, `:expect
:allowed` anywhere but the `:allowed` section, a type both allowed and
denied on one page, a duplicate row, a missing default, a `:region-visible`
naming a region with neither an address nor a landmark, or the words
`:allow` / `:grant` / `:permit` / `:policy` as keys anywhere = planning
error naming the file and line) and enumerates every pair: for each page
`:allowed` mentions, an ALLOWED check per allowed type (arrive, expect the
page recognized) and a DENIAL check per other type, plus the declared
presence checks. A page with a door that `:allowed` never mentions is
UNMEASURED — named, warned, never a failure.

Who each subject type IS to the browser is declared on the type in the
subjects glossary, keyed by interface: `:session {:web {:auth …}}` where
the key is a configured interface instance or a type (its default
instance) and `:auth` is `:none` (anonymous), `{:macro "name"}` or `{:fn
my.ns/login}` (a recipe), or `:costume` (the profile the type `:wears` is
already logged in). `:wears` by itself is a layer — the saved browser
profile the session starts from — and says nothing about login: beside a
recipe it means start from the profile, then run the recipe; alone it
means no login declared, so the type is unprovisionable, counted by name,
never treated as anonymous. The session key is also where the type exists:
a type is enumerated only on the instances it names (an always-printed
`sessions` table shows every type × instance and how it logs in). The flat
`:session {:auth …}` form, `:auth :costume` without a type-level `:wears`
(a persona's `:wears` does not count — the matrix logs in as the type),
and a declared costume worn on another instance than its `:costumes` entry
names are planning errors naming the glossary line.

A page declares its LANDMARK on the intent — `:landmark :publish`, one of
its own elements or a set of them — and is recognized when its address
matches AND the landmark is visible; with none it is recognized by address
alone, a weaker grade (`address-only`) the plan shows and that cannot
prove a login. The grade is per door: a landmark element with no binding
for an instance makes that door address-only. Scenario steps (`should be
on`) do not consult the landmark; their behavior is unchanged. For each
type that logs in, its PROVING pages are the pages it is allowed on at
landmark grade where every anonymous type on the same instance is denied —
the proof that the login took is the difference between two checks already
in the plan. The plan orders that type's checks as a bracket: one proving
page first, its denial and element checks, its remaining allowed pages,
a proving page last (a type with one proving page visits it again). A type
with a login and no proving page is a planning error (exit 2, dry run and
live alike) naming the type and the fix — the page that would prove it
with a landmark, or that no anonymous type is declared on its instance.

`--dry-run` prints that plan after the ordinary one, leading with what it
does not measure (regions with no door, unmeasured pages, address-only
pages, parametric-only doors, subjects it cannot provision, web only,
object level untested), then the sessions table,
the matrix one line per page with its recognition grade, the checks in
session order with the proving marks, and a summary counting allowed,
denial and element checks apart beside the address-only pages; `--edn`
carries it as `:matrix` — the same RECORD a live run fills in, with
`:status :planned` (topic `denials-record`). `--skip-denials` builds no
plan and says so on every surface.

**Derived denials, the run half.** A live run EXECUTES that plan after the
scenarios — inside the last `setup.clj` group before its `:stop` (the app
is still up), or after the one suite — in fresh browsers no scenario
touched, in the interface's own settings (headless only when the interface
sets it): one per user type, anonymous or logged in by its declared
macro recipe (a recipe that fails fails the run). Each check opens its
page, names the visit by the settle rule (refusal kinds first, then address
plus landmark; the same answer at two looks a settle time apart; else
unclassified) and judges it; a type's denials count only if it was let into
a proving page first and last. Controls are looked for on a page the type
was let into, one visit per page; an absent control counts as a
demonstrated denial only when some type's "shown" check for it matched in
the same run (a wrong locator is absent for everyone). The matrix runs
inside the scope's report stage, before its run-end, so ONE record — the
`:matrix` section — reaches every reporter: the `--edn` summary form of
that scope carries it and folds its verdict into `:run/exit-code` (the
scenarios' own code stays beside it as `:run/scenario-exit-code`), the
HTML report renders a section from it, the JUnit file a `derived denials`
suite, and the console block prints from it after the ordinary summary,
bounds first. A session the executor's own throw ends is `ABORTED` and the
run exits 4; the scenarios' reports are still written in full. The whole
of it — the file, the signatures and the guard, the three bins, vacuous,
the result, the three surfaces, the skip flag, the exit code — is the
`denials` topic; the record key by key is `denials-record`.

The plan phase never invokes `:start`, `:stop`, or hooks, and never
captures. `setup.clj` IS `load-file`'d so the plan is knowable — keep its
top level pure; side effects belong inside `:start`. Custom adapters stay
visible to this phase via the group's `:adapters` declaration (pure data,
the delta vs the default registry): the preview binds against the declared
shapes, and the registry `:start` returns is verified to match them
(mismatch = planning error `:setup/registry-mismatch`; an undeclared
returned registry is a deprecated shape that warns). The returned registry is
laid over the built-in adapters by name, so a built-in can be replaced and
never removed: the adapters `sl orient` lists are the adapters the run has.

## The execution weave

```text
group (declared order, one at a time)
  :start                      ← the world starts here, not earlier
                                (its registry verified against :adapters)
  parse + compile             ← against the group's adapter registry
                                (declared data, live factories)
  scenarios (parallel-capable)
    Before hooks              ← no capabilities yet
    capability provisioning   ← browsers launch here
    steps
    After hooks               ← capabilities still live
    capability cleanup
  :stop                       ← in a finally — even when scenarios failed
```

**Waiting for a server inside `:start`.** The JVM resolves a hostname to a
list and connects to the FIRST address only; `localhost` is `127.0.0.1` then
`::1`, and dev servers often bind one family alone (`ng serve` binds
`[::1]`), so a hand-written probe says "down" while the browser connects
fine. Use the optional helper instead of writing the fallback:
`(shiftlefter.readiness/wait-for "http://localhost:4200/" {:deadline-ms
60000})` dials every address of the host until one answers, returning
`{:address :url …}` (`:address` the literal that answered, e.g. `::1`;
`:url` your URL unchanged, so its TLS name, Host header and browser origin
are the ones you wrote) or throwing a setup error that names every address
tried and each refusal. A URL needs its scheme (`localhost:4200` is refused
with "add http://"); a host with an underscore (`http://app_web:4200`) is
fine. Never a default; nothing in the framework calls it. `sl doctor`'s
`:base-url-families` probe reports which family a configured `:base-url`
answers on, for a loopback host only (doctor dials nothing remote).

Without `setup.clj` there is one implicit suite, no `:start`/`:stop`, same
scenario weave. Befores run before provisioning (they see no capabilities; a
broken seed hook fails before browser-launch cost). Afters run after steps,
before cleanup (capabilities still live), unwinding in strict LIFO order of
the Befores that ran. Every hook that runs is stamped in the scenario
envelope.

## Failure semantics by stage

- Planning failure (unresolved name, unknown frame, consumed binding without
  a producer, unknown `@hook=`, broken plan shape) → exit 2, nothing executes.
- Empty selection (a tag filter matching 0 of N, feature files with no
  scenarios, CLI paths narrowing every group away) → exit 2, checked before
  any `:start` runs; the record carries counts and what was searched. A dry
  run's exit 0 requires a nonempty selection too.
- `:start` throws or returns a malformed shape → group-local planning
  failure; the group is skipped, other groups still run. Half-started state
  is user-owned — the framework can't know what half-started.
- Before hook throws or returns a non-map → scenario `:error` (never
  `:failed`), steps skipped, only succeeded frames unwind.
- Capability provisioning fails → scenario `:error` — same family as a hook
  throw (broken harness ≠ broken app); Afters still unwind, WITHOUT
  capabilities.
- Step fails → scenario `:failed`; `:on-failure` capture fires at that
  instant, before Afters.
- Step throws with `:error/class :observation` (the witness went dark — no
  answer existed: refused, transport timeout, DNS) → scenario `:error`,
  counted `unobserved` (disjoint from the harness's `error` bucket), exit
  4; the step stays `:failed` with the class on its error. The other two
  classes (`:sut` = the app answered WITH an error, `:assertion` = the app
  answered and missed) are recorded and rendered only — scenario `:failed`,
  exit 1. Absent key = unchanged behavior. Builtin SMS/browser adapters
  ship classified; tag your own adapter's throw at its catch site — the
  class is read when that throw reaches the STEP; hook, provisioning and
  capture throws are the harness bucket (`error`), never `unobserved`.
- `{:runner {:halt-on-observation-failure true}}` (default off) → after an
  observation-class scenario, no further scenario STARTS; in-flight ones
  (`--max-parallel`) finish and keep their verdicts, everything unstarted
  (incl. the `@serial` tail) is `skipped`; the summary says `halted after
  scenario N (<name>): observation failure` and the EDN summary carries
  `:halted {:after-scenario N :scenario "<name>"}`. Exit 4 either way.
  The key is `false` | `:group` | `:run` (`true` = `:run`): with `setup.clj`
  groups, `:run` skips every group not yet started (its `:start` never
  runs; the invocation aggregate carries the `:halted` record and the
  skipped groups' rows say `:run/status :skipped`), `:group` halts only the
  group that went dark.
- Ctrl-C (or `sl daemon abort`) → the run **aborts, exit 4**: nothing new
  starts, a running scenario stops at its next step boundary, Afters +
  cleanup + `:stop` still run, every report is written; unrun scenarios are
  `held` (`:held {:reason :aborted}`, counted under `:held`) and the summary
  carries `:halted {:reason :aborted :after-scenario N}`. A second Ctrl-C:
  cold = the crash row (exit 3); warm = the client detaches (130) and the
  daemon finishes the unwind.
- ShiftLefter's own code throws (a runner crash) → **exit 3**, record
  first: the exception, its stack, the crashed scenario and every in-flight
  scenario with its step are written before anything is cleaned up (the
  `sl-crash` JUnit suite, the HTML crash line, stderr). Then every running
  scenario stops at its step boundary, runs its Afters and browser clean-up
  (the crashed one's too), and the runner waits up to 30 s — a ceiling
  that ends as soon as they finish — before exiting; whatever still runs is
  named in the record and interrupted. Those scenarios read as
  *interrupted*, never as failed; the group's `:stop` runs after the wait.
  Clean-up is best effort: if the environment looks wrong afterwards,
  reset it.
- After hook throws or its attachments claim is malformed → scenario
  `:error` even when every step passed. One failing After doesn't stop the
  unwind.
- Capture infrastructure fails on an otherwise-green scenario → scenario
  `:error`, capture-attributed; an already-red scenario keeps its status and
  the ref records the miss.
- `:stop` throws → reported (console + envelope), exit code unchanged: the
  exit code is this run's verdict, already earned by the time teardown runs;
  environment damage is the NEXT run's planning input — which is what the
  dirty-teardown marker is (written now, announced at the next run's start,
  then cleared).
- Any scenario `:error` → exit 4 (run degraded: the harness broke or the
  observation channel went dark — the run proves nothing about the app for
  that scenario), distinct from exit 1 (a scenario failed). Exit 4 is not
  an acquittal: red, blocking; only the indictment of the app is withheld.
- Exit codes aggregate worst-wins across groups: 2 > 4 > 1 > 0. 0/1 are
  verdicts about the app; 2/3/4 are three ways the run failed to be a
  measurement (your request / SL's code / the observation channel).

## Attaching to a running app

The Playwright backend can drive a Chromium, or a desktop app built on
Electron, that is ALREADY RUNNING, instead of launching a browser. Start
the app with its debugging port open (`--remote-debugging-port=9333`) and
name the address on the interface:

```clojure
;; sl/shiftlefter.edn
{:interfaces {:app {:type :web
                    :adapter :playwright
                    :config {:cdp-endpoint "http://127.0.0.1:9333"}}}}
```

`setup.clj` is where the app starts and stops: `:start` launches it and
waits for the port, `:stop` ends it (`:stop` runs in a `finally`, see the
weave above).

```clojure
;; sl/setup.clj
(ns setup)

(defn- answering? [port]
  (try (slurp (str "http://127.0.0.1:" port "/json/version")) true
       (catch java.io.IOException _ false)))

(defn- start-app [_config]
  (let [app (.start (ProcessBuilder. ["/path/to/the-app" "--remote-debugging-port=9333"]))]
    (loop [tries 100]
      (cond (answering? 9333) nil
            (zero? tries) (do (.destroy app)
                              (throw (ex-info "the app never opened port 9333" {})))
            :else (do (Thread/sleep 200) (recur (dec tries)))))
    {:stop (fn [] (.destroy app))}))

(def setups
  [{:label "app" :start start-app :features ["features/"]}])
```

What to expect:

- **Don't use derived denials on an attached interface.** The matrix gives
  each user type its own fresh browser; here every type would share the one
  running app, so its results mean nothing. Not refused yet.
- **Each scenario connects and disconnects; the app stays up.** Nothing is
  relaunched or reloaded between scenarios, so whatever one scenario left
  (a dialog, a logged-in user, a half-filled form) is what the next one
  finds. Resetting state is the suite's job: a Before hook, or steps.
- **A scenario may begin with a click.** The app already shows a page, so
  no "opens the browser to" step is needed.
- **The app keeps its own color scheme.** An attached run sees and
  photographs the app in the scheme its user has (dark stays dark). A
  browser the run launches is always light, Playwright's default. One
  limit: at each connect Playwright applies its light default before
  ShiftLefter can take it off, so a dark app turns light for a moment
  (about 35 ms, measured) at the start of each scenario.
- **With one window open, steps run on it.** With several open, say which
  one first; see "An app with several windows" below.
- **One user per endpoint, per interface.** A second subject on the same
  interface in one scenario is refused (`:cdp/already-attached`): both
  would act in one app window.
- **Scenarios on it run one at a time**, whatever `--max-parallel` says
  (the notice line counts them under `cdp-attach`).
- **Launch settings are refused beside it** at planning (exit 2):
  `:headless`, and `:adapter-opts` `:browser-type`, `:channel` and
  `:headless`. The app is already running, so none of them would do
  anything. A costume cannot be declared on such an interface either.
- **Playwright only.** On an `:etaoin` interface the key is a planning
  error that says so.
- The app's Chromium may be older or newer than the one Playwright ships.
  Attaching is measured against Chrome 147 to 158 with Playwright 1.65.

To run one suite against two installs of the app, keep one config and let
`setup.clj` choose the executable from an environment variable.

### An app with several windows

A desktop app often has several windows (a main one, a panel, an overlay),
each with the same title, opened and closed as the app is used. Their
order is not stable, so name a window by its **address**:

```gherkin
Background:
  When :user/alice switches to the window whose address contains '/panel'

Scenario: the main window, whatever screen it is on
  When :user/alice switches to the window whose address matches /#\/(settings|login)?$/
```

- `contains '<text>'`: the address contains the text. `matches /<regex>/`:
  the regex is found somewhere in the address; anchor it with `^` and `$`.
- **The step waits** for exactly one open window to fit, up to the
  interface's verify deadline (3 seconds unless `:timing` says otherwise).
  If none fits by then, or several still do, the step fails and lists
  every open window's address.
- **The choice is remembered by its rule.** If the app closes that window
  and makes it again (signing out and back in), the next step finds the
  new one by the same rule; no second switch step is needed. While the
  window stays open it stays chosen, whatever its address becomes.
- **An attached app refuses to guess.** With several windows open and none
  chosen yet, every step fails at once with the open addresses and the
  step to write: `the app has 4 windows open: …; say which with 'switches
  to the window whose address contains ...'`. A Background is the usual
  place for the switch.
- The step brings the chosen window to the front.
- `switches to the next window` still works and also counts as choosing,
  but it follows the app's window order.

The two steps work on any Playwright interface, launched or attached (a
sign-in popup, a link that opens a new tab). They are **Playwright only**:
on the WebDriver backend the step fails with `switching to a window by its
address is Playwright-only; set :adapter :playwright on the interface`.
Reading another window's address there means visiting it, which moves
focus and dismisses an alert open on it.

## Parallelism

Groups are sequential (declared order). `--max-parallel N` is
scenario-grain within one process (default 1; results identical to a
sequential run — only wall-clock changes). Exclusive scenarios run one at a
time after the parallel batch: `@serial`-tagged, scenarios carrying a
`:requires-serial` hook (reports show the derived `@serial` with the hook
named), and costume-wearing, attached-interface (`:cdp-endpoint`) or
shared-impl-interface scenarios (notice line says so). There is no built-in CI-level suite sharding.

## Capture timing

`:on-failure` captures at the failing step's instant — before Afters —
across every live capability. `:every-step` captures once per step,
following the acting subject. Console capture is a destructive drain: per
step under `:every-step` (each file holds exactly the entries since the
last drain, plus a final tail sweep), once post-steps under `:on-failure`,
before any After runs. Capture cost is recorded on the ref
(`:attachment/duration-ms`) and never pollutes step durations. Dry runs
never capture.

## The run seed

Every invocation gets ONE seed (positive 64-bit long, decimal): `--seed N`
beats config `:runner {:seed N}` beats generated. Any seed the runner
printed is accepted back; anything else in the config (`-8`, `0`, a
string) is a planning error, exit 2 — a run reproducing a seed never
quietly runs with another. Recorded always —
`:run/seed` in every group's `--edn` summary, `:seed` in run-ctx, the HTML
header, one stderr line (`run seed: N`). One deliberate exception: the
daemon's busy-reject summary (exit 2, nothing ran) carries no `:run/seed`
— nothing was seeded. The framework draws no randomness
from it; it is handed to user code: hook payloads carry `:seed`, step
`ctx` carries `:seed`, and `:start` receives a `:seed` key on its config
argument. Need several independent streams? Derive:
`(bit-xor seed (hash scenario-id))` — the documented convention, not
framework code.

## Consuming the run record

The run record = the `--edn` stdout form stream (redirect it — no summary
file is written) plus the run-directory bytes. The summary's top-level
`:attachments` index is the authoritative evidence walk (green-run evidence
appears only there); `:failures` entries carry their own refs inline for
join-free triage — same refs, deliberate duplication. `:run/seed` on every
summary is the run's seed — rerun with `--seed <that value>` to reproduce
user-code randomness. In a multi-group run each group's summary carries
`:group/label` + `:group/index` (join by index, not stream order — the
index is the group's DECLARED position, so under CLI narrowing the numbers
keep their declared values and may have gaps), and one
final `:invocation/exit-code` form carries the suite verdict — read it if
present, else the lone summary's `:run/exit-code`. Building a custom
rendering from the record: `docs/REPORTS.md` (contract + runnable recipe).

Related topics: `hooks` (registration, payloads, attachments claim),
`layout` (which files attach user code, what the framework writes).
