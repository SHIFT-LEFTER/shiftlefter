# ShiftLefter Authoring

Subjects are actors. A subject instance is one actor session, such as
`:user/alice`, not just a label. Keep that distinction when writing scenarios:
the subject tells ShiftLefter who is acting and which session owns capability
state. Different instances (`:user/alice`, `:user/bob`) get separate browser
sessions automatically — the instance name is the session key, no setup code.
A persona instance can carry a docstring and its own costume in the subjects
glossary (`{:id :alice :desc "…" :wears :alice-chrome}`); run
`sl explain user/alice` to see which persona to use in which circumstances.

A step may be annotated with an interface instance, for example
`[:web]` or `[:admin-console]`. The annotation names an entry in the config's
`:interfaces` map — an execution target; the entry's `:type` selects which
verb vocabulary applies. Interface TYPES own verb vocabularies; every
configured instance of a type shares that vocabulary. Do not assume a verb
valid for one type is valid for another. Unannotated steps default to the
type-named instance when a type has several instances.

Step definitions bind text to code. Prefer steps that describe user intent and
project vocabulary over implementation detail. Custom steps should match the
accepted subject, verb, and object language already present in the project.

The step text itself follows one marker grammar — quotes mean literal,
unquoted Capitalized names mean glossary, `{name}` means a carried value,
`/…/` means a pattern. The full rule set, slot by slot, with every reserved
form: `sl agent-doc grammar`.

If a needed subject, verb, object, or intent is missing, report the gap and use
the bootstrap/reconciliation workflow. Do not make the vocabulary look accepted
just because a plausible phrase exists.

## Writing a step definition

`defstep` binds a regex to a function. The first argument is always `ctx` (the
scenario context map); the remaining arguments are the regex capture groups, and
**captures are always strings**. The function must **return `ctx`** (or an updated
copy) — forgetting to return it breaks the chain. Throw to fail the step.

```clojure
(ns steps.cucumbers
  (:require [shiftlefter.stepengine.registry :refer [defstep]]))

(defstep #"I have (\d+) cucumbers"
  [ctx n]
  (assoc ctx :cucumbers (parse-long n)))   ; captures are strings — parse them

(defstep #"I should have (\d+) cucumbers"
  [ctx n]
  (assert (= (parse-long n) (:cucumbers ctx)))
  ctx)                                       ; return ctx
```

Attach `:svo` metadata so the step resolves to a typed triple — a matched
`defstep` without it still binds and runs, reported as `:stepdef/untyped`
(`:warn` by default).
`:$1`, `:$2` reference capture groups by position. `:interface` names the
interface TYPE the verb belongs to — never a config instance name or an
adapter:

```clojure
(defstep #"^(\S+) clicks (.+)$"
  {:interface :web
   :svo {:subject :$1 :verb :click :object :$2}}
  [ctx subject object]
  ...)
```

### Timing: the three-clause doctrine

Oracles retry patiently; mutations never retry; negation never waits. A custom
step that OBSERVES something asynchronous never hand-rolls a sleep/poll loop —
it calls the kernel in `shiftlefter.step`:

```clojure
(require '[shiftlefter.step :as step])

;; observe-and-judge: the predicate RETURNS the observation, :until judges it
(defstep #"the export job (\S+) has finished"
  [ctx job-id]
  (step/poll-until ctx #(fetch-job job-id)            ; => {:state "running" :pct 85}
                   {:until #(= "done" (:state %))})
  ctx)
```

`poll-until` polls at the resolved interval/deadline (`:timing` config,
instance > interface > global > default — 30s/500ms bare) until `:until`
accepts the predicate's return. **Return the observation; let `:until`
judge it.** On timeout it throws a structured `:step/poll-timeout` through
normal step reporting — elapsed, deadline, deadline SOURCE, and the last
attempt through exactly one of two channels: `:last-value`, the last thing
the predicate returned (here `{:state "running" :pct 85}` — the diagnosis,
not just "timed out"), or `:last-error`, the last exception a
`:retry-error?` predicate accepted as a not-yet (the built-in browser
oracles ride this channel; your own steps rarely need it). `poll-until`
returns the observation that satisfied `:until`, so the step can use it.
Never wrap a mutation in it; never poll a bare negation (waiting-for-gone =
poll a negated predicate, explicitly). `(step/timing ctx)` reads the budget
without polling.

**Negative checks never wait — assert a settled marker first.** `should not
see X` answers at once: present → fail, absent → pass, whether X is a plain
element or a scoped one (inside a collection instance, under an intent
`:root`, in an intent that owns a collection). There is no "wait until X is
gone" frame. So an absence asserted right after an action can pass against
the page that has not re-rendered yet. Assert a POSITIVE marker of the
settled state first — it polls — then the absence:

```gherkin
When :visitor clicks Feed.previews[3].readMore
And :visitor waits for Article.title             # the settled marker — polls
Then :visitor should not see Article.commentBody  # the absence — answers at once
```

Every positive frame polls on absence of any kind until the step deadline — a
plain element the driver cannot find, a scoped element whose container is not
rendered yet — and a deadline that passes with the element still absent is a
FAILED verdict on both backends. On Playwright the driver's own auto-wait is
bound to the same deadline, never its 30 s default.

Footnote — the nil-to-continue form (`(step/poll-until ctx #(when done? …))`,
no `:until`) still works, since the default test is truthiness, but it
**leaves `:last-value` empty on timeout**: a predicate that returns nil to
keep polling has thrown away what it saw. The timeout record says so
(`:hint "pred returned nil to continue; return the observation and pass
:until to populate :last-value"`). Prefer the form above.

### Evidence in a custom adapter: log the attempt, then the outcome

If your adapter feeds an evidence log — a transcript a capture kind dumps
when a scenario fails — record the attempted operation **before** executing
it, then record the outcome. A helper that logs only after a response
arrives has a structural blind spot: the fatal request (connection refused,
timeout, DNS failure) is exactly the one that never gets a response, so the
trail ends one line before the moment of death. The first real `:api`
adapter we built hit this: the service was killed mid-run, the capture fired
faithfully, and the transcript's last entry was the final *healthy* request.

```clojure
;; BLIND: the fatal request never reaches the log
(defn request! [impl req]
  (let [resp (http/request req)]
    (log-entry! impl req resp)          ; never runs when http/request throws
    resp))

;; HONEST: attempt first, outcome second — a refused request appears
;; in the capture with its failure noted
(defn request! [impl req]
  (let [entry (log-attempt! impl req)]
    (try
      (let [resp (http/request req)]
        (log-outcome! impl entry resp)
        resp)
      (catch java.io.IOException e
        (log-outcome! impl entry {:failed (ex-message e)})
        (throw e)))))
```

The capture fn stays dumb — it dumps whatever the log holds; whether the
moment of death is *in* that log is decided at the helper, by ordering
alone.

## Minimal config

`sl/shiftlefter.edn` — the ONLY discovered location; everything ShiftLefter
(config, features, glossaries, steps) lives in the project's `sl/` directory,
and config-declared paths resolve from it (so `"steps/"` means `sl/steps/`).
Note `:step-paths` lives **under `:runner`** — a top-level `:step-paths` is
refused. Every config key is checked, at every level: a key its block does
not read is a planning error (exit 2) naming where it sits, what that block
takes, and the likeliest key you meant. A known nested key placed at the top
level gets the path it belongs at (`did you mean [:runner :step-paths]?`); a
misspelled one inside a block gets the near spelling (`[:runner] has unknown
key :max-paralel — … did you mean :max-parallel?`). Values are checked
against their spec too (`[:runner :halt-on-observation-failure] must be
false or true or one of :group :run, got: :runn`). Two warnings remain
warnings: `:default` written as a key inside a full interface map, and a
costume declared on an adapter that cannot wear one. Under `--edn` those
ride the record as `:config-lints`, `sl orient` reports them too, and the
HTML report lists them under "Warnings"; the JUnit file carries the same
lines as `<system-err>` on each feature suite. (Top-level keys warned from
0.5.2 to 0.5.7; refused since 0.5.8.)

```clojure
{:runner {:step-paths ["steps/"]}

 :interfaces {:web {:type :web :adapter :etaoin}}
 ;; Glossaries: sl/glossary/{subjects.edn,verbs/<type>.edn,intents/} are
 ;; discovered automatically when :glossaries is unset; an explicit map
 ;; overrides the convention wholesale.
 ;; Enforcement levels only — absent = the defaults; presence enables nothing.
 :enforcement {:unknown-subject :warn}}
```

A user `:interfaces` map is the **complete** set — it replaces the builtin
defaults wholesale (no `:interfaces` key = builtin defaults, today the
`:web`/`:etaoin` instance; `:interfaces nil` = explicitly zero). Per entry:
`:default` includes the shipped builtin def of that name verbatim (no
overrides through the sentinel), and a full map is used as-is under any
name — including `:web`, which then fully shadows the builtin. A user map
and a builtin def are **never merged**, and a full map must declare its
`:type` (never inferred from the name — `:admin-web {:type :web …}` is a
second browser instance). `:default` under a name with no builtin is a
planning-time config error, and the `sl/` namespace is reserved for
builtin interface names and types. So a project that declares only `:sms`
has exactly one interface, and `sl orient` says so:

```clojure
:interfaces {:web :default                      ; keep the builtin browser
             :sms {:type :sms :adapter :sms-mock}} ; bring your own
```

## Reserved tags

Tags are free-form except for a closed reserved set. Every tag splits on
its first `=`: the key is left, the value is right (`@env=prod` is key
`env`, value `prod`); `@` opens a tag and never appears inside one. In
`--tags` / `--skip-tags`, a bare key matches every tag of that key
(`--tags @env` selects every `@env=*`); `key=value` matches exactly.

| Tag | What it does |
|---|---|
| `@serial` | The scenario runs alone (never alongside another) under `--max-parallel`. Takes no value. |
| `@hook=NAME` | Runs the named lifecycle hook from `hooks.clj` around the scenario (`sl agent-doc hooks`). |
| `@wip` | A hold: the scenario does **not run**. The author's word while drafting; temporal. A value is optional and kept as a note (`@wip=half-done`). Named in `--tags`, it runs. |
| `@skip=REASON` | A hold: the scenario does **not run**, indefinitely. The reason is required — a bare `@skip` still holds but warns on every run, because reason-free holds rot. Named in `--tags`, it runs. |
| `@blocked=REF` | An expected failure: the scenario **runs**, and a failure or an unobserved run is HELD with what was measured (`blocked by REF — failed at step 2: …`), never counted against the build. If it **passes**, that is XPASS: the claim is stale, the run is exit 1 with `blocked scenario passed: remove @blocked=REF or reopen REF`. A harness error is never excused by the tag (exit 4, tag visible). The REF is required (a bare `@blocked` warns); `{:runner {:ref-url "https://tracker/{ref}"}}` renders it as a link in the record and the HTML report — nothing is fetched. |

Every hold is counted and visible on every surface: the verdict line
(`6 scenario(s): 1 passed, 5 held (1 wip, 2 skip, 2 blocked)`), the
`--edn` record (`:held [{:scenario … :reason :wip|:skip|:blocked :tag …
:note|:ref … :outcome …}]` and `:counts :held`), JUnit (`<skipped
message="held: …">`), the HTML page (a HELD row). An agent cannot hide a
failure by tagging: never add `@skip` without a reason, never add
`@blocked` without a reference, and remove a `@blocked` tag the moment
the run says XPASS. Cucumber's `--wip` differs in one way: theirs fails
the build when a wip scenario passes, ours never runs a wip scenario
unless it is named, because a half-written scenario passing is not a
signal.

Every selected scenario held is an empty selection — exit 2, the count in
the message — because exit 0 is existential.

## Common mistakes

| DON'T | DO |
|-------|-----|
| `(defstep #"..." [n] ...)` | `(defstep #"..." [ctx n] ...)` — `ctx` is always first |
| Forget to return `ctx` | Return `ctx` or `(assoc ctx ...)` from every step |
| `:step-paths` at config top level (a planning error since 0.5.8) | Nest it under `:runner` |
| `When :login-form submits` | Subjects are actors: `When :user/alice clicks Login.submit` |
| Compare a capture as a number | `(parse-long n)` first — captures are strings |
| Hand-roll `Thread/sleep` or a polling loop in a step | `(step/poll-until ctx observe {:until done?})` — rides the `:timing` ladder, fails legibly with the last observation aboard |
| Poll with a predicate that returns nil to keep going | Return what you observed and pass `:until` — a nil-idiom timeout carries no `:last-value` (the record's `:hint` says so) |
| Retry a click/type/send that "flakes" | Mutations never retry — fix the oracle before it, or the app |
| `clears X` then `fills X with '…'` to set a field | `fills` already replaces (both backends); reach for `types '…' into X` only when the page reacts per keystroke (typeahead, masked inputs) — it appends with real key events |
| Empty a field and save it | `clears X`, then the save. On both backends the page hears an `input` event, so a form that keeps its own model (Angular, React, Vue) saves the empty value. A read-only or disabled field is refused, not skipped |

## Handing a page from one actor to another

When one actor makes or reaches a thing and another must open the same
thing (Alice publishes an article, Bob visits it), the page ADDRESS is the
handle. Capture it from the first actor's browser and hand the binding to
the second:

```gherkin
When :member/alice clicks Editor.publish
And  :member/alice captures the page address path matching /(?<articleAddress>\/article\/.+)/
And  :member/bob   opens the browser to {articleAddress}
Then :member/bob   should be on {articleAddress}
```

- A `(?<name>...)` group in the pattern becomes the `{name}` binding. The
  dry run checks every `{name}` has a producer before anything runs.
- The capture polls, so a single-page app that moves the address after the
  click returns is waited for (the verification budget, 3 s by default).
- A captured path or whole address goes straight into `opens the browser
  to {name}` and `should be on {name}`.
- Write a pattern only the DESTINATION matches. The step reads the address
  the browser has now, and a pattern that also fits the address being left
  binds the old value at once.
- Each actor has its own browser session; nothing else is shared, so the
  binding is the only thing that crosses.

The frames (whole address, path, a query parameter raw or decoded,
fragment) are in `sl agent-doc builtins` under "captures the page
address"; the long form for a person is `docs/multiple-actors.md`,
"Handing a page from one member to another".

## URL assertions beyond the built-in frames

`should be on <X>` asserts the REGION: normalized path + fragment, query
string ignored (query is state, not region), host ignored, trailing slash
normalized. **Quoted = literal, always; bare = ref**: a bare intent name
(`should be on Feed`) resolves via the intent's `:location`; a quoted value
(`should be on '/feed'`) is a literal. A path pattern (`/article/:slug`,
`/docs/*`) is declared on an intent's `:location :path` and reached by the
bare name; in a quoted value or a captured `{binding}`, `*` and `:slug` are
just characters (`should be on '/files/*'` is on the region only at
`/files/*`). `should be on exactly '<url>'` asserts the exact resource + state
structurally: full URL required, path and fragment exact, query compared as a
multimap — cross-key order insignificant, duplicate-key value order
significant. It takes a quoted literal or a captured `{binding}` token
(`should be on exactly {resetLink}`); bare intent names stay region-only.

Both frames read the address the browser reports, which is already in the
form the URL standard gives it. A few characters it leaves raw, such as
`|`, `{`, `}` and `^` in a query, or a `%` that starts no escape, are
percent-encoded for the comparison only, on both sides. So `/a|b` and
`/a%7Cb` compare equal; nothing else is normalized and nothing is
decoded. Anything more exotic — percent-encoding normalization, host-case rules,
byte-exact string comparison — is deliberately not built in. Write a custom
step assertion (`defstep` + the browser's current URL) for the case at hand,
or petition for a third frame if the need is general.

## Recording why: the provenance convention

A scenario or glossary entry may carry a pointer to the reason it exists —
the ticket, decision, or conversation that motivated it. Two forms:

- a value-shaped tag: `@because=CHK-4412`
- a comment on its own line, directly above the thing it explains:
  `# why: <free text>`

```gherkin
@because=CHK-4412
Scenario: Guest checkout survives an expired session
  # why: carts were lost on session expiry twice in 2025 — CHK-4412
  Given alice opens the browser to Checkout
```

In EDN glossary files, the same convention is an EDN comment above the
entry: `;; why: renamed from "basket" — PROD-88`.

The pointer is opaque. `@because=` is an ordinary tag and `# why:` is an
ordinary comment: nothing parses, validates, or resolves either one, and
planning never checks the pointer against anything. This is a documented
convention, not a schema — it exists so rationale accretes in the corpus
from day one, and it may be promoted to a first-class annotation when
use-case artifacts land. Until then, write the pointer for the next
reader, not for the machine.

Comment placement matters: put `# why:` on the line above the step or
scenario it explains. The canonical formatter attaches every comment to the
construct that *follows* it, so a comment above a step travels with that
step through `sl fmt` — while a comment after a scenario's last step
belongs to the next scenario. One current limit: don't place a comment
between a step and its data-table rows — the parser rejects it there.

## Worked examples

For complete, runnable scenarios — including the canonical multi-actor flow
(`04-sms-2fa`, two users with separate sessions) — see the examples at
<https://github.com/SHIFT-LEFTER/shiftlefter/tree/main/examples>.
