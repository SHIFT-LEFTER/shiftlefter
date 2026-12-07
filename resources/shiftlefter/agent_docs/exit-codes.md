# Exit Codes

The `sl run` exit code is a claim about what the run proved. This is the
decision procedure; the reasoning lives in `docs/architecture/exit-codes.md`.

## The table

| Code | Status | Meaning |
|---|---|---|
| 0 | `:passed` | Existential pass: ≥1 scenario selected, every selected scenario ran to a tolerated outcome, none failed or errored (pending tolerated only under `:allow-pending?` — the counts still confess). |
| 1 | `:failed` | ≥1 scenario `:failed` — the app answered and the answer missed the expectation (including `:sut`-classed errors: the app answered *with* an error; and a declared identity that read wrong under `:identity-drift :error` — the control found is not the control declared, class `:assertion`). Or pending under strict mode. Or a stale `@blocked` claim (XPASS: a `@blocked=REF` scenario passed — the test's claim about the app is what is wrong; still a failing corpus). |
| 2 | `:planning-failed` | Invalid before execution: config/parse/discovery/binding errors, an un-runnable invocation, an empty selection. Pre-execution exclusive — nothing ran. |
| 3 | `:crashed` | Runner crash — an uncaught throwable in ShiftLefter's own code, including one that escapes a scenario's execution machinery (never a scenario verdict; the same exit at every `--max-parallel`, and the crash names the scenario). Anywhere; wins over everything. |
| 4 | `:degraded` | ≥1 scenario `:error` — either the harness's own machinery broke (hook throw, capability provisioning, capture; counted `error`) or a step's adapter classified its failure `:observation` — no answer existed (counted `unobserved`). The verdict about the app is unavailable for those scenarios. |

Precedence: 3 anywhere; 2 pre-execution exclusive per `setup.clj` group;
during execution worst wins, 4 > 1 > 0; across groups the suite
aggregates worst-wins: 2 > 4 > 1 > 0. A suite-level 2 means at least one
group's request was never runnable — earlier groups' evidence is real and
in the report; gate on the exit code, not the report. Under `--edn` a
multi-group run also says this in the stream: each group's summary carries
`:group/label` + `:group/index`, and one final aggregate form carries
`:invocation/exit-code` — the suite verdict, readable without the process
exit (absent in single-group streams, where the lone summary's
`:run/exit-code` is the verdict; absent on a crash).

## What to do on each exit

- **0** — the app met every expectation checked. Done.
- **1** — the app answered and at least one answer was wrong. Debug from
  the report's failure evidence.
- **2** — nothing ran for that group. Fix the invocation, the config, or
  the spec's symbols. Absence of exit 2 is not evidence the spec is
  valid — a fresh element-not-found at runtime (exit 1) may be glossary
  rot or app regression; triage, don't assume.
- **3** — ShiftLefter itself crashed. Trust nothing in the run; file a
  framework bug. The crash record (JUnit `sl-crash` suite, HTML crash
  line, stderr) is written before any clean-up and names every scenario
  that was in flight and the step it was on; those scenarios then stop at
  their step, run their After hooks and browser clean-up within a fixed
  30 s ceiling, and read as *interrupted*, not failed. That clean-up is
  best effort: if the environment looks wrong after an exit 3, reset it.
- **4** — ≥1 scenario got no answer. Do not touch product code; check the
  environment, then rerun. Exit 4 withholds the indictment of the product
  because the evidence never reached it.

## Classifying a failure (the razor)

Did the witness channel — the channel the SUT is observed through —
answer?

- Answered, wrong → `:error/class :assertion` → scenario `:failed`, exit 1.
- Answered *with* an error (500, stack-trace page, job state `failed`) →
  `:sut` → `:failed`, exit 1.
- Never answered (refused, transport timeout, DNS) → `:observation` →
  `:error`, counted `unobserved`, exit 4. Classifying silence as
  `:observation` is a refusal to convert silence into evidence.

Give-backs: a late answer that arrives is `:assertion`; a poll that timed
out after successful answers is `:assertion` — `:last-value` present
means the witness was answering, `:last-error` only means it never
answered. An expected event that never occurs through a healthy witness
is `:assertion`; an expected response that never comes is `:observation`.
The one misclassification that lies: marking a delivered answer
`:observation`. Unclassified errors keep default behavior; declining to
classify is always safe.

## Exit-4 triage

The build is red, nonzero, blocking either way. The report names which
scenarios went unobserved — read it before rerunning. The same scenario
unobserved run after run while its siblings pass: suspect the SUT's
responsiveness, not the network.

`{:runner {:halt-on-observation-failure true}}` (run-level config,
default off): after a scenario finalizes observation-class, no further
scenario starts; in-flight scenarios finish and keep their verdicts, the
rest are `skipped`; the exit code is 4 either way. The key is a tri-state
`false` | `:group` | `:run` (`true` reads as `:run`): with `setup.clj`
groups, `:run` skips every group not yet started — its `:start` never
runs, its aggregate row says `:run/status :skipped` — while `:group`
halts only the group that went dark and lets the siblings run.

Every driver failure — classified or not — crosses one boundary at the
adapter, so what the step records is a composed line (`click! Login.submit
({:q {:css "#go"}}) — no such element: Unable to locate element: …`: the op,
the reference the step named with the resolved target beside it — a locator
typed straight into the step is named once, `click! {:id "nope"} — …` — the
W3C error code, the driver's own text) and a trimmed record: what was asked
(`:type :status :method :path :host :port :op :target :ref`) and what
the driver answered (`:response {:value {:error … :message …}}`), plus the
classification keys where a classifier added them. The console `Data:` line
and the rendered HTML report show that and nothing more — never the driver's
process map or its native stacktrace. The FULL original driver map is kept
under `:raw` on the error in the `--edn` stream (`:error :data :raw`; for a
poll timeout, `:error :data :last-error :raw`), and therefore inside the HTML
report's embedded EDN island too (view-source, grep `:raw`). There is no
flag: `sl run --edn > run.edn` is the complete record. At the REPL the same
is one `ex-data` away (on the test classpath, `java -cp "$(clojure -Spath
-A:test)" clojure.main`):

```clojure
(require '[shiftlefter.adapters.etaoin :as eta]
         '[shiftlefter.browser.protocol :as bp])
(def cap (:ok (eta/create-browser {:headless true :page-load-timeout-ms 3000})))
;; the composed error; :raw is the whole driver map, the cause is the driver's own exception
(try (bp/open-to! (:browser cap) "http://127.0.0.1:59999/")
     (catch clojure.lang.ExceptionInfo e [(ex-message e) (:raw (ex-data e)) (ex-data (ex-cause e))]))
(eta/close-browser cap)
```

## The derived-denials matrix

A project with `sl/expectations.edn` runs its access matrix after the
scenarios (topic `denials`). Its own code folds into the run's, worst wins
(2 > 4 > 1 > 0): **2** for a user type with a login and no proving page,
or listed for a control on a page that denies it (planning errors before
any browser opens, dry run and live alike); **1** for any escalation,
broken entitlement (a page refused to its user, or a control not shown to
one), class mismatch or unclassified visit, and for a declared login recipe
the app answered and refused (`UNPROVISIONED`); **4** for a visit the
browser could not observe (the app never answered the navigation — a dead
app is `UNOBSERVED` on every check, zero findings — or its transport died
mid-visit — a degraded measurement, like an unobserved scenario), for a
login the app never answered the same way, and for a session the executor's own throw ended
(`ABORTED`: nothing was found, the runner is intact, the reports are
written). Triage of an aborted session: it is the matrix's "error" count —
contained, no verdict about the app for that user; read the exception's
class and the first frame the row carries (`:aborted :frames`, the first
`shiftlefter.*` frame printed beside the message): if that frame is
ShiftLefter's own code, it is a framework bug to file, not an environment
problem to rerun. Vacuous matches (a denial of a session never shown to be logged
in), unprovisionable types, a control not reached, an absence nobody
corroborated, an unmeasured page and a matrix skipped by `--skip-denials`
never move the code by themselves; there is no floor. The EDN summary form
of the scope the matrix ran in carries the record as `:matrix`; its
`:run/exit-code` folds the matrix in and `:run/scenario-exit-code` is the
scenarios' alone (topic `denials-record`).

Related topics: `lifecycle` (failure semantics by stage, the execution
weave), `builtins` (the pre-classified built-in step families), `denials`
(the matrix and what it claims), `denials-record` (the `:matrix` record).
