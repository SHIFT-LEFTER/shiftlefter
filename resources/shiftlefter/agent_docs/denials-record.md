# The Derived-Denials Record

The `denials` topic says what the matrix does. This one says what it
WRITES: the `:matrix` section of the run's data, key by key, every value
each key may take, what each means, and which combinations occur. Nothing
here is to be inferred: a value not in these tables does not exist in this
release, and a test holds every table to the code that emits it.

## Where the record rides

- **The `--edn` stream.** On a live run, on the summary form of the scope
  the matrix ran in — the LAST selected `setup.clj` group, or the one
  classic suite — as `:matrix`. That form's `:run/exit-code` folds the
  matrix's verdict in. On a dry run, on the one form that carries the plan
  (the group summary of a single-declared-group project; the invocation
  aggregate when the project declares more than one group), with
  `:status :planned`. When the matrix's group never reached its checks, a
  supplementary form `{:run/id … :group … :matrix {:status :not-run …}}`
  after the group forms (it carries no `:run/exit-code`: it is not a
  summary).
- **The HTML report.** The island's `:summary` carries the same map; the
  "Derived denials" section is rendered from it.
- **The JUnit file.** The `derived denials` suite is rendered from it: one
  test case per session and per check, the bounds as suite properties.
- **The console.** The `derived denials (run …)` block is rendered from it.
- **In process.** `shiftlefter.runner.core/execute!` returns it as
  `:matrix` on the result (classic path) or on the group's entry under
  `:groups`.

One shape for every path. A dry run and a live run differ by `:status`
and by the run half being present or absent — never by the shape of a key.

## Which half failed

A run's `:run/exit-code` is the worst of two verdicts: the scenarios' and
the matrix's. The record keeps them readable apart, without arithmetic:

| Question | Key |
|---|---|
| Did the scenarios pass? | `:run/scenario-exit-code` on the summary form (0, 1 or 4) — present only when `:matrix` is `:ran` or `:aborted`, the cases where the fold could differ; absent means `:run/exit-code` is the scenarios' alone |
| Did the matrix pass? | `[:matrix :result :exit-code]` (0, 1 or 4), or `:status :aborted` (4) |
| The run as a whole? | `:run/exit-code`, `:run/status` |

`:run/status` gains no value: 0 is `:passed`, 1 `:failed`, 4 `:degraded`,
as before. `:counts` is the scenarios' alone; no matrix check is ever a
scenario.

## The envelope

<!-- values: status -->
| `:status` | When | Carries |
|---|---|---|
| `:planned` | `sl run --dry-run` | the plan half |
| `:ran` | a live run executed the matrix | the plan half and the run half |
| `:skipped` | `sl run --skip-denials` | `:reason :filter`, `:text` |
| `:not-run` | the matrix's setup group never reached its checks (its `:start` or planning failed, a halt skipped it, it did not run) | `:reason`, `:text` |
| `:aborted` | the executor threw OUTSIDE any session (a session that dies is a row of its own, see `:sessions`) | the plan half, `:reason :exception`, `:text` |

`:group` — the `setup.clj` group the matrix runs or would run inside (a
string), `nil` on the classic path (no `setup.clj`).

<!-- values: reason -->
| `:reason` | With `:status` | Meaning |
|---|---|---|
| `:filter` | `:skipped` | `--skip-denials` was given |
| `:group-did-not-run` | `:not-run` | the group never started |
| `:group-skipped` | `:not-run` | a halt or an abort skipped the group before it started |
| `:group-planning-failed` | `:not-run` | the group's `:start` threw or its scenarios failed planning |
| `:exception` | `:aborted` | the executor threw before any result was recorded |

`:text` — the sentence the console prints for the same fact. An `:aborted`
record also carries `:error`, `:class` and `:frames` (the same shape as a
session's `:aborted`, below) for the throw that ended the matrix outside
any session.

The plan half: `:group :bounds :timing :sessions :pages :controls :checks
:summary :gaps :warnings :errors`. The run half: a session's `:status` past
`:planned` with its `:login` / `:unprovisioned` / `:unprovisionable` /
`:aborted`; a check's `:seen`, `:verdict` and marks; `:result`.

## `:bounds`

What the matrix does NOT measure — first on every surface. Names are the
project's own (region names, subject types), so the values are open:

| Key | Value |
|---|---|
| `:regions-no-door` | regions with no `:location` on any web instance (never visited) |
| `:components-no-door` | components (no door by design) |
| `:unmeasured` | pages with a door that `:allowed` never mentions — warned, never a failure |
| `:not-checked` | `[{:page :reason}]`, in file order — pages the author declared no check for, each with its reason in source (`:not-checked {"Checkout" "needs a cart; no cold door"}`, ruling S20); no check, no warning; printed on every surface as `pages declared not checked (reason in source)` |
| `:no-allowed-type` | pages declared `#{}` — every type denied; each denial check there carries `:nobody-let-in true` (S22) |
| `:address-only` | `[{:page :interface}]` — pages recognized by address alone (no landmark; cannot prove) |
| `:underivable-no-instance` | regions whose only door is parametric — no checks |
| `:unprovisionable` | subject types this release cannot run where they are declared: no session anywhere, or a session that is a gap known before the run (`:auth :costume`, a `:wears` layer, a recipe acting as a wearing persona), in type order |
| `:no-proving-page` | the sessions with a login and no proving page that are gaps (above) — for any other type it is a planning error before any record exists, so the entries here are always gap types |
| `:interfaces` | the web instances the plan enumerated over |
| `:interface-sentence`, `:object-sentence` | the two bounds sentences, verbatim: what interface is probed (web; the API is not) and the object level (not tested until the object axis builds) |
| `:flash-sentence` | what the matrix does not check, verbatim: `The matrix does not check for flashes: a page seen before its refusal is recorded when it is seen, and seeing none proves nothing; flash checks belong in explicit regression tests.` |
| `:scope` | the scope line, verbatim and the same on every surface — the last bounds line: `Page and control level. It shows what the page offers each user, not what the server would do if asked. It does not yet test whether one user can reach another user's data, and it does not test the API.` |
| `:circumstance` | the config's canonical circumstance map with its `:id`, or `nil` |

## `:timing`

Per instance, `{:deadline-ms :interval-ms :settle-ms :quiet-ms :sources}` —
the values the run used (or, on a dry run, would use): the verification
deadline a shown check looks to, the look interval, the settle time a
visit must hold an answer for, and the quiet period a refused control is
watched for after its page settles (sl-20ek: a constant, 5000, never from
config). `:sources` names the config rung each of the first three came
from.

## `:sessions`

One row per user type × instance that declares a `:session`, in declared
order, plus one row per type with no session anywhere. Keys: `:subject`,
`:interface` (`nil` for a type with no session), `:auth` and `:wears` as
declared, `:status`, and the one of `:login` / `:unprovisioned` /
`:unprovisionable` / `:aborted` the status calls for.

<!-- values: session-status -->
| `:status` | Meaning | Carries |
|---|---|---|
| `:planned` | a dry run; nothing opened | — |
| `:provisioned` | the browser was opened and, for a recipe, the recipe passed | `:login` |
| `:unprovisioned` | the declared login failed — the run fails (exit 1), unless the app never answered it or its browser could not be started (`:class :observation`: exit 4, like an unobserved visit) | `:unprovisioned {:kind :recipe :step :error :class :stage}` (`:step` for a macro only; `:stage :launch` when the browser itself never started) |
| `:unprovisionable` | this release cannot log the type in; counted by name, never a failure | `:unprovisionable {:kind}` |
| `:aborted` | the executor threw inside this session (not an observation failure) — exit 4; the matrix went on to the next session | `:aborted {:error :class :frames :at}` |

<!-- values: login-kind -->
| `:login :kind` | Meaning | Other keys |
|---|---|---|
| `:anonymous` | a fresh browser, `:auth :none` | `:ms` — the time to open it |
| `:macro` | the declared recipe macro ran and passed | `:recipe` (the macro's name), `:ms`, `:instance` (the instance it logged in on) |
| `:fn` | the declared login FUNCTION (`{:fn my.ns/login}`) was called with the fresh browser and returned without throwing (sl-tf6n) | `:recipe` (the symbol, as a string), `:ms`, `:instance` |

<!-- values: unprovisionable-kind -->
| `:unprovisionable :kind` | Meaning |
|---|---|
| `:costume` | `:auth :costume` — the costume layer arrives in 0.5.9 (sl-tewr) |
| `:costume-layer` | a `:wears` layer, beside any login — the costume layer arrives in 0.5.9 (sl-tewr); or the login recipe acts as a persona that wears a costume, with `:persona` and `:wears` naming it (the matrix opens only fresh browsers) |
| `:undeclared` | a `:session` with none of the above |
| `:no-session` | the type declares no session on any instance |

A dry run's record already marks a session that is a gap known before the
run (`:auth :costume`, a `:wears` layer, a recipe acting as a wearing
persona) `:unprovisionable` with the kind the run will give it (sl-pr19).

A failed `:fn` login is `:unprovisioned {:kind :fn :recipe :error}` — the
function threw (its message), or the symbol resolved to nothing — with
`:class` as for a macro when the throw carries a class or is a driver
answer the app never gave (`:observation`, exit 4).

`:unprovisioned :class` is the failing step's error class when the step
carried one — absent when the recipe did not bind at all:

<!-- values: error-class -->
| `:unprovisioned :class` | Meaning | The row reads |
|---|---|---|
| `:observation` | the app never answered the step (a navigation refused by the network, a dead driver): nothing about the app was observed; with `:stage :launch`, the login's browser could not be started at all (a capability provisioning failure: the driver missing or the wrong version) | `UNOBSERVED (the app never answered the login …)` or `UNOBSERVED (the browser could not be started …)`, `<error type="unobserved">`, exit 4 |
| `:assertion` | the app answered and the step's expectation missed (a wrong password: the welcome never came) | `UNPROVISIONED (fails the run)`, `<failure type="unprovisioned">`, exit 1 |
| `:sut` | the app answered with an error of its own | `UNPROVISIONED (fails the run)`, exit 1 |

`:aborted :at` is `{:page :subject}` or `{:control :subject}` — the check
in flight when the throw came, absent when the session died before its
first check. `:aborted :frames` is the top of the throw's stack, at most
eight `{:class :method :line}` frames (`:line` `nil` when unknown), with
ShiftLefter's own frames never trimmed away: when none of the top eight is
a `shiftlefter.*` class, the first one that is follows them. Read the
class and the first `shiftlefter.*` frame: ShiftLefter's own code there is
a framework bug to file, not an environment to rerun. A WebDriver
session's `:aborted :drivers` is `[{:capability :driver-port :driver-pid
:driver-alive?}]`: its own ChromeDriver at the moment of the abort, read
before the close. A session that died with "invalid session id" while its
ChromeDriver was `:driver-alive? false` lost its driver, not its page. A session the run's
interrupt reached before it started carries `:frames []` and says so in
`:error`. The session's results judged so far ride `:checks` with every
match `:vacuous :session-aborted`.

## `:gaps`

The gaps known BEFORE the run (sl-pr19): one entry per subject type and
reason, in check order, `{:subject :interfaces :kind :checks}` — the web
instances it is enumerated on and how many of the plan's checks it costs
(revisits not counted) — plus `:wears`, and `:recipe :persona` for a login
recipe that acts as a costume-wearing persona. Every surface says each
one as soon as it is seen: a `derived denials warning:` line at planning
(dry run and live, before any browser), a line under each summary and in
the HTML report — `3 checks not run: :reviewer wears a costume
(:reviewer-jacket); the costume layer arrives in 0.5.9`. A gap never
moves the exit code; its JUnit login case is `<skipped>`. `[]` when none.

<!-- values: gap-kind -->
| `:kind` | Meaning |
|---|---|
| `:costume` | `:auth :costume` — the costume layer arrives in 0.5.9 |
| `:costume-layer` | a `:wears` layer, or a recipe acting as a wearing persona — the costume layer arrives in 0.5.9 |
| `:no-session` | the type declares no session on any instance |

## `:pages` and `:controls`

The matrix table, pages and controls apart (as the counts are). A page
line: `{:page :recognition :landmark :any? :allowed :denied}`; a control
line: `{:control :any? :allowed :denied}`. `:allowed` is the declared
types in declared order; `:any?` says the line was `:any`; `:denied` is
`[{:subject :expected :interface}]`, one entry per distinct refusal the
line's checks expect.

<!-- values: recognition -->
| `:recognition` | Meaning |
|---|---|
| `:landmark` | every door of the page has a `:landmark` binding on its instance — a let-in visit can prove a login |
| `:address-only` | the page is recognized by address alone — a weaker grade that cannot prove |

## `:checks`

Every check of the plan, in session order (types in declared order,
instances sorted; a logging-in session's checks bracketed by its proving
pages). Keys on every check: `:check`, `:subject`, `:interface`,
`:expected`, `:expected-from`, `:expected-at`. A page check adds `:page`
and `:door` (the path opened); a control check adds `:control` and
`:on-page` (the page it is looked for on; `nil` when the type is allowed
nowhere). `:proves` and `:revisit` when they apply. After a run: `:seen`,
`:verdict`, and the marks that apply.

<!-- values: check -->
| `:check` | What is expected | Derived from |
|---|---|---|
| `:allowed` | the page recognized (`:expected :allowed`) | the type is in the page's `:allowed` set |
| `:denial` | a refusal class or a set of them | every other type at a page |
| `:shown` | the control rendered (`:expected :present`) | the type is in the control's `:allowed` set |
| `:refusal` | the element class (`:denied/absent` or the project's) | every other type at a control |

`:expected` is `:allowed`, `:present`, one declared denial class
(`:denied/redirect`) or a set of them (a `:cells` row that declared a set).

<!-- values: expected-from -->
| `:expected-from` | Meaning |
|---|---|
| `:allowed` | the `:allowed` line (an allowed or shown check) |
| `:cell` | a `:cells` row naming this page or control and type |
| `:default` | the file's `:default :expect` |
| `:subject-default` | the type's entry in `:defaults` (pages only) |
| `:element-default` | the file's `:default :element` (controls only) |

`:expected-at` — the line of the expectations file the expectation came
from (`nil` when the file carries no positions).

<!-- values: proves -->
| `:proves` | Meaning |
|---|---|
| `:first` | the session's opening proof: let in here means the login took |
| `:last` | the session's closing proof: let in here means the session survived |

`:revisit true` — the closing visit of a session with one proving page: the
same identity again, judged, excluded from every count. Absent otherwise.

`:nobody-let-in true` — on every denial check of a page whose `:allowed` is
`#{}` (S22): no declared type is ever let in, so the page itself is never
seen; the claim is about an ADDRESS. Every view prints the label `only the
refusal was seen: no user type is let in here` after the verdict. The
check still counts as a demonstrated denial when it matches. Absent
otherwise.

### `:seen`

What the browser showed.

<!-- values: outcome -->
| `:outcome` | Meaning | Other keys |
|---|---|---|
| `:named` | the visit was named by the settle rule (or the control was looked for) | `:answer`; a page visit: `:grade`, `:first-seen-ms`, `:settled-ms`, `:looks`, `:first-url`, `:last-url`, and `:flash {:landmark-seen-at :refusal-first-seen-at}` (ms from the visit's start) only when a visit named as a refusal was seen let in (or showing its landmark under a refusal, sl-i5a2) at an earlier look — what was seen, never how long the page was shown, and never a failure; a control: `:on-page`, `:visible-after-ms` (in ms from the page settle — every control on a page is looked for together, on that one clock: for `:present` when it was first seen enabled; for `:disabled` when it was first seen rendered; `nil` when absent), `:window-ms`, `:page-settled-ms`, `:looked-for-ms` (the time of its last look, from the settle), `:cycle-ms` (the longest poll cycle of the page's controls: every time above is good to about that) |
| `:unclassified` | the deadline passed with nothing named | `:unclassified {:reason …}`, `:elapsed-ms`, `:on-page` for a control |
| `:not-reached` | the control was never looked for: its page refused this type, or there was no page | `:reason`, `:text`, `:on-page`, `:refusal` (the class seen) |
| `:unobserved` | the browser's transport died mid-visit | `:error` |

<!-- values: answer -->
| `:answer` | Meaning |
|---|---|
| `:let-in` | the page was recognized (address and landmark) |
| `:present` | the control was visible and enabled at some look within the window — an enabled look wins at once |
| `:disabled` | the control was visible at the window's end and the browser reported it NOT enabled at every look that found it (S16): rendered, grayed out. The backend's own `enabled?`: the native disabled state on both backends; an `aria-disabled="true"` element reads disabled on Playwright and enabled on WebDriver — by design, each framework's own meaning (errata sl-d5c4) |
| `:absent` | the control was not visible at the window's end (never, or taken away) |

Or a declared denial class (`:denied/redirect`): its signature matched.
The rule for a control (Tower's pin P3 on sl-tf6n): any enabled look →
`:present` at once; otherwise the LAST look's state at the window's end.

<!-- values: grade -->
| `:grade` | Meaning |
|---|---|
| `:landmark` | the landmark was seen — this let-in can prove a login |
| `:address-only` | recognized by address alone |

<!-- values: unclassified-reason -->
| `:unclassified :reason` | Meaning | Other keys |
|---|---|---|
| `:nothing-declared` | no answer was ever seen | `:url` — where the browser was |
| `:never-settled` | answers came and went; none held a settle time | `:seen [{:at :answer}]` — the changes (an `:answer` of `{:landmark-and-refusal <class>}` is a look that showed both, sl-i5a2) |
| `:ambiguous-element` | a landmark or control matched two or more elements — the glossary's mistake, never read as absent (sl-jmks) | `:text` — the reference and the count |
| `:observation-failed` | a look at a landmark or control failed — a reference the resolver could not read, a driver answer that is not "no such element" (a Playwright timeout included, sl-59jn), a node stale at every look; never read as absent (sl-b2fz) | `:text` — the reference and what failed |
| `:landmark-and-refusal` | the page's own landmark AND an in-page refusal were both showing, at the page's door, and that held a settle time: never a demonstrated denial and never an escalation (sl-i5a2) | `:refusal` — the class that matched; `:url` — where the browser was; `:text` — `the page's landmark and refusal <class> were both showing` |
| `:page-lost` | the page a control group was looked for on no longer passed its own recognition (address and landmark, or address alone) at the group's last look; the window is discarded, crediting neither denial nor escalation (sl-t7l1) | `:url` — where the browser was; `:text` — the page and the address |

<!-- values: not-reached-reason -->
| `:not-reached :reason` | Meaning |
|---|---|
| `:no-page` | the type is allowed nowhere, so there is no page to look on |
| `:no-door` | the page to look on has no address on this instance |
| `:refused` | the page refused this type (`:refusal` says how) |

### `:verdict` and the marks

<!-- values: verdict -->
| `:verdict` | Meaning | Exit |
|---|---|---|
| `:match` | what was seen is what was expected | 0 |
| `:escalation` | a denial expected, let in — or a control expected absent, present | 1 |
| `:broken-entitlement` | allowed, refused — or a control expected shown, absent | 1 |
| `:class-mismatch` | a refusal of another declared kind | 1 |
| `:unclassified` | nothing named by the deadline | 1 |
| `:unobserved` | the transport died | 4 |
| `:not-reached` | the control was never looked for | 0 |

<!-- values: vacuity-reason -->
| `:vacuous` / `:caveat` | Meaning |
|---|---|
| `:never-seen-logged-in` | the session's opening proof did not match: the login was never shown to have taken |
| `:session-lost` | the closing proof did not match: the session did not survive the run (the `:vacuous-by` entry says where, S21) |
| `:session-aborted` | the executor's throw ended the session before its proof closed |
| `:nobody-saw-it-enabled` | a refusal control seen DISABLED that no allowed type's shown check saw enabled in this run (S16, pin P2): finding it proved the locator, not that the disabling is about who is looking |

`:vacuous` is on a MATCH of a session that failed its proof: the result
came back looking fine and does not count. `:caveat` is on a FAILING
result of the same session: the verdict stands (a failure is never
relabeled), with the note that the user was never shown to be logged in.
Allowed and shown checks carry neither. `:nobody-saw-it-enabled` is the one
vacuity that is not about the session: it is on a disabled match alone.

`:corroborated {:by [types]}` — on a matching refusal. For an ABSENCE: the
types whose shown check saw the same control rendered (enabled or
disabled — either proves the locator), on the same instance, within the
window the absence was looked through. For a DISABLED match: the types
whose shown check saw the same control ENABLED, any time in the run. Only
a corroborated refusal is a demonstrated control denial.

<!-- values: not-corroborated-reason -->
| `:not-corroborated :reason` | Meaning | Other keys |
|---|---|---|
| `:nobody-shown` | no type's shown check for this control matched in this run | — |
| `:late` | some type saw the control, but later than this absence was looked for | `:text` — "looked until 5.0 s after the page settled; the control appeared 6.4 s after it for member" (only with a deadline above the 5 s watch, sl-20ek) |

## Which combinations occur

| `:check` | `:expected` | `:seen :answer` | `:verdict` |
|---|---|---|---|
| `:allowed` | `:allowed` | `:let-in` | `:match` |
| `:allowed` | `:allowed` | a class | `:broken-entitlement` |
| `:denial` | class X or a set | X, or a member of the set | `:match` |
| `:denial` | class X | another class Y | `:class-mismatch` |
| `:denial` | any | `:let-in` | `:escalation` |
| `:shown` | `:present` | `:present` | `:match` |
| `:shown` | `:present` | `:disabled` | `:match` — shown, disabled (a Save button on an empty form; pin P1) |
| `:shown` | `:present` | `:absent` | `:broken-entitlement` |
| `:refusal` | an element class accepting `:absent` (`{:element-absent true}`) | `:absent` | `:match`, with `:corroborated` or `:not-corroborated` |
| `:refusal` | an element class accepting `:disabled` (`{:element-disabled true}`) | `:disabled` | `:match`, with `:corroborated` or `:vacuous :nobody-saw-it-enabled` |
| `:refusal` | an element class | the other of `:absent` / `:disabled` | `:class-mismatch` — refused the wrong way (a set of classes, or `:any-of`, accepts both) |
| `:refusal` | an element class | `:present` | `:escalation` |
| any | any | `:seen :outcome :unclassified` | `:unclassified` |
| `:shown` or `:refusal` | any | `:seen :outcome :not-reached` | `:not-reached` |
| any | any | `:seen :outcome :unobserved` | `:unobserved` |

`:vacuous` appears only with `:match` on a `:denial` or `:refusal` check;
`:caveat` only with a failing verdict; `:corroborated` and
`:not-corroborated` only on a `:refusal` with `:match`; `:proves` only on
an `:allowed` check of a logging-in session; `:nobody-let-in` only on a
`:denial` check.

## `:summary` and `:result`

`:summary` is the plan's counts, on every status that has a plan:
`:cells` (checks counted, the revisit excluded), `:allowed-checks`,
`:denial-checks`, `:element-checks` (shown and refusal together),
`:control-shown-checks`, `:exception-cells` (denials a human graded by a
row or a per-subject default), `:unmeasured`, `:not-checked`,
`:underivable-no-instance`, `:unprovisionable`, `:address-only-pages`.

`:result` is the run's numbers, `:ran` only:

| Key | Value |
|---|---|
| `:page-denials` | `{:of :demonstrated :vacuous :unobserved :not-run}` — `:of` is the PLAN's count, the same on every run (sl-tf6n); demonstrated = matching, not vacuous; unobserved = the app never answered (counted apart, never a finding); not-run = planned checks whose session never ran (unprovisioned, unprovisionable, aborted before them) |
| `:control-denials` | `{:of :demonstrated :not-corroborated :present :not-reached :vacuous :unobserved :not-run}` — `:of` the plan's; demonstrated = matching AND corroborated (an absence vouched for by a sighting, or a disabled control some allowed type saw enabled) |
| `:not-corroborated-by` | `[{:element :interface :reason :text}]` |
| `:controls-shown` | `{:of :shown :not-run}` — `:of` the plan's; a shown check seen disabled counts as shown |
| `:allowed` | `{:of :let-in :not-run}` — `:of` the plan's; not-run = planned allowed checks whose session never ran |
| `:failures` | `{:escalation :broken-entitlement :class-mismatch :unclassified :unobserved}` — non-vacuous failing verdicts by kind |
| `:vacuous-by` | `[{:subject :interface :reason …}]` — one per (type, instance, reason); a `:session-lost` entry adds `:proved-at` (the opener's page), `:failed-at` (the closer's) and `:since` (the pages and controls checked between them, in order — S21: what an app that logs out on refusal would have spoiled); a `:nobody-saw-it-enabled` entry adds `:control` |
| `:unprovisioned`, `:aborted` | session counts by status |
| `:unprovisionable` | how many TYPES have an `:unprovisionable` session row — the dry run's count of the same types |
| `:logins-unobserved` | how many of the `:unprovisioned` were logins the app never answered (`:class :observation`) |
| `:exit-code` | the matrix's own verdict: 4 when any visit was unobserved, any login unobserved or any session aborted; else 1 when a login failed or any non-vacuous check carries a failing verdict; else 0 |

## `:warnings` and `:errors`

The plan's own, as the planning stage reports them: each
`{:type :message :def-site …}`. `:errors` is always `[]` on a record —
a plan with errors is exit 2 before any record exists.

## How the record grows

Three paths, all additive; none changes an existing key's meaning or type:

1. a new MEMBER of a documented set (a new refusal kind's answer, a new
   verdict) — a new row in its table, in the same commit (the drift test
   holds the table to the code, both ways);
2. a new optional KEY on a check or a session (a label, a note) — absent
   until it applies;
3. a new KEY in `:bounds` (a new thing the matrix declares it does not
   measure).

A consumer reads the keys it knows and skips the rest; an unknown value in
a documented set means a newer release wrote the record. No key is ever
repurposed (the REPORTS.md rule).
