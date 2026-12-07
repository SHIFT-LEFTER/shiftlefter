# Changelog: 0.5.8

**Release Date:** 2026-12-07

Declare who may reach each page and control you want to test. ShiftLefter
derives every denial and checks each one in a real browser, as each kind
of user. A denial counts only when the same browser was shown to be logged
in. Page and control level. It shows what the page offers each user, not
what the server would do if asked. It does not yet test whether one user
can reach another user's data, and it does not test the API.

The rest of the release makes the two browser backends answer alike. A
step that needs one element and finds two fails on both. `fills` replaces
on both. Playwright switches windows and frames. Where the backends still
differ by design, the errata in docs/INSTALL-TIERS.md says so. A costume
can be worn on Playwright, and a run refuses a browser a person opened by
hand until it is handed over. A look that could not be made is never a
pass and never a failure of your application: it is unobserved, exit 4.

Upgrading: some projects that ran will refuse to plan. A config or intent
key that nothing reads is a planning error, a root that matches two
elements is an error, `:pruning` is now `:members`, and
`sl costume relaunch` is now `launch`.

## Stats

```
3538 tests, 18886 assertions, 0 failures (./bin/kaocha unit — the fast suite)
37 tests, 283 assertions, 0 failures (./bin/kaocha daemon — warm-path shell E2E through the built jar)
112 tests, 3130 assertions, 0 failures (SHIFTLEFTER_LIVE_WEBDRIVER=1 SHIFTLEFTER_LIVE_PLAYWRIGHT=1 ./bin/kaocha e2e — live browsers, both backends)
Cucumber compliance: 50/50 good, 12/12 bad (100%) at cucumber/gherkin@33693f4b
Verified against Chrome 158.0.8127.108 / ChromeDriver 158.0.8127.36
The counts assume the Cucumber corpus fetched and the jar built; a cold clone reports 3 pending.
```

## Features

<!-- entry: sl-3j7c, sl-bbqb -->
- **Costumes on the Playwright backend, and costume custody.** A subject
  that `:wears` a costume on a Playwright interface is now worn through
  Playwright: it connects to the costume's running Chrome over the DevTools
  Protocol and works in the browser's own default context, the profile you
  logged into. Ending the wear disconnects; Chrome keeps running. One
  costume worn by WebDriver, then Playwright, then WebDriver again stays
  logged in throughout. The costume runs on your installed Chrome, not
  Playwright's own Chromium; no version gap is refused, and
  `sl doctor` warns outside the measured range. Settings a Playwright wear
  makes (viewport, emulated media, headers, offline, init scripts, a fixed
  clock) were measured not to carry into the next wear, after a clean end
  and after a killed run; a live test repeats that measurement. The
  WebDriver attach now uses the interface's own pinned ChromeDriver, as a
  launch does. The config lint and the derived-denials planner's refusal
  now fire only for an adapter that cannot wear a costume (sl-bbqb).
  Custody, for a browser that outlives the command that opened it:
  - `sl costume launch` replaces `relaunch` (no alias), and the new
    `sl costume close` shuts a costume's Chrome down with Chrome's own
    `Browser.close`, never a kill, so its cookies are written to disk.
  - `sl costume launch` on a costume whose browser is already running
    takes it back for the person: recorded as opened by hand again,
    whoever opened it (a run or a hand-over), so the next run asks.
  - The costume's meta records who opened its Chrome: by hand (`init`,
    `launch`, the REPL) or a run.
  - `sl costume hand-over NAME` (and `hand-over-costume!` in the REPL):
    a person says they are done and runs may wear the costume. The
    browser stays open and logged in; only the record changes, to handed
    over. It checks the browser is the costume's own, and is refused when
    the costume is not running or while a live run wears it.
  - A run refuses a costume open by hand, naming who opened it and when
    and the three ways out: `sl costume hand-over NAME`,
    `sl costume close NAME`, or `--take-costume NAME` (repeatable, this
    run only).
  - The flow is now init, log in, hand-over, run. It keeps a login held
    in a session cookie, which a close does not.
  - Nothing on a costume's port is worn, closed, handed over or killed
    by destroy unless it runs on the costume's own profile folder. Your
    own Chrome on that port is never touched; the costume launches on a
    fresh port.
  - One wearer at a time across processes: a run holds a `worn-by.edn`
    lock, taken over from a dead run with a notice line, released at the
    run's end. The REPL checks it but takes none.
  - The two checks above need `lsof` to read who owns the costume's port.
    Without it (most slim CI images) the owner cannot be read: a run wears
    what answers on the port, with no open-by-hand refusal and no
    other-program check, and says so on stderr; `close` and `hand-over`
    refuse. `sl doctor` warns when a costume is declared and `lsof` is
    missing.
  Docs: COSTUMES.md (§ Wearing a costume on Playwright, § Custody),
  INSTALL-TIERS.md § Backend differences.

<!-- entry: sl-mg0j -->
- **A costume's debug port is the operating system's choice, never 9222.**
  `sl costume init` asked for ports from 9222 up, Chrome's well-known
  debugging port, which your own Chrome takes. It now asks the OS for a free
  port, checks nothing answers there as a browser, and records it for the
  costume's life.

<!-- entry: sl-rl57 -->
- **Capture from the page address.** Five reading-only frames on the
  capture verb bind named groups from the browser's current address instead
  of an element's text: `:alice captures the page address matching
  /(?<articleAddress>\/article\/.+)/` (the whole address as the browser
  reports it), `… the page address path matching /…/` (the raw path), `… the
  page address parameter 'tab' matching /…/` (the first `tab=`, raw as in
  the address, so it replays into a later address unchanged; `?flag` and
  `?tab=` are present with an empty value), `… the decoded page address
  parameter 'tab' matching /…/` (the same value decoded by the web's own
  query rule, WHATWG `URLSearchParams`: `+` is a space, `%XX` is UTF-8, a
  bad byte is U+FFFD — for comparing with text the page shows) and `… the
  page address fragment matching /…/`. A page one member reached can
  now be handed to another: Alice publishes through the page, captures the
  address, Bob `opens the browser to {articleAddress}` — and the dry run
  checks the producer as it does for every capture, with no hook `:provides`.
  The step polls like `captures` on an element, so a single-page app that
  moves the address after the click returns is waited for; a no-match fails
  naming the address read and the pattern; an address with no
  `scheme://host` (`about:blank`) fails the same way, never as an error from
  the splitter. Both backends through the one `get-url`. The pattern is an
  inline `/…/` or, as on the SMS step, `Intent.element` for its declared
  `:shape` (an element with a shape and an empty `:web` binding); such an
  element cannot be clicked or read, and the dry run says so.
  Docs: multiple-actors.md § Handing a page from one member to another,
  across-interfaces.md, the agent grammar and builtins topics. Fixture page
  `:spa` and a live pair on both backends.

<!-- entry: sl-czeu -->
- **Playwright's first-run browser download says so.** On the first
  Playwright launch of a run, when the pinned version's browser builds are
  not in the cache, `sl run` prints one line on stderr before the download:
  `Playwright is downloading its browsers (about 1.2 GB, once per Playwright
  version) into <cache dir> …`. Until now the run looked hung before its
  first scenario while 1.2 GB came down. The check is the driver's own — its
  `install --dry-run` locations against the installer's completion marker —
  so the line prints only when a download is really about to happen;
  nothing prints when the builds are present or when
  `PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD` (or `SELENIUM_REMOTE_URL`) is set.
  The check rides two members of the driver's implementation class; with
  a Playwright jar that lacks either, the check steps aside entirely and
  Playwright installs on its own, silently, as before.
  `docs/INSTALL-TIERS.md` no longer says another project's browsers are
  "reused automatically": only the same build numbers are, which means the
  same Playwright version.

<!-- entry: sl-x7rw -->
- **On the Playwright backend a nested collection member is now, by
  default, whatever is at its address at the moment of use; the knob that
  chooses is renamed.** The interface key `:pruning` is now `:members`,
  and its two values are `:current` (the default, new behavior) and
  `:found` (what 0.5.7 called `:fast` and had as the default). Under
  `:current` a member such as `Feed.post[2]` is looked up again, and
  pruned again, each time it is used: it is never stale, no step is
  retried, and it is always a real member of the collection. Under
  `:found` it is the page node that was found, as on the WebDriver
  backend. The practical difference: if a post is added on top after
  `Feed.post[2].author` was found, `:found` still answers about the node
  it found and `:current` answers about the second post as it is now. The
  table of what each mode does when the page changes under a step is in
  [INSTALL-TIERS.md](docs/INSTALL-TIERS.md), "The `:members` knob".
  **There is no alias for the old words.** A config that still says
  `:pruning` is refused at planning as an unknown interface key (sl-djlc,
  under Fixes), and `:members :fast` or `:members :safe` is refused by
  name before a browser launches. The key goes under the interface's
  `:config`: `:config {:members :found}`; under `:adapter-opts` it is refused at
  planning too, whatever its value, and so is any value other than
  `:current` or `:found` — the dry run says so before a browser starts,
  on every path, a costume's attach included.
  **How `:current` works, and what it costs.** 0.5.7's opt-in `:safe`
  made one browser call per candidate (finding one post among 2000 took
  about 2000 calls). `:current` makes one script call per address
  segment, the same as `:found`, and neither grows with the number of
  candidates (counted: one driver message for `:current`'s count, seven
  for a `:found` segment): ShiftLefter registers its pruning script with
  Playwright as a selector engine named `sl-prune` when it launches the
  browser, and a pruned collection is one Playwright Locator. The engine
  is registered for every `:current` interface, which is now every
  default Playwright launch; a `:found` interface registers nothing. The
  number of members is fixed when the segment is resolved.
  **Two things 0.5.7's `:safe` did that `:current` does not**, so that a
  feature resolves the same under either mode and on WebDriver: a
  Playwright-only selector string (for example `text=…`) used as a pruned
  collection's locator is refused by name
  (`:browser/locator-unsupported`), as it always was under `:found`; and
  open shadow roots are not searched for members. Also new: the pruning
  script itself is now executed in the everyday unit suite (against a
  DOM, with no browser), where before it ran only in the live suite.

<!-- entry: sl-lam0 -->
- **Console capture on the Playwright backend.** `--capture console=…` (and
  `[:runner :capture]`) now works under `:adapter :playwright`, with the
  same policies and the same file naming as under WebDriver. Playwright has
  no browser-side log to read back, so ShiftLefter listens from the moment
  each browser session starts — on the browser context, so a tab the
  application opens is heard too — and keeps the newest 1000 messages per
  browser; a capture returns the lines since the previous one. Uncaught
  exceptions in the page are included, marked `page-error`. If more than
  1000 messages arrive between two captures the oldest are dropped and the
  file's first line says how many. A pure-Playwright project with `console`
  configured no longer gets the "supported by none of the adapters" warning.
  The text of a logged value is each tool's own rendering and differs
  between the backends (`"two" "args" 3` and `Object` under WebDriver; `two
  args 3` and `{a: 1, b: Array(2)}` under Playwright); docs/hooks.md lists
  the differences.

<!-- entry: sl-ltlf -->
- **A named location can be a parametric region.** An intent's
  `:location {:web {:path …}}` had to be a literal path, so a region like
  Conduit's `/article/<slug>` could not be declared and `should be on
  Article` was unexpressible. The path is now a small pattern: `:name`
  segments (`"/article/:slug"`, one non-empty segment each) and a trailing
  `*` splat (`"/docs/*"`, the rest — zero or more segments, so `/docs`
  itself is on-region; `"/docs/*/"` is the same pattern, and filling it
  keeps the trailing slash). Nothing else — no regex, optional segments, query
  routing or hash routes (`"/#/article/:slug"`, not supported yet); a bad
  spelling is a load error naming the file, and another router's parameter
  spelling (`"/article/<slug>"`, `"/a/[id]"`, `"/a/$id"`) or a raw space is
  refused with how to write it. `should be on Article`
  matches the region segment-wise, with literal paths comparing exactly as
  before; a quoted or captured location is an address, never a pattern
  (`should be on '/files/*'` is on the region only at `/files/*`), and
  `should be on exactly` is untouched. Navigating to a parametric
  region (`opens the browser to Article`) is a planning error carrying the
  intent's def-site, since nothing fills the parameter — whatever the
  `:unknown-object` level, `:off` included: reach it by affordance. For fixtures and, later, the data plane, one pure function
  assembles the URL from a params map — `resolve-location-with-params`,
  values inserted verbatim (no percent-encoding) — with no Gherkin spelling
  yet.
<!-- entry: sl-5va3 -->
- **Example 08 shows parametric regions live.** `examples/08-parametric-regions`
  declares `Item` at `/playground/items/:id` and `Docs` at `/playground/docs/*`,
  clicks into item 7 from the list and asserts `should be on Item` on a URL
  nobody typed, and walks the docs splat from its index to a nested child; a
  counterexample feature shows the planning error for navigating straight to
  a parametric region. The bundled fixture server serves the two page
  families behind a small path-parameter dispatch in its router, and the
  example's validator proves the region assertions live under both browser
  backends.
<!-- entry: sl-lqhv -->
- **Derived denials, stage 1: the plan.** A project may now put
  `expectations.edn` beside its config: a page-keyed `:allowed` section
  saying WHO IS ALLOWED WHERE (`"Editor" #{:member :admin}`, `:any` for
  every declared subject type, `#{}` for nobody), a mandatory fail-closed
  `:default`, its own denial classes with browser-observable `:web`
  signatures (`:region-visible`, `:url-not`, `:element-absent`,
  alternatives under `:any-of`), optional per-subject defaults, and sparse
  rows for what differs from the default — a graded class or a declared set
  of acceptable classes for a page × type (one type or a set), element
  presence rows. The allowed set is declared, never derived: the suite's
  subject labels describe the environment, not the system's view of the
  session, so the planner reads no scenario. `sl run --dry-run` prints the
  derived matrix PLAN after the ordinary plan, leading with its bounds
  (regions with no door, pages with a door that `:allowed` never mentions —
  UNMEASURED, a warning, never a failure — pages whose only door is
  parametric, subjects it cannot provision, web only, object level
  untested, the declared `:circumstance` and its id — the same id whatever
  order its pins are written in, keyword and string keys never alike, a
  `nil` or `false` key refused), then the matrix, one
  line per page (who is allowed, who is denied and how), then EVERY pair
  for each page as a check — an ALLOWED check per allowed type (arrive,
  expect the page recognized) and a DENIAL check per other type, one
  record shape — plus the element rows, and a summary that counts allowed,
  denial and element checks apart with the exception rows beside them;
  `--edn` carries the same under `:matrix`. Two loads print the same plan,
  in the file's order. A subjects or verb glossary that does not load is
  itself the planning error, with its own message and file (exit 2, before
  any check is read against it); so is a subjects glossary that loads with
  no subject types (a `{:subject …}` key, a misnamed `subject.edn`), named
  with the likely fix. Every slot that names a class takes the right kind
  — a page slot a page class, a control slot an element class, and a class
  with no `:web` signature neither — checked by one spec over the whole
  file; a page `:cells` row whose page is under `:not-checked` or missing
  from `:allowed` is an error at the row, and so is a control (an
  `:allowed` control line or a control row) whose page is under
  `:not-checked`; and `:timing :settle-ms` must leave room to arrive and
  hold: at most `:deadline-ms` minus three `:interval-ms`. The file's lints are planning errors naming file and
  the entry's own line, `"Login" :any` included (unknown page/element/subject/class, `:expect :allowed` anywhere
  but the `:allowed` section, a type both allowed and denied on one page —
  both lines named — duplicate rows, a missing or fail-open default, tied
  signatures, the rulebook words `:allow`/`:grant`/`:permit`/`:policy` as
  keys anywhere, a class named after one of the matrix's own answers —
  `:allowed`, `:let-in`, `:present`, `:absent`, `:disabled` — or with no
  namespace at all (a class is `:denied/redirect`, never `:redirect`, so
  the record can name it), a condition beside `:any-of`,
  which stands alone in its map, a class mixing page and element
  conditions (in one map or across `:any-of`), `:cells` written as a list,
  any key the file does not read, at any level (`:cell` for `:cells`
  would have dropped every graded row; a row's `:interfce` would have
  widened it to every instance), and a second form after the file's one
  map; comments and `#_` after it are fine). A malformed shape anywhere —
  a row that is not a map, an `:any-of` that is not a vector, keys of
  mixed types — is the same kind of error at its line, never a crash. A subject's session is new glossary data, keyed by
  interface instance or type: `:session {:web {:auth :none}}` (explicitly
  anonymous), `{:auth {:macro "…"}}` or `{:auth {:fn my.ns/login}}` (a
  recipe), `{:auth :costume}` (the profile the type `:wears` is already
  logged in); `:wears` is a layer that says nothing about login by itself;
  two keys that name one instance (a type and its instance's name) are a
  load error.
  In this release a type with `:auth :costume`, or with `:wears` beside any
  login, is unprovisionable (the costume layer arrives in 0.5.9), and so is
  a type that declares no session; each is a gap known before the run,
  warned as soon as it is seen — at planning, on dry and live runs before
  any browser opens, and under the summary and in the HTML report, counting
  the checks it costs (`3 checks not run: :reviewer wears a costume
  (:reviewer-jacket); the costume layer arrives in 0.5.9`) — while its JUnit
  login case is `<skipped>` and the exit code does not move, even when it
  has no proving page. Each is named on the bounds line `subjects
  unprovisionable:` and counted by type in the summary, on the dry run and
  the run alike, matching the checks marked `[subject unprovisionable]`;
  the session key is where the type exists — an always-printed sessions table shows
  every type × instance and how it logs in. An intent may declare its
  `:landmark` (one of its own elements, or a set): a page is recognized by
  address AND landmark, a page without one by address only, a weaker grade
  the plan shows per door and that cannot prove a login; scenario steps do
  not consult it. A landmark is looked for on the page, so an element with
  no locator (one with only a `:shape`) is refused as one. For each type that logs in, the plan names its PROVING
  pages — allowed, at landmark grade, where every anonymous type on the
  instance is denied — and orders its checks as a bracket (a proving page
  first, the denials and element checks, the remaining allowed pages, a
  proving page last, revisited when there is only one); a type this
  release can run with a login and no proving page is a planning error
  naming the fix (S13 as amended at sl-5ns1). The dry run is the plan; a live run executes it
  (the next entry).
<!-- entry: sl-5ns1 -->
- **Derived denials, stage 2 slice one: the matrix runs.** A live `sl run`
  on a project with `expectations.edn` now executes the plan after the
  scenarios — inside the last `setup.clj` group before its `:stop` (the
  last by position, labels being optional), so the app is still up, or
  after the one suite — in fresh browsers no scenario touched, in the
  interface's own settings (headless only when the interface sets it) (a login recipe acting as a persona that wears a
  costume would not be fresh: that type is unprovisionable, naming the
  persona, and the dry run warns before any browser starts): one per user type, anonymous (`:auth :none`) or logged
  in by the type's declared macro recipe (a recipe that cannot bind or does
  not pass FAILS the run, exit 1, named with the recipe, the step and its
  error; function and costume logins are reported unprovisionable until the
  next slice). Each check opens its page (the interface's `:base-url`
  joined to the door, so an app mounted under a path is opened at
  `/app/admin`, and that same address is what every look judges: the
  page's own address, a refusal page's, and both `:url-not` forms, whose
  paths are app paths read under the base) and names the visit by the SETTLE
  rule: the declared refusal kinds are tried first, in file order (the
  order the author wrote them, even two on one line; never by name), with the
  guard (while checking page P, "P is visible" never matches); a refusal
  in place that shows with the page's own landmark (an error notice over
  the content) is neither: once that holds a settle time the visit is
  UNCLASSIFIED, "landmark and refusal: the page's landmark and refusal
  :denied/inline were both showing", never a demonstrated denial; then "let
  in" is the address plus the landmark; a visit is named when the same
  answer holds at two looks one settle time apart (`:timing :settle-ms`, a
  new key beside `:deadline-ms` and `:interval-ms` on every rung, default
  500 ms; the deadline is the `should see` deadline), and a visit that
  never settles or matches nothing declared is UNCLASSIFIED, reported in
  one of two shapes ("matched nothing declared; the browser was at /error,
  no declared landmark visible" / "never settled: Login at 0.2 s, Home at
  0.9 s"). A visit named as a refusal whose page an earlier look saw let in
  says what was seen, never how long: "the page's landmark was showing to
  guest at 0.0 s; the refusal was first seen at 0.4 s", and `:flash
  {:landmark-seen-at :refusal-first-seen-at}` on the check's `:seen`. It
  is never a failure; and the bounds say that the matrix does not check
  for flashes, so seeing none proves nothing. A look at a landmark or control that FAILS is unclassified at
  once, never read as absent: `ambiguous: …` for two matches, `look
  failed: …` for a reference the resolver cannot read, a driver answer
  other than "no such element" (a Playwright look that timed out
  included), a node stale at every look, or an address that cannot be
  read even after the comparison's escaping (or has no path, such as
  `about:blank`), never "the address left the page"; only the
  driver's "no such element" and the resolver's own "not on the page" read
  as absent, and a dead transport is unobserved. A control check first settles the page it is looked for on (its
  own, or for a shared region the type's first proving page, else its first
  allowed page — the plan now says `presence on Home`), says `not reached`
  when the type is refused there, and looks for the control through one
  settle time. Verdicts: match, ESCALATION, BROKEN ENTITLEMENT, CLASS
  MISMATCH, UNCLASSIFIED (each a failure, exit 1), UNOBSERVED (the
  transport died, exit 4); a logging-in type refused at its first or last
  proving page has its MATCHING denials VACUOUS by name (a failing one
  keeps its verdict with the caveat), and vacuous never moves the exit
  code — no floor; a type with a login and no proving page is a planning
  error, exit 2 before any browser opens, naming the page that would prove
  it (S13 as amended). The console result prints on stderr after the ordinary
  summary, bounds first, with a headline ratio of PAGE denials
  ("page denials demonstrated: 4 of 4; 0 vacuous") and control checks
  counted apart ("2 absent, not corroborated" — corroboration arrived with
  controls in `:allowed`, the next entry). The skip filter and the EDN,
  HTML and JUnit sections arrived two entries on (the result as data). New agent-doc topic
  `denials` (the file, sessions, landmarks, the short and long signature
  forms side by side, the guard, the three bins and unclassified, vacuous,
  the result, the exit code).
<!-- entry: sl-ilq3 -->
- **Derived denials: controls as keys in `:allowed`.** Who is SHOWN a
  control is declared like who is allowed on a page: `"Nav.newArticle"
  #{:member}` beside the page lines, and `:default` gains an `:element`
  class (`{:expect :denied/redirect :element :denied/absent}`; controls
  without it are a load error naming the fix, and the element default must
  be an element class — every `:web` alternative `{:element-absent true}`,
  the same lint on a `:cells` element row; a control is ONE element, so a
  `[*]` on its address — the element or a parent collection — is a load
  error naming the segment). From each control line the
  planner derives a SHOWN check per listed type (`:present`; never seen
  within the verification deadline is a BROKEN ENTITLEMENT, exit 1) and a
  refusal check for every other type (a `:cells` row naming that control
  and type, else the element default — per-subject `:defaults` are page
  answers and never reach a control); a type listed for a control whose
  own page denies it is a planning error naming both lines (shared regions
  exempt). Controls are looked for on the page S19 names, a session's
  controls on one page in ONE visit, all looked for together on one clock
  that starts when the page settled, each through its own window: a shown
  check to the verification deadline, a refused control WATCHED for a
  fixed quiet period, 5 s after the page settles, once per page visit
  (`watched 5.0 s after settle`; one constant, `:quiet-ms` on the record's
  `:timing`), which it must stay negative throughout (the
  record's times run from the settle; `:cycle-ms` is the poll's longest
  cycle, their resolution). At the last look the page's own recognition
  (address and landmark, or address alone) is checked again; a page that
  moved on (a delayed redirect) makes every check of that visit `page
  lost: …`, unclassified, crediting neither denial nor escalation. Errata:
  a re-render that keeps the address and landmark cannot be detected, and
  a page with no landmark is checked by its address alone. An absence is a DEMONSTRATED control
  denial only when CORROBORATED — some type's shown check for the same
  control matched in the run, within the window the absence was looked
  through; the rest read "k absent, not corroborated (no user was shown X)"
  or name the lag ("looked until 0.5 s after the page settled; the control
  appeared 1.4 s after it for member"), never a failure. The plan's matrix table gains a line per
  control; the result's headline keeps page denials and control denials as
  two ratios ("control denials demonstrated: 2 of 2 · … controls shown: 2
  of 2"). The hand-written `:cells` element row stays valid for a control
  `:allowed` does not list; it is never demonstrated. Conduit's two visitor
  rows became two `:allowed` lines. Not here: `:element-disabled`, an
  author-chosen page, anything that presses a control.
<!-- entry: sl-beaw -->
- **Derived denials, stage 2 slice three: the result as data.** The
  matrix's result was a console block on stderr, printed after the run's
  reports were already written — so a run could exit 1 on an escalation
  while its EDN summary said 0 and its JUnit file was green. Now ONE
  record is the result: the `:matrix` section of the run's data, holding
  the setup group it ran inside, the bounds, the timing, every session and
  how it logged in, every check (page or control, user type, instance,
  what was expected and from which line, what was seen and when, the
  verdict, and the vacuous / caveat / corroborated / not-reached marks),
  the plan's counts and the run's. The matrix now executes inside the
  report stage, before the scope's run-end, so the record rides the
  summary every reporter sees: the `--edn` form of the scope the matrix
  ran in carries it as `:matrix` and its `:run/exit-code` folds the
  matrix in, with the scenarios' own `:run/scenario-exit-code` beside it;
  the HTML report gains a "Derived denials" section (the bounds first,
  then a grid of pages and a grid of controls, a row per page and a column
  per user type, each cell the verdict in words and color, failing cells
  showing what was seen; nothing interactive); the JUnit file gains a
  `derived denials` suite — one test case per session and per check, named
  with each subject type's namespace (`shop/admin` and `blog/admin` never
  read alike, here, on the console and in the HTML grid), a
  failing verdict a `<failure>` typed by the verdict with the console's
  line as its message, a failed login a `<failure type="unprovisioned">`,
  unobserved an `<error>`, vacuous / not reached / not corroborated
  `<skipped>` with the reason, the bounds as suite properties, every
  attribute and text cleaned of control characters so one message cannot
  cost a parser the file; and the
  console block is rendered from the same record, unchanged in words. The
  dry run's `:matrix` CHANGES SHAPE: it is the same record with `:status
  :planned` (the planner's working output — `:cells` with `:twin` and
  `:session`, `:session-rows`, `:proving`, the mixed `:matrix` lines — is
  gone from the stream; `:checks`, `:sessions`, `:pages` and `:controls`
  replace them), so a consumer written against the live record reads the
  plan unchanged. A new agent-doc topic `denials-record` documents every
  key and every value the record may take, what each means, which
  combinations occur and how the record grows; a spec and a test hold the
  page to the code both ways. `sl run --skip-denials` (per run, never a
  config key) runs the scenarios alone: no plan, no browser, and every
  surface says `matrix skipped by filter` — the console line, the
  `:skipped` record, a JUnit suite of one skipped case, one HTML sentence.
  A throw inside a matrix session no longer costs the scenarios their
  reports: that session is `ABORTED` naming the error, the check in
  flight and the top of the stack (about eight frames, ShiftLefter's own
  never trimmed away — a `shiftlefter.*` first frame is a framework bug to
  file, not an environment to rerun) and, for a WebDriver session, the
  port of its own ChromeDriver and whether that process was still running
  (`:drivers` on the `:aborted` row), its matches do not count, the matrix
  goes on, every file is written, and the run exits 4 (the measurement was
  never made). A stopped run — Ctrl-C, `sl daemon abort`, an interrupt —
  opens no further session and a running one stops before its next check,
  each `ABORTED` naming where — an interrupt that lands inside a look too,
  bare or inside the driver's own call, never a failed look; a login the
  stop cut short is aborted, not a failed login; and a second Ctrl-C during the matrix ends the run as it
  does during scenarios. The three live cases assert on the record, not on
  sentences.
<!-- entry: sl-c809 -->
- **Derived denials, stage 2 slice four: a dead application, the scope
  line, the human page, the claims.** Declare who may reach each page and
  control you want to test. ShiftLefter derives every denial and checks
  each one in a real browser, as each kind of user. A denial counts only
  when the same browser was shown to be logged in. Demonstrated on a
  pre-existing application we did not write (Conduit): 4 page denials and 2
  control denials, and a deliberately removed route guard was caught. Page
  and control level. It shows what the page offers each user, not what the
  server would do if asked. It does not yet test whether one user can
  reach another user's data, and it does not test the API. — That scope line is
  now the last bounds line on every surface (console, the `:matrix`
  record's new `:bounds :scope`, the HTML section, the JUnit property
  `denials.bounds.scope`), one definition the tests pin all four to. A
  DEAD application is `UNOBSERVED`, never a verdict: a navigation the
  browser itself reports as refused (`net::ERR_CONNECTION_REFUSED` and its
  kin — ChromeDriver's W3C answer and Playwright's `goto` throw, one closed
  set) is classified exactly as the navigation step classifies it, so
  every check reads `UNOBSERVED`, the headline counts them apart (`0 of 4;
  0 vacuous; 4 unobserved`), the JUnit cases are `<error>`, exit 4 — zero
  findings; a page the application served (a 404, a blank shell) is an
  answer and stays as before. A login the application never answered
  reads the same (`UNOBSERVED (the app never answered the login …)`, the
  row's `:class :observation`, `<error>`, exit 4), and so does a login
  whose browser could not even be started — the driver missing or the
  wrong version (`UNOBSERVED (the browser could not be started …)`,
  counted among the logins unobserved, exit 4); a wrong password is
  unchanged. New human page `docs/derived-denials.md` — what you declare,
  what is derived, how to read each surface, the exit codes, the skip
  flag, and what the result does and does not show, in the ruling's own
  words; a guard test holds that page, the two agent topics, these notes
  and the Conduit record to the claim sentences, present and absent.
<!-- entry: sl-tf6n -->
- **Derived denials, stage 2 slice two: the disabled control, pages
  declared not checked, function logins, and a report that names what it
  did not measure.** A control the application renders but grays out is a
  refusal of its own kind: a class whose signature is `{:element-disabled
  true}` — rendered, and the browser reports it not enabled — named on a
  row (`{:element "Members.invite" :subject :user :expect
  :denied/disabled}`); "absent or disabled" is a set of the two classes.
  Each look at a control is now `present`, `disabled` or nothing; an
  enabled look wins at once, else the last look's state at the window's
  end decides. A refusal class accepts the answer its signature names, the
  other answer is a class mismatch (refused the wrong way), `present` is
  an escalation whatever the class. A shown control seen disabled is a
  match reported `shown, disabled` — a Save button on an empty form is
  disabled for everyone, and the matrix never presses anything, so it
  cannot tell "disabled by state" from "wrongly refused". A disabled
  refusal is demonstrated only when some allowed user saw the same control
  enabled in the run; otherwise `VACUOUS (no allowed user saw it
  enabled)`, never a failure. Measured on both browser backends: the
  native disabled state reads the same; an `aria-disabled` control reads
  enabled on WebDriver and disabled on Playwright — by design, each
  backend keeping its own framework's meaning of "enabled" (the errata is
  sl-d5c4; a live test pins the difference), so declare
  `:element-disabled` only for controls the application disables natively.
  `:not-checked {"Confirm" "needs a draft; no cold door"}`
  names a page no check is planned for, the reason in source: no warning,
  and every surface lists it among the bounds (`pages declared not checked
  (reason in source)`); a page under both `:allowed` and `:not-checked` is
  a load error. A login may now be a project FUNCTION (`:auth {:fn
  setup/token-login}`): called once with the fresh browser, the type, the
  instance and the base URL; it fails only by throwing (an interrupt
  mid-login stops the run, never a failed login), and the proving page is
  the proof, as for a macro. A user type that wears a saved
  browser profile on an interface whose adapter cannot attach one is a
  planning error, exit 2, naming the interface and the cause (since
  sl-3j7c both browser backends wear costumes, so it is an adapter with
  no browser, such as `:sms-mock`). Every denial at a page nobody is allowed
  on (`#{}`) carries the label `only the refusal was seen: no user type is
  let in here` — an empty set is a claim about an address. A session lost
  during the run says where: `member: session lost during the run —
  somewhere after Editor [proved] and before Settings [failed]; checked
  since: Admin, Reports, Nav.admin` — what an application that logs the
  user out on a refusal would have spoiled. The two report fixes from the
  acceptance: the last console line was labeled `failures:` on a run
  where nothing failed; it is now three lines labeled for what they list
  — `failed:`, `not measured:`, `settle:` — and the headline's
  denominators are the plan's counts, the same on every run, with the
  checks whose session never ran named beside them (`0 of 4; 0 vacuous; 2
  unobserved; 2 not run`), `allowed` and `controls shown` included
  (`allowed: 4 of 7 let in; 3 not run`). The record gains `:disabled` as an answer, `:fn`
  as a login kind, `:not-checked` in the bounds, `:nobody-let-in` and the
  vacuity reason `:nobody-saw-it-enabled` on checks, `:not-run` under all four
  ratios, and the bracket on a lost session's `:vacuous-by` entry; the
  console, the HTML grid, the JUnit suite, the `denials-record` topic and
  `docs/derived-denials.md` all carry them. The HTML grid draws every
  check the console and JUnit do: a hand-written control row has a grid
  row, a session's closing revisit has its own cell (a session lost at its
  last proving page is red there), a matching refusal's flash is shown,
  and a browser that could not start says so. Costume logins and the costume
  layer moved to 0.5.9 (sl-tewr).
<!-- entry: sl-d5c4 -->
- **Errata: where the two browser backends answer differently, by
  design.** A new section of `docs/INSTALL-TIERS.md`, after the table of
  what each backend offers, for the places where both answer the same
  question and the answers differ — and stay different, each backend
  keeping its own framework's meaning. Two entries. "Enabled" on an
  `aria-disabled` control: WebDriver reads the native HTML state only
  (the state that blocks interaction), Playwright also counts
  `aria-disabled` (the state that tells assistive technology the control is
  disabled while it still takes clicks) — so `should see X disabled`,
  `should see X enabled` and the derived-denials signature
  `:element-disabled` answer differently on such a control; the measured
  table, the versions it was measured on, and the three ways out (change
  the application, write a custom step, test on one backend). Switching
  into an iframe found as a nested collection member: WebDriver refuses by
  name (the message quoted verbatim), Playwright switches. Each entry names
  the live test that pins the difference; a guard test holds the entries
  and the pins to each other, so a new by-design difference pinned in the
  live tests without an entry fails the build. The two frames carry the
  note in the generated builtins reference; the derived-denials page and
  topic point at the section.
<!-- entry: sl-owyb -->
- **Example 09: derived denials, built to be broken.** The three-role
  access site and the project that declares it move from the test tree to
  `examples/09-derived-denials`: `sl run` from its directory starts the
  bundled site, runs two scenarios and the matrix, and exits 0. Its README
  has a "Break it on purpose" table — one edit per answer the matrix can
  give (escalation, broken entitlement, class mismatch, both unclassified
  shapes, a wrong locator, a failed login, a session lost mid-run, a dead
  application, the control the two backends read differently, a login by
  function, the skipped matrix) and every planning error (no proving page,
  a control on a page its user is refused, a broken file, a costume on
  Playwright), with the exit code and what the record names. A live suite
  on both backends runs exactly those cases from copies of the example,
  every assertion on the record or the `--edn` summary; a unit test holds
  the README's table to the suite's case list both ways. The `examples`
  agent-doc topic gains the expectations file verbatim.
<!-- entry: sl-xiur -->
- **A readiness helper that dials every address of a hostname.** The JVM
  resolves `localhost` to a list (`127.0.0.1`, then `::1`) and connects to
  the first address only, while dev servers often bind one family alone
  (`ng serve` binds `[::1]`), so a `setup.clj` probe written the natural
  way reported a frontend down that the browser reached fine (the Conduit
  baseline's F8, forty hand-written lines of fallback). The new optional
  helper `shiftlefter.readiness/wait-for` takes a URL or host and port,
  tries each resolved address in turn until one answers or a deadline
  passes — never dialing or pausing past it, so a late answer is not
  taken (the first pass always runs, however short the deadline) — and returns the answering address beside your URL, unchanged
  (its TLS name, Host header and origin are the ones you wrote), or throws
  a setup error naming every address tried and the refusal each gave. A
  host with an underscore (a docker-compose service name) is read; a URL
  with no scheme (`localhost:4200`) is refused with "add http://". Nothing
  calls it by default. `sl doctor` gained a `:base-url-families` probe that
  says which family a configured `:base-url` answers on and warns on the
  mixed case; it dials a loopback host only, never a remote one.

<!-- entry: sl-9qli -->
- **`:identity-drift :error` fails the step.** The declared-identity read
  (an intent element's `:role`/`:name` against the browser's computed role
  and accessible name, on every resolution, both backends) shipped at
  `:warn` with `:error` rejected at load until its meaning was decided. It
  is decided: a drift or a missing value is an assertion failure of the
  step — the control found is not the control declared — so the op never
  runs on it, the scenario is `:failed`, the run continues, exit 1. The
  read first polls within the step's own deadline (a label mid-render may
  settle; the verify default is 3000 ms), then the step fails with the
  finding as its error, message the same line the lint prints. An
  unverified read — stale, detached, a driver error after the reader's own
  retry — polls the same way at `:error` and then fails the step before the
  op runs, as unobserved: the read was never made, so the scenario reads
  ERROR and the run exits 4; a read that becomes possible inside the
  deadline passes. An element not there yet keeps the op's own error, and
  at `:warn` an unverified read never changes the step. The finding still rides the step for the inline line and the
  run-level tally, so nothing in the reports changed shape. The `:all`
  umbrella now reaches this kind like every kind but `:unknown-interface`:
  `:all :error` fails on drift, `:all :off` silences it, a named key wins.

<!-- entry: sl-pc58 -->
- **`--step-delay` paces a run for a person watching.** `sl run
  --step-delay 800ms` (config `[:runner :step-delay-ms 800]`; the flag wins,
  and `0ms` turns a configured pace off) ends every step that ran with the
  pause: passed, failed or pending, and each step inside a macro. It comes
  after the step's time is taken and after capture, never before the step,
  so step durations leave it out. Scenario and run times are wall clocks
  that hold it, so a paced run says so: `:run/step-delay-ms` in the EDN
  record, `paced 800 ms/step` in the HTML header, a `paced:` console line,
  and a JUnit property. The flag needs its unit (`ms` or `s`); a bare `800`
  is refused. Headless runs pause too. Not paced: the derived-denials
  matrix, hooks and dry runs. An abort or Ctrl-C during a pause stops the
  run as it would between two steps. docs/lifecycle.md § Pacing a demo run.

<!-- entry: sl-mgmw -->
- **`-n` is the short flag for `--dry-run`.** The make/rsync/git "show what
  would happen, do nothing" letter, for the human who types the plan check
  all day; the long form stays everywhere the product writes it (docs,
  hints, `sl orient`), because a cold reader guesses `--dry-run` and not a
  letter. There is no `sl dry` verb.

<!-- entry: sl-w4eq -->
- **Nested intent addresses: two levels is the promise.** An indexed
  instance that is itself a collection root, then an index and an element
  inside it — `UserManagement.accounts[-1].logins[-1].ip`,
  `accounts[1].logins[*]` — is a stated, asserted contract on both browser
  backends: negative indexes and post-index elements at either level, one
  `[*]` per address. Deeper addresses resolve by the same walk, uncapped and
  unwarned, but are incidental: unpromised, unblocked, unasserted. The
  resolver did not change; the promise was verified live and pinned in the
  unit suite, the locator playground's self-check, and AGENT.md's examples
  topic.

<!-- entry: sl-cjpk -->
- **`fills` replaces; `types … into` appends.** `fills O with 'text'` now
  means the same thing on both browser backends: whatever the field held is
  gone and it holds the text. Playwright already did this; the WebDriver
  backend used to send keys into the existing value, so a prefilled form
  got the text appended (the Conduit baseline's F15). WebDriver now clears,
  checks, and sends keys, with the select-all-and-Backspace fallback for a
  controlled input that puts its value back after a bare clear. The old
  behavior is honestly named: the new verb `types 'text' into O` appends
  with one key event per character on both backends, for typeahead,
  autocomplete and masked inputs. Key-event fidelity still differs by
  backend (Playwright's `fill` fires one input event; WebDriver fires a key
  pair per character), and the builtins say so. `clears`, `presses` and
  `selects` are unchanged. Pinned by a prefilled-field fixture page and a
  live pair on both backends.

<!-- entry: sl-37b2 -->
- **Declared identity: `:role` and `:name` beside the binding, read live.**
  An intent element can now say what it is as well as how it is found —
  `:role "button"`, `:name "Place order"`, either key alone or both. On
  every resolution of a declared element, on both browser backends, the
  framework reads the browser's own computed role and accessible name
  (the W3C endpoints under WebDriver, Playwright's role engine under
  Playwright; never a script of ours; a reference matching two elements
  is reported as ambiguity on both, never the first one's identity)
  before the step acts, with no
  caching, and compares it exactly after whitespace normalization. A
  mismatch, or a declared key whose live value is absent, is a warn-level
  finding: one stderr line per element per run with the occurrence count,
  an `:identity-lints` entry under the EDN summary's `:diagnostics`, and the
  finding on the step in the HTML report; the step's status never changes.
  Checked on every resolution; when a read cannot complete the occurrence is
  reported as unverified, never assumed. Governed by the new
  `:identity-drift` enforcement kind, `:warn` by default and `:off` the one
  switch (`:error` is rejected at load until sl-9qli defines it). An
  undeclared element takes exactly the path it took before: no read, no
  extra driver command. This makes the sentence
  [Choosing web locators](docs/LOCATORS.md) has carried since June true.

<!-- entry: sl-xh38 -->
- **Playwright attaches to a running browser or Electron app.** Set
  `:cdp-endpoint "http://127.0.0.1:9333"` in a Playwright interface's
  `:config` and the run connects to a Chromium, or a desktop app built on
  Electron, that is already running with `--remote-debugging-port`, instead
  of launching a browser. Each scenario connects and disconnects; the app
  stays up, so a scenario may begin with a click and resetting state
  between scenarios is the suite's job. `setup.clj` is where the app
  starts and stops. One user per endpoint: a second subject on the
  interface in one scenario is refused, and scenarios on it run one at a
  time whatever `--max-parallel` says (the notice line counts them under
  `cdp-attach`, a new segment in that line). `:headless` and the
  `:adapter-opts` launch keys are a planning error beside it, as is a
  costume declared on such an interface. Playwright only: on a WebDriver
  interface the key is a planning error that says so. The app keeps its
  own color scheme, where a browser the run launches, and a costume, get
  Playwright's light default; at each connect a dark app still turns light
  for about 35 ms (measured), because Playwright applies its default before
  it can be taken off. With one window open the steps run on it; an app
  with several is the next entry. See docs/AGENT.md, "Attaching to a
  running app".
<!-- no-entry: sl-h1qit (folded into the sl-xh38 entry: an attached app was turned light while connected; found and fixed before any release carried sl-xh38) -->

<!-- entry: sl-9cjbd -->
- **Switch to a window by its address.** Two new steps on Playwright:
  `:alice switches to the window whose address contains '/panel'` and
  `:alice switches to the window whose address matches /#\/(settings|login)?$/`.
  The step waits, up to the verify deadline, for exactly one open window
  to fit; if none fits by then, or several still do, it fails and lists
  every open window's address. The choice is remembered by its rule: when
  the app closes that window and makes it again (signing out and back
  in), the next step finds the new one with no second switch step. This
  is for Electron apps, whose windows share a title and change order, and
  for the web's sign-in popups and new tabs. An attached app
  (`:cdp-endpoint`) now refuses to guess: with several windows open and
  none chosen, every step fails at once with the open addresses and the
  step to write, instead of running on whichever window came first. The
  WebDriver backend refuses the two steps by name (`switching to a window
  by its address is Playwright-only`): reading another window's address
  there means visiting it, which moves focus and dismisses an open alert.
  See docs/AGENT.md, "An app with several windows".

<!-- entry: sl-7wye6 -->
- **Macro calls work in Scenario Outlines.** A macro call (`When
  :user/alice logs in +`) in an outline's steps, or in a Background that
  runs before an outline, was a planning error
  (`:macro/scenario-outline-not-supported`, exit 2). It now expands and
  runs in every row, and the reports name each row as before. A row value
  may be part of the call: `When :user/alice tops up by <n> +` looks up
  one macro per value of `n`, and a row whose value names no macro is
  `:macro/undefined` for that row. A row value does not reach the macro's
  own steps; macros still take no data. A call with a DocString or a
  DataTable is still refused.

## Fixes

<!-- entry: sl-hlvv -->
- **Playwright: a step beside an open alert no longer hangs.** While a
  JavaScript dialog is open the page is frozen, and the Playwright calls
  that take no timeout (an element count, a title read) never returned:
  the run hung instead of failing. Now, as on WebDriver by
  Chrome's default, any step except the alert steps that finds an alert
  open on its window dismisses it and fails `unexpected alert open`,
  naming the alert's text, whether the alert opened before the step or
  while it was reading. So an app that raises a dialog the scenario did
  not expect now fails the step where it used to pass silently or hang.
  `should see an alert`, `accepts the alert` and `dismisses the alert` are
  unchanged, and an alert opened by a click is still there for them. And a
  page that asks before it is left (a `beforeunload` handler) is now left
  on Playwright, as ChromeDriver leaves it: before, the navigation waited
  out Playwright's 30 s timeout and the scenario stayed on the old page.

<!-- entry: sl-scrc -->
- **WebDriver: after a page inside a frame navigates the whole page, the
  next step reads the new page.** After `switches to frame …`, a link with
  `target="_top"`, a form submit or a script setting `top.location` from
  inside the frame left the WebDriver backend looking in the old frame:
  ChromeDriver answers every element lookup there with nothing, so
  `should see` timed out on the new page and `should not see` passed
  without looking at it. The address and title already showed the new
  page. A lookup that finds nothing inside a frame now checks once whether
  the browser has left the frame, and if it has, looks again on the new
  page, as the Playwright backend does. A lookup that finds something
  costs nothing extra; outside a frame nothing changes.

<!-- entry: sl-xcrv -->
- **An intent root, or a `:cardinality :one` collection, that matches
  several elements fails; it never takes the first.** An intent whose
  `:root` matched two elements scoped every lookup to the first one. On a
  page with a header mini-cart and the cart itself, both `.cart`,
  `should see Cart.total with text '$10'` read the mini-cart and passed,
  and `should see 3 Cart.item elements` counted the mini-cart's items only.
  A collection declared `:cardinality :one` that matched two did the same
  with no index. Both now fail at once, `:intent/ambiguous-root` and
  `:intent/ambiguous-collection`. The message names the count and the ways
  out. Different things that share a selector become different intents,
  each with a root that matches only it: a tighter selector, or one
  anchored inside a parent, with XPath as the last resort. Instances of the
  same thing become a collection of a parent intent, indexed:
  `Page.cart[2].total`. **A run that passed on the first match may now
  error.** The derived-denials matrix reads either case as ambiguous, not
  absent. `docs/LOCATORS.md` § One root, one instance has the example.

<!-- entry: sl-900i -->
- **An interrupted step stops its scenario; it is never a failed step.** A
  step body interrupted mid-call (a stopping run's interrupt, the crash
  bound's) was a FAILED step with the thread's interrupt flag cleared, so
  the scenario read as an application failure, exit 1, and the thread
  went on as if nobody had asked it to stop. It is now the same stop a run
  abort makes at a step boundary: the interrupted step and the rest are
  skipped, the scenario is held as interrupted with no verdict, its Afters
  and capability cleanup run, the flag is set again after them, and the
  run exits 4 — the scenario was not measured. An interrupt is recognized
  bare or wrapped in another error (a driver call whose connection the
  interrupt closed); the browser boundary of both backends hands it on
  untouched instead of composing it into a driver failure.

<!-- entry: sl-vjit -->
- **`selects X from Y` makes X the selection on the WebDriver backend too.**
  On a select that allows several choices, the WebDriver backend clicked the
  option, which toggles it: selecting B, then A, then B left only A selected,
  and the step passed having deselected what it named. It now clears the
  selection first and selects X, as the Playwright backend does. Selecting a
  disabled option (or one in a disabled group or select) now fails at once on
  both backends; it passed on WebDriver with nothing selected, and Playwright
  waited out its timeout.

<!-- entry: sl-gcuz -->
- **A Playwright browser that goes away mid-step is "couldn't observe", not a
  failure.** When the Playwright backend lost its browser, or the driver
  process that talks to it, during a step or a derived-denials check, the
  result was counted as a failure, where the same loss on WebDriver was
  unobserved (exit 4). Both backends now read it the same way, and a
  Playwright navigation that times out reads as "SUT silent", as WebDriver's
  does.

<!-- no-entry: sl-rowy (folded into the sl-gcuz entry: a Playwright driver process killed mid-look was still a failed look; found live in sl-qozj before any release carried sl-gcuz) -->

<!-- no-entry: sl-qozj (live checks only, no code changed; its findings shipped or ship under sl-rowy and sl-scrc) -->

<!-- entry: sl-foms -->
- **An aborted run's JUnit file says so.** A run stopped with Ctrl-C or
  `sl daemon abort` exits 4, but its JUnit file showed no failure and no error.
  It now carries one error, "run aborted: …", wherever the abort landed,
  including between setup groups.

<!-- entry: sl-lyxx -->
- **`should see 0 X elements` passes when X's container is not on the page.**
  When X's region was absent (its root not rendered, an index past the
  instances, an empty collection), counting X failed, while `should not see X` passed on the same page. A count of an
  absent container is now zero, for `waits for 0 X` too. A reference that
  cannot be read (two matches, a zero index) still fails at once.

<!-- entry: sl-ktzu -->
- **The HTML report no longer loses the verdict to unusual step data.** A
  keyword or symbol in a step's error data that printed `</` or `<!--` made
  the report writer throw: the run exited 3, no report was written and the
  real verdict was lost. It is now written as text. A `NaN` or infinite
  number in the data no longer leaves the page blank, and a page that cannot
  be drawn shows an error instead of nothing.

<!-- entry: sl-ft8d -->
- **On Playwright, `should be on` no longer passes on a browser that is
  gone.** The page address came from a field the Playwright client keeps
  locally, so with the driver process or its pipe gone the last address came
  back and `should be on X` passed. The address read now makes a round trip
  to the browser first, never into the page, so it cannot hang beside an
  open dialog. A browser that cannot be reached reads UNOBSERVED (exit 4),
  as every other read does.

<!-- entry: sl-ylf1 -->
- **A report that cannot be written is caught before the run starts.** A
  `--junit-xml` or `--html` path under a regular file, or inside a folder the
  run cannot write to, let every scenario pass and then ended the run with
  exit 3 and the JVM's `Not a directory`, naming neither the path nor the
  report. It is now a planning error, exit 2, before any setup `:start` runs,
  and `--dry-run` reports it too. The message names the report, the flag or
  config key it came from, the path and why.

<!-- entry: sl-azgh -->
- **A regex escape in a capture pattern stays regex.** In a capture pattern,
  `\p{L}`, `\p{Alpha}` and `\x{41}` were read as the binding tokens `{L}`,
  `{Alpha}` and `{41}`, giving a planning error with a mangled pattern or
  "Unresolved binding token {L}" at run time. A binding token is now `{name}`
  or `{name.path}` whose brace is not part of a regex escape (`\p` `\P` `\x`
  `\N` `\b`), not an escaped brace and not inside `\Q…\E`. Everything else
  reaches the regex as written.

<!-- entry: sl-w2d5 -->
- **The JUnit file stays parseable whatever text a page puts in a message.**
  Only some control characters were cleaned out, so a name or message holding
  U+FFFE or U+FFFF made the whole file unreadable to a CI parser. Every
  character XML 1.0 does not allow is now replaced with U+FFFD, so the reader
  can see something was there.

<!-- entry: sl-192q -->
- **A worn costume never runs a change twice.** When a step on a costume's
  browser failed, the costume treated almost any WebDriver error as a lost
  connection: it attached again and ran the step a second time. An ordinary
  answer such as `element click intercepted`, `element not interactable`,
  `unexpected alert open`, a closed tab or a page-load timeout repeated the
  click, the fill or the navigation, and after a closed tab the repeat landed
  on whichever tab the new session picked, in a browser that also holds your
  own tabs. Now only a dead connection (the session gone, or ChromeDriver or
  the browser unreachable) attaches again. A step that only looks retries
  once. A step that changes something fails instead, saying the connection
  dropped during it and it was not retried, and the run counts it as
  unobserved (exit 4), not as your app failing. Every other error is passed
  through as the answer it is.

<!-- entry: sl-8j8g -->
- **A run that wears a costume no longer leaves its ChromeDriver running.**
  Nothing released a worn costume's driver at the end of a run, so every cold
  run that wore a costume on WebDriver left a ChromeDriver behind after it
  exited, still attached to the logged-in Chrome; under the daemon the
  attachment stayed until the daemon stopped. Now the end of every run ends
  each costume's session and stops its driver, together with the run's hold
  on the costume. The costume's Chrome stays open and logged in.

<!-- entry: sl-bznf -->
- **A browser that fails while it is being set up is closed.** When anything
  went wrong after the WebDriver backend had started a browser (a bad
  `:page-load-timeout-ms`, for one), the scenario failed and left ChromeDriver,
  Chrome and a profile folder behind, once per scenario. The same happened
  when an adapter's `:impl-key` did not match what its factory returned. Both
  now close what was started before reporting the failure.

<!-- entry: sl-1lmg -->
- **A Playwright launch that fails partway stops its driver.** When the
  Playwright backend failed after starting its driver process, the process
  was left running. It is now closed, with any browser it started, before the
  error is reported.

<!-- entry: sl-a8j1 -->
- **`sl costume destroy "" --force` no longer deletes every costume.** A
  costume is the folder named for it in the wardrobe, and no command
  checked the name: an empty name was the wardrobe itself, so destroying
  it with `--force` deleted every costume's saved logins, and `..`
  deleted the wardrobe and then failed. A name like `a/b` was stored as
  `b`. Every `sl costume` command, the REPL functions, a subject's `:wears`
  and a `:costumes` key now hold a name to one rule (letters, digits,
  `.`, `_` and `-`, starting with a letter or a digit; the rule
  `--take-costume` used admitted `.` and `..`) and refuse anything else
  before touching a file. A delete also refuses any folder that is not
  directly inside the wardrobe, a link included. `sl costume list` shows
  only folders a command can name and counts the rest.

<!-- entry: sl-u4nl -->
- **`should be on` reads an address with a raw `|` in its query.** A
  browser reports its address in the form the URL standard gives it, and
  that leaves a few characters raw (`|`, `{`, `}`, `^`, `` ` `` or `\` in
  the query or fragment, `[`, `]`, `|`, `^` or `\` in the path, a `%` that
  starts no escape). The comparison refused such an address as unparseable, so
  `should be on Feed` failed on a browser sitting on `/feed?q=a|b`, and so
  did `should be on exactly` with the same address on both sides. Those
  characters are now percent-encoded for the comparison only, on both
  sides; nothing else is normalized and nothing is decoded, so `/a|b` and
  `/a%7Cb` compare equal and `%41` is still not `A`. `opens the browser to`
  replays such an address: a whole one is sent as written, and a relative
  one (a captured path, `'/search?q=a|b'`) resolves against `:base-url`
  with those characters escaped. An address with no
  path, such as `about:blank`, is no longer on the root region. The
  strings Chrome reports are pinned live on both backends.

<!-- entry: sl-urgg -->
- **`selects X from Y` picks the same option on both backends.** The
  WebDriver backend took the first option whose text CONTAINED X — with
  "Dark Red" before "Red", `selects 'Red'` chose "Dark Red" — and could not
  select by value, where Playwright selects the option whose value or label
  EQUALS X. WebDriver now matches exactly too: the option's label (its
  `label` attribute, else its text with whitespace collapsed) or its value,
  the first in document order when two match; a name that is only part of
  an option's text selects nothing and fails. Pinned live on both backends.

<!-- entry: sl-b2fz -->
- **`should not see` no longer passes when the look itself failed.** On
  the WebDriver backend `visible?` answered `false` for almost any
  failure — a dead connection to the driver, a session the driver no
  longer knows, an invalid locator — so `should not see X` passed on a
  browser that never looked. It now answers `false` only for absence (the
  driver's "no such element", or a query whose match left the page between
  the find and the read) and raises everything else: `should not see`
  ends in an error, `should see` and `waits for` fail with the transport's
  own error instead of "not visible", and when the driver never answered,
  all three are unobserved (exit 4); a costume browser now reconnects on a
  dead session for this read as it does for the others. Playwright
  already raised.
<!-- entry: sl-zg4q -->
- **`should not see X[0]` no longer passes.** Intent indices are 1-based,
  and `[0]` (or `[-0]`) names no member, but `should not see Feed.post[0]`
  passed with posts on the page: the look read the invalid index as
  absence, and the dry run accepted it. A zero index is now refused when
  the run is planned (exit 2, the dry run included), on any step's element
  and on a drag's target, whatever `:unknown-object` is set to; a zero
  index that reaches a look anyway is an error, never absence.
<!-- entry: sl-jmks -->
- **A step that needs one element and finds two now says so, on both
  backends.** A plain element (or a raw `{:css …}` locator) whose locator
  matched two things behaved differently by backend: WebDriver silently
  acted on the first — W3C Find Element is the first result of Find
  Elements — and Playwright threw its raw strict-mode violation. Now every
  single-element step (clicks, fills, `should see X`, every `with text` /
  `value` / `attribute` / `enabled` / `matching` read, `should not see X`,
  frame switches) fails with `:intent/ambiguous-element`, naming the
  reference and the element in the same words as a collection without an
  index (`Login.submit: element 'submit' matched 2 elements but no index
  was given — add [n]`), at once and never retried. The WebDriver adapter
  asks Find Elements and refuses two (no extra round trip); Playwright's
  strict error is translated into the same one. A drag names the end that
  matched two (`drags Board.card to Board.lane` with three lanes names
  `Board.lane`, on either backend). Zero matches stays
  not-found under the existing retry; the count step and `[*]` still count
  every match. In the derived denials matrix a landmark or control whose
  locator matches two is an unclassified cell with the reason named
  (`ambiguous: …`) — a counted failure, never read as absent (which could
  have read a denial or an escalation off a binding naming two things).

<!-- entry: sl-zpau -->
- **Playwright: switching windows and frames really switches.** The
  Playwright adapter's `switches to the next window` only brought the next
  tab to the front, and `switches to frame …` only noted the frame — every
  later step kept talking to the first page, so a popup or a form inside an
  iframe could not be read on that backend. The adapter now holds the
  current page and the current frame and routes every call through them:
  page-level calls (address, title, navigation, keyboard, screenshot) go to
  the current window; element lookups go through the current frame, or the
  page when none; a frame switch made inside a frame goes one level deeper,
  as WebDriver's does; a window switch resets the frame, and so does a
  top-level navigation, as WebDriver's does — a payment frame whose submit
  navigates the whole page leaves the next step reading the new page, a
  navigation inside the frame stays in it, and a frame removed by script
  fails every lookup loudly (`:browser/frame-detached`, WebDriver's no such
  frame). A closed current
  window fails every step loudly on both backends (the way out named:
  switch to another window), and `switches to the next window` is the
  recovery — it goes to the first window on both. A window the page opens
  from a timer is listed (the sl-fgh0 pump before the page list); alerts
  are listened for once per browser context, so a second window's alert is
  seen. The browser protocol gains `list-windows` (opaque handles in
  creation order, address and title only on request) and
  `switch-to-window!`, and next-window is built on them on both backends —
  on WebDriver the adapter reconstructs creation order from ChromeDriver's
  newest-first report (INSTALL-TIERS § Errata, sl-zpau), so "next" lands on
  the same window on both.
  Live suite: three windows and their order, a timer-opened window, a
  nested frame, the closed-window recovery, on both backends. Fixture
  pages `:timers` (popups) and `:frames` (nested).

<!-- entry: sl-fgh0 -->
- **Playwright: an alert raised from a timer is seen.** The Playwright
  adapter keeps the page's last dialog in an atom its `onDialog` listener
  fills, and the Java client runs listeners only inside a call that reaches
  the driver — so an alert the page raised after the click returned
  (`setTimeout(() => alert(…))`) was invisible to `should see an alert`
  however long it polled, until some other step made a round trip. Each
  dialog read now pumps the driver's pending events first. The pump itself
  is a context cookie read, never a read that evaluates in the page: a
  page with an open dialog is frozen until the dialog is handled. The
  address read and the console drain pump the same way, and the live suite
  holds the case (`should be on` beside an open alert answers inside the
  ordinary poll budget on both backends). On the way, the two
  alert assertions read "no alert" the same on both backends now (WebDriver
  throws, Playwright answers nil): the bare `should see an alert` no longer
  passes vacuously on Playwright, and `should see an alert with …` no
  longer fails fast on WebDriver instead of polling for an alert the page
  raises a moment later.

<!-- entry: sl-rl57 -->
- **Playwright: the page address read right after a single-page click was
  stale.** The Playwright adapter's `get-url` answered from the Java
  client's cached frame address, and the client delivers the driver's
  events only inside a call that reaches the driver — so an address the
  page moved itself (`history.pushState` after a click) stayed invisible to
  `should be on` and to the new page-address capture until some other step
  made a driver call; a bare `should be on` issued straight after the click
  spun on the address being left until its deadline. `get-url` now makes
  the same cheap round trip the console drain already makes before it
  reads. WebDriver asks the browser on every read and was never affected.
  Found by the sl-rl57 live pair; the live suite now holds the case on both
  backends.

<!-- entry: sl-vkrq -->
- **A runner crash no longer abandons the scenarios it was running.** When
  ShiftLefter's own code threw mid-run, the process exited 3 within
  milliseconds: a scenario in flight on another worker never ran its After
  hooks or closed its browser (cold), or kept running inside the daemon and
  took its NEXT step after the client already had exit 3 (warm); the
  crashed scenario's own capabilities leaked whenever the throw came after
  provisioning; and the crash record never said who was in flight. Now, in
  order (Chair rulings V1 and V2, 2026-11-17): the record is written
  FIRST — the exception and its stack, the crashed scenario, every
  in-flight scenario with the step it was on, and how many never started —
  to the JUnit `sl-crash` suite and the HTML crash line when configured and
  to stderr always, before any clean-up begins; then the crash arms the
  same request the abort reads, so each running scenario stops at its next
  step boundary and runs its After hooks and capability clean-up (the
  crashed scenario's own too, from the wrapper's catch, only the phases it
  had not reached); then the runner waits up to 30 seconds — one default
  step deadline, a ceiling that ends the moment the running scenarios
  finish — before returning exit 3, so the daemon's client is answered
  only after the clean-up; whatever still runs past the ceiling is named in
  the record and interrupted as before. Clean-up outcomes (cleaned, failed,
  still running at exit) are appended to the record and to the lines under
  "Runner crash:"; interrupted scenarios carry `:held {:reason
  :interrupted}` and never a verdict row. A worker that outlives its run
  holds a stale run token: it starts no further step and writes nothing
  into the next warm run's registry. When two scenarios crash at once
  (`--max-parallel` 2 or more), each crash is kept: the second one's
  exception and scenario are on the record as `:also-crashed`, in the
  JUnit body and on stderr ("also crashed: …"), and that scenario counts
  as crashed, never as not started; the exit stays 3. The clean-up is best effort, and the
  lifecycle and exit-code docs now say so: if the environment looks wrong
  after an exit 3, reset it. The sl-io05 instrument gains `@after-steps`
  and `@after-afters` trigger points so the after-provisioning escape has
  a repro.

<!-- entry: sl-hvi0 -->
- **The WebDriver backend no longer leaves a Chrome profile directory in
  the system temp directory for every browser it closes.** ChromeDriver
  makes a temporary profile for each session
  (`org.chromium.Chromium.scoped_dir.*` on macOS) and removes it a few tens
  of milliseconds after it answers the request that ends the session. We
  stopped ChromeDriver the moment that answer arrived, so the removal never
  finished: one directory of 8 MB or more was left per browser session, by
  every `sl run` and every scenario. On our own machine 5445 of them filled
  the disk in four days. Now closing a browser ends the session, waits
  until that session's own profile directory is gone (about 30 ms measured;
  at most 5 seconds, after which one line on stderr names the directory
  left behind and the run carries on), and only then stops ChromeDriver.
  The same for the REPL, costume clean-up and the SIEVE server. A
  ChromeDriver you started yourself (`:webdriver-url`) was never stopped by
  us and is unchanged. NOT fixed by this: a run that is killed outright
  still leaves what it had open, on both backends (a killed Playwright run
  leaves its unpacked driver, about 155 MB); and directories left by
  earlier versions stay until you delete them. Playwright's ordinary close
  was already clean.

<!-- entry: sl-uxa7 -->
- **`clears` on the WebDriver backend now tells the page the field was
  emptied.** It was the driver's bare Element Clear, which empties the field
  and fires `change` but no `input` event. A form that keeps its own model
  on `input` (an Angular reactive form; a React or Vue controlled input)
  never learned the field had changed, so `clears X` followed by a save
  saved the OLD value, while the same scenario on Playwright saved the empty
  one. We found it the hard way: two scenarios in our Conduit project were
  recorded as defects of the app and were this. Now `clears`, and the
  emptying that `fills` does first, use real key presses on a text control
  (select all, then Backspace; Command on macOS, Control elsewhere, read
  from the browser's own platform), with the driver's clear only if the value survives
  them. An already empty field is left alone. Controls that do not take
  typing (date, time, color, range, checkbox, select, editable content,
  disabled or read-only fields) are unchanged, the driver's own refusal
  included. After `clears` the focus now stays in the field, and `change`
  fires when it loses focus, as for a person. Playwright is unchanged. A
  live test on both backends pins it.

<!-- entry: sl-j2c3 -->
- **`sl orient` and the run now agree about the same project in four places
  where they did not.** The rule: a fact that needs no feature file (config,
  setup declarations, glossary, step definitions, the classpath) is reported
  the same by both; a fact about the features belongs to `sl run --dry-run`.
  - *An adapter whose dependency is missing.* `:adapter :playwright` without
    Playwright on the classpath was a planning error for the run (exit 2,
    `:config/adapter-not-bundled`) while `sl orient` said the project was
    fine. `sl orient` now reports the same error with the same message. The
    check asks the classpath each time it runs.
  - *Built-in adapters cannot be removed.* The registry a setup group's
    `:start` returns is laid over the built-in adapters, by adapter name, a
    whole entry at a time: a built-in it names is replaced, one it leaves
    out is still there. Before, a `:start` that returned a registry without
    a built-in removed it for that group, which `sl orient` and the dry run
    could not see. `:setup/bound-adapter-missing` remains for a config that
    names an adapter nobody provides, and no longer speaks of removal.
  - *`hooks.clj` and `expectations.edn`.* `sl orient` never loaded either,
    so it said a project was fine where `sl run --dry-run` exited 2 on a
    `hooks.clj` that did not compile, an invalid `expectations.edn` or the
    settle-timing rule. Both now make the same project check, one function,
    and report the same error.
  - *What orient does not check, as data.* `sl orient --edn` carries
    `:not-checked [{:what :features :gate "sl run --dry-run"}]`, the machine
    form of the "Not checked: your features" line the human output has.
  - *Warnings in the HTML report.* The report drew no lint of any kind. It
    now has a "Warnings" section listing the run's config, glossary and tag
    warnings, each with its file where it names one, on a passing report as
    on a failed one. The JUnit file carries the same warnings as
    `<system-err>` on each feature suite, in the words the console prints
    ("Config warning: …"); JUnit has no place for a run-level note, so the
    block repeats per suite. A file from a run with no warnings is unchanged.
  - *`sl orient --edn` exits 1 on a broken project.* It printed the
    projection and exited 0 whatever the projection said, while the human
    form exited 1. Both forms now exit 1 when the projection's `:status` is
    `:error`; `--edn` still prints the whole value.

<!-- entry: sl-djlc -->
- **An unknown key on an interface, or in its `:config`, is now a planning
  error instead of a setting silently not applied.** Interface keys passed
  through the config check untyped, so a misspelled, stale or misplaced key
  loaded clean and did nothing: `:pruning :found` ran on the default, and
  `:members :current` on a WebDriver interface was accepted and ignored.
  Our own page was wrong the same way: docs/INSTALL-TIERS.md showed the
  Playwright `:members` key (and `:pruning` before it) on the interface
  entry, where the adapter never sees it; only `:config {:members …}` has
  ever worked. Now an interface entry takes `:type`, `:adapter`, `:config`,
  `:shared-impl?` and `:timing` and nothing else, and the `:config` of a
  bundled adapter takes the keys that adapter reads plus `:base-url`
  (table in docs/INSTALL-TIERS.md, "Interface keys are checked"). Anything
  else is `:config/unknown-interface-key` before any browser starts:
  exit 2 from `sl run` and `sl run --dry-run`, and an `[error/config]`
  line from `sl orient`. The message
  names the interface, the key and the adapter, and says where the key
  belongs (`:members belongs under :config`), which adapter does read it,
  or which key was probably meant (`did you mean :members?`). **A config
  that carried such a key and ran will now refuse to run until the key is
  moved or removed.** The keys inside `:adapter-opts` are checked too
  (the next entry). Not checked: the `:config` of an adapter a project
  supplies through `setup.clj` — an adapter name a setup group declares in
  `:adapters`, a built-in it replaces included. The
  Etaoin adapter's docstring listed a `:webdriver-url` config key that
  nothing read; it is gone from the docstring.

<!-- entry: sl-0jjj -->
- **A key inside `:adapter-opts` that the adapter does not read is now a
  planning error instead of being dropped.** The Playwright adapter reads
  three keys from `:adapter-opts` — `:browser-type`, `:channel` and
  `:headless` — and passed nothing else on, so any other key loaded clean
  and did nothing; that is how `:channel` went unread for releases
  (fixed in sl-3lq4). Our own docs said these options were "merged into
  the backend's native option map without translation", which is true
  only of Etaoin. Now each bundled browser adapter declares the keys it
  reads as one spec in its registry entry: Playwright's three, and the
  WebDriver adapter's 26 (Etaoin's own driver options, read from the
  source of the pinned Etaoin version). Any other key is
  `:config/unknown-adapter-opt` before any browser starts — exit 2 from
  `sl run` and `sl run --dry-run`, an `[error/config]` line from `sl
  orient` — naming the keys the adapter reads, the other adapter when it
  is that one's key (`:size is read by the :etaoin adapter, not by
  :playwright`), or the key probably meant (`did you mean :channel?`). A
  value of the wrong shape (`:browser-type :chrome`, `:args
  "--no-sandbox"`) is `:config/invalid-adapter-opts`. **A config that
  carried such a key and ran will now refuse to run until the key is
  removed.** Table in docs/INSTALL-TIERS.md, "Passing Backend-Specific
  Options".

<!-- entry: sl-6ux1 -->
- **`--edn` planning errors carry their file and line.** The exit-2
  summary's `:planning :errors` entries now carry `:def-site` — `{:file "…"}`
  or `{:file "…" :line N}`, the same site the console prints as the error
  line's `(file:line)` suffix — beside `:type` and `:message`. A program
  reading the stream points at the offending `expectations.edn` cell,
  `subjects.edn` entry or config line without parsing prose. Absent on an
  error with no declaration site. Documented in `docs/REPORTS.md`.

<!-- entry: sl-p4cl -->
- **A timed-out poll never ends before its deadline.** The oracle kernel
  (`shiftlefter.step/poll-until`, behind every `should see` and `waits for`
  retry) kept time with the millisecond wall clock, so a poll could end up
  to a millisecond before its deadline — the start instant's lost fraction
  — and a live lower bound caught one at 1199 ms against 1200. The kernel
  now keeps time with the JVM's monotonic nanosecond clock and compares the
  deadline in nanoseconds; the budget it hands a driver call and the sleep
  between attempts round up, never down. `:elapsed-ms` on a timeout is
  never under `:deadline-ms`. No deadline, interval or record shape changed.

<!-- entry: sl-g42r -->
- **A nested collection member whose node has left the page is a named
  error, on both browser backends — never an answer from the dead node.**
  On the Playwright backend under `:members :found` (not its default; see
  sl-x7rw above) a member such as
  `Feed.post[2].author` is a snapshot of one page node. If the page removed
  or re-rendered that node between the step finding it and using it, a text
  read returned the removed node's old text, so `should see … with text`
  could pass on text no longer on the page; `visible?` answered false and a
  count answered 1. Every read and action on such a member now raises
  `:browser/stale-member`. The WebDriver backend already raised the driver's
  `stale element reference` for most operations; its visibility read (which
  swallowed it into "not visible") and its count of a found element (which
  answered 1 without asking) now raise it too. What a step does with it:
  a verification step looks again and answers from the page as it is, as
  before on WebDriver; `should not see`, which does not poll, looks again
  on staleness alone; and an action step (`clicks`, `fills`, `drags` …)
  finds the member again and acts **once** more — before this, both
  backends failed such a click at once, including on a harmless re-render.
  The second find is by position, so if the list really changed the step
  acts on whatever is at that position now; a step that retried carries
  `:stale-retry` in its record and the `--edn` summary lists them under
  `:stale-retries` (docs/REPORTS.md). The derived-denials matrix takes a
  look again when the element it found goes stale before it is read.
  docs/INSTALL-TIERS.md said a stale snapshot "errors"; that is now true
  and the page says what happens next.

<!-- entry: sl-h1gl -->
- **Playwright is pinned to 1.65.0 (was 1.50.0), Etaoin to 1.1.43 (was
  1.1.42).** The Playwright coordinate you add (or the three jars you drop in
  `sl/lib/`) is now `com.microsoft.playwright/playwright 1.65.0`; the
  not-bundled error, `sl doctor` and docs/INSTALL-TIERS.md all name it, with
  the new jar sizes (the driver bundle is ~230MB). The first run on the new
  version downloads Playwright's browser builds for it — about 1.2 GB on
  disk, unprompted — and Playwright removes the builds the old version used;
  through `sl run` nothing is printed while that happens (measured: about 23
  seconds on a fast connection). The whole live suite passes on both
  backends at the new versions. One difference was found and absorbed: 1.65.0
  rejects a time budget on reading the value of a nested-collection member,
  so that read is made without one.

<!-- entry: sl-pbrc -->
- **Playwright: right-click, type, clear, drag and count work on a member of
  a nested collection.** On the Playwright backend a member of a collection
  that nests (`Feed.post[2]`, and anything addressed beneath it) is an element
  snapshot, not a locator, and five operations called locator-only methods on
  it: `right-clicks`, `types … into` (append), `clears`, `drags … to` and a
  count of the member each failed with a Java reflection message ("No
  matching method pressSequentially…", "Cannot cast …ClickOptions…"), in
  0.5.7 as well. All five now do on such a member what they do on any other
  element, as does switching into a frame found beneath one; the drag is
  performed by hand (press on the source, move over the target twice,
  release), the same sequence Playwright's own `dragTo` runs. Every other
  element operation is now also checked on a nested-collection member, on
  both backends, by its effect on the page. The WebDriver backend was not
  affected.

<!-- entry: sl-8c3l -->
- **Collection-owning intents take any locator kind; counts count what the
  address matches.** Nearest-enclosing-instance pruning (a match belongs to
  its nearest enclosing instance) was coded on `querySelectorAll` plus
  `Element.closest()`, and both take only CSS — so every element of an intent
  that declares a collection had to be CSS, and a collection selector too. The
  element half surfaced only at run time as a loud
  `:intent/element-binding-not-css` the dry run could not see (Conduit's
  friction F11 — the author split Home/Feed and Profile/ProfilePosts to route
  around it); the selector half was the load error
  `:intent/boundary-not-css`. Both error types are retired. The boundary is
  now a SET OF ELEMENTS: one fused script per hop finds the candidates and the
  boundary elements inside the scope with whatever locator each was declared
  with — CSS family or XPath — and drops a candidate whose parent walk up to
  the scope passes a boundary element. Same results as before for CSS, one
  script per hop on both backends (a fixed number of driver messages,
  however many candidates), the scope never prunes itself.
  An XPath inside an instance keeps only its in-scope results, on both
  backends and whether or not the instance's component declares
  collections: `//x` finds the instance's own matches, and a positional
  `(//x)[1]` or an upward `../x` finds nothing outside it. A
  selector the browser cannot parse is caught in the script and reported as
  `:intent/locator-invalid` with the declaration's file and line, the same on
  both backends; a locator of any other kind is a loud load error. Separately
  (friction F13): `should see N X elements` and `waits for N X` now count what
  the address matches — a bare intent address resolves to every match, so no
  `[*]` is needed. A `[*]` address is the set of every match in every
  instance: `should see 2 Feed.post[*].badge elements` counts badges across
  the posts, never posts (sl-ww3a). The rule is documented in
  `docs/LOCATORS.md` § Nested matches and § A `[*]` address is a set, and the
  agent `locators` topic, and the
  locator playground's nesting page gained a "Quoted posts" section with an
  XPath root and an XPath author.
<!-- entry: sl-k22l -->
- **Scoped lookups poll like plain ones; Playwright honors the step deadline.**
  A positive frame on an element the driver could not find always polled to
  the step deadline — but only for a PLAIN element. A scoped one (inside a
  collection instance, under an intent `:root`, or any element of an intent
  that owns a collection) failed at once with the resolver's
  `:intent/element-not-found`, `:intent/empty-collection` or
  `:intent/root-not-found`, so authors routed around it with `waits for`
  steps (Conduit had 74). Those three now join the index miss as not-yets
  inside every verify and await frame, on both backends; `should not see`
  reads each as the absence it asserts and passes; `:intent/ambiguous-*`
  stays a hard error. On a `[*]` address `should not see` passes only when
  no match in any instance is visible, and a failure names how many are
  (`Feed.post[*].badge (2 of 2 matches visible)`); a post without a badge no
  longer lets the others pass (sl-3hdd). On Playwright a typed read (`with text`, `with value`,
  `with attribute`, `matching`, `waits for … to show`) on an absent element
  blocked for the driver's own 30 s inside one attempt of our 3 s poll and
  then threw an unclassified `TimeoutError`; every auto-waiting Locator call
  inside a step is now given the step's REMAINING budget as its timeout, so
  the driver's wait is the poll and ends at our deadline, where the timeout
  is an assertion-class failure. The same rule closes a gap on Etaoin: a
  typed frame whose deadline passed with the element still absent timed out
  with no error class (a harness ERROR where the visible frame said FAILED);
  an absence at the deadline is now a FAILED verdict in every frame on both
  backends. Actions still never retry and keep their unclassified fail-fast;
  negative checks still never wait. Separately: a Playwright ACTION (`clicks`,
  `fills`, `types … into`, `switches to frame`, …) on an element that never appears now fails at the step's
  resolved deadline instead of after Playwright's 30 s default — a behavior
  change in how long one attempt may stall, not in whether it retries. The
  absent-element matrix (both backends × plain/scoped × every frame) is
  pinned as a live test, with a stub-browser twin in the unit suite.
<!-- entry: sl-cqtk -->
- **Warm runs see your environment.** The warm daemon is a JVM, and a
  JVM's environment is frozen when it starts, so `CONDUIT_SEED=/path sl
  run` never reached `setup.clj` through the daemon — `System/getenv`
  answered with the shell the daemon had been spawned from, and nothing
  said so (the Conduit baseline's F10). The wrapper now records a hash of
  the environment when it spawns the daemon, beside the `sl/lib`
  signature, and treats a different hash on a later call as staleness:
  the next idle call respawns the daemon with your current environment,
  and `System/getenv` is right everywhere — `setup.clj`, hooks, steps,
  child processes — with no accessor to learn. Per-terminal and per-pane
  noise (`PWD`, `SHLVL`, `COLUMNS` and kin, and by pattern every
  `*_SESSION_ID`, `*_WINDOW_ID`, `*_PANE*` and `*_SURFACE_ID`, so Ghostty,
  Kitty, WezTerm, VS Code and an agent's `CLAUDE_CODE_SESSION_ID` do not
  respawn a daemon another pane started) is excluded; everything else counts, which
  retires the old rule that any `SHIFTLEFTER_*` variable forced a cold
  run. With it, a rule Chair stated for every staleness check: **none of
  them ever stops a busy daemon.** A stale daemon (jar, `sl/lib`, JDK or
  environment) with a run in flight now answers the ordinary busy
  rejection — exit 2, `:daemon/busy`, never a cold run beside the warm
  one — and respawns on the next idle call; before, rebuilding the jar in
  one terminal killed the run in another about two seconds later. The
  busy message now names `sl daemon abort`, and `sl daemon status` says
  whether your shell's environment matches the daemon's. (Rider, docs
  only: `localhost` resolves to one address in the JVM; probe both
  families or dial a literal.)

<!-- entry: sl-u5gg -->
- **A driver failure is one line, and the dump is kept where you can grep
  it.** An ordinary WebDriver failure — a click on a missing element — used
  to reach the console as the driver library's own exception: its message
  was the whole exception map pretty-printed (`throw+: {…}`), and the
  `Data:` line repeated it with the chromedriver launch config and the
  driver's native stack frames, about 2.7 KB per failure; a poll timeout
  carried it twice more in its last error, and a driver that died at cleanup
  put it in the cleanup warning. Every IBrowser method of both adapters now
  runs behind one boundary: a driver exception comes out as a composed line
  — the op and the target we asked for, the W3C error code, the driver's
  own text — with the driver's `:type` and answer kept so retries and
  classification read exactly what they read before, and the FULL original
  map under `:raw` on the error. The console shows the line and the trimmed
  data; the rendered HTML report shows the line, and its embedded EDN
  island, like the `--edn` stream, carries the data and `:raw` whole, so `sl run --edn >
  run.edn` is the complete record. Playwright exceptions follow the same
  contract (`:raw` holds the class and the full message with its call log).
  The line names what the step said, first: a failure on `:alice clicks
  Login.submit` reads `click! Login.submit ({:q {:css "#go"}}) — no such
  element: …`, with `:ref` on the error's data (and on a poll timeout's
  last error). A locator typed straight into the step is named once —
  `click! {:id "nope"} — …` — the match decided by reading the reference
  as EDN, never by text. No new flag.
<!-- entry: sl-csqs -->
- **A broken `setup.clj` now says what broke.** A compile or read error in
  `sl/setup.clj` used to surface as `Failed to load setup.clj:` plus the
  compiler's wrapper line alone; the actual complaint — the unresolved
  symbol, the unbalanced paren's `EOF while reading` — sat one cause down
  and was never printed (the Conduit baseline's F9). The load error now
  carries the whole cause chain: one `caused by:` line per cause under the
  existing line, on stderr and in the EDN planning block alike, plus a
  structured `:causes` vector with the compiler's own file, line and
  column when it has them.
<!-- entry: sl-b6eb -->
- **A broken `hooks.clj` says what broke, too.** The hooks loader had the
  same loss as `setup.clj`'s before the fix above: `Failed to load
  hooks.clj:` and the compiler's wrapper line, the real complaint one
  cause down. It now reports the same way — one `caused by:` line per
  cause on the stderr `Hooks error:` line and in the EDN planning block,
  plus the `:causes` vector with the compiler's file, line and column. The
  cause-chain helper moved to its own small namespace so both loaders share
  it without the hooks loader depending on the setup lifecycle.
<!-- entry: sl-35tc -->
- **A step file that does not compile says what broke.** The third and
  commonest user Clojure file had the loss `setup.clj` and `hooks.clj` had
  before the two fixes above: `Syntax error compiling at (…/s.clj:2:26).`
  and never `Unable to resolve symbol: …`. All three loaders now build
  their error the same way, one `caused by:` line per cause, on the
  console's "Step load errors:" line and in the EDN planning block, which
  now carries each file's own error and path beside the summary.
<!-- entry: sl-1xen -->
- **A project adapter whose `:factory` throws fails that scenario, not the
  run.** The factory was called with no catch, so a project's adapter that
  threw crashed the run (exit 3), where one returning `{:error …}` failed
  its scenario (exit 4); and with several interfaces provisioned in
  parallel, the one that did come up was never cleaned up. A throw is now
  that scenario's provisioning failure, naming the adapter and the
  exception, and the sibling is cleaned up.
<!-- entry: sl-agwn -->
- **`should see X disabled` no longer passes on an element that is not
  there.** The WebDriver backend answered "not enabled" for an absent
  element, so a scenario asserting that a submit button is disabled passed
  when the button was missing from the page; Playwright waited for the
  element instead and failed slowly with an unclassified timeout. Both
  backends now treat absence as the retryable not-found it is: the
  disabled and enabled frames poll, then fail naming the missing element.
  A present, disabled control still reads as disabled (the locator
  playground's elements page gained one).
<!-- entry: sl-oyyy -->
- **`presses` reaches the page on Playwright when nothing is focused.** A
  scenario that opens a page and presses a shortcut key before clicking
  anything (`? opens help`, `Escape closes the modal`) worked on the
  WebDriver backend, which sends the key to the active element and so to
  the page itself, and timed out slowly on Playwright, which looked for a
  focused element first. Playwright now presses through the page keyboard,
  which goes to the focused element or to the page when none is, exactly
  as WebDriver does. The builtins say so; chords stay future work.

<!-- entry: sl-54jn, sl-ne6x -->
- **Every report surface says the scenario's verdict word.** The HTML
  report and the JUnit file called a failed step that *threw* an `ERROR` /
  `<error>`, while the console and the counts said `FAILED` — the
  JUnit-borrowed exception-versus-assertion split, adopted before the
  error-class contract existed. Every ShiftLefter assertion is a throw, so
  a verify step that timed out on its assertion read `FAILED` / `1 failed`
  on the console and `ERROR` in the HTML report, with
  `<error type="clojure.lang.ExceptionInfo">` in the JUnit file — two words
  for one verdict. Now an HTML row says what the run counts say: `FAILED`
  for a failed scenario however its step failed, `ERROR` only for an
  errored one (the harness family), with the error class (`assertion`,
  `sut`, `observation`) rendered as a detail line under the step, glossed
  as on the console. JUnit mirrors the exit codes: `<failure>` for every
  exit-1 verdict, `<error>` for every exit-4 one; the `type` attribute names
  the signal (`step/poll-timeout`) when the throw carried one — a keyword
  or symbol as `ns/name`, any other value (a string `:type`, a common
  idiom) as written — else the exception class. The browser verification
  family tags its signals with the error-class contract's `:assertion`
  (`:browser/assertion-failed`, a capture that never matched, an indexed
  element that never appeared, and the un-polled `should not see`), and the
  poll timeout inherits it. The console's failure block gains its `class:
  assertion` line, and the `--edn` step error carries `:error/class
  :assertion`.
<!-- entry: sl-q0l1 -->
- **A daemon stop can no longer race its own orphan sweep into a dead
  daemon.** A stop (idle reap or `sl daemon stop`) could interleave a sweep
  tick between the tick's read of the daemon state and its write-back; the
  write-back resurrected a partial state, the next warm invocation crashed
  in the idle timer, and that crash skipped the run lock's release, so every
  later invocation was told "another run is in progress" and no orphan was
  ever reaped again until the JVM died. Stops now take the sweep gate before
  the run lock, a stopped state can never be written back to life, the
  timer no-ops on a state it cannot schedule, and the run lock is released
  unconditionally. The daemon test suite's sweep pins wait long enough for
  a loaded box.

<!-- entry: sl-avs7 -->
- **A wrong-shaped Etaoin `:size` is a config error, not a failed run.**
  Etaoin's `:size` is a `[width height]` vector — but the adapter docstring and INSTALL-TIERS
  showed `{:size {:width 1280 :height 720}}`, and that map form made every
  browser step fail at provisioning (`nth not supported on this type:
  PersistentArrayMap`), counted as an error scenario, exit 4. An `:etaoin`
  interface whose `:adapter-opts :size` is not a two-positive-integer vector
  is now refused at planning: exit 2, `:config/invalid-adapter-opts`, the
  found value quoted and `did you mean [1280 720]?` when the map carries
  integer `:width`/`:height`. The docs show the vector form.
<!-- entry: sl-gsua -->
- **`--hold-unplannable` holds a vocabulary error too, and says so.** A
  scenario whose only problem was an unknown subject, verb or object at
  `:error` level (the typo, `Login.submti`) counted as plannable, so the
  flag kept it, the kept pass raised the same error, and the run exited 2:
  the flag the exit-2 hint had just named did not reach a run, and the
  hint's "N of M plan" overstated N. Now an `:error`-level vocabulary issue
  is unplannable for the flag's purposes: the scenario is held, and its
  held entry names the cause beside the binding errors — `:vocabulary-errors
  [{:type :svo/unknown-object :def-site …}]` under `--edn`, `1 vocabulary
  error(s): unknown-object` on the console held line and in the JUnit
  `<skipped>` message. The typo is never silenced; it is listed where it is
  held. The planning census on exit 2 also lists the held scenarios (`N
  scenario(s) held:` on the console, `:held` + `:counts :held` in the EDN
  summary), and under the flag it merges only the kept pass's issues.
<!-- entry: sl-8mfn -->
- **`should see <text>` on the Playwright backend reads the rendered page,
  not the DOM source.** The Playwright text read was `textContent`, which
  includes inline `<script>` and `<style>` source and hidden nodes, so
  `should see 'console.log'` could pass against text no one ever saw
  rendered while the WebDriver backend failed it correctly. The read is now
  WebDriver's own: Selenium's visible-text routine, the atom WebDriver's
  Get Element Text runs, vendored unedited with its Apache 2.0 license.
  Script source never satisfies a text assertion. An element that is not
  shown (`display:none`, its own or a parent's; `visibility:hidden`;
  `opacity:0`) reads as empty, and SVG text and a visible child of a
  hidden parent read their text, as on WebDriver. The read is not
  Playwright's `innerText`, so it can differ from your own Playwright
  code's: a faded (`opacity:0`) descendant is left out, SVG text is read,
  and a visible child of a `visibility:hidden` parent is read (see
  INSTALL-TIERS.md § Backend differences).

<!-- entry: sl-dopi -->
- **Playwright: answering an alert when none is open fails, as on
  WebDriver.** `accepts the alert` and `dismisses the alert` passed on
  Playwright having answered nothing, where WebDriver fails with `no such
  alert`; a confirm raised a moment later was then never answered. Both
  now fail at once with the same `no such alert`. An alert whose window has
  closed no longer counts as open, so it cannot satisfy a later `should see
  an alert`. One difference remains by design: Playwright hears an alert
  raised in any window, WebDriver only the current window's (INSTALL-TIERS.md
  § Errata, sl-dopi).

<!-- entry: sl-5fn5 -->
- **`sl costume destroy --force` no longer kills a process that took the
  costume's port.** A closed costume keeps its port, and the operating
  system can later hand that port to anything: your own Chrome, another
  costume, a server. Destroy treated whatever listened there as the
  costume's browser, refused with that process's pid, and `--force` killed
  it. Destroy now asks the same question wear and close ask: does the
  process on the port run on this costume's own profile folder? If not,
  the costume's browser is not running, so the costume is deleted, the
  process holding the port is named, and nothing is killed. `--force`
  kills the costume's own browser only; without `lsof`, the recorded pid
  only when it runs on the costume's profile. Destroy is refused while a
  live run wears the costume, forced or not. `sl costume list` shows such
  a costume as dead and names who holds its port.

<!-- entry: sl-3lq4 -->
- **Playwright's `:channel` in `:adapter-opts` works.** It was documented
  (drive your installed Chrome or Edge with no download) and never read,
  so following the recipe failed every scenario with "Executable doesn't
  exist". `:adapter-opts {:channel "chrome"}` now drives the installed
  Google Chrome (`"msedge"` Edge); with `PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD`
  set, nothing is downloaded. A channel with a browser type other than
  Chromium, or one that is not a string, is refused at planning (exit 2,
  the dry run included), before a browser starts.

<!-- entry: sl-ev84 -->
- **A config key that nothing reads is a planning error, at every level.**
  Only interface entries and `:timing` were closed, so a misspelled key
  anywhere else loaded clean and did nothing: `:runner {:max-paralel 4}`
  ran sequentially, `:runner {:report {:junit "r.xml"}}` wrote no report
  with exit 0, `:enforcement {:unknown-objekt :error}` left the gate at its
  default, so a misspelled object no longer failed planning, and a typo
  under `:parser` was dropped. Now every key below the top level that its
  block does not read is `:config/unknown-key` (exit 2), naming where it
  sits, what that block takes, and the likeliest key meant (`[:runner
  :report] has unknown key :junit — … did you mean :junit-xml?`). The
  values of `:runner` and `:parser` are checked against their specs too:
  `:halt-on-observation-failure :runn` read as false and is now refused,
  and so are `:allow-pending? "yes"` and `:max-parallel 0`. **The top
  level too:** an unknown or misplaced top-level key was a warning since
  0.5.2 (the forward-compat ruling of sl-hlkz); it is now a planning error
  with the same did-you-mean (`did you mean [:runner :step-paths]?`). A
  config that carried such a key and ran will now refuse to run until the
  key is fixed. A bad `[:runner :seed]` or `[:runner :capture]` value is
  now a planning error too, where it warned and was ignored (sl-08f7,
  sl-3q9r): a config seed of `-8` ran with some other seed, which defeats
  reproducing a run; every seed the runner prints is accepted back.
<!-- entry: sl-6q0n -->
- **Interface values of the wrong shape are refused at planning.**
  `:headless "false"` is truthy, so the browser ran headless; a string
  `:page-load-timeout-ms`, a string `:shared-impl?`, and a `:config` or
  `:adapter-opts` that is not a map passed planning and were silently not
  applied. Each bundled adapter now declares the `:config` it reads as a
  spec (`:headless` true or false, `:page-load-timeout-ms` a positive
  integer, `:adapter-opts` a map), and a value it refuses is
  `:config/invalid-interface-config`, naming the interface, the key and
  what it takes; an interface's `:config` must be a map and
  `:shared-impl?` a boolean.
<!-- entry: sl-9y56 -->
- **An intent file's mistakes are load errors, not silent no-ops.** A
  misspelled key — `:rol` or `:nmae` (no identity check ever ran),
  `:landmarks` (the page dropped to address-only recognition), `:locaton`
  — loaded clean; a second map after the first was dropped without a
  word; and a mistyped locator kind (`{:csss "#go"}`) in an intent with no
  collections passed load and the dry run, then failed at the step with a
  message naming no reference. Now every key an intent file is not read
  for is `:intent/unknown-key` at its line with the likeliest key meant, a
  second form is an error naming its line, and every element's `:web`
  binding must be a locator (`:css`, `:xpath`, `:id`, `:tag`, `:class`,
  `:name`, `:testid`, or a string), checked at load for every intent.
<!-- entry: sl-nemg -->
- **An index too large for a number is refused, not read as no index.**
  `Page.row[99999999999999999999]` (more digits than a 64-bit number holds)
  parsed as `Page.row`, so a count took the whole collection and a
  single-member action acted on its only member. Such an index is now a
  malformed reference: the dry run refuses it, naming the index and the
  range an index must fit.
<!-- entry: sl-xi1qu -->
- **A macro call that never ran is no longer reported as passed.** When a
  step failed, the steps after it were skipped, but a macro call among
  them had its own line reported `passed` although none of its steps ran
  (console, JUnit transcript, HTML report). The same happened to a macro a
  stopped run never reached or left part way. A call line is now `passed`
  only when every one of its steps ran and passed; `failed` and `pending`
  are as before; otherwise it is `skipped`. Scenario verdicts, counts and
  exit codes were already right and do not change.

## Docs

<!-- entry: sl-ns7p -->
- **The derived-denials page opens for a reader new to ShiftLefter, and two
  of its fixed sentences changed.** `docs/derived-denials.md` now starts
  with the problem (refusal checks multiply, so they rarely get written),
  what you write and what runs, what you need first, and where to go next.
  The claim reads "Declare who may reach each page and control you want to
  test", and the scope line reads "It does not yet test whether one user
  can reach another user's data": on the page, in the agent topics, in
  these notes and in the scope line every report prints. The page also says
  what `:url-not :region` means where it first appears, and that
  `--skip-denials` skips the checks, not the validation of the file.

<!-- entry: sl-mgkv -->
- **The derived-denials page is now two pages: a guide and its details.**
  `docs/derived-denials.md` is the guide for a person: the opening, a new
  short "How it works, in short" that follows one example and gives the
  reason for each rule, a smaller sample file, how to read the result, the
  exit codes, and what the result does and does not show. The `--edn`
  passage now reads as three answers: did my scenarios pass, did my matrix
  pass, did the run pass. `docs/derived-denials-details.md` is new and holds
  the exact rules, moved word for word: the full sample and every part of
  the file, what is derived, the patterns and limits in a result, and
  "Testing ownership by hand, today". A test now runs both pages' sample
  files through the real validator.

<!-- entry: sl-3zsu -->
- **A docs pass before the tag.** `:defaults` (plural) in
  `sl/expectations.edn` is documented: one user type's own page refusal,
  read after a `:cells` row and before the file-wide `:default`, pages
  only (`sl agent-doc denials`, `docs/derived-denials-details.md`). The
  authoring topic has a short recipe for handing a page from one actor to
  another by capturing its address. `docs/REPORTS.md` gives a one-line way
  to pretty-print a saved record, and example 09's README uses it and says
  what the Forbidden page is. Pages that list the reports lead with the
  HTML report and the EDN record; JUnit XML stays documented for a CI that
  reads it. `docs/README.md` has a row for attaching to a running app. The
  docs and these notes use American spelling throughout.

<!-- entry: sl-gtqw -->
- **Two more places the backends answer differently, in the errata.** The
  WebDriver backend's refusal to switch into a frame given as an element
  handle covers more than the errata said: an indexed element
  (`Page.frame[2]`), any element of an intent with a `:root` and any
  element of an intent that owns a collection are handles too, so the
  suggested way out is now a raw locator naming one iframe (`{:css
  "iframe#editor"}`). And a new entry: Playwright's selector engine pierces
  an open shadow root and accepts its own pseudo-classes (`:has-text(…)`,
  `:visible`) on its flat path, where WebDriver's W3C CSS finds nothing
  and refuses the pseudo-class as an invalid selector; keep locators that
  must run on both in W3C CSS or XPath. Each is pinned by a live test on
  both backends.

<!-- entry: sl-rwbb -->
- **Ownership by hand, the plain story.** The recipe in derived-denials.md
  (§ Testing ownership by hand, today) now makes the object through the
  page as its owner and captures its address with `captures the page
  address path matching /…/` — no hook `:provides`, the dry run checks the
  producer as for every capture — and cleans up by difference: a hook whose
  After removes whatever the owner published that its Before did not see,
  pass or fail. The multiple-actors pointer follows. The Conduit proofs
  project's ownership feature is rewritten to that shape (its run record
  and friction F18 say which walls fell and which remain).

<!-- entry: sl-nmmz -->
- **How to test ownership by hand, today.** `docs/derived-denials.md` ends
  with the recipe for the question the matrix does not derive — may THIS
  member touch THAT member's object: two actors of one type in one
  scenario, the object made as its owner and its addresses handed to both
  by a scenario hook with `:provides` (the one producer a project can
  declare), each depth the page offers probed and labeled as the proxy it
  is, the "unchanged" check written only after a real attempt, and the
  closing sentence that says which means were tried and how deep.
  `docs/multiple-actors.md` points to it. The worked example is the Conduit
  proofs project's `ownership.feature`; the strain of writing it by hand is
  logged on the bead as input for contracts.

<!-- entry: sl-gq69 -->
- **[What is actually tested](docs/WHAT-IS-TESTED.md).** One page mapping
  the test surfaces — the locator playground's support matrix and measured
  survival table as the headline, then the unit, live-browser, daemon,
  compliance, fuzz, golden and guard suites one line each — and explaining
  why the Cucumber compliance corpus is fetched at a pinned commit rather
  than vendored. Its tables are generated from the vars the tests assert
  against (`bin/gen-what-is-tested`), with a drift guard in the unit suite,
  so the page cannot quietly disagree with the tests it describes.

<!-- no-entry: sl-5z3oj (v0.5.8 release prep: version bumps, dated header, Stats block, pin sweep, API docs; no shipped surface of its own) -->
<!-- no-entry: sl-tjfyc (the Warden check before the v0.5.8 tag; no code of its own) -->
<!-- no-entry: sl-1854 (the Chair's first-hand walk through derived denials before the tag; no code changed, and what it found ships under its own entries or is filed for later) -->
<!-- no-entry: sl-ksvq (the Conduit project in the separate proofs repository: its README, run records and @because tags corrected around the hub suite run in its own fullstack mode; nothing in ShiftLefter changes) -->
<!-- no-entry: sl-uu0z (design sitting for the object-level axis of the access matrix: a design note and rulings, no shipped surface; its build halves are sl-nmmz, sl-rl57 and sl-rwbb, which carry their own entries) -->
<!-- no-entry: sl-4hqr (a race in the crash record added by sl-vkrq in this same release: a scenario that finished its cleanup could be listed as still running; found and fixed before any release carried it, covered by the sl-vkrq entry) -->
<!-- no-entry: sl-r4eg (Warden finding closed as a duplicate of sl-nemg; no change) -->
<!-- no-entry: sl-vtdt (Warden finding disproved in pass 2: the behavior is as specified; no change) -->
<!-- no-entry: sl-ynav (Warden finding disproved in pass 2 as specified, then superseded by the Chair 11-25: the change is sl-xcrv, which has its own Fixes entry) -->
<!-- no-entry: sl-ffwk (example 09's planning-error tests assert that no setup group's :start ran, by a marker the copy's start writes, instead of a freed port being closed, which any other listener could take; test-only) -->
<!-- no-entry: sl-so82 (the denials record specs get generators so the spec-health unit test stops failing at random — test reliability; validation of records is unchanged) -->
<!-- no-entry: sl-kp3v (-n/--dry-run is refused with exit 2 on every command but run; -n was added in this release, so no released version accepted and ignored it) -->
<!-- no-entry: sl-2vvx, sl-7zno (costume identity reads every listener on the port, compares profile paths canonically and calls an unreadable command line unknown; destroy refuses a stranger without --force; the identity check was added in this release) -->
<!-- no-entry: sl-goml (sl costume launch refuses while a run wears the costume; the worn-by lock was added in this release) -->
<!-- no-entry: sl-iq8l, sl-pg34 (a closed Playwright page is not read as a lost costume connection, and the Playwright costume attach shows the first-run download notice; wearing a costume on Playwright was added in this release) -->
<!-- no-entry: sl-xjoo (the Playwright identity read parses the accessibility snapshot by the rules its serializer writes with, so a name holding ' #', ': ', a brace, a backtick, a quote or a backslash reads, and a name longer than Playwright's 900-character snapshot limit reads unverified instead of a false drift; the identity check was added in this release under sl-37b2) -->
<!-- no-entry: sl-ryjr (Warden finding: a relative location literal with a raw | threw past the resolver's catch, and a quoted or captured location was read as a path pattern; fixes to sl-u4nl and sl-ltlf, new this release; folded into their entries) -->
<!-- no-entry: sl-havq (the select-all key for clears and fills is read from the browser's own platform, once per browser, not from the driver map or this JVM's OS; the key-press clear was added in this release under sl-uxa7) -->
<!-- no-entry: sl-ylf1 (the crash-record half: under setup.clj a crash outside a scenario writes the crash record before the group's :stop runs; the crash record was added in this release under sl-vkrq — the unwritable report path half has its entry) -->
<!-- no-entry: sl-azgh (the decoded page-address parameter follows the Encoding Standard's UTF-8 decoder, and identity names treat Unicode whitespace as whitespace and drop zero-width characters; the page-address frames and the identity check were added in this release under sl-rl57/sl-1f1f and sl-37b2 — the capture-pattern half has its entry) -->
<!-- no-entry: sl-gv9l (the derived-denials not-run record reaches the JUnit file and the HTML page, and a login function whose namespace fails to compile shows the compile error; derived denials and function logins were added in this release) -->
<!-- no-entry: sl-4s4f (the Playwright namespace compiles without Playwright on the classpath, so using the adapter without the jar gives :adapter/dependency-missing; the two type hints that broke it were added in this release under sl-innr and sl-t0h4) -->
<!-- no-entry: sl-jgnx (the crash record counts a queued scenario that never ran as not started, names a scenario that finished before the crash but had not been reported yet, and the HTML crash line shows later crashes; the crash record was added in this release) -->
<!-- no-entry: sl-2mwq (capture.sh g1 derives the failure fragment from the single run's report island — the site's dev-only capture harness; no shipped surface) -->
<!-- no-entry: sl-xwyp (the live Playwright browser tests open the bundled fixture server instead of example.com — test-only; zero external network) -->
<!-- no-entry: sl-1dx8 (the live Playwright adapter tests and the Etaoin integration workflow test open the bundled fixture server instead of example.com, and a live-network pin fails the suite if a live-gated test fetches a non-loopback host again — test-only) -->
<!-- no-entry: sl-73wa (locator playground: fixture pages in the bundled fixture server — every locator kind under a ?change= dial, every element kind with its computed identity, two nesting levels plus one incidental third, a declared-unsupported WILD page, and a machine-readable support matrix with a gated self-check on both backends — fixture-server routes and a self-check; no user-facing contract changes) -->
<!-- no-entry: sl-81p9 (spike: measured the cost of reading computed role + accessible name per element resolution on both backends; report only, no shipped surface — the build is sl-37b2) -->
<!-- no-entry: sl-gvo7 (Conduit baseline lives in the sibling shiftlefter-proofs repo; nothing in this repo's shipped surface changed; notes/conduit/ pin files moved there) -->
<!-- no-entry: sl-tz80 (a design question, answered by ruling: the allowed set is declared; its shipped surface is the re-base bead sl-xl0c) -->
<!-- no-entry: sl-64yh (the derived-denials groom umbrella: rulings R1–R13 and the stage beads; its shipped surface is sl-lqhv's entry) -->
<!-- no-entry: sl-49oy (derived denials stage 1.5: Conduit's expectations.edn, subject session declarations and run record live in the sibling shiftlefter-proofs repo; nothing in this repo's shipped surface changed) -->
<!-- no-entry: sl-xl0c (re-base of the unreleased sl-lqhv on the declared allowed set — stage 2 sitting S1–S5; the sl-lqhv entry above was rewritten to the declared shape, so this bead has no entry of its own) -->
<!-- no-entry: sl-snuc (the declaration changes of stage 2 sitting rulings S6/S9/S10/S11 — session keyed by interface, the costume as a layer, the page landmark, proving pages and the check order — land in the unreleased sl-lqhv entry above, rewritten again; no entry of its own) -->
<!-- no-entry: sl-e9wz (pre-history callouts: wiki provenance + Herald voice candidates in the sl-vision repo; nothing in this repo's shipped surface changed) -->
<!-- no-entry: sl-7kwh (repl-test's fake driver now points at an unlistened ephemeral loopback port instead of ChromeDriver's default 9515, so the bare unit suite stays green with a live ChromeDriver up — test-only) -->
<!-- no-entry: sl-rxrt (the v0.5.7 release gate — its post-tag commits touched only CHANGELOG markers and the Stats line; the release shipped under the 0.5.7 section) -->

<!-- no-entry: sl-93gh (access page set: three-role fixture pages in the bundled fixture server — redirect, a forbidden page, a refusal in place, absent and disabled controls, a page that flashes then moves, late content, a page reached only through state, an address shut to everyone, two pages that end unclassified — plus the SL project that declares them at test/fixtures/access and its live test on both backends; a test surface for derived denials, no shipped behavior) -->

<!-- no-entry: sl-ftp1 (release-tooling hygiene — the public-export leak audit now refuses any prompts/*.md literal, and the one guard-test docstring that carried one is reworded; no shipped behavior) -->

<!-- no-entry: sl-dej4 (the derived-denials executor tests run on an injected clock — the executor and the session take an optional `:clock` the runner never passes, so production stays on the JVM clock; the tests no longer sleep for real or fail under processor starvation; no shipped behavior) -->
<!-- no-entry: sl-tubq (a measurement report and its script: nested collection members on Playwright, snapshots against Locators; notes/ and scripts/ only, no shipped surface) -->
<!-- no-entry: sl-nmrc (the parent bead of the derived denials executor: everything it shipped is entered under its slices sl-5ns1, sl-tf6n, sl-beaw and sl-c809) -->
<!-- no-entry: sl-node (the unit suite no longer depends on test order: a test-runner hook empties the step registry and the intent cache before every test namespace, and the denials executor test clears before it reloads the built-in steps — test-only; no shipped surface) -->

<!-- no-entry: sl-yjjg (Warden finding: launch took back only a handed-over costume, not a run-opened one; both custody and launch are new in this release, and the sl-3j7c entry states the fixed behavior) -->
<!-- no-entry: sl-y8u0 (Warden finding: on Playwright the declared-identity read inside a frame always read unverified; identity reads are new in this release, found and fixed before any release carried them) -->
<!-- no-entry: sl-lph6 (Warden finding: the strict single-element lookup, new in this release under sl-jmks, could act on the first of two matches rendered between its two calls; fixed before any release carried it, and the sl-jmks entry already states the behavior) -->
<!-- no-entry: sl-ts46 (Warden finding: docs still said a costume on Playwright is refused at planning; example 09's README, docs/derived-denials.md and the sl-tf6n entry corrected, all about this release's own features) -->
<!-- no-entry: sl-gojo (fix to sl-8c3l, new this release; folded into its entry) -->
<!-- no-entry: sl-17ca (fix to sl-k22l, new this release; folded into its entry) -->
<!-- no-entry: sl-lsg6 (Warden finding: the crash form's cleanup outcomes were not scrubbed, so a hook's non-EDN ex-data made the --edn crash form unreadable; the crash record is new in this release under sl-vkrq) -->
<!-- no-entry: sl-53ag (Warden finding: a worker that outlived its run could still arm the next warm run's crash; crash! now checks the run token like the record's other writes; the crash record and its stale-token claim are new in this release under sl-vkrq) -->
<!-- no-entry: sl-74hq (fix to sl-x7rw, new this release; folded into its entry) -->
<!-- no-entry: sl-8d30 (fix to sl-8mfn, new this release; folded into its entry) -->
<!-- no-entry: sl-xdkx (fix to sl-8mfn, new this release: SVG text and a visible child of a visibility:hidden parent read "" on Playwright; folded into its entry) -->
<!-- no-entry: sl-p6bd (fix to sl-xiur, new this release; folded into its entry) -->
<!-- no-entry: sl-xk4v (fix to sl-ltlf, new this release; folded into its entry) -->
<!-- no-entry: sl-h8sx (fix to sl-8c3l and sl-x7rw, new this release; their cost claims restated as the counted quantity) -->
<!-- no-entry: sl-xu0u (fix to sl-3j7c and the etaoin re-pin, new this release: user-facing daemon status wording and comments only) -->
<!-- no-entry: sl-nldc (fix to sl-8c3l, new this release: its entry already says a locator of another kind is a loud load error; element bindings are now checked too) -->
<!-- no-entry: sl-b6dg (fix to sl-rl57 and sl-cjpk, new this release: the four page-address frames take Intent.element for its :shape as the generated docs said; the builtins state the fill fidelity difference; folded into those entries) -->
<!-- no-entry: sl-1f1f (fix to sl-rl57, new this release: the parameter is captured raw, with a decoded frame by the WHATWG rule; folded into its entry) -->
<!-- no-entry: sl-gvuy (fix to sl-vkrq, new this release: a second simultaneous crash is kept and counted as crashed; folded into its entry) -->
<!-- no-entry: sl-d3ug (Warden finding: a string :type in a step's ex-data crashed the JUnit writer; fix to sl-54jn, new this release; folded into its entry) -->
<!-- no-entry: sl-8z3v (Warden finding: a control character in a matrix message made the JUnit unreadable; fix to sl-beaw, new this release; folded into its entry) -->
<!-- no-entry: sl-llzq (Warden finding: the matrix ran in every unlabeled setup group; fix to sl-5ns1, new this release; folded into its entry) -->
<!-- no-entry: sl-cyg0 (Warden finding: class names :let-in / :present inverted the verdict; fix to sl-lqhv, new this release; folded into its entry) -->
<!-- no-entry: sl-tgi8 (Warden finding: a condition beside :any-of was never read; fix to sl-lqhv, new this release; folded into its entry) -->
<!-- no-entry: sl-749r (Warden finding: a second form in expectations.edn was dropped; fix to sl-lqhv, new this release; folded into its entry) -->
<!-- no-entry: sl-xyo0 (Warden finding: three malformed expectations shapes crashed with exit 3; fix to sl-lqhv, new this release; folded into its entry) -->
<!-- no-entry: sl-fdv7 (Warden finding: grouped controls were timed from their own start; fix to sl-ilq3, new this release; folded into its entry) -->
<!-- no-entry: sl-t7l1 (Warden finding: a page could move on while its controls were measured; fix to sl-ilq3, new this release; folded into its entry, with the errata line) -->
<!-- no-entry: sl-zmch (Warden finding: the matrix ignored a run abort and a second Ctrl-C; fix to sl-beaw, new this release; folded into its entry) -->
<!-- no-entry: sl-jbuz (Warden finding: a browser that could not be started counted as a failed login, exit 1; fix to sl-c809, new this release; folded into its entry) -->
<!-- no-entry: sl-innr (Warden finding: an ambiguous drag target's error named the source; fix to sl-jmks, new this release; folded into its entry) -->
<!-- no-entry: sl-d7ob (Warden finding, three edges probed: (a) an interrupted login function read as a failed login, fix to sl-tf6n; (b) a recipe acting as a wearing persona opened the costume's Chrome, fix to sl-5ns1; both new this release, folded into their entries; (c) Chrome's own error page satisfying a url-only refusal: probed live on both backends, did not reproduce (WebDriver keeps the requested address, Playwright throws), no change) -->
<!-- no-entry: sl-rgye (Warden finding: a [*] control address was accepted; fix to sl-ilq3, new this release; folded into its entry) -->
<!-- no-entry: sl-ibim (Warden finding: circumstance identity depended on key order and lost nil/false keys; fix to sl-lqhv, new this release; folded into its entry) -->
<!-- no-entry: sl-nh14 (Warden finding: JUnit, console and plan names dropped a subject type's namespace; fix to sl-beaw and sl-5ns1, new this release; folded into sl-beaw's entry) -->
<!-- no-entry: sl-9zam (test-only: the IPv6-only readiness test holds 127.0.0.1 at its port while it waits) -->
<!-- no-entry: sl-xq0t (test-only: the freshness test makes its scratch dir through fs/create-temp-dir, so the temp hook deletes it) -->
<!-- no-entry: sl-7h2d (the example 09 suite's NPE becomes a named failure, test-only; the aborted row's ChromeDriver evidence is a fix to sl-beaw, new this release, folded into its entry) -->
<!-- no-entry: sl-1upj (test-only: the example 09 README guard checks each row's Exit cell against the suite case's asserted exit, as well as its name) -->
<!-- no-entry: sl-3z0k (Warden finding: a named refusal's record hid the page let in before it; fix to sl-5ns1, new this release; folded into its entry) -->
<!-- no-entry: sl-omb7 (Warden finding: two matching classes on one line tie-broke by class name; fix to sl-5ns1, new this release; folded into its entry) -->
<!-- no-entry: sl-t0h4 (Warden finding: Playwright's identity read used the first of two matches; fix to sl-37b2, new this release; folded into its entry) -->
<!-- no-entry: sl-arym (test hygiene: the unit and e2e suites now delete the temp dirs and files they create, and the release runbook gains a once-per-release step that clears leftover sl-* dirs; development-only, no shipped surface) -->
<!-- no-entry: sl-vfu0 (test-only: the daemon suite's client-killed-run-completes-server-side read the JUnit after group 1; it now holds group 2 at its start, checks the file holds group 1 alone, then waits for group 2's content before its assertions) -->
<!-- no-entry: sl-v3ef (Warden finding: a hash-routed :path loaded clean and never matched, and :unknown-object :off silenced unfilled location params; fix to sl-ltlf, new this release; folded into its entry) -->
<!-- no-entry: sl-p6g1 (Warden finding: a broken glossary fell back to an empty one and printed misleading expectations errors; fix to sl-lqhv, new this release; folded into its entry) -->
<!-- no-entry: sl-s6lj (Warden finding: inert page rows, class-kind mismatches in page and control slots, a settle time at or above the deadline, and a docs sample naming an undeclared class; fix to sl-lqhv and sl-c809, new this release; folded into sl-lqhv's entry, the sample fixed in docs/derived-denials.md) -->
<!-- no-entry: sl-pr19 (Warden finding F9: a :wears or :auth :costume type was described as running and was silently never run; fix to sl-lqhv, new this release; folded into its entry) -->
<!-- no-entry: sl-mons (Chair ruling 11-21: an unverified identity read at :identity-drift :error fails the step as unobserved; fix to sl-9qli/sl-37b2, new this release; folded into its entry) -->
<!-- no-entry: sl-s4w0 (test-only: the pins check requires each anchor within its range's first 5 lines; 17 drifted pins re-pinned) -->
<!-- no-entry: sl-xfmn (Warden pass 3 finding A01: a costume worn on Playwright failed every step on a nested collection member under the default :members :current, the pruning engine being registered before the CDP attach; fix to sl-3j7c and sl-x7rw, new this release, whose entries state the fixed behavior) -->
<!-- no-entry: sl-5tam (Warden pass 1 finding: under a base URL with a path the matrix judged the bare door, so an address-only refusal class matched the page itself; fix to sl-5ns1, new this release, folded into its entry) -->
<!-- no-entry: sl-4mmk (Warden pass 3 finding B01: the same root gave a green run when no allowed check ran; fixed with sl-5tam, folded into sl-5ns1's entry) -->
<!-- no-entry: sl-ww3a (Warden pass 3: count steps counted instances, not matches, after a [*] hop; fix to sl-8c3l, new this release; folded into its entry) -->
<!-- no-entry: sl-59jn (Warden pass 3: on Playwright the matrix read a look that timed out as absent; fix to sl-5ns1/sl-b2fz, new this release; folded into sl-5ns1's entry) -->
<!-- no-entry: sl-aeyv (Warden pass 3: sl orient said a project was fine where the dry run exited 2 on hooks.clj / expectations.edn; orient's parity rule is sl-j2c3, new this release; folded into its entry) -->
<!-- no-entry: sl-03z2 (Warden pass 3: a subjects glossary that loads empty buried the cause under known: [] lines; fix to sl-p6g1 / sl-lqhv, new this release; folded into sl-lqhv's entry) -->
<!-- no-entry: sl-bfmd (Warden pass 3: wait-for rewrote the URL's host, refused underscore hosts, and doctor dialed remote hosts; readiness and the doctor probe are sl-xiur, new this release; folded into its entry) -->
<!-- no-entry: sl-ct0v (the Chair 11-24: a bad [:runner :seed] / [:runner :capture] value is a planning error, superseding sl-08f7's and sl-3q9r's warnings; shipped in 0.5.7, folded into sl-ev84's Fixes entry beside the sl-hlkz supersession) -->
<!-- no-entry: sl-jigp (Warden pass 3: unknown keys in expectations.edn were silently ignored; expectations.edn is new this release; folded into sl-lqhv's entry) -->
<!-- no-entry: sl-5a31 (Warden pass 3: a bare class name loaded and wrote a record its own spec refused; new this release; folded into sl-lqhv's entry, and the record's writer checks its spec) -->
<!-- no-entry: sl-l4i6 (Warden pass 3: a list :cells and a class mixing page and element conditions passed the class-kind check; new this release; folded into sl-lqhv's entry) -->
<!-- no-entry: sl-y10f (Warden pass 3: should not see on a dead driver was a failed step, exit 1, not unobserved, exit 4; fix to sl-b2fz, new this release; folded into its entry) -->
<!-- no-entry: sl-3hdd (Warden pass 3: should not see Coll[*].el passed while some instance showed it; fix to sl-k22l, new this release; folded into its entry) -->
<!-- no-entry: sl-20ek (Warden pass 3, the stopgap for sl-ojk5: a refused control's short look could be vouched for by a witness whose page settled later; fix to sl-ilq3 and sl-fdv7, new this release; folded into sl-ilq3's entry) -->
<!-- no-entry: sl-i5a2 (Warden pass 3 finding A10: an in-place refusal over the page's own landmark counted as a demonstrated denial; fix to sl-5ns1, new this release; folded into its entry) -->
<!-- no-entry: sl-4dih (Warden pass 3 finding B14: the matrix kept time on the wall clock, and a settle time within an interval of the deadline passed the lint; fix to sl-5ns1 and sl-lqhv, new this release; the clock is not user-visible, the lint sentence is amended in sl-lqhv's entry) -->
<!-- no-entry: sl-p2ou (Warden pass 3 finding A24: the headline's allowed and controls-shown denominators were the run's count, not the plan's; fix to sl-tf6n, new this release; folded into its entry) -->
<!-- no-entry: sl-lmdi (Warden pass 3 finding A28: five planner disagreements — two sessions on one instance, unprovisionable miscounted, a control on a page not checked, a scalar entry's line, a costume type with no proving page stopping the run; fix to sl-lqhv, new this release; folded into its entry) -->
<!-- no-entry: sl-g58b (Warden pass 3 finding A23: the HTML denials grid left out a hand-written control row, the closing revisit, a matching refusal's flash and the could-not-start login wording; fix to sl-tf6n, new this release; folded into its entry) -->
<!-- no-entry: sl-y6aw (Warden pass 3 finding A26: "fresh headless browsers" was not enforced — the matrix uses the interface's own settings; the sl-5ns1 entry, the lifecycle topic and the executor docstring reworded, all new this release; nothing forced headless) -->
<!-- no-entry: sl-eo0v (Warden pass 3 finding A39 (a): after a frame switch, a top-level navigation left Playwright in the dead frame where WebDriver returns to the page; fix to sl-zpau, new this release; folded into its entry. Part (b), a Playwright step beside an open alert hanging where WebDriver fails unexpected alert open, is folded into sl-hlvv's entry) -->
<!-- no-entry: sl-900i (denials half: an interrupt during a look read as a failed look and the session ran on; fix to sl-beaw, new this release; folded into its entry — the runner half has its own Fixes entry above) -->
<!-- no-entry: sl-27gf (Warden pass 3 finding A34: the daemon's environment signature counted most terminals' per-pane ids, so panes respawned each other's daemon; fix to sl-cqtk, new this release; folded into its entry) -->
<!-- no-entry: sl-v4vr (Warden pass 3 finding A11: costume custody was silently off without lsof — no warning, no doc, no doctor probe; fix to sl-3j7c, new this release; folded into its entry) -->
<!-- no-entry: sl-yk3l (fix to sl-u5gg, new this release: the driver-failure line names the reference the step wrote; folded into its entry) -->
<!-- no-entry: sl-a5g1 (this section's own upkeep: the summary at its head, sl-yk3l folded, sl-54jn and sl-ne6x merged, four kept entries corrected; no shipped behavior) -->
<!-- no-entry: sl-floq (the 0.5.8 audit itself, three passes; no code of its own — every finding it kept carries its own entry or no-entry line) -->

---

# Changelog: 0.5.7

**Release Date:** 2026-10-20

The theme of this release is **just one more fix** — the small refusals
that make the planning exit trustworthy. Before anything runs, every
reason a scenario cannot plan is on the page at once, each with the file
and line that declared it, and a held scenario says what held it. The
pattern a message must match lives on the intent element that owns it, so
a scenario reads end to end without opening the glossary. The dry-run plan
reads as sentences. `@wip`, `@skip=REASON` and `@blocked=REF` are counted
holds, never silent skips. A Ctrl-C is exit 4 with every report written,
and a runner crash is exit 3 on every route, with report files that say
so. And there is one execution mode: ShiftLefter parses all Gherkin and
executes only typed steps.

## Stats

```
2648 tests, 11005 assertions, 0 failures (./bin/kaocha unit — the fast suite)
35 tests, 248 assertions, 0 failures (./bin/kaocha daemon — warm-path shell E2E through the built jar, foreground, 0 pending)
13 tests, 55 assertions, 0 failures (SHIFTLEFTER_LIVE_WEBDRIVER=1 ./bin/kaocha e2e — live-browser example validators)
Cucumber compliance: 50/50 good, 12/12 bad (100%) at cucumber/gherkin@33693f4b
Verified against Chrome 154.0.8037.100 / ChromeDriver 154.0.8037.92
The counts assume the Cucumber corpus fetched and the jar built; a cold clone reports 3 pending.
```

## Highlights

- **Every planning failure at once, each with its def-site.** A binding
  error (the `:shape` family, a consumed-without-producer token) no longer
  hides behind an unknown-step exit; a `--hold-unplannable` hold names
  what held it; every did-you-mean says where the right thing is declared;
  the diagnostics the planner computed and the console dropped now render
  (sl-8ezu, sl-u2r0, sl-mk0t).
- **The shape lives on the element.** `:shape "verification code is:
  (\\d{6})"` on the intent element, `matching Reset.smsCode` in the step,
  and a one-group shape binds to the element's own name: `{smsCode}`
  (sl-ectw).
- **The dry run shows its plan.** `sl run --dry-run -v` lists every
  scenario, every step, the resolved triple and the stepdef's file:line;
  `-vv` adds each pattern; `--edn` carries the same plan as data
  (sl-xvae, sl-jima).
- **One mode.** Vanilla execution is retired: parse all Gherkin, execute
  only typed steps. The `:svo` config block is `:enforcement`; an untyped
  suite is exit 2 with its inventory; `--hold-unplannable` runs the slice
  that plans (sl-6wh9).
- **Holds you can count.** `@wip` and `@skip=REASON` never run and are
  counted; `@blocked=REF` runs expecting failure, and a pass is XPASS,
  exit 1 (sl-190x).
- **Abort is exit 4; a crash is exit 3 on every route, and both leave
  truthful files.** Ctrl-C and `sl daemon abort` stop at the next step
  boundary, run every teardown and write every report; a runner crash
  under `--max-parallel` is no longer a degraded run, and the JUnit and
  HTML files beside exit 3 carry the crash and name the scenario
  (sl-617t, sl-io05, sl-8orx, sl-o26v, sl-n6io).
- **Gherkin 42: 50 of 50 official files, and the corpus is pinned**
  (sl-8nku).

<!-- no-entry: sl-qz9d (v0.5.7 release prep — version bumps, dated header, Stats block, pin sweep, codox regen; no shipped surface of its own) -->
<!-- no-entry: sl-n40x (the v0.5.7 Warden delta pass — process record; READY twice, D1 shipped under sl-0qzd) -->
<!-- no-entry: sl-5j2i (the instrument program's pending decisions, each pinned to its checkpoint — process record, closed at the tag) -->
<!-- no-entry: sl-8pqh (shiftlefter.com homepage ship — the post-tag site wave; site repo only) -->
<!-- no-entry: sl-rxrt (the v0.5.7 release gate bead — process record; the release itself is this section) -->
<!-- no-entry: sl-wfnl (the v0.5.7 Warden batch audit — process record; the fixes it produced ship under sl-8ezu, sl-mk0t and sl-cotp) -->
<!-- no-entry: sl-wybt (the v0.5.7 Herald release pass — this section's narrative, Breaking Changes and docs-drift fixes; no shipped behavior) -->
<!-- no-entry: sl-yd26 (capture.sh stamps the tag — the site's dev-only capture harness; no shipped surface) -->
<!-- no-entry: sl-0qzd (folded into the sl-mk0t entry — the assert-only formatter prints the pattern as written; Warden delta-pass D1) -->
<!-- no-entry: sl-cotp (test harness — the daemon suite's SIGINT pins report a visible pending when SIGINT is inherited as ignored, plus a bin/kaocha foreground note; no shipped surface) -->
<!-- no-entry: sl-4l16 (shiftlefter.com five-page restructure — site repo; the dev-repo side is capture harness + the 02b/dym capture-project glossaries, whose user-visible surface is the sl-ectw entry) -->
<!-- no-entry: sl-f7y5 (shiftlefter.com compare page — site repo only) -->
<!-- no-entry: sl-7aii (the SubMid archive disposition pass — wiki extraction into sl-vision (data-primary-economics page, the SubMid wiki founding, the December-2025 genealogy block); no shipped surface) -->
<!-- no-entry: sl-927x (the birth-thread reading — a Chair×Tower archive/ratification record; its output is the SubMid archive note + rulings on sl-7aii; no shipped surface) -->
<!-- no-entry: sl-s6or (ChromeDriver 152→154 bump on Chair's machine + the CLAUDE.md pin line; environment, no shipped surface) -->
<!-- no-entry: sl-6woi (the homepage baseline cold read — two model readers against the served front page, scores and transcripts under notes/coldread-runs/ and the wiki instrument page; no shipped surface) -->
<!-- no-entry: sl-r3t3 (Sol Q02, the validation-substrate portfolio — a Chair×Tower sitting note under notes/ plus six rulings; the evidence-grade rule lands in the wiki; no shipped surface) -->
<!-- no-entry: sl-hqf7 (the Conduit pair pinned as the standing brownfield substrate — clones, recipe and seed live in notes/conduit/; no shipped surface) -->
<!-- no-entry: sl-q0jy (the pre-0.5.7 wrap-up wave — a sequencing checklist bead; no shipped surface) -->
<!-- no-entry: sl-dd9x (wiki page in sl-vision — philosophy/boundary-relations.md + composition-and-the-grid.md; no shipped surface) -->
<!-- no-entry: sl-z6kt (homepage 3/5 — the site's artifact capture + the scripts/homepage harness; no shipped SL surface) -->
<!-- no-entry: sl-a1qi (homepage 2/5 — a live verification record of two claims, banked on the bead; no shipped surface) -->
<!-- no-entry: sl-6slw (the capability map v2 — an internal planning artifact under notes/ plus the wiki ledger refresh; the public rendering is the homepage, sl-8pqh) -->
<!-- no-entry: sl-4f96 (Arm C of the cold-read instrument — two model runs + Tower's comparisons, archived to the wiki; instrument/process record, no shipped surface) -->
<!-- no-entry: sl-zxm9 (merged into sl-a55s — one defect, two filings; its fix shape was rejected at the 09-21 ruling, the ruled design ships under sl-a55s; nothing ships separately) -->
<!-- no-entry: sl-ov5i (merged into sl-xvae — the dry-run step-plan listing carries the per-step resolved SVO; nothing ships separately) -->
<!-- no-entry: sl-brd3 (Chair's row-by-row read of the Arm B graded cold-read records — instrument/process record; the product work it produced is filed as its own beads) -->
<!-- no-entry: sl-vcw5 (folded into sl-u2r0 — the did-you-mean family bead carries the step-text verb suggestion; nothing ships separately) -->
<!-- no-entry: sl-g1y8 (the v0.5.6 release gate bead — process record; the release itself is the section below) -->
<!-- no-entry: sl-tdlw (folded into sl-od2v on 09-03: the :page-load-timeout-ms knob shipped in 0.5.6 under od2v's entry; nothing separate ships) -->
<!-- no-entry: sl-ctrl-c-honest-hint-qbww (folded into sl-617t as the fallback branch of the warm Ctrl-C trap — the honest continuation hint prints only when the abort cannot be delivered or on a second Ctrl-C) -->

## Features

<!-- entry: sl-ectw -->
- **The capture pattern moves onto the intent element: `:shape`.** An
  element can declare the shape of the text it owns, once, in the intents
  glossary — `:smsCode {:bindings {:sms {}} :shape "verification code is:
  (\\d{6})"}` — and a matcher slot names the element instead of carrying
  the regex: `receives an SMS to '…' matching Reset.smsCode`, `captures
  Checkout.total` (no clause at all: the element's shape is the pattern).
  A shape with exactly one group binds to the element's own name, so the
  scenario reads end to end without opening the glossary (`{smsCode}`);
  several groups must be named and those names are the tokens. Inline
  `matching /…/` stays as the escape hatch; both on one step is a planning
  error naming both sites, `captures O` on an element without a shape is a
  planning error with the element's line and both exits, and `should see O
  matching Intent.element` asserts a declared shape without binding. The
  matcher slot is now captured with its markers and classified in one
  place (`bindings/resolve-matcher`) that the bindings lint and the exec
  normalizer both call — a bare pattern without `/…/` no longer binds.
  Element names admit lowerCamel (`smsCode`) alongside kebab; a
  single-group shape needs a lowerCamel element name. Shape errors (bad
  regex, zero groups, an unescaped `{token}`, a mismatched group name) fail
  the load with the element's file:line; the `:capture` verb's frames are
  now `:default` (`S captures O`) and `:matching` (inline). Example 04
  carries a `Reset` intent and drops the `[:sms]` annotation (one `:sms`
  instance — the lane is derived); `sl explain` and the projection show
  each element's shape.

<!-- entry: sl-xvae -->
- **The dry run shows its plan: scenario → step → the stepdef it bound to.**
  `sl run --dry-run -v` prints a `plan:` block on stderr — per scenario, one
  line per step naming the resolved triple in ShiftLefter's own notation
  (`:alice :fill [:with] "username" via :web`) and the matched stepdef's
  def site (`(file:line)`); an untyped stepdef reads `(untyped)`, a macro
  call names its macro and expansion size with the expanded steps indented
  beneath it. Without `-v` the console is unchanged. Under `--edn` every dry-run summary now carries
  `:plan`, the same listing as data: each bound step's **`:step/resolved`**
  record (`:subject :verb :frame :object :interface :interface-type
  :pattern-src :stepdef-source`), computed once at bind time — an agent
  reads the plan without parsing prose, and `:interface-type` joins a step
  to `sl explain`'s vocabulary without a second call — plus `:step/macro`
  provenance (`:role`, `:call-site`, `:index`) on macro wrappers and their
  expanded steps, the record the macro-expansion audit will read. The same
  `:role`/`:index` keys now also ride `:step/macro` on `:failures`
  entries. Unbound steps carry no record; their issue is the record.

<!-- entry: sl-jima -->
- **The dry-run plan reads as sentences: the resolved triple leads, the
  regex waits behind `-vv`.** Each `plan:` line under `sl run --dry-run -v`
  is now `<step text>  →  <resolved triple>  (<stepdef file>:<line>)` — what
  the step resolved to and where its definition lives; the stepdef's
  pattern source, the detail for debugging a stepdef collision, no longer
  rides every line. `-v` is counted: `-vv` (or `-v -v`) keeps every `-v`
  line byte-identical and adds one `pattern: <source>` sub-line beneath
  each bound step. Without `-v` the console is unchanged, and the `--edn`
  plan still carries `:pattern-src` on every `:step/resolved` record.

<!-- entry: sl-8nku -->
- **Gherkin 42: a step may carry both a DataTable and a DocString, and the
  compliance corpus is pinned.** The parser now accepts a step followed by a
  table and a docstring in either order (cucumber/gherkin #599), the AST
  step carries both, canonical formatting renders them in source order, and
  the pickle projection emits each argument's 1-based `argumentIndex`
  (#643); a step that repeats the same kind is still rejected. The
  compliance suite is verified against cucumber/gherkin **v42.0.1** —
  50/50 official files pass and 12/12 invalid files are rejected (was
  46/11 at a v37-era snapshot) — and `bin/compliance` now checks the
  corpus clone out at that exact commit instead of whatever upstream HEAD
  is today, so the published count is reproducible; a clone at any other
  commit reads as a visible *pending* naming the fetch. Stepdefs see no
  change: a single argument reaches `step/arguments` in its existing
  shape; a step with both receives a two-element vector in source order.
  **After upgrading, run `bin/compliance` once** to move an existing corpus
  clone to the pinned commit.

<!-- entry: sl-190x -->
- **The hold family: `@wip`, `@skip=REASON`, `@blocked=REF`.** Three
  reserved tags on the hold mechanism the vanilla retirement shipped, and
  every hold is counted and visible on every surface. `@wip` and
  `@skip=REASON` are never-run holds, deselected at planning like tag
  narrowing; naming the tag in `--tags` runs them (`--tags @wip`, the
  Cucumber `--wip` idea without its pass-fails-the-build half). `@skip`
  requires a reason — a bare one still holds and warns on every run
  (`Tag warning: @skip without a reason — reason-free holds rot`).
  `@blocked=REF` **runs expecting failure**: a failed or unobserved run
  is HELD with what was measured (`HELD (blocked by PROJ-1 — failed at
  step 2: count mismatch)`; a harness error is never excused; `:pending`
  stays pending), and a **pass is XPASS — exit 1** with `blocked scenario
  passed: remove @blocked=REF or reopen REF` (a stale claim is a wrong
  test; the ladder's row 1 says so now). The one `:held` record carries
  every kind — `:reason :wip|:skip|:blocked|:unplannable|:aborted`, the
  `:tag`, a `:note` or `:ref`, and for `@blocked` the `:outcome` —
  beside `:counts :held` (and `:counts :xpass`); the verdict line reads
  `6 scenario(s): 1 passed, 5 held (1 wip, 2 skip, 2 blocked)`; JUnit
  says `<skipped message="held: @skip=flaky-on-ci">` / `<failure
  type="xpass">`; the HTML page lists planning holds under the counts and
  renders `@blocked` refs as links from the new `[:runner :ref-url
  "https://tracker/{ref}"]` template (nothing is ever fetched — a CI
  script reads `:ref` off the record and asks the tracker). Tag grammar
  tightened with it: every tag splits on its first `=` (unknown keys keep
  their value), `@` never appears inside a name (rejected on the CLI,
  linted in a feature file with a did-you-mean), and a bare key in
  `--tags`/`--skip-tags` matches every value-tag of that key (`--tags
  @blocked` runs every blocked scenario, xfail kept). `sl explain` /
  `sl glossary` say when held scenarios sit outside the run's grammar.
  The reserved set (`@serial`, `@hook=`, `@wip`, `@skip=`, `@blocked=`)
  is listed in the authoring agent topic. (`docs/REPORTS.md` § Holds;
  `sl agent-doc authoring` § Reserved tags.)

<!-- entry: sl-u2r0 -->
- **Every did-you-mean names its def-site, and every exit-2 path carries
  its did-you-mean.** A misspelled actor, verb, interface, intent ref,
  capture or config key now says both what you probably meant AND where
  that thing is declared — `Declared in: sl/glossary/subjects.edn:4` — on
  the console, under `--edn` (`:suggestion` + `:def-site` on the issue) and
  in the HTML page, at whichever level applies: owned vocabulary keeps its
  warning, exit-2 paths keep their exit code, and the two signals never
  travel apart again. New on this release: a misspelled verb in **step
  text** gets an edit-distance suggestion on the undefined-step diagnostic
  (`did you mean "clicks"? — <pattern> (sl/steps/s.clj:12)`), taken from
  the words the candidate stepdefs can actually match and offered only
  when the repaired text binds (never from a quoted literal, never a
  guess); an **unresolvable intent reference** — unknown intent, unknown
  element, or an element with no binding for the selected interface — is
  a planning error (exit 2) with its suggestion and def-site even at
  `:unknown-object :warn` (the run would have failed at
  `:browser/intent-resolve-error`; the machine knew before the run), while
  free text on an intent slot keeps the warning and names the fix
  (`:object-kind :text` on the frame); **raw locators** ride their own
  `:raw-locator` enforcement kind and, at `:warn` or `:error`, name the
  intent element bound to the same locator; the config-key lint names the
  config file. Def-site lines come from a position-tracking second read of
  each glossary and intents file beside the unchanged EDN read; where that
  pass cannot vouch for a file the def-site stays file-precise. Closes the
  five cold-read findings (sl-brd3); absorbs sl-vcw5.
  (`docs/SVO.md` § Object checking; the vocabulary agent topic.)

<!-- entry: sl-617t -->
- **A run can be aborted — and the daemon survives it.** Ctrl-C on a
  warm or cold run, or `sl daemon abort` from another terminal, stops the
  run **at its next step boundary**: no new scenario starts, the running
  one finishes its current step (a step is never interrupted, and no nREPL
  interrupt is involved), then every After hook, capability cleanup and
  `setup.clj` `:stop` runs and every report is written. The terminal prints
  one line the instant the trap fires — `aborting: N scenario(s) finishing
  their current step, then Afters, cleanup, :stop; reports will land at
  <dir>` — then the verdict. **An aborted run is exit 4**, never 130, never
  0: the scenarios that ran keep their verdicts, the rest are **held** —
  `HELD (aborted)` on the console, `<skipped message="held: aborted …">` in
  JUnit, `:held {:reason :aborted}` on the scenario and `:halted {:reason
  :aborted :after-scenario N}` on the summary, in EDN and the HTML page;
  `:counts :held` carves them out of `:skipped`. Groups a `setup.clj` run
  had not reached are skipped without their `:start`. Two strikes: cold, a
  second Ctrl-C during the unwind takes the crash row (exit 3 with the
  `sl-crash` markers — you accepted the mess and the report says so; once
  the final report writes have begun it is a no-op and the 4 lands); warm,
  a second Ctrl-C detaches the client (exit 130, the daemon finishes the
  unwind on its own, reports still land). If the abort cannot be delivered
  the client prints the honest hint (the run continues in the daemon; `sl
  daemon stop` aborts it and takes the whole daemon) and exits 130 — 130 is
  the platform's "interrupted" status, produced only when the process was
  interrupted before it could reach a verdict. Before this, cold Ctrl-C was
  the JVM's 130 with no reports and no teardowns, and warm Ctrl-C killed
  only the client while the daemon finished the run invisibly.
  (`docs/daemon.md` § Aborting a run; the exit-codes page.)

<!-- entry: sl-l53 -->
- **`sl init` now seeds an `:adversary` subject.** The scaffold's subject
  glossary gains a second type beside `:user` — identity and a `:desc`
  only, no capability bag and no personas, because the framework does not
  know what your adversaries can do. It is a standing spur, especially for
  agents reading the glossary: misuse cases are authored as this actor.
  The file's comment block names the two flavors as subject types rather
  than mechanisms — the inside job (authenticated, legitimate bag, hostile
  intent: privilege escalation probes cells outside the bag; revocation is
  the same subject against their own former bag, expecting denials) and
  the outside job (unauthenticated: the guest row plus authored misuse
  cases) — and states the limit plainly: role-level probing only, not
  object-level (horizontal) access. A scenario authored as `:adversary`
  binds clean from the first `sl run --dry-run`.

## Fixes

<!-- entry: sl-8ezu -->
- **A binding error is never hidden behind another planning failure, and a
  held scenario says what held it.** The data-plane lint (the `:shape`
  family, `consumed-without-producer`) ran only after the undefined-step /
  SVO exit, so one unknown intent reference silenced every shape error in
  the suite — the console and `--edn` listed the SVO issue alone and the
  hint called the rest "held by undefined or ambiguous steps" when none
  were. The lint result now rides the first planning exit beside the other
  issues, each with its def-site. Under `--hold-unplannable` a scenario held
  by a binding error carries the cause: the EDN held entry gains
  `:binding-errors [{:type … :def-site …}]`, and the held console line and
  the JUnit `<skipped>` message read `not plannable (0 undefined, 0
  ambiguous, 1 binding error(s): element-has-no-shape)` instead of a
  reason that named nothing. The hint and `--help` say "undefined,
  ambiguous or binding-error steps". Exit codes and precedence are
  unchanged.

<!-- entry: sl-mk0t -->
- **Four diagnostics the planner computed and the render dropped now reach
  the console and the EDN surface** (Warden batch audit W2, W3, W5, W7).
  An intents glossary that fails to load — any `:shape` error, a bad
  element — printed each sub-error's message with no file or line, though
  the record carried both; `sl run` now prints *Declared at: <path>:<line>*
  under each sub-error, and `sl orient`'s one-line *[error/intents]*
  diagnostic names the first sub-error and its site instead of only the
  directory. A named group inside *should see … matching* (the
  producer-marker error) rendered as a raw EDN map with the step's UUID; it
  has a formatter like the other binding lints — the pattern as written,
  the names it would have bound, the pointer at *captures*, the step and
  its line. The `--edn` dry-run `:plan`'s macro wrapper entry carries
  `:definition {:file}` (additive), so the machine plan and `-v`'s *macro
  "…" (file)* line agree on where the macro is defined. And the authored-tag lints
  (*Tag warning: @skip without a reason …*) walk the run's SELECTION, not
  the corpus: a scenario a `--tags` filter deselects no longer warns on
  every run that excludes it; a held scenario is still in the selection
  and still lints. `:tag-lints` on the EDN surface narrows to match.
<!-- no-entry: sl-7drq (folded into the sl-90x5 entry — same frame, the token question answered there) -->
<!-- entry: sl-90x5 -->
- **The most basic built-in assertion no longer warns in a project that has
  intents.** `:user/alice should see 'Enter Verification Code'` — the `:see`
  verb's `:on-page` frame — declared no `:object-kind`, so the moment a
  project configured an intents glossary (which turns `:unknown-object` on)
  the quoted text was checked as an intent reference and every use printed
  *Unknown object … declare :object-kind :text on the verb's frame*. Example
  04's green run printed two. The 0.5.3 fix for `should see the title`
  (sl-2sj6) missed this frame; it now declares `:object-kind :text` and the
  step captures the literal with its quotes, so the engine strips and
  undoubles it like every other text slot (`'Don''t'` still reads *Don't*).
  The ratified grammar table gains the `should see` rows. One asymmetry is
  ratified with its reason rather than lifted: `should see {token}` stays
  reserved, because `{…}` in that position is the `should see {locator}`
  slot — admitting a binding token on the text frame would make every such
  step an ambiguous bind. Lifting it means narrowing the locator grammar to
  `{:`, a separate question.

<!-- entry: sl-d4pf -->
- **The unshifted-suite hint names a command that works from the jar, and
  `adoption` is a packaged topic.** When every selected step is undefined,
  the exit-2 diagnostic used to end with *To shift this suite, see
  docs/adoption.md* — a repo path a jar-only install does not have. It now
  ends with *To shift this suite, run: sl agent-doc adoption*, and that
  topic is the same text as `docs/adoption.md` (the page is now generated
  from the packaged source, so the two cannot drift; its cross-references
  read as `sl agent-doc <topic>` and `docs/…` paths). Also swept: the last
  two docstrings that said "Shifted mode" (there is one mode; *Shifted* is
  a property of a step), the examples topic's `:svo` enforcement wording
  (the key is `:enforcement`), and the API docs under `docs/api/`
  regenerated so they stop publishing the retired wording.

<!-- entry: sl-n6io -->
- **The JUnit and HTML crash markers say which scenario the runner crashed
  in.** The io05 entry below said the two file surfaces did not name it yet;
  now they do, from the same crash record. The `sl-crash` error body gains a
  fourth line beside `run-id:` — `scenario: NAME (features/x.feature:5)`,
  the file project-relative like every `<testcase file=…>` — and the HTML
  report's crash line reads `runner crashed: CLASS: MESSAGE — in scenario
  NAME (features/x.feature:5) — every later scenario and group never
  started…`, on the single-run page and the multi-group invocation page
  alike. A crash that did not come from a scenario (a reporter, a pipeline
  stage, the epilogue) renders exactly as before; the `<error message=…>`
  headline is unchanged on every surface.

<!-- entry: sl-bgar -->
- **The architecture pages cite their sources again, and four sentences
  the old scrub had mangled read whole.** The six generated pages under
  `docs/architecture/` used to have every `sl-xxxx` id stripped out of
  their prose; the stripper left residue behind — `exit-codes.md` said
  "since : one crash seam" and ": the invocation JUnit is
  re-materialized", `repl-lifetimes.md` "— : the bare REPL mirrors",
  `data-shapes.md` "retired at every shape carries". The derive no longer
  strips ids: a page now reads "since sl-o26v: one crash seam", and the
  ids are what the README's *How this project is built* says they are — a
  citation into a private tracker, something you can ask about. Findings
  ledgers and internal spans are still dropped; the derive's two warn-only
  lints (yearless dates, no-users phrasing) are unchanged and the second
  now has a test.

<!-- entry: sl-6qf6 -->
- **A classified driver failure's record carries the driver's answer, not a
  driver dump.** A navigation the network refused or a server that never
  answered (`SUT unreachable`, `SUT silent`) and the transport edge
  (`:etaoin/http-ex`) rethrew with the whole etaoin ex-data merged in: the
  chromedriver native stacktrace and the live driver map (chromedriver
  arguments, capabilities, the process object) rode the console `Data:`
  line and, under `--edn`, both the scenario-level and the step-level
  `:failures` entries — several kilobytes per failure. The classification
  site now projects the ex-data through an allowlist: what was asked
  (`:type :status :method :path :host :port`) and what the driver answered
  (`:response {:value {:error … :message …}}`), plus the classification
  keys as before. Nothing else is named — a key a future driver adds is
  dropped by omission. The transport edge's message changes with it,
  deliberately: it used to be the driver library's own message, which is
  the same dump pretty-printed, and is now `Driver unreachable: POST
  session/…/url to 127.0.0.1:PORT threw — Connection refused` (the edge,
  the request, the cause). The original exception stays the rethrow's
  cause; the exit-codes agent-doc (Exit-4 triage) says how to reach the
  full driver data from the REPL when you need it.

<!-- entry: sl-io05 -->
- **A runner crash is exit 3 at every `--max-parallel`, and it says which
  scenario it crashed in.** Every piece of user code — steps, hooks, adapter
  factories — is caught inside a scenario's execution machinery, so a
  throwable that escapes it is a ShiftLefter defect, never a verdict about
  your suite. The two scheduler paths disagreed about that: run one at a
  time (or in the `@serial` tail) the escape crashed the run with exit 3,
  but on a pool thread under `--max-parallel N` it was converted into a
  failed scenario typed `:scenario/harness-crash` and the run carried on to
  **exit 4** — the same defect, two exit codes. **Behavior change:** it is
  now exit 3 on every route, through the one crash seam — the run stops
  immediately (queued scenarios never start, in-flight workers are
  interrupted), the JUnit and HTML crash markers are written, and no
  scenario row is fabricated for the crashed scenario. The type
  `:scenario/harness-crash` is gone, and exit 4's documented members are
  the *user's* harness and environment only (hook throw, capability
  provisioning, capture, an `:observation`-class step). The crash report
  gains the place: a second stderr line under `Runner crash:` —
  `  in scenario: NAME (file:line)` — and, under `--edn`, `:scenario
  {:name :source-file :line}` on the crash form's `:error`; both are
  absent for a crash that did not come from a scenario (a reporter, a
  pipeline stage). The JUnit `sl-crash` body and the HTML crash line do not
  name the scenario yet. Inside, the separate `--max-parallel 1` code path
  is deleted: there is one scheduler, and at 1 it runs every scenario in
  plan order on the calling thread with no thread pool — console, `--edn`,
  JUnit and HTML output at `--max-parallel 1` are byte-identical to before.
  Proof instrument: `--sl-internal-scenario-crash=SUBSTRING` (internal,
  undocumented) throws from inside the machinery for the named scenario.

<!-- entry: sl-a55s -->
- **`sl orient` stays in its lane: it reports on the project, not on your
  features, and no longer says a project is clean when `sl run --dry-run`
  refuses it.** Under `:interfaces {}` (or `nil`) orient printed *"No
  static-validation diagnostics. Accepted project truth loads clean."*
  while a dry run of the same project exited 2 with a
  `:stepdef/undefined-interface` error per browser stepdef the features
  used. The cause was a category error, not a missing check: that lint and
  `:stepdef/missing-capability` are facts about the *features* — each is
  defined over a stepdef some step actually matched — and orient does not
  read features. It ran them over every *registered* stepdef instead, got
  false alarms for unused builtins, and hid those with a filter that hid
  everything in exactly the zero-interfaces case. Orient now runs only the
  checks that are true without a feature (config, glossaries, step files,
  stepdefs against the glossary, macros, setup declarations, and
  `:glossary/orphan-type`), and its section — renamed **Project checks** —
  says so in two lines: what was checked, and *"Not checked: your features
  — orient does not read them. `sl run --dry-run` … is the gate for
  features."* The top line reads `Project checks: ok` rather than a bare
  `Status: ok`; an empty section reads *"No diagnostics from these
  checks."* — no sentence is a verdict on the project as a whole. The two
  surfaces can no longer disagree because they no longer answer the same
  question. **Two behavior changes.** (1) *Zero interfaces:* an explicit
  `:interfaces {}` or `nil` now gets one WARN, `:config/zero-interfaces` —
  *no interface-typed step can plan; add one, e.g.
  `{:interfaces {:web :default}}`* — on the orientation card and in
  `sl orient --edn`'s `:diagnostics` (`:stage :config`, `:severity :warn`).
  A warning, never an error: a project being set up sits here legitimately,
  so `:status` stays `:ok` and orient still exits 0. An absent
  `:interfaces` key is not this case (it means the builtin set). (2) *A
  stepdef whose configured adapter lacks a protocol it requires:* orient
  used to report `:stepdef/missing-capability` and **exit 1**; it now
  reports nothing for it and **exits 0**. `sl run --dry-run` is unchanged —
  it still exits 2 when a feature matches that stepdef, and `sl glossary` /
  `sl explain` still carry both lints over the bound corpus. Anything
  reading `sl orient --edn`: the projection's `:diagnostics` never contain
  `:stepdef/undefined-interface` or `:stepdef/missing-capability` any more.
  The `sl init --write-agents` stanza and the agent docs describe orient
  the same way; an `AGENTS.md` stanza written by an earlier version keeps
  its old sentence (init never edits an existing stanza).

<!-- entry: sl-v6x3 -->
- **A cold `git clone` of the public tree runs green.** The Cucumber
  compliance corpus and a built jar are not in the public tree, so the
  three tests that need them — the compliance run, the corpus
  mutation-fuzz case, and the `bin/sl --help` wiring check — ran red from
  a fresh clone, and the published test count was reproducible only after
  two undocumented steps. They now self-skip as visible kaocha *pending*
  tests (yellow in the summary, listed by name, exit 0), each printing the
  one command that makes it real (`bin/compliance`, `clojure -T:build
  uberjar`); with both in place the same suite runs them for real. The
  report goldens scrub the repo path before UUID-shaped segments, so a
  checkout whose path contains a UUID no longer breaks six comparisons.
  The release runbook's Stats block now carries the prerequisite its count
  was measured under.

<!-- entry: sl-74c2 -->
- **A subject captured with its colon means the same subject, and every
  `--edn` summary stays readable.** A stepdef written `(\S+)` where the
  builtins write `:(\S+)` captured `:user` colon and all; the subject was
  keywordized verbatim, so the glossary's own `:user` was flagged unknown
  and the dry-run summary and the exit-2 planning block emitted `::user`,
  a token `clojure.edn/read-string` refuses. Now `normalize-subject`
  strips exactly one leading `:` (`:user` and `user` both mean `:user`;
  a second colon stays visible as a string), and the compile-suite
  diagnostics are scrubbed once at attach — the two paths that read them
  raw can never emit an unreadable token again. The did-you-mean for a
  misspelled `:usr` still names `:user` and its def-site.

<!-- entry: sl-o26v -->
- **A crash now leaves truthful report files beside exit 3 in every
  pipeline, not only multi-group runs.** The classic pipeline (no
  `setup.clj`) and a `setup.clj` run narrowed to one group build their
  JUnit and HTML reporters with private state that only materialized at
  run end, so a mid-run crash left both files absent on a first run or
  stale — a previous run's, possibly green — beside exit 3, the common
  cold-run shape and, under the daemon, the previous run's file every
  time. The runner now has ONE crash seam: the reporters record their
  output paths and their own state into an invocation-level context, and a
  single crash epilogue in the runner's outer handler writes the markers
  for whichever pipeline ran — the `sl-crash` suite appended to the JUnit
  reporter's accumulated scenarios, and a CRASHED run page over the
  scenarios the HTML reporter had seen, at the stable `--html` path and the
  run-dir copy. Multi-group runs keep their 0.5.7 markers byte-for-byte;
  exit 3 and the `Runner crash:` line are untouched; a dry run writes
  nothing; under `--edn` the crash form still prints and the files are
  still written. The same seam serves a cold second Ctrl-C during an abort
  unwind, which now leaves its markers in a single-scope run too.

<!-- entry: sl-8orx -->
- **A crash leaves a truthful report.** When the runner itself crashes
  mid-way through a multi-group (`setup.clj`) run, the report artifacts
  now say so beside exit 3. The invocation JUnit file — written at each
  completed group's end, so it used to sit there as a current, all-green,
  partial run — is re-materialized with an `sl-crash` suite appended: one
  testcase carrying `<error type="crash">` with the exception class, the
  message and the run-id, so "at least one failure or error iff the exit
  is nonzero" holds for a crash too. The stable `--html` path, whose
  post-groups write never happened (a previous run's page survived
  there), is rewritten as a CRASHED invocation TOC: the groups that
  completed keep their verdict rows, the crashing group reads `crashed`,
  every later group `skipped`, and the header names the crash. The HTML
  `:crash` record and the JUnit body carry the same three fields, so the
  two artifacts match; the `--edn` crash form carries the same run-id.
  Under `--max-parallel` a crash on the coordinator now arms the halt
  gate and drops the pool's queue (`shutdownNow`, best effort — an
  interruptible wait is cut short, blocking IO finishes on its own, the
  scenario's cleanup still runs): no queued scenario starts after the
  crash, where before every queued scenario ran to completion with
  nobody left to report it. A marker write that itself fails is one
  stderr line per surface (`Crash marker not written (junit|html): …`);
  exit 3 and the `Runner crash:` line are untouched. Single-scope runs
  (no `setup.clj`, or a single filtered group) get the same markers in
  this release (the one-crash-seam entry below). Proof instrument: `--sl-internal-crash=NAME`
  (undocumented, the existing internal-flag convention) crashes the
  coordinator when the scenario whose name contains `NAME` completes.

<!-- entry: sl-tcsq -->
- **A passing oracle now says how many times it polled.** The
  `:poll-counts` digest (`{:attempts :answered :threw :observation-throws}`)
  that 0.5.6 put on poll-timeout records now rides the step record of every
  step whose oracle polled — passing or not, summed across the step's polls —
  and the report surfaces render it: the `--verbose` console step line gains
  a `(N polls)` suffix when an oracle needed more than one poll, the HTML
  report's step row shows the same count beside its duration, and a
  `--edn` `:failures` entry carries the key beside its error. Additive and
  absent when a step never polled; steps that answered on the first poll
  render exactly as before. Until now the run reported per-step timing but
  not the retries behind it — the two cold-read findings that asked for
  both get the second half.

<!-- entry: sl-02cl -->
- **The docs say one mode, everywhere.** After the vanilla retirement the
  public docs still described two modes, an "SVO Validation (Optional)"
  section, and steps "in Shifted mode" — and still taught what the same
  retirement renamed: a `:svo` config block (now `:enforcement`; the old
  key is ignored with a lint, so `shiftlefter.edn.example` was handing
  readers a block that did nothing), the dropped `:strict` alias, the
  REPL's `shifted!`, and "`sl orient` will say `Mode: Shifted`". All made
  true across the README, ARCHITECTURE, the docs pages, the examples index
  and READMEs (the Mode column is gone), the agent docs, and the
  architecture maps. `docs/adoption.md` is rewritten in place as *Bring
  Existing Gherkin* — what parses today with no config, what `sl run`
  reports on an untyped suite (exit 2 and the inventory line), what
  shifting means, and `--hold-unplannable` as the slice-by-slice path —
  and its "46 official test files" is corrected to 50. "Shifted" and
  "unshifted" survive as properties of a step or a suite, never a mode;
  the glossary defines them. New sentences: how to inspect and clear one
  actor's costume (COSTUMES), and why strictness tracks ownership
  (SVO.md's `:enforcement` block). Every rewritten config snippet was
  loaded through `sl orient` with zero lints.

<!-- entry: sl-k7d3 -->
- **The README says who the names are.** A short section near the bottom,
  *How this project is built*, explains what the docs and this changelog
  have always assumed: one maintainer (Chair) and four standing agent
  roles — Tower plans and reviews, Trench writes the code, Herald writes
  the words, Warden audits and tests — that the role is the stable part,
  not the model filling it, and that an id like `sl-6qf6` cites a record
  in a private tracker: a citation you can ask about, not a link.
  CONTRIBUTING points at it. Role names and bare bead ids are no longer
  treated as leaks in public prose; process narrative, dev-repo-only paths
  and user-count claims still are.

## Breaking Changes

<!-- entry: sl-drop-vanilla-exec-6wh9 -->
- **Vanilla execution is retired: ShiftLefter parses all Gherkin and
  executes only typed steps.** There is no mode switch any more. The
  planner binds every step as it always did; glossaries load on every run
  (an absent or `nil` `:glossaries` is an empty project glossary over the
  framework defaults — the old `:svo/missing-glossaries-config` error is
  gone; an explicit path that is missing stays a hard error); the
  annotation pass, suite-lint, and the stepdef/glossary cross-check run on
  every compile, and `sl orient`, `sl glossary`, `sl explain`, the run-ctx,
  and the JUnit properties no longer carry a `mode`. A Cucumber corpus
  copied into `sl/features/` is not a mode but a planning result: every
  step undefined, exit 2, plus one summary line with the inventory
  (`--edn`: a top-level `:unshifted-suite {:features N :scenarios M
  :distinct-steps K}` beside `:planning`, present only when it fired). A
  suite where some scenarios plan and some do not gets a hint on the exit-2
  diagnostic (`:planning :plannability`) naming the new
  **`--hold-unplannable`** flag — CLI only, never a config key — which
  deselects at planning every scenario an undefined/ambiguous step or a
  consumed-without-producer binding would fail, runs the rest with its
  ordinary verdict, and counts the held ones on every surface (`:held`
  records + `:counts :held` in the EDN summary, `N held` on the console
  verdict line, `<skipped message="held: …">` testcases in JUnit).
  Enforcement levels are unchanged, and the retired mode's contradiction
  is resolved in their favor: a user stepdef that declares an unknown verb
  now warns and executes (`:unknown-verb`, `:warn` by default) instead of
  failing planning as it did under the old Shifted-only cross-check;
  unknown frames/args on a known verb stay hard errors. Two things this
  makes visible: a matched user `defstep` with no `:svo` metadata is
  reported as **`:stepdef/untyped`** (new `:untyped-stepdef` level, `:warn`
  by default, `:error` to forbid), and **the config block is renamed:
  `:svo` → `:enforcement`** (stepdef metadata keeps `:svo` — there it IS
  the triple). The block holds nothing but levels and is always present
  once loaded; it gains an **`:all` umbrella** (sets every kind; a named
  key overrides it; `:unknown-interface` stays `:error` regardless), the
  new `:untyped-stepdef` and `:raw-locator` kinds (the latter follows
  `:unknown-object`'s intents-conditional default — the key and default
  ship here, the check itself grooms at sl-u2r0), and drops the deprecated
  `:strict` alias. No alias for the old block name: a top-level `:svo` is
  ignored and the config lint says *did you mean `[:enforcement]`?*. The
  REPL's `shifted!`/`vanilla!`/`shifted?` become `load-config!` /
  `reset-config!` (a bare REPL runs under the built-in defaults, exactly as
  `sl run` does with no config file); `sl init`'s scaffold shows the
  `:enforcement` defaults. Examples 02 and 03 are re-homed with a one-file
  subject glossary (03 keeps one deliberately untyped step to teach the
  warning); 02b's vanilla-contrast config is deleted.

The rest of what a 0.5.6 project can trip on, each verified against the
code that ships and described in full under its entry above:

- **`@wip`, `@skip` and `@blocked` are reserved** (sl-190x). A suite that
  used `@wip` as an ordinary tag now has those scenarios deselected and
  counted `held`; `@skip` without a reason warns on every run; a
  `@blocked=REF` scenario runs expecting failure, and a pass is XPASS —
  exit 1. Tag grammar: every tag splits on its first `=`, `@` may not
  appear inside a tag name (rejected on the CLI, linted in a file), and a
  bare key in `--tags`/`--skip-tags` (`@env`) matches every `@env=VALUE`.
- **A runner crash is exit 3 at every `--max-parallel`** (sl-io05). A
  throwable escaping a scenario on a pool thread was exit 4 with a
  fabricated failed scenario typed `:scenario/harness-crash`; that type is
  gone, and exit 4's members are the user's harness and environment only.
  Beside exit 3 the JUnit file now carries an `sl-crash` suite and the HTML
  page reads CRASHED (sl-8orx, sl-o26v, sl-n6io) — a parser that read the
  partial file as a green run now sees the error it should have.
- **Ctrl-C is exit 4 with reports, not 130** (sl-617t). A cold or warm
  abort stops at the next step boundary, runs every After, cleanup and
  `:stop`, writes every report, and exits 4 with the scenarios that did
  not run held `:aborted` (`<skipped>` in JUnit). 130 remains only for an
  interrupt before execution began, a warm second Ctrl-C (the client
  detaches), or an abort that could not be delivered. A CI wrapper that
  gated on 130 gates on 4.
- **An unresolvable intent reference is exit 2 at every `:unknown-object`
  level** (sl-u2r0). An unknown intent, an unknown element, or an element
  with no binding for the selected interface used to pass planning under
  `:warn` and fail at run time; it is a planning error now, with its
  suggestion and def-site. Raw locators in step text ride their own
  `:raw-locator` enforcement kind (`:off` by default; `:warn` once intents
  are configured, like `:unknown-object`).
- **The matcher slot and the `:capture` verb's frames** (sl-ectw). A
  matcher must be `/…/` or an `Intent.element` with a declared `:shape` —
  a bare quoted pattern no longer binds. The verb's `:default` frame is now
  `S captures O` (the element's shape is the pattern) and the inline form
  is the `:matching` frame; a user stepdef whose `:svo` metadata named
  `:capture`'s `:default` frame with a matcher argument fails the
  stepdef/glossary cross-check until it names `:matching`.
- **`sl orient` exits 0 where it exited 1 for a stepdef missing an adapter
  capability** (sl-a55s). That lint and `:stepdef/undefined-interface` are
  facts about the features, so orient no longer reports them; `sl run
  --dry-run` still exits 2 on them. An explicit `:interfaces {}` or `nil`
  now draws a `:config/zero-interfaces` warning (exit 0).
- **A classified driver failure carries less, and says it differently**
  (sl-6qf6). The transport edge's message is now `Driver unreachable: <op>
  to <host:port> threw — <cause>` where it was the driver library's own
  dump, and the ex-data on the console `Data:` line and under `--edn` is
  an allowlist (what was asked, what the driver answered) — a consumer
  that read the live driver map or the native stacktrace off the record
  reaches them from the REPL instead (the exit-codes agent topic says
  how).
- **`:tag-lints` covers the selection** (sl-mk0t). A scenario a `--tags`
  filter deselects no longer contributes its authored-tag warning to the
  console or to `:diagnostics :tag-lints`.
- **Contributors: run `bin/compliance` once after upgrading** (sl-8nku) to
  move an existing Cucumber corpus clone to the pinned commit; a clone at
  any other commit reports the compliance tests as pending, not red.

---

# Changelog: 0.5.6

**Release Date:** 2026-09-08

The theme of this release is **never lie after the run** — the other half
of 0.5.5's line. A step or adapter can now say *no answer existed*, and the
run reports exactly that (exit 4, `unobserved`) instead of indicting the
app; a poll timeout carries what it saw; a dry run names what it did not
write; every config shape the docs advertise reaches the advertised
planning error instead of a crash or a silent downgrade; and the
architecture pages are generated from the code's own extraction, so the
map is regenerated, not remembered.

## Stats

```
2491 tests, 9676 assertions, 0 failures (./bin/kaocha unit — the fast suite)
27 tests, 139 assertions, 0 failures (./bin/kaocha daemon — warm-path shell E2E through the built jar)
13 tests, 55 assertions, 0 failures (SHIFTLEFTER_LIVE_WEBDRIVER=1 ./bin/kaocha e2e — live-browser example validators)
Cucumber compliance: 46/46 good, 11/11 bad (100%)
Verified against Chrome 152.0.7977.76 / ChromeDriver 152.0.7977.82
```

## Highlights

- **A dead service is exit 4, not "the app is wrong."** A step may tag
  the exception it throws with `:error/class` (the built-in SMS and browser
  families do); `:observation` means no answer existed, counts the scenario
  `unobserved`, and a server that accepts and never answers is classified
  at the navigation site.
- **Poll timeouts carry the observation.** `:until` is the await idiom;
  the timeout record says what the predicate last saw, what it last threw,
  and how many attempts answered.
- **Halt the run when it goes dark.** `:halt-on-observation-failure` is
  `false` | `:group` | `:run` — stop starting scenarios, never kill one in
  flight.
- **Config shapes reach the advertised error.** `:interfaces` replaces the
  builtins wholesale; `:verbs` is a path list and each glossary file
  declares its own `:type`; a nil or non-map `:interfaces`, a retired
  `:verbs` map, or a typo'd `:svo` level is a planning error, never a
  crash and never a quiet downgrade.
- **The multi-group machine record joins by identity.** Every per-group
  `--edn` summary carries `:group/label` and a declared `:group/index`;
  one invocation aggregate carries the verdict and the run directory.
- **The architecture pages are generated projections** — six of them now,
  the exit-codes ladder included, drift-guarded so a hand edit fails the
  suite. And `AGENTS.md` is yours: `sl init` offers, and writes only on
  `--write-agents`.

<!-- no-entry: sl-1ru0 (release prep, steps 6+7 pre-tag: version bumps, dated header, Stats block, pin sweep, post-bump codox regen and runs; process record, no shipped behavior) -->
<!-- no-entry: sl-jaoq (Warden M1: ChromeDriver 152 lockstep on the dev machine + the CLAUDE.md pointer; machine state, no shipped surface) -->
<!-- no-entry: sl-r1bv (release-tail step 4 mechanical: site-sync doc set +exit-codes +index, codox regen, CI.md install recipes pinned to the v0.5.6 tag; no shipped behavior) -->
<!-- no-entry: sl-g1y8 (the v0.5.6 release gate bead — process record; the release itself is this section) -->
<!-- no-entry: sl-q1q6 (docs + example honesty + a costume test — the class is read from step throws only; example 07's inert capture-fn tag removed; no shipped behavior change) -->
<!-- no-entry: sl-nm9o (docs, canon rewords, and guards — project-layout pin guard, derived-page wordlist, explicit public-export skips, F15b into the packaged authoring topic; no shipped behavior) -->
<!-- no-entry: sl-6vz8 (tests only: crash-under-edn aggregate absence, the four self-ignore creation sites + the bin/sl twin, install.sh's interactive consent arm; no shipped surface) -->
<!-- no-entry: sl-gq9n (instrument run bead retired unrun — folded into the f04q arm menu; board state only, no shipped surface) -->
<!-- no-entry: sl-f04q (instrument protocol + wiki corpora; no shipped surface) -->
<!-- no-entry: sl-xwwv (test-only: pins the exit-code tournament; no shipped surface) -->
<!-- no-entry: sl-czs5 (dev-repo review tooling — the mo registration hook; no shipped surface) -->
<!-- no-entry: sl-f9y6 (instrument run — f04q Arm A regrade; notes + wiki archive only, no shipped surface) -->
<!-- no-entry: sl-wi69 (dev-repo instrument tooling — the scripts/coldread/ cold-read runner; no shipped surface) -->
<!-- no-entry: sl-6hz4 (instrument run — f04q Arm B dual-model inversion + Stage 3 grading; notes/coldread-runs + wiki archive only, no shipped surface) -->
<!-- no-entry: sl-wti5 (the v0.5.5 release gate bead — process record; the release itself is the section below) -->
<!-- no-entry: sl-hz0x (site-repo artifact refresh — /report samples regenerated through the tagged v0.5.5 jar + the five human-doc pages re-synced; the SL-side change is the dev-only sync script's slug-subset filter, no shipped SL surface) -->

## Features

<!-- entry: sl-kowi -->
- **The step/adapter error-class contract: `:error/class`, `unobserved`
  counting, and `:halt-on-observation-failure`.** A dead service mid-run
  used to report exit 1 "scenario failed" — evidence conflated with claim.
  Now a step or adapter may tag the exception it throws with one recognized
  ex-data key, `:error/class` (`:assertion` — the app answered and missed;
  `:sut` — the app answered *with* an error; `:observation` — no answer
  existed). `:observation` flips the scenario to `:error` and counts it
  `unobserved` — a bucket disjoint from the harness's `error` — so the run
  exits 4 (degraded) instead of indicting the app; `:sut`/`:assertion` are
  recorded and rendered (`FAILED (SUT error)`, a `class:` line under the
  failure, the key in every envelope, a JUnit message prefix) and change
  nothing else. Absent key = unchanged behavior; an error-free run's counts
  are byte-identical. The built-in SMS family ships classified (a failed
  provider query is `:observation`; a message that never arrives through a
  healthy provider stays product evidence), as does the browser family (a
  WebDriver transport throw, `:etaoin/http-ex`, is `:observation`, and so is
  a navigation the network refused — `opens the browser to` a dead port or
  unresolvable host throws `SUT unreachable: ERR_CONNECTION_REFUSED for
  <url>` from a closed set of Chromium `net::ERR_*` codes; every other
  driver *answer* — element-not-found included — stays exit 1). New
  run-level config `{:runner {:halt-on-observation-failure :run}}`
  (`:group` halts one setup group; `true` reads as `:run`; default `false`;
  no flag): after a scenario goes dark, no further scenario starts —
  in-flight scenarios under `--max-parallel` finish and keep their verdicts,
  everything unstarted (including the `@serial` tail) is `skipped`, the
  summary says `halted after scenario N (<name>): observation failure` and
  the `--edn` summary carries `:halted`. Exit is 4 either way. The exit-code
  table is unchanged; its prose now states the ladder — 0/1 are verdicts
  about the app, 2/3/4 are three ways the run failed to be a measurement —
  and a new exit-codes ladder page (`docs/architecture/exit-codes.md`;
  skeleton first, prose pass below) joins the exit-contract drift guard.

<!-- entry: sl-afs9 -->
- **Poll timeouts carry the last observation: `:until` is the canonical
  await idiom.** The taught polling idiom returned nil to keep going, so
  every timeout record's `:last-value` was structurally empty — the
  observed state (a job at 85%, the three messages that DID arrive) was
  fetched and discarded. The kernel always had the channel; the idioms on
  top of it were the gap. Now: the docs teach observe-and-judge first (the
  predicate returns the observation, `:until` judges it) and name both
  timeout channels — `:last-value` (the predicate returned) and
  `:last-error` (a `:retry-error?` not-yet) — with the nil form demoted to
  a footnote; a nil-idiom timeout carries `:hint "pred returned nil to
  continue; return the observation and pass :until to populate
  :last-value"`, so the empty record teaches the fix; the built-in SMS
  receive family models the idiom (a receive timeout's `:last-value` now
  says `{:seen 2 :bodies [...]}` instead of nil) and its polling wrapper
  forwards caller opts so `:until` reaches the kernel from any layer. Also
  (Rider C, the error-class seam in the kernel): a poll timeout inherits
  `:error/class :observation` when the witness never answered — no attempt
  returned a non-nil value and some attempt threw an observation-class
  error — leaving the scenario `unobserved` (exit 4); any answer at any
  attempt keeps the timeout an ordinary failure (the precise precedence
  rule and the `:poll-counts` digest are in the Fixes entry that settled
  it). No `:observe` option; the kernel's shape is unchanged otherwise.

<!-- entry: sl-od2v -->
- **A server that accepts and never answers is now exit 4, and the
  browser adapter takes a page-load timeout.** The navigation step's
  classification read only Chromium `net::ERR_*` codes, so a page-load
  timeout — the driver's `timeout` answer to a silent server — fell
  through as an unclassified failure, exit 1: the product indicted for
  silence. That answer is now classified `:observation` at the same single
  navigation site (`SUT silent: navigation timed out for <url>`), and
  `ERR_TIMED_OUT` / `ERR_EMPTY_RESPONSE` join the unreachable set. Because
  Chrome's default page-load timeout is five minutes, the etaoin adapter
  gains `:config {:page-load-timeout-ms N}` on the interface entry (absent
  = the driver's default), so that exit 4 arrives in seconds. Known hole,
  recorded on the ladder page: a server that accepts and closes without a
  byte may make Chrome return its own error page, and the scenario then
  fails at the first element lookup as `:assertion` — or, depending on the
  Chrome build, yield `ERR_CONNECTION_RESET`, which the closed set
  classifies.

<!-- entry: sl-pwbp -->
<!-- entry: sl-kvn6 -->
- **Multi-group `--edn` streams gained group identity and a suite-verdict
  form; the console shows per-group exit codes.** A machine consumer of a
  multi-group run had to join summary forms to groups by stream order
  alone, and the suite verdict lived only in the process exit. Now each
  per-group summary form carries `:group/label` + `:group/index` (the
  group's declared position — the durable join key), and after all groups
  ONE invocation aggregate form carries the verdict:
  `{:invocation/exit-code N :invocation/status kw :invocation/groups
  [{:group/label … :group/index … :run/exit-code … :run/status …} …]}` —
  deliberately not `:run/exit-code`, so the documented summary
  discriminator never matches it. Absent-unless-multi: single-group and
  classic streams are byte-identical to before; absent on a crash and on
  planning failures that precede the group loop. The console gains one
  stderr verdict line per group in multi-group runs — `Setup group
  "alpha": exit code 0 (passed)` — including planning-failed groups, which
  previously rendered their numeric code in the HTML TOC alone.

<!-- entry: sl-alha -->
- **The multi-group `--edn` aggregate names the invocation's run
  directory, and the HTML report's `UNOBSERVED` vocabulary is documented.**
  The aggregate form gains the additive `:invocation/results-path`
  (config-root-relative `results/<stamp>`; group rows keep their own
  `:run/results-path`), so a consumer reads the invocation dir instead of
  stripping group slugs. `docs/REPORTS.md` now describes the report's
  UNOBSERVED status word, its `st-unobserved` modifier, the `N unobserved`
  counts row and the halt line, which shipped with the exit-4 contract.

<!-- entry: sl-zzrx -->
- **The exit-codes ladder page joins the derived architecture family, and
  the family gains a front door.** The ladder page now lives at
  `docs/architecture/exit-codes.md` as a generated projection of a
  canonical source, drift-guarded like the five architecture maps — a
  hand edit to the published page fails the suite, and the exit-code
  table on it stays pinned to the canonical table in the code by the
  same guard that covers every other surface stating the contract. A new
  `docs/architecture/index.md` lists all six pages and explains how a
  page earns its place: mechanical derivation from a canonical source,
  regeneration scripted, drift a test failure — the pages are
  regenerated, not remembered. The old `docs/EXIT-CODES.md` path is
  retired; every reference now points at the new location.

<!-- entry: sl-r54o -->
- **The exit-codes ladder page has its prose, and `sl agent-doc
  exit-codes` is new.** The ladder page shipped as a skeleton; the reasoning now rides
  along — why 4 trumps 1, what exit 2 does and doesn't prove at group and
  suite scope, the witness razor and its give-backs, exit-4 triage, and
  how to classify your own adapters. A packaged `exit-codes` agent-doc
  topic distills it to the bare decision procedure (also inlined in
  docs/AGENT.md), and its table joins the exit-contract drift guard as
  the eighth surface.

<!-- entry: sl-9uuv -->
- **The architecture pages become generated projections.** The five
  `docs/architecture/` maps (module map, invocation map, control loop,
  data-shape ledger, REPL lifetimes) are now GENERATED — mechanical
  projections of canonical internal sources, produced by
  `scripts/derive-arch-docs.bb` and drift-guarded like `docs/AGENT.md`
  (a hand edit fails the suite). The public pages keep the architecture —
  diagrams, tables, file:line pins, extraction dates — and drop the
  internal working apparatus (findings ledgers, issue-tracker references,
  process vocabulary); each ends with a standard note on how the map
  stays true. Spine anchors are now release-line eras and full-ISO dates
  rather than development-repo SHAs, so every reference on a public page
  resolves for a public reader. This lands the change the architecture
  docs needed to do their public job — adoption-facing credibility:
  the project knows its own shape, and the map is regenerated, not
  remembered.

<!-- entry: sl-tx33 -->
- **First-publish read of the derived architecture pages: seven
  unresolvable-reference sites fixed at the source.** A cold read of the
  architecture pages as first published found seven places where a
  public reader hit a reference that does not resolve outside the
  development repo. Fixed in the canonical `notes/architecture/` sources
  and re-derived, so the public `docs/architecture/` projections carry
  only references a public reader can follow.

<!-- entry: sl-zxt5 -->
- **The architecture maps' extracted counts are now freshness-guarded.**
  The module map's require-edge count and the invocation map's
  dispatch-branch count are stamped in the pages as machine-readable
  phrases, and the test suite re-runs the extraction behind each stamp
  every run — a stale stamp fails naming the stamp to update and the
  command to re-run. The module-map extraction now reads each file's `ns`
  form as data and counts real `(:require …)` edges only (316 at this
  stamp), retiring the earlier token grep whose 525 rows included every
  file's own namespace line and prose mentions in docstrings; a docstring
  edit cannot move the guarded number. The extraction is runnable from a
  checkout (`shiftlefter.arch-doc.freshness`; the module map's § Method
  carries the one-liner). Alongside, the release process gains a standing,
  non-waivable docs pass: every release includes an audience-fitness read
  of anything that became public or changed audience since the previous
  tag — including the derived architecture pages' diff — narrowable by an
  explicit recorded ruling, never skipped whole.

<!-- entry: sl-7dq5 -->
- **Five smalls from the first real-world drive.** (1) AGENTS.md
  is yours: `sl init` no longer writes it by default — it prints the offer,
  and `sl init --write-agents` performs the marker-guarded write on an
  explicit ask (it also works after first init: the one narrow exception to
  the coarse bail). `install.sh` gains tri-state consent — `--write-agents` /
  `--no-write-agents` pre-answer, an interactive install prompts once, a
  non-interactive install defaults to no-write and prints the stanza instead.
  `--no-breadcrumb` is removed (it suppressed only the print, never the
  write). (2) `sl run --dry-run` with `--html`/`--junit-xml` — the flag or
  the `[:runner :report …]` config mirror — used to print a success line and
  silently write no file; the missing reports are now noticed, not written:
  the dry run proceeds, one stderr line names the reports it did not write,
  and the `--edn` summary carries `:run/reports-not-written`. (3)
  `.shiftlefter/` self-ignores at every creation site (wrapper and runtime),
  so a hand-copied jar's first run leaves `git status` clean — no longer
  only when the installer ran `sl init`. (4) The `--edn` summary carries
  `:run/results-path` (the group run dir, config-root-relative): the pointer
  from envelope to artifacts, replacing mtime guessing; absent when no
  results dir exists, so existing consumers and goldens are unaffected. (5)
  Adapter-authoring docs teach log-attempt-then-outcome, so a
  refused/timed-out request still appears in the `:http-log`-style evidence
  capture. (Also diagnosed, no code change: `daemon.log` is the daemon JVM's
  crash sink — 0 bytes means healthy.)

## Breaking Changes

<!-- entry: sl-67dj -->
- **Verb glossary `:type` is now file-authoritative; config `:verbs` becomes
  a path list.** A verb glossary file's `:type` key is REQUIRED and is the
  mount key the loader files it under — a file without one is a planning
  error (`:glossary/missing-type`, exit 2). Config's `:glossaries :verbs`
  stops restating the type: the type-keyed map (`:verbs {:web "path"}`)
  becomes a plain list of paths (`:verbs ["path"]`), with no transition shim
  — the old map form is a planning error naming the list form (see the
  config-shapes fix below). Conventional discovery now picks up every
  `glossary/verbs/*.edn` instead of probing a closed name set, and type
  identifiers are an open namespaced space — a bundle's `:github/web`
  mounts without colliding with anyone's `:web`. The framework's own
  default loader is cleaned the same way (each shipped file mounts under
  its declared type), `sl glossary` provenance now reports actual mounts,
  and the `:glossary/orphan-type` lint reads the loaded glossary's declared
  types. Glossary-load warnings (e.g. the dead `:override-defaults` flag)
  now also reach the structured channels — `:warn` diagnostics in `sl
  orient`/`--edn` and `:glossary-lints` in the runner's EDN envelope —
  instead of stderr logging only (a finding of the 0.5.5 release audit).
  **Migration:** rewrite `:verbs {:web "glossary/verbs/web.edn"}` as
  `:verbs ["glossary/verbs/web.edn"]` and add `:type :web` to the file —
  or drop the key and let discovery find `glossary/verbs/*.edn`.

<!-- entry: sl-g2lj -->
- **A user `:interfaces` map now replaces the builtin defaults wholesale.**
  The change 0.5.5's provisional-semantics note announced. No `:interfaces`
  key = the builtin defaults, unchanged (today: the `:web`/`:etaoin`
  instance). `:interfaces` present = your map is the COMPLETE set — a
  browser-less project finally has zero phantom interfaces and `sl orient`
  says so. Per entry: the value `:default` includes
  the shipped builtin def of that name VERBATIM (no overrides through the
  sentinel), and a full map is used as-is under any name — including `:web`,
  which then fully shadows the builtin; a user map and a builtin def are
  never merged, and a full map must declare its `:type` (never inferred from
  the name). New planning-class config errors: `:default` under a name with
  no builtin (`:config/unknown-default-interface`), a present-but-non-map
  `:interfaces` value (`:config/invalid-interfaces`, previously silently
  ignored), and — reserving room for future builtin aliasing — `sl/`-
  namespaced interface names or types (`:config/reserved-interface-name`,
  `:config/reserved-interface-type`). `:interfaces nil` is explicit zero.
  The `sl init` scaffold now writes `:interfaces {:web :default}`, and the
  config reference (docs/SVO.md § `:interfaces`) carries the full semantics
  table. The closed interface TYPE set is untouched (opening it is the
  bundle design bead). **Migration:** an `:interfaces` map that only ADDED
  an interface beside the builtin `:web` — an SMS-only project's `:sms`
  entry, say — now loses `:web`; add `:web :default` to keep it.

- **Two removals on the install/init surface, and one moved page.**
  `sl init` no longer writes `AGENTS.md` by default, and `install.sh
  --no-breadcrumb` is gone: pass `--write-agents` (to either tool) to get
  the file, `--no-write-agents` to say no in CI — the five-smalls entry
  above carries the whole consent story. The exit-codes ladder page moved
  from `docs/EXIT-CODES.md` to `docs/architecture/exit-codes.md`; update
  bookmarks and links. **Behavior changes that are not breaking:**
  `:halt-on-observation-failure true` still means `:run` under the new
  tri-state, and `sl run --dry-run` with `--html`/`--junit-xml` now
  proceeds and names what it did not write instead of being refused — both
  described in their entries.

## Fixes

<!-- entry: sl-78u4 -->
- **Three shipped contract claims made true: the halt policy is a
  tri-state that really halts the run, the poll rider decides on whether
  the witness ever answered, and `daemon.log` stays empty on healthy warm
  runs.** `:halt-on-observation-failure` now takes `false` | `:group` |
  `:run` (`true` reads as `:run`, so nothing written against the earlier
  entry changes meaning): under `:run` a `setup.clj` group that goes dark
  halts the whole invocation — groups not yet started are skipped outright,
  their `:start` never runs, their `--edn` aggregate rows say `:run/status
  :skipped` with no `:run/exit-code`, and the aggregate carries the
  `:halted` record (with `:group/label`); `:group` halts only the group
  that went dark. The HTML report and the invocation TOC now show the halt
  as one header line. A poll timeout's `:error/class :observation` is
  inherited only when no attempt ever returned a non-nil value and some
  attempt threw a dark error — any answer at any attempt is the witness
  talking, exit 1 — and the record carries `:last-value` and `:last-error`
  side by side plus a `:poll-counts` digest `{:attempts :answered :threw
  :observation-throws}`. Internally, the warm-path dispatch client now
  reads the session-close acknowledgement before hanging up, so nREPL no
  longer logs a "Socket closed" handler trace into the daemon's crash sink
  on every healthy warm run; a daemon-suite guard pins it at 0 bytes.

<!-- entry: sl-a7sx -->
- **Config shapes this release's entries advertise now reach the
  advertised planning error — and a dry run tells the truth about
  reports.** The release audit found one root under five findings: a
  shape the entries above describe reached a crash (exit 3) or a lie
  instead of the promised exit 2. Now `:interfaces nil` (explicitly zero
  interfaces) is normalized to `{}` at load, so a browser suite fails
  suite-lint under `--dry-run` exactly like `{}` does instead of passing
  green and exiting 1 live; a present-but-non-map `:interfaces` (`[:web]`,
  `"web"`, `:default`) reports `:config/invalid-interfaces` on both `sl run`
  and `sl orient` instead of crashing; and the retired type-keyed
  `:glossaries {:verbs {:web "…"}}` map (or any non-list `:verbs`) reports
  `:config/invalid-glossaries` naming the path-list form, while a list
  literal loads like a vector. **Behavior change:** `sl run --dry-run` with
  `--html`/`--junit-xml` is no longer refused at invocation, as it briefly
  was inside this release's span — flag and the `[:runner :report …]`
  config mirror that `sl init` scaffolds now behave the same: the dry run
  proceeds, exit 0, one stderr line names what was not written, and the
  `--edn` summary carries the additive `:run/reports-not-written` vector of
  kinds. The multi-group `--dry-run --edn` invocation aggregate is emitted
  with `:invocation/status :dry-run` rather than claiming `:passed`.

<!-- entry: sl-baup -->
- **`:group/index` is the group's declared position, an index-name that
  survives CLI narrowing.** It was assigned over the groups that survived
  path narrowing, so `sl run features/bravo.feature --edn` against three
  declared groups reported bravo as index 0 and two invocations with
  different narrowing joined by index to different groups — the documented
  "durable join key" joined wrong. The index is now stamped from
  `setup.clj`'s declared order before narrowing drops anything and carried
  to every surface (per-group summaries, dry-run summaries, the invocation
  aggregate rows, the HTML TOC): under narrowing the numbers keep their
  declared values and may have gaps (`alpha` + `charlie` of three ⇒ `0`
  and `2`). Unnarrowed runs are unchanged.

<!-- entry: sl-k1pv -->
- **The no-setup.clj pipeline now runs the exact bound-adapter registry
  check.** A config adapter typo (or any bound scenario whose interface's
  adapter is absent from the registry) on a project without `setup.clj` is
  now a plan-time planning error (exit 2, `:setup/bound-adapter-missing`) —
  it previously survived planning and died at first provisioning with
  `:adapter/unknown` (exit 4). Same check, same error key, same
  selection-exactness as the setup pipeline's check: an adapter no
  selected, bound scenario touches stays silent. One divergence, by design:
  on this pipeline the check also fires under `--dry-run` — with no `:start`
  the registry is fully knowable at plan time, and a PLAN-verdict exit 0
  must mean a runnable plan (the setup pipeline's dry-run keeps deferring,
  since only its live `:start` builds the registry). Housekeeping riding
  the same pass: `lossy-override-warnings` loses its caller-less
  `:setup/default-adapter-removed` removal arm (registry membership belongs
  to the exact check on both pipelines now) and drops to 2 arguments.

<!-- entry: sl-3bqv -->
- **Two framework-owned closed sets now error instead of ignoring.** An
  `:svo` enforcement level outside `:warn` / `:error` / `:off` (a typo like
  `:warm`) was accepted at load and then treated as non-blocking — the
  strict setting you wrote silently became a warning. It is now a
  planning-time config error (`:config/invalid-svo-level`) with a
  did-you-mean over the enum, on `sl run` and `sl orient` alike
  (`:unknown-object` still accepts the deprecated `:strict` alias). An
  unknown key in a `hooks.clj` entry was stripped without a word; it is
  now a hooks error naming the key and the accepted keys.

<!-- entry: sl-q4cb -->
- **Two config edges stop misbehaving quietly.** A string-keyed `:timing`
  map (`{"deadline-ms" 5}`) crashed the loader inside the did-you-mean
  suggester; it now reaches the timing planning error naming the key. A
  `:default` key written INSIDE a full interface map
  (`{:web {:default true :type :web …}}`) was silently ignored; config lint
  now warns that `:default` is an entry value, not a key, and that a full
  map is never merged with the builtin.

<!-- entry: sl-vjve -->
- **The daemon's orphan-session sweep no longer competes with your run for
  the dispatch lock, and every reap is named.** A sweep tick used to
  try-acquire the same lock a warm dispatch try-acquires, so an invocation
  landing on a tick was rejected with "another run is in progress" when no
  run was in progress (a spurious reject in 3000 back-to-back dispatches
  under a 1 ms sweep). The sweep now takes a separate admission gate,
  reads the run lock's state without acquiring it, and does nothing at all
  while no session is ledgered — a dispatch is busy-rejected only when
  another run really holds the lock. Each reaped session now writes one
  `sl daemon: reaped orphaned session <id>` line to the daemon's stderr
  (`daemon.log` under the wrapper): rare, and a minor sign of ill health —
  a client died mid-run without closing its session. `docs/daemon.md` now
  says that any other session on the daemon port, a hand-connected REPL
  included, is reaped by the same two-strike rule, mid-eval or not.

<!-- entry: sl-ntlx -->
- **Internal: the warm daemon reaps sessions leaked by killed clients.** A
  warm `sl` invocation killed mid-run (Ctrl-C) never sends its nREPL session
  close, and nREPL retains the session — plus a parked thread — until daemon
  shutdown. The daemon now runs a periodic orphan-session sweep (every 5
  minutes, two-strike, only while no dispatch is in flight) that closes such
  sessions once their abandoned run completes. Abort semantics are unchanged:
  Ctrl-C still lets the in-flight run finish inside the daemon (the abort
  story remains open design work). No user-facing surface changes.

## Internal

<!-- entry: sl-raf4 -->
- **Config becomes its own top-level module.** The config-language
  namespace (specs, loading, lint, validation, accessors for
  `shiftlefter.edn`) moves from `shiftlefter.runner.config` to
  `shiftlefter.config`, beside the existing `shiftlefter.config.user` —
  substrate fed TO the runner, not owned by it. The did-you-mean helpers
  (Levenshtein + `suggest-similar`), previously two private copies, dedupe
  into a new neutral `shiftlefter.text` namespace. No behavior change; no
  user-facing surface moves — `shiftlefter.edn` keys, CLI flags, and all
  outputs are untouched.

---

# Changelog: 0.5.5

**Release Date:** 2026-08-25

The theme of this release is **never guess before the run** — ask the tool
what the run will believe: the resolved state has commands, provenance
rides every entry, declarations are verified against the live world, and
what the tool cannot know it marks — never guesses.

## Stats

```
2372 tests, 8841 assertions, 0 failures (./bin/kaocha unit — the fast suite)
23 tests, 110 assertions, 0 failures (./bin/kaocha daemon — warm-path shell E2E through the built jar)
11 tests, 42 assertions, 0 failures (SHIFTLEFTER_LIVE_WEBDRIVER=1 ./bin/kaocha e2e — live-browser example validators)
Cucumber compliance: 46/46 good, 11/11 bad (100%)
Verified against Chrome 151 / ChromeDriver 151
```

## Highlights

- **`sl init` scaffolds a working project** — install to first green
  `--dry-run` in one command.
- **Ask the tool what the run will believe:** `sl glossary` and
  `sl explain NAME` — the resolved vocabulary with provenance, usage
  counts, and did-you-mean, before anything runs.
- **The timing doctrine is now callable** — `poll-until` plus a config
  `:timing` ladder; timeouts report which config rung decided them, and
  the anti-flaky machinery stops being something you hand-roll.
- **Exit codes that mean something:** 0 is existential, 1 is "the app is
  wrong," 2 is "nothing ran," 4 is "the run proves nothing" — and the
  `--edn` envelope carries evidence pointers for every one.
- **Custom adapters are a spec'd contract** — declare the data, bind the
  factories; dry-run sees your registry, and a scenario that cannot
  provision refuses up front.
- **Every run has a seed, streams live, and writes one aggregated
  report** — reproduction handles, warm-path output, multi-group
  JUnit/HTML that never eats a red group.

<!-- no-entry: sl-t8bj (docs-only mechanism correction: costume Chrome is a JVM child, durability = profile + relaunch; docstrings/COSTUMES.md rewording, no behavioral surface) -->
<!-- no-entry: sl-0m4q (chew/process bead: positioning-doctrine dispositions — beads, rulings, doc homes only; no shipped surface) -->
<!-- no-entry: sl-y5qw (shiftlefter.com homepage Java-floor correction — site repo, no SL shipped surface) -->
<!-- no-entry: sl-8yfe (shiftlefter.com Argument theme + analytics snippet — site repo, no SL shipped surface) -->
<!-- no-entry: sl-hshb (homepage known-false clause struck in the sl-8yfe theme pass — site repo, no SL shipped surface) -->
<!-- no-entry: sl-aoya (design-doc errata fold for the derivation engine — grooming prerequisite, no shipped surface) -->
<!-- no-entry: sl-245y (folded into sl-sl-init-scaffold-cn7 at the batch-2 sitting rulings 08-09; the .shiftlefter/.gitignore ships via sl init and rides cn7's entry) -->
<!-- no-entry: sl-3kto (changelog head-format fix so the version guard reads 0.5.5 as unreleased; process file only, no shipped surface) -->
<!-- no-entry: sl-xy18 (notesview doc server: external tooling at ~/bin/notesview, lives outside the SL repo per its charter; no shipped surface) -->
<!-- no-entry: sl-lskf (Chair's machine remediation: chromedriver 150->151 fetch to restore Chrome lockstep; the automated lockstep probe itself shipped with sl-afsp's doctor entry; no additional shipped surface — line added by trench-zebra to clear the guard after the parallel close, flagged for Tower review) -->
<!-- no-entry: sl-dix8 (architecture-series docs artifact: docs/architecture/invocation-map.md + ARCHITECTURE.md pointer — repo docs only, no shipped surface) -->
<!-- no-entry: sl-cdnt (architecture-series docs artifact: docs/architecture/repl-lifetimes.md + pointers — repo docs only, no shipped surface) -->
<!-- no-entry: sl-37xz (architecture-series docs artifact: docs/architecture/data-shapes.md + pointers — repo docs only, no shipped surface) -->
<!-- no-entry: sl-78md (docs-pass collector: 13 dispositions — index rows, non-goal statements, under-taught-feature paragraphs across docs/ + agent_docs; teaches existing behavior, changes none) -->
<!-- no-entry: sl-ygtj (architecture-series docs artifact: docs/architecture/control-loop.md + sibling cross-links + ARCHITECTURE.md index — repo docs only, no shipped surface) -->
<!-- no-entry: sl-2rhl (propose-only notes/ re-groom: inventory + disposition proposal file, zero movements — process record, no shipped surface) -->
<!-- no-entry: sl-uo0v (process/docs-only: roadmap process-law promoted to durable homes, roadmap shrunk to charter + pointers, gen-roadmap.bb + release-roadmap.md moved to board/ — no shipped surface) -->
<!-- no-entry: sl-2b2k (changelog-guard hardening: label-blind span arm, current-section coverage scoping, marker-anchors-prose, exactly-one-gate assertion — dev-repo test infra, self-skips in the public export, no shipped runtime surface) -->
<!-- no-entry: sl-j2aq (closed deduped into sl-h7c3: the :override-defaults removal ships under h7c3's Breaking Changes entry; no separate surface — the future wholesale-override want is sl-t2ht) -->
<!-- no-entry: sl-xzom (shiftlefter.com /docs/ section — curated human docs + architecture series synced to the site; sync tooling is dev-repo scripts/, no SL shipped surface) -->
<!-- no-entry: sl-cvow (shiftlefter.com light/dark toggle + llms.txt additions — site repo only, no SL shipped surface) -->
<!-- no-entry: sl-73lb (website /report sample regen through the 0.5.5-preview jar — exit-4 DEGRADED + whole-vocabulary badge — plus the planning-pair homepage link; the report.js blank-page regression it caught was introduced and fixed inside the unreleased span, so no release reader ever saw it; site-repo artifact refresh, no SL shipped surface) -->
<!-- no-entry: sl-rktz (pass-2 docs-truth batch: JUnit no-file/iff claims scoped to single-group with multi-group partial-file semantics stated at all five surfaces, W8 MIRROR NOTEs completed, data-shapes ex04 re-worked vs HEAD, html/resolution docstring truth, plus ONE shipped cosmetic string — the bin/sl custody message reworded to unreachable-only; no behavior change, nothing a release reader could act on) -->
<!-- no-entry: sl-8cvd (Warden pass-2 condition batch A: suite-lint unknown-adapter deferral to the exact bound-adapter check, config-stage --edn :config-lints, real two-group JUnit pin, guard blank-line lost-bullet arm, dead accessor removal — corrections to unreleased 0-5-5-span behavior already described by the sl-kkoh/sl-xjx0/sl-74w8/sl-2b2k entries and the shipped sl-lnj1 contract; no separate feature surface) -->
<!-- no-entry: sl-t0r9 (report.js runtime smoke: node+jsdom renders every verdict status in the unit suite; dev/test infra closing the t86d escape class — the regression itself never shipped and its fix was already ruled no-entry, so an entry would tell release readers about a bug no release ever had) -->
<!-- no-entry: sl-8i5r (the release-tail hands-on drive: Chair + fresh agents drove install, first-ever :api interface authoring, and live runs against a real service — validation/process bead; findings ledger at notes/sl-8i5r-live-drive-findings.md; the gate fixes it produced ship as sl-zjf5; no shipped surface of its own) -->

## Features

<!-- entry: sl-qwf -->
- **Warm runs stream their output live.** Through 0.5.4 the warm path
  delivered all output at command end (a workaround for a multibyte crash in
  the bundled nREPL 1.5.0's output stream, fixed by the 0.5.3 nREPL 1.7.0
  bump). The dispatch client now runs commands under the nREPL session's own
  output streams, so warm invocations print exactly like cold: per-scenario
  results as each scenario finishes, fuzz progress as it happens, and partial
  output stays visible on Ctrl-C. Multibyte output (emoji, CJK, `—`, `✓`)
  streams clean and remains byte-identical to cold; exit-code parity
  (0/1/2/3/4) is unchanged, and a mid-stream transport failure now exits 3
  instead of silently re-running the command cold (which would duplicate the
  already-printed output).
<!-- entry: sl-1206 -->
- **Costumes declare their interface, and wrong-world wear fails at plan
  time.** A new committed-config key — `:costumes {:finance {:interface
  :storefront}}` in `shiftlefter.edn` — binds each costume to the interface
  *instance* it belongs to. Two static lints ride validation and
  `--dry-run` (human and `--edn` output alike): wearing a costume on a
  different instance than it is declared for is a plan-time error with a
  did-you-mean, and two personas sharing a `:wears` in one scenario is a
  plan-time error (one logged-in identity cannot be two actors). A
  worn-but-undeclared costume warns and teaches the declaration to add, so
  existing wardrobes and REPL ad-hoc flows keep working; the runtime
  refusals stay as the backstop for paths that bypass planning. The `sl
  init` starter config gains a commented `:costumes` exemplar.

<!-- entry: sl-sl-init-scaffold-cn7 -->
- **The installer now scaffolds a working project (`sl init`).** A fresh
  `release/install.sh` run creates `sl/` with a commented starter
  `shiftlefter.edn` (Shifted mode from birth, explicit conventional glossary
  paths, the off-by-default capture/report/timing knobs shown), a subjects
  glossary seeding two documented personas (alice — the ordinary path, bob —
  the counterparty), a loader-invisible worked intent
  (`glossary/intents/login.edn.example`), and a starter feature that proves
  the whole pipeline: `sl run --dry-run` exits 0 on a fresh scaffold, pinned
  by a test. The agent on-ramp stanza is now WRITTEN into `AGENTS.md`
  (marker-guarded create-or-append, reusing the installer's single stanza
  source) instead of only printed. `sl init` is a low-profile entrypoint (not
  in `--help`; the public surface waits for sl-f1ir) and bails untouched when
  `sl/shiftlefter.edn` already exists. Folds sl-245y: the scaffold writes a
  self-ignoring `.shiftlefter/.gitignore` (`*`) so the runtime state dir never
  shows up as git litter — one write moment, at init.
<!-- entry: sl-mpu5 -->
- **`sl glossary` and `sl explain` now answer usage questions, not just
  resolution.** The listings bind the feature corpus (parse + bind, never
  execute — the same binder a run uses) and mark every entry: subjects
  and user vocabulary nothing references show `[UNUSED]`, used entries
  show `[used ×N]`, and builtin vocabulary is never dead (it carries
  counts, never a verdict). `sl explain <name>` gains a usage section —
  per-hit feature `file:line`, scenario, the step text and its pattern
  (authoring by example), per-instance and per-type rollups, a
  multi-actor flag, and co-occurrence pairs. Positional paths and
  `--tags`/`--skip-tags` (the run's own selection grammar) scope any of
  it, and the wording weakens accordingly: a selection says
  `not referenced within this selection` — never "unused" — with the EDN
  key changing from `:unused?` to `:referenced-in-selection?` so a
  machine consumer cannot mistake an impact partition for a deletion
  license. Deadness is a full-corpus fact at a named tree state (the
  substrate header already says which); no corpus means markers are
  suppressed, never "everything is unused". Two locator surfaces join:
  `sl explain '{:css "#submit"}'` reverse-looks-up which intent
  addresses own a locator value (check before you mint a duplicate), and
  `sl glossary duplicates` is the on-demand collision report, grouped by
  confidence (same-intent collisions are high-confidence real; the same
  `#submit` across page-scoped intents is the norm, which is why the
  report is never always-on). Intent listings also name their
  per-interface-type binding holes (`missing bindings: :sms`), and
  `sl explain <intent>` now reports those holes on the interface TYPE
  axis (previously instance names — a mis-report for renamed instances).
  The engine underneath is the SVO reverse index over bound plan steps:
  (S,V,O) + file:line tuples — prepaid vocabulary for the graph era.

<!-- entry: sl-99u2 -->
- **Custom steps can now call the timing doctrine instead of
  reimplementing it.** The doctrine — oracles retry patiently, mutations
  never retry, negation never waits — used to live only inside the
  built-in steps; a custom `defstep` that needed to wait hand-rolled its
  own sleep loop and silently diverged. Now `shiftlefter.step/poll-until`
  is the public oracle kernel: poll a predicate until truthy (or pass
  `:until` when the predicate observes a value worth reporting), and on
  deadline get a structured, legible timeout through normal step
  reporting — elapsed time, the deadline, **which config rung decided
  it**, and the last observed value. Deadlines and intervals resolve down
  one ladder from the new `:timing` config key (`{:timing {:deadline-ms
  30000 :interval-ms 500}}`, lint-aware, with a `:timing` sibling on any
  `:interfaces` entry for per-interface overrides): explicit override >
  interface instance > interface type > global > per-class defaults. The
  built-in browser verification, `:wait`, and SMS receive steps all ride
  the same substrate now (their old defaults — 3s/100ms, 5s/100ms,
  30s/500ms — are the ladder's bottom rung, and the old dynamic vars
  still rebind as top-rung overrides), so one config entry retunes the
  whole suite's patience coherently — and browser timeouts, which
  previously rethrew the last assertion error with no timing information
  at all, now say they were timeouts. The doctrine itself is taught in
  [extending-vocabulary](docs/extending-vocabulary.md); declared
  operation classes on `defstep` are the 0.6 contracts arc.

<!-- entry: sl-4e91 -->
- **Costumes now bind per persona instance, and personas carry
  docstrings.** An `:instances` entry in the subjects glossary may be a
  persona map — a user with an optional costume and a docstring:
  `{:id :alicia :desc "Spanish-first admin reviewer" :wears :alicia}`
  (bare keywords still work; the shape change is additive, no
  migration). Costume resolution is instance > type: a persona's own
  `:wears` wins, a type-level `:wears` becomes an inheritable default,
  and an explicit `:wears nil` on a persona opts out of it. This is
  what lets `:user/alicia` and `:user/bob` act in one scenario wearing
  different jackets — previously `:wears` bound only at the subject
  TYPE, so with the one-wearer-per-costume guard, type-level wear was
  usable only by effectively-singleton types (the already-worn error
  now teaches the per-instance fix). Persona docstrings and effective
  wear surface everywhere personas are listed: `sl explain
  user/alicia` shows the description and `Wears: :alicia` (inherited
  defaults are marked), `sl glossary subjects` renders per-persona
  sub-lines, and the `--edn` instance rows carry
  `:description`/`:wears`/`:wears-source`.

<!-- entry: sl-wntk -->
- **Custom adapter registries are now a spec'd, boundary-validated
  contract.** The registry entry shape — `:factory`/`:cleanup`/`:provides`
  required (an explicit `[]` is a truthful "provides no protocols"),
  `:impl-key`, `:on-provision`, `:capture`, and the not-bundled trio
  optional — has been informal prose since the adapter registry landed;
  now it's clojure.spec (`::adapter-entry` in `adapters/registry.clj`,
  the single source of truth, with the shipped `default-registry` as the
  spec's own first conformance test). A custom registry handed over by
  `setup.clj` `:start` is external input (house boundary-validation
  rule), so it's validated at the install boundary: a malformed entry —
  a `:factory` that isn't invokable, an unqualified `:provides` keyword,
  a typo'd key like `:implkey` (caught by an unknown-key check alongside
  the spec, since open `s/keys` can't see it) — fails as the per-group
  planning error `:setup/invalid-adapter-registry` carrying the spec's
  own `s/explain` output plus the known-key vocabulary, before any
  factory runs, instead of an incidental throw at first provisioning.
  The check deliberately precedes the sl-e0ml declaration-mismatch
  verify (whose data comparison would itself trip over a malformed
  `:provides`) and never touches dry-run's data-only preview registries.
  The factory contract (`{:ok …} | {:error …}`) is registered as
  `s/fdef`s on `create-capability`/`cleanup-capability` and instrumented
  in the test suite, so every custom registry flowing through tests is
  shape-checked on each call. No behavior change for valid registries.
  The symmetric typo-catch for `:adapters` declarations is recorded as
  sl-k15d (found, not built — outside this bead's boundary scope).

<!-- entry: sl-s2oa -->
- **Two same-type interfaces now share the builtin vocabulary: stepdefs
  bind by interface TYPE, and the `[name]` annotation selects the
  instance.** A config like `{:web {:type :web :adapter :etaoin} :admin
  {:type :web :adapter :playwright}}` previously could not drive the
  second entry with builtin steps — builtins pinned `:interface :web`
  and the binder compared the `[:admin]` annotation against that
  metadata raw, so the step went `:undefined` ("No [:admin] stepdef
  matches, but [:web] does"). The model is now split along its real
  joints: stepdef `:interface` metadata names the TYPE (the vocabulary a
  verb belongs to — welded to the verb, never an adapter, never a config
  name), the annotation names a configured INSTANCE, and binding
  resolves name → config entry → its `:type` narrows candidates → the
  verb executes on the named instance's capability
  (`:cap/<instance>.<subject>`, per-instance `:base-url` honored).
  Unannotated steps of a multi-instance type default to the type-named
  entry; with no such default the plan fails loudly
  (`:bind/ambiguous-instance`, naming the candidate instances) instead
  of guessing. Planning diagnostics surface the resolution chain
  (`No [:admin] (type :web) stepdef matches, but type :sms does.`), the
  `--edn` planning counts gain `:ambiguous-instance-count`, and
  suite-lint's undefined-interface check now validates stepdef TYPES
  against configured types — which is also the migration signal: a
  custom stepdef that pinned an interface NAME in `:interface` metadata
  (the only way to drive a renamed interface before this) now fails that
  lint and should declare its TYPE instead, with the `[name]` annotation
  doing the instance selection in the feature. Intent bindings, named
  locations, and glossaries stay TYPE-keyed throughout.

<!-- entry: sl-afsp -->
- **`sl doctor`: machine pre-flight as a declarative probe registry —
  when a machine misbehaves, run it and paste the output.** Doctor
  validates the MACHINE; `sl orient` validates the project; the lanes
  deliberately don't overlap. The design is a single-source-of-truth
  registry of named probes (`{:probe … :desc … :scar … :fn …}`): the
  runner iterates it, `sl doctor --list` prints it, and nothing is
  checked that isn't declared there — so what doctor does and does NOT
  check is always discoverable. Scope is bitten-things-only: every seed
  probe carries its `:scar`, the documented failure that earned it.
  The six seeds: chromedriver presence + Chrome major-version lockstep
  (the 149→150 drift, previously a manual audit line — and the probe
  caught a REAL 150→151 drift on its very first live run);
  `~/.shiftlefter/config.edn` validity (parse errors are silently
  swallowed into PATH fallback on every other path — triage is
  sl-26yo); extra-dependency adapters present when configured
  (the sl-gcdu Playwright class); daemon health (`daemon.edn` vs live
  pid, jar/lib-sig staleness noted; routed COLD in `bin/sl` so doctor
  observes the daemon from outside rather than answering from inside
  it); orphaned-chromedriver scan (parent-is-PID-1 discriminator —
  scan only, reaping stays sl-34fu); and `sl/lib` jar sanity
  (readable archives + lib-sig drift). Output is a human table, `--edn`
  through the pinned printer seam with `:doctor/version 1`, and doctor
  carries its own tiny exit contract — 0 healthy / 1 issues found — a
  machine verdict deliberately outside the run-verdict table (sl-7c7i).
  The chartered adjacent verification confirmed config validation fires
  on every config-parsing invocation (cold commands exempt via the
  single `needs-project-context?` allowlist; `run` exits 2, the
  orient family deliberately exits 1); the one gap found was dead code,
  filed as sl-v8cu.

<!-- entry: sl-sehc -->
- **Playwright captures now: `screenshot` and `page-source` — and a
  configured kind that can't fire tells you so before a browser opens.**
  The Playwright backend contributes both pull-at-capture kinds through
  the same lazy-load boundary as the rest of the adapter (nothing new on
  the default classpath). `console` is deliberately absent there: capture
  reads are destructive drains of a browser-side buffer, and Playwright
  has no such buffer — its console messages are listener events, so a
  pull-at-capture read finds nothing; the subscription-shape design that
  fixes this properly is sl-lam0. And the warn granularity finally
  matches the composition: alongside the run-level unknown-kind (typo)
  warning, a new plan-time, per-group check
  (`:capture/adapter-unsupported`) fires when a configured kind is
  supported by none of the adapters a group actually uses — computed
  from the declared adapter data (sl-e0ml), so it appears in `--dry-run`
  previews and rides `:diagnostics :capture-lints` under `--edn`. That
  kills two silent edges at once: a pure-Playwright project with capture
  configured no longer gets nothing-and-no-warning, and a mixed
  etaoin+playwright multi-group run warns on exactly the group whose
  evidence would be missing (the old registry-level check could never
  see either, because the kinds ARE contributed — by the other adapter).

<!-- entry: sl-0gfc -->
- **Ask the tool what the run will believe: `sl glossary` and
  `sl explain NAME`.** The files are the declared state; these commands
  expose the RESOLVED state — the effective vocabulary after config
  resolution, glossary merging, and interface wiring, before anything
  runs. `sl glossary` lists subjects, verbs (per interface type, frames
  as schema), and objects/intents, every entry carrying a provenance
  marker (`builtin` / `user-file` / `config-override` /
  `interface-contributed`); narrowing arguments (`sl glossary verbs`)
  select one section. `sl explain NAME` resolves one name across every
  kind — subject type, instance, verb, intent, key name — with its
  definition site, provenance, frames, and per-interface bindings
  INCLUDING missing ones; a miss gets did-you-mean suggestions
  (edit-distance plus surface-token lookup: `sl explain clicks` suggests
  `:click`) and exit 1. Both commands resolve through the run's own
  config path (`-c/--config` behaves exactly as `sl run` — proven by
  test), take `--edn` as the stable machine contract (human format
  explicitly unstable), and stamp their output with the substrate it was
  computed against: config path + source, git sha with dirty marker, and
  the EFFECTIVE `:svo` strictness levels — including the conditional
  `:unknown-object` default no file can show. Shifted-only, with an
  honest Vanilla message. Alongside: the long-documented
  `:override-defaults` glossary flag was verified DEAD through the
  public loaders (docs corrected — and later in this release the flag
  was removed outright: see Breaking Changes, sl-h7c3), and the real
  merge semantics are now documented where they live: project verbs
  extend the builtin set, a same-named verb replaces the builtin entry
  wholesale.

<!-- entry: sl-e0ml -->
- **Custom adapter registries are now visible to dry-run — declare the data,
  bind the factories.** A `setup.clj` group's custom adapter registry used to
  exist only as a return value of `:start`, so `sl run --dry-run` (which
  never runs `:start`, deliberately) bound against the default registry — a
  custom-registry project could bind differently in preview than live, and
  agents live on dry-run. Groups now declare the registry's *data half* as a
  new optional `:adapters` key: a vector of pure-data declarations
  (`{:name :my-sms :provides [...] :capture {...}}` — no functions), covering
  only what differs from the default registry. The preview binds against the
  declarations, `:start` still builds the real registry (factories closing
  over runtime state stay legal — the `04-sms-2fa` shared-mock pattern), and
  at `:start` the framework verifies the live registry matches the
  declaration: a mismatch is a loud planning error
  (`:setup/registry-mismatch`) — a declared contract, runtime-checked. A
  novel adapter name must declare `:provides` (an explicit `[]` is legal and
  truthful); malformed declarations fail plan-shape linting, visible to
  dry-run. **Migration:** a `:start`-returned registry with no declaration
  keeps working this release, with a preview-blind warning
  (`:setup/undeclared-adapter-registry` — one stderr line, or a supplementary
  `:setup-lints` form under `--edn`); add the `:adapters` declaration to
  silence it. The undeclared shape becomes an error in a future release.

<!-- entry: sl-08f7 -->
- **Every run has a seed — recorded, and handed to your code.** One seed
  per invocation (positive 64-bit integer): `--seed N` wins over
  `:runner {:seed N}` in config, and with neither set one is generated.
  It is recorded everywhere the run is: `:run/seed` in every group's
  `--edn` summary (core-record family — always present; a record without
  one is an old record), the run context reporters see, the HTML report
  header, and one console line (`run seed: N`, stderr — deliberately, so
  every run's reproduction handle is visible). The framework draws no
  randomness from it, on purpose: it is the datum your code seeds from —
  hook payloads carry `:seed`, step `ctx` carries `:seed`, and a
  `setup.clj` group's `:start` receives it on its config argument — so
  fixture generators and randomized libraries draw from one reproducible
  source instead of each inventing its own. Deriving independent
  per-scenario streams is a documented one-liner
  (`(bit-xor seed (hash scenario-id))`, docs/lifecycle.md § The run seed);
  the framework provides the datum, consumers choose. Groundwork for
  rerun-from-report.

<!-- entry: sl-n9c6 -->
- **Multi-group stable path becomes the invocation report.** With a
  multi-group `setup.clj`, the fixed `--html` path no longer holds
  whichever group's report was written last: it now carries an
  invocation-level TOC — run-root `report.html` above the group dirs,
  invocation verdict up top (7c7i suite precedence), one row per group in
  declaration order with status, exit code, counts, and a relative link to
  the group's own page. Links navigate inside the run directory and
  degrade to labeled text in the fixed-path copy; verdicts stay visible
  either way. A group that fails planning mid-run now keeps its PLANNING
  FAILED page durably at its own `<group-slug>/report.html` — previously a
  later green group's copy destroyed the only copy in existence.
  Single-group and implicit runs are byte-identical to before.

<!-- entry: sl-femd -->
- **Unknown-object checking now defaults on — when there's something to check
  against.** With an `:intents` glossary configured (declared under
  `:glossaries` or conventionally discovered at `glossary/intents/`),
  `:svo {:unknown-object …}` now defaults `:warn`: an unresolvable intent
  reference is reported at planning time with the name and a did-you-mean,
  instead of dying minutes into a browser run as an element error. Without an
  intents glossary the default stays `:off` — nothing declared means nothing
  to validate against. The warning never blesses success: an unresolvable name
  still fails at runtime; it now also fails before the run. Raw locators and
  quoted literals stay exempt (the locator-policy escape hatch, deliberate).
  Naming harmonized while here: the key's blocking level is now spelled
  `:error` like its `:unknown-subject`/`:unknown-verb` siblings, and `:strict`
  keeps working as a deprecated alias. **Migration:** a project with `:svo`
  configured and an intents glossary that relied on the silent `:off` will see
  new plan-time warnings (warnings only — nothing blocks, exit codes are
  unchanged); set `:svo {:unknown-object :off}` explicitly to restore silence.

<!-- entry: sl-d7ks -->
- **The bus counts its drops out loud.** The observe-plane bus already
  counted every event it refused at admission (full buffer — drops over
  blocking, by design), but the count only reached a log line. Each
  run-scope's summary now carries its own drop delta as `:dropped-events` —
  in the `--edn` record, the programmatic result map, and a console stderr
  line when nonzero. Absent when zero. Results are never affected by drops;
  the key means observations may be gapped.

<!-- entry: sl-oxiz -->
- **The `--edn` summary now carries attachment refs — the machine surface
  gets its evidence pointers.** Every other report surface already showed
  attachments; the one surface agents consume didn't. Now an executed
  summary (exit 0/1/4) with any captured or hook-claimed evidence carries a
  top-level `:attachments` index — one entry per evidence-bearing scenario,
  `{:scenario/name … :scenario/id … :attachments [ref …] :steps [{:step/id
  … :step/text … :attachments [ref …]}]}` — the authoritative complete
  evidence walk, covering green scenarios too (`every-step` captures,
  After-hook claims on passing runs). Failure entries additionally carry
  their own step's/scenario's refs inline for join-free triage; a failed
  step's refs appear in both places, verbatim, on purpose. Refs are the
  same `:attachment/*` maps the envelope carries — kind + group-root-
  relative path, media-type, bytes — so a consumer can resolve every
  artifact from the summary alone. Additive and seq-guarded: runs with no
  evidence produce byte-identical output; consumers already skipping
  unknown keys (the form-stream contract) need no changes.

<!-- entry: sl-e01m -->
- **Build your own report: docs/REPORTS.md documents the machine record.**
  The `--edn` summary stream plus the run-directory bytes are the extension
  contract — no plugin API, on purpose. The new page inventories the built-in
  outputs, documents the attachment-ref anatomy and the evidence walk (the
  authoritative `:attachments` index vs inline failure refs), and ships a
  complete runnable babashka recipe rendering a markdown digest with resolved
  evidence links. The in-tree JUnit reporter is the proof of the pattern.
  Also: agent-doc "Consuming the run record" subsection, and the hooks.md
  claim that `--edn` lacked attachment refs (stale since sl-oxiz) corrected.

<!-- entry: sl-2de7 -->
- **`relaunch-costume!` / `sl costume relaunch` — the human re-login flow
  for an existing costume.** Once a costume existed there was no
  supported way to open its browser with no WebDriver session attached —
  exactly what re-authenticating an expired credential needs
  (`init-costume!` refuses existing costumes by design;
  `connect-costume!` relaunches and attaches in one step; the workaround
  was dropping to `chrome/launch!` internals). The new launch-only
  relaunch opens the existing profile's browser for a human to log into;
  the next connect (or `sl run` via `:wears`) attaches as usual. An
  already-running browser is an idempotent success (`:already-running`,
  recorded pid trued up from the port's actual owner) — relaunch never
  kills a live browser (that compound remains destroy + init), spawns no
  chromedriver, and never touches the costume driver registry. This is
  the missing primitive for the costume expiry/refresh story; the
  policy half stays future work.

<!-- entry: sl-9od5 -->
- **Worked example: your adapter contributes a capture kind.** New
  `examples/07-custom-capture-kind/` demonstrates the CONTRIBUTE side of
  the capture contract — the half that makes the kind set open rather
  than a feature toggle. A mock-SMS adapter registry in `setup.clj`
  contributes a custom `:message-log` kind (the ~10-line capture-fn
  contract: `{:handle}` in; `{:data :media-type :ext}` out, nil = nothing
  to capture, throw = capture failed), the config's `:every-step` policy
  captures it after each step of a green scenario, refs land in the
  envelope, and the report renders them — the full arc, browser-free,
  nothing to install (`sl run sl/features/`). First consumer of the
  registry-entry contract's boundary validation: the example's README
  walks the two guardrails (`:setup/registry-mismatch` for an undeclared
  kind, `:setup/invalid-adapter-registry` for a malformed entry).
  `docs/hooks.md` gains a "Contributing a capture kind" section and the
  After-hook routing rule sharpens to one-off evidence vs
  capability-owned evidence. The example is validated in the bare unit
  suite — a planning validator plus a LIVE full-arc run (no browser
  needed), so this teaching surface can't rot silently. Pairs with
  `docs/REPORTS.md` (sl-e01m): produce evidence here, consume the record
  there.

## Breaking Changes

<!-- entry: sl-h7c3 -->
- **The `:override-defaults` glossary flag is gone — glossaries always
  extend the defaults.** The flag was documented for wholesale
  replacement but had been parsed-then-dropped by both public loaders
  through every real path for its whole life (verified during the 0.5.5
  audit cycle): no project ever got override behavior from it. Rather
  than wire up a capability nobody has, the flag is removed outright —
  the merge functions always extend, and a glossary file still carrying
  the key now draws a load-time warning naming the truth (not supported;
  glossaries always extend defaults — restate an entry to replace it
  wholesale), in lenient and Shifted mode alike. "Breaking" in letter
  only: behavior is identical for every file that ever loaded; what
  breaks is the false promise. A real wholesale-override design remains
  tracked separately.

<!-- entry: sl-luhn -->
- **A busy daemon now rejects a second invocation instead of queueing it
  silently.** Concurrent `sl` calls against one project were always serialized
  by the warm daemon, but the second caller just blocked with no output until
  the first run finished — for an agent, indistinguishable from a hang. It now
  fails fast: exit 2 with the structured error `:daemon/busy`, one stderr line
  (`another run is in progress for this project; retry when it completes`),
  and under `--edn` the standard exit-2 planning summary carrying the error
  type. The first run is undisturbed; nothing queues. Applies to every warm
  command; `sl daemon status`/`stop` stay wrapper-handled, so a busy daemon
  remains inspectable and stoppable. Also in this bead's floor: the fixed-path
  `--junit-xml` write is now atomic (temp sibling + rename, like the HTML
  report since 0.5.4) — concurrent cold runs get last-writer-wins, never a
  torn file — and the docs now state the concurrency contract plainly
  (docs/CI.md § Concurrent invocations, docs/daemon.md § One run at a time /
  § Aborting a run — including the live-verified fact that Ctrl-C does not
  stop a warm run). First-class abort is sl-617t; kill-leaked drivers are
  sl-34fu. **Migration:** anything that relied on the silent queueing must
  retry on exit 2 / `:daemon/busy` (or serialize its own calls); a plain
  rerun when the first run completes behaves exactly as before.

<!-- entry: sl-7c7i -->
- **The verdict contract: exit codes strengthened.** The 0/1/2/3 contract was
  reopened strengthen-only for this release, and locks hard from here:
  - **New exit 4 — run degraded.** A scenario `:error` (infrastructure
    failure: lifecycle hook throw, capability provisioning, capture, harness)
    now exits 4 with run status `:degraded`, no longer 1. Exit 1 now means
    exactly "at least one scenario failed — valid tests, app wrong."
  - **Provisioning failures join the `:error` family.** A capability
    provisioning failure makes the scenario `:error` (was `:failed`); its
    JUnit element moves from `<failure>` to `<error>`.
  - **Empty selection exits 2.** A run selecting zero scenarios (0-of-N tag
    filter, feature files with no scenarios, CLI paths narrowing every
    `setup.clj` group away — checked before any `:start` runs) is a planning
    error, never a silent green; exit 0 is now existential (≥1 scenario
    selected). Applies to dry runs too. No allow-empty knob: the record's
    `:data` carries selected/total/searched/filter so a CI wrapper can decide
    upstream (dry-run-first pattern, docs/CI.md).
  - **Arg-parse and usage errors exit 2** (were 1): a typo'd flag or missing
    subcommand argument is an un-runnable invocation, like an unknown command.
  - **Counts ride every `--edn` summary**, including exit-2/3 records (zeros).
  - **Migration:** CI that gates on "nonzero = fail" is unaffected. Scripts
    testing `== 1` must also handle 4; scripts treating an empty selection as
    green must adopt the dry-run-first wrapper. Canonical table:
    `shiftlefter.runner.verdict` + README § Return Codes, guarded by
    `exit-contract-guard-test`.

<!-- entry: sl-7q7w -->
- **`destroy-costume!` now refuses while the browser is live — and never
  deletes a profile it can't confirm is dead.** Destroy trusted the pid
  recorded in `browser-meta.edn`; when that pid was stale it reported
  `:destroyed`, deleted the credential-bearing profile, and left the real
  browser running, still authenticated. Liveness is now verified against the
  debug port (the process actually serving it), never the recorded pid:
  - **Live browser → structured refusal** `:costume/browser-live`, naming the
    pid actually serving the port. Override with `--force` (CLI) /
    `{:force true}` (REPL/programmatic), which kills the port's real owner and
    re-verifies death before deleting; if the browser survives the kill, the
    profile is kept (`:costume/destroy-failed`). Unreadable metadata also
    refuses (`:costume/meta-unreadable`) — no port, no confirmation.
  - **Dead browser → no kill at all.** The old path killed the recorded pid
    even when nothing served the port — a pid the OS may have reused for an
    unrelated process.
  - `connect-costume!` now refreshes the recorded pid on the
    attach-to-already-alive path (relaunch always did), so `costume list`
    stops reporting a dead pid for a live browser.
  - **Migration:** scripts and agents destroying live costumes must close the
    browser first or pass `--force`; a bare `sl costume destroy` on a live
    costume now exits 1 with the rerun hint.

## Fixes

<!-- entry: sl-zjf5 -->
- **A fresh install no longer offers ~96MB of binaries to your first
  `git add`.** `release/install.sh` now writes a binaries-only
  `sl/.gitignore` (the jar, the `.jsa` CDS archive, `lib/`) when none
  exists, so everything you author in `sl/` — config, features, glossary,
  steps — stays committable while the installed tooling stays out of your
  history; a `.gitignore` you wrote yourself is never touched. The same
  release-tail pass trued three doc claims: the exit-code docs now state
  that an infrastructure failure surfacing inside a step (a connection
  refused mid-run) reports as exit 1 today and may classify into the
  degraded exit 4 in a future release, and the config reference marks the
  default `:web` interface's deep-merge under user `:interfaces` as
  provisional.

<!-- entry: sl-t86d -->
- **A crashed run's HTML report says CRASHED, the API docs stop rotting
  silently, and two docstrings tell the truth.** Audit-tail tidies. The
  HTML report's header badge now speaks the whole verdict vocabulary
  (one table with the TOC): exit 3 reads CRASHED instead of
  misattributing FAILED, and the previously-unstyled error badge family
  (PLANNING FAILED / DEGRADED / CRASHED) is actually visible. The
  committed codox API docs (`docs/api`) were regenerated — killing a
  retired costume-durability overclaim and the pre-0.5.5 exit table that
  had shipped stale — and a new drift-guard test holds them fresh from
  now on: the stamped version must match build.clj's (the release-cut
  regen step, made mechanical) and sampled load-bearing docstrings must
  match their generated pages, with failures naming the remedy
  (`bin/docs`). Docstring truth fixes: `shiftlefter.costume` no longer
  claims a costume "survives JVM restarts" (Chrome is a JVM child;
  durability is the profile plus relaunch), and
  `registry-problems` documents that its not-a-map arm serves direct
  callers only — at the runner boundary the start-result spec catches a
  non-map registry first.

<!-- entry: sl-kkoh -->
- **A run now refuses up front when a scenario it selected cannot
  provision — and `sl orient` reports declared runtime facts instead of
  shrugging.** Two precision refinements on the 0.5.5 declaration
  contract. First, the registry check went plan-aware: when a group's
  `:start` returns a registry missing an adapter that a bound, selected
  scenario actually references, the run is a planning error (exit 2,
  `:setup/bound-adapter-missing`) instead of a mid-run
  `:adapter/unknown` death — and, exactness cutting both ways, a
  configured-but-untouched interface whose adapter is absent no longer
  draws the removal warning (that config-scoped warning remains only as
  the fallback for surfaces without compiled plans). The check follows
  the selection: a tag-filtered-out scenario cannot trip it, and
  `--dry-run` (which never runs `:start`) is unaffected. `:stop` still
  runs on this new error — `:start` ran, so the world it built is torn
  down. Second, `sl orient`/`--edn` adapter metadata now reads the
  declaration's optional runtime fields: a declared `:impl-key`
  (including the deliberate `nil`) and `:on-provision?` replace the
  `:runtime-unknown` marker for exactly the fields the declaration
  speaks to; undeclared fields stay marked, never guessed.

<!-- entry: sl-s35y -->
- **`sl daemon status` shows costume custody, and the docs say who holds
  what.** A warm run's worn costume staying alive inside the daemon
  between invocations is costume persistence working (same design as the
  dev REPL JVM) — but the custody was invisible. `status` on a live
  daemon now lists the costumes and driver liveness the daemon holds
  (a pure read through a dedicated status query — never the dispatch
  path, so it mutates nothing; no daemon still means no JVM). The
  daemon JVM joins the lifetime map (docs/architecture/repl-lifetimes.md)
  with its reapers named, COSTUMES.md/daemon.md state the custody rule
  in one sentence each, and docs/CI.md gains the ratified guidance:
  prefer the cold path in CI (`SL_NO_DAEMON=1`) — the daemon is a
  development-loop tool.

<!-- entry: sl-xjx0 -->
- **The audit C1 batch — ten truth fixes across the surface** (v0.5.5
  pre-tag audit, sl-p1op). Multi-group runs write ONE aggregated JUnit XML
  instead of each group replacing the file (a red early group no longer
  vanishes behind a green last group). The warm client releases its nREPL
  session after every dispatch (previously one leaked session + thread
  per warm invocation until the idle reaper). `repl/run` honors the
  global `:timing` budget and threads a run seed exactly like `sl run`
  (and returns the `:seed`). Config lint warns on `:timing`/`:costumes`
  nested under `:runner` (silently dead) and on a costume declared for a
  non-etaoin-adapter interface (attach is etaoin-only this release).
  `sl doctor`'s ChromeDriver lockstep probes every binary the runtime
  could use, including per-interface `:adapter-opts` pins. Costume lint
  messages tell the truth: a typo'd `:costumes` key gets a did-you-mean
  instead of a prescription to declare the typo, and the cross-interface
  wear messages describe the actual situation. Adapter declarations gain
  pure-data runtime-field faces (`:impl-key` — nil declares deliberate
  absence — and `:on-provision?`), verified against the live registry;
  a builtin-name override that silently drops the default entry's
  runtime keys warns naming them, and a removed default adapter a
  configured interface still references warns before provisioning fails
  live (later scoped by sl-kkoh, above: at the run seam the exact
  bound-adapter check owns removal; the warn remains for plan-less
  surfaces). Both custom-registry examples now update the default `:sms-mock`
  entry instead of rebuilding it, restoring the per-scenario SMS time
  fence they had silently lost.
<!-- entry: sl-d3cz -->
- **`sl doctor` no longer fails your machine over a key it merely doesn't
  know, and `:timing` typos stop dying silently.** Two config-truth fixes
  from the pre-0.5.5 audit's docs+tests batch. Doctor: an unknown key in
  `~/.shiftlefter/config.edn` is now a `[WARN]` (the config still works —
  every consumer ignores the key), while invalid VALUES (bad type,
  missing or non-executable file, parse errors) still `[FAIL]`; warns
  never flip exit 0. Timing: the `:timing` map's inner keys are now a
  closed set at both rungs (global and per-interface) — an unknown key
  like `{:interval 250}` was previously accepted and silently dead; it is
  now a config error with a did-you-mean. The same batch closed audit
  coverage gaps (an automated mid-stream daemon-loss exit-3 guard, run
  end-to-end proofs for `:costume/shared-wears` exit 2 and the
  capture-failure exit 4, a scaffold zero-config-lints assertion, and the
  exit-code guard extended to every surface stating the table) and swept
  stale claims from README, the architecture maps, and the lifecycle /
  hooks / daemon / resolution docs.

<!-- entry: sl-hyey -->
- **The resolved state stops lying about custom adapter registries.**
  `sl orient`/`sl glossary`/`sl explain` built their picture from a
  hardcoded default registry, so on a project whose setup.clj installs a
  custom adapter the `--edn` `:adapter-metadata` reported runtime fields
  the project's own `:start` replaces, and the usage index could bind the
  corpus against the wrong registry — spurious capability failures then
  silently emptied every usage marker. The projection now reads
  setup.clj's `:adapters` declarations (the same declared-preview model
  `--dry-run` binds against) and stamps metadata with provenance: a
  builtin entry keeps its full fields; a declared entry carries the
  declaration's data half with `:impl-key`/`:has-on-provision?` absent
  and named in `:runtime-unknown` — never guessed (since refined by
  sl-kkoh, above: fields the declaration speaks to now carry their
  declared values; only undeclared fields stay marked). The corpus bind
  threads the declared registry, and capability gating on the listing
  surfaces is warn-not-kill: a listing is not a run, so a genuine gap
  rides the output as a visible caveat (and the `--edn` corpus block)
  instead of suppressing the markers; `sl orient` still reports
  `:status :error` exactly where a run would fail planning. setup.clj
  now also rides the projection fingerprint.

<!-- entry: sl-st01 -->
- **A malformed `:costumes` declaration is now a config error from `sl
  run`, not a silent off-switch.** The costume validators (`:config/
  invalid-costume`, `:config/unknown-costume-interface` with did-you-mean)
  were reachable only from `sl orient`/`explain`; the run path never called
  them, so a guessable shorthand like `{:finance :web}` produced no error,
  no warning, and quietly disabled every costume lint. They now run at the
  config stage of every run — stderr `Config error:`, `--edn`
  `:planning :errors`, exit 2 — alongside the existing adapter-availability
  check. Pre-tag batch from the v0.5.5 release audit (sl-p1op); same batch:
  the live-browser e2e arm re-pinned to the timing-substrate capture-miss
  contract, the `sl init` worked intent teaches `fills Login.username`
  (the old `{username}` exemplar parsed as a raw locator and collided with
  the data-plane `{name}` syntax), the layout doctrine matches what `sl
  init` writes, and ARCHITECTURE's registry-entry example passes the
  shipped validator.

<!-- entry: sl-74w8 -->
- **Every config validator now runs on `sl run`, not just the projection.**
  The remaining `normalize` validators — invalid or unknown-type interface
  definitions, malformed `:timing` maps (with did-you-mean), and
  macros-enabled-without-`:registry-paths` — were reachable only from
  `sl orient`/`explain`: a config the projection reported as `:error`
  still loaded under `sl run` and failed later, or not at all, with a
  less legible diagnostic. The run path's config stage now runs the
  whole validation aggregator (subsuming the direct costume-validator
  call it gained in the sl-st01 fix), so those shapes fail planning the
  same way every other config error does — stderr `Config error:`,
  `--edn` `:planning :errors`, exit 2 — and any validator added in the
  future is reachable from both channels by construction. Second wave of
  the v0.5.5 release-audit findings (sl-p1op).

<!-- entry: sl-52ly -->
- **Playwright key presses no longer round-trip through etaoin's key
  representation.** The press path used to resolve W3C key names to
  etaoin's private-use unicode constants and have the Playwright backend
  decode them back into names — a double translation in which the other
  vendor's dialect was the accidental interchange format. Each backend
  now translates the W3C name directly (Playwright is identity on every
  name but `Space`), and a parity test pins every vendor table to the
  closed key-name set, so a future key name missing from a backend fails
  the build instead of surfacing at runtime. Invisible when correct —
  the observable behavior of every press step is unchanged.

<!-- entry: sl-9nzc -->
- **Stepdef namespaces can be reloaded — the registry no longer collides
  with itself.** `require :reload` of any stepdefs namespace (and
  re-evaluating a `defstep` form at the REPL) threw
  `:stepdef/duplicate` against its own previous load; the only escape
  was `clear!`, which wipes the whole registry AND disconnects every
  costume — a reconnect tax on every stepdef edit. Registration now has
  redefinition semantics keyed on the SOURCE FILE: a stepdef from the
  same file replaces its previous registration (line-independent, so an
  edited file whose definitions shifted reloads cleanly), while a
  duplicate from a different file still throws — the cross-namespace
  vocabulary-collision protection is unchanged. The stated trade: a
  same-pattern duplicate within one file is now last-wins, exactly like
  defining the same `defn` name twice in one file.

<!-- entry: sl-vmc5 -->
- **The REPL can now provision a bare (non-costume) browser — the
  bare-caller path lazy provisioning was built for actually works.**
  Previously the only way to a live browser in the REPL was
  `connect-costume!`: both `repl/as` and `repl/run` failed
  `:browser/no-session` for costume-less subjects, even though the
  engine's lazy provisioning exists precisely for plan-less bare callers
  (the config docs' own words). Now `run` threads the loaded config's
  `:interfaces` to the engine (provision on demand, ephemeral cleanup at
  each scenario's end — runner semantics exactly), and `as` provisions
  the step's interface lazily into the named context, where
  `reset-ctxs!`/`clear!` close it. That last part also makes the cleanup
  vocabulary's `:closed` branch reachable from public REPL calls for the
  first time — and carrying that exposed a real defect, fixed here: the
  REPL close path could not close the driver shape provisioning actually
  produces (it read a `:webdriver-url` key real drivers don't carry, and
  its rebuilt map dropped the `:process`), so it now uses the full
  driver reap (session deleted, chromedriver process killed, Chrome
  closed). The `:browser/no-session` error also stops dead-ending: it
  names both remedies (`connect-costume!` for an authenticated costume;
  a config with `:interfaces` for a bare browser).

<!-- entry: sl-34fu -->
- **Costume chromedriver processes are now reaped — a long REPL session
  no longer accumulates one live WebDriver endpoint per
  connect/reconnect.** Every costume driver spawn leaked its
  chromedriver: scenario cleanup deliberately skips persistent
  capabilities, and `destroy-costume!` killed only Chrome — so drivers
  piled up unbounded in exactly the long-lived REPL sessions costumes
  are for (measured: +1 per connect, per auto-reconnect, and — the
  widest route — per worn-scenario provision), each one a live WebDriver
  endpoint still pointed at the costume's authenticated Chrome. The
  costume now owns its driver handle: each successful
  connect/reconnect/provision **replaces** the prior driver (session
  deleted, process killed; the debuggerAddress-attached Chrome is never
  touched — verified live), and destroy reaps the last one, so nothing
  drivable outlives the costume. Transparent auto-reconnect is
  unchanged and re-verified post-fix (driver killed mid-session → next
  command rebuilds and answers, process count still net one). One
  consequence made explicit in COSTUMES.md: one live driver per costume
  is the contract — driving one costume through two handles
  concurrently causes reconnect thrash (each reaps the other's driver),
  not breakage.

<!-- entry: sl-uv3r -->
- **The default `:sms-mock` (and `:sms-twilio`) registry entries now
  declare `:impl-key :sms` — builtin SMS steps get the protocol impl,
  not the factory's wrapper map.** Both SMS factories return
  `{:ok {:sms <impl> :from-number ...}}`, but their registry entries
  omitted `:impl-key`, so a project using the DEFAULT `:sms-mock` (no
  `setup.clj` override) stored the wrapper map as the capability and the
  first builtin SMS step threw `No implementation of method: :send! ...
  PersistentArrayMap`. Example 04 never saw it because its registry
  override returns the bare impl — the masking case. With `:impl-key`
  declared, provisioning extracts the impl (the bundle rides
  `:cleanup-handle`, unchanged for cleanup fns), and the entries' 
  `:provides` promises are now actually verified at provision time —
  `check-extracted-impl` only runs for entries with an `:impl-key`, so
  the SMS protocol declarations had been unenforced. `:sms-twilio`
  carried the identical defect and gets the identical fix; bare-impl
  override registries (example 04's shape) are unaffected — `:impl-key`
  is per-entry and their entries don't declare one.

<!-- entry: sl-sfb1 -->
- **Stepdef↔glossary validation now fires for renamed interfaces.** The
  tier-2 cross-check (verb exists, frame exists, args match) looked up
  glossary verbs by the stepdef's `:interface` NAME against the
  TYPE-keyed glossary map, so any project whose interface name differs
  from its type (`:storefront {:type :web}`) silently skipped the entire
  check for those stepdefs — no unknown-verb, unknown-frame, or
  args-mismatch errors, ever. Under the sl-s2oa model (Features, above)
  the gap cannot recur by construction: stepdef `:interface` metadata
  names the TYPE directly — instance names live in the step's `[name]`
  annotation, never in stepdef metadata — so the glossary lookup is
  direct and covers renamed projects with no resolution step. Issues
  carry `:interface-type` alongside `:interface` for shape stability;
  the two are equal under that model. Found and filed during the
  sl-0gfc collision verification. **Note:** a project that renames
  its interfaces may see NEW validation errors on upgrade — that is the
  fix working; the errors were always true and previously invisible.

<!-- entry: sl-ur58 -->
- **A comment between a step and its table's first row now parses.** Upstream
  Gherkin treats standalone comment lines as legal anywhere, and comments
  between table rows already worked — but this one position ended the step
  at the comment and orphaned the table into `:unexpected-token` errors.
  Comment and blank lines there now attach the table to the step, matching
  upstream. Canonical formatting emits the comment above the table's first
  row (following-node attachment, as everywhere else). This unlocks the
  natural provenance spot: a `# why:` annotating the table it sits on. The
  fuzz generator now sprinkles this position too.

---

# Changelog: 0.5.4

**Release Date:** 2026-08-05

The theme of this release is **keep every promise the docs already made**.
The features our shipped docs called "planned" now exist: screenshot- and
console-on-failure as a config line, After-hook attachments that ride the
report surfaces, third-party jars dropped into `sl/lib/`, and a Playwright
backend you can wire without a Clojure toolchain — now honoring the same
step contract as WebDriver, with the real differences stated in a table
instead of implied away. The formatter keeps the oldest promise of all:
`sl fmt` now preserves every comment. The same promise-keeping applies to
run artifacts — a planning failure writes the HTML report it earned instead
of leaving a previous run's green one lying, a failed teardown warns the
*next* run that the environment may be dirty, and a setup plan with a dead
group exits 2 instead of green-lighting a group that tested nothing. Two
new pages pin the contracts down: the execution lifecycle on one page, and
the project-contents contract with a verification appendix citing code for
every table row. One breaking change worth reading before you upgrade:
everything ShiftLefter now lives under `sl/` — migration is one `git mv`.

## Stats

```
2120 tests, 7454 assertions, 0 failures (./bin/kaocha unit — the fast suite)
17 tests, 77 assertions, 0 failures (./bin/kaocha daemon — warm-path shell E2E through the built jar)
11 tests, 41 assertions, 0 failures (SHIFTLEFTER_LIVE_WEBDRIVER=1 ./bin/kaocha e2e — live-browser example validators)
Cucumber compliance: 46/46 good, 11/11 bad (100%)
Verified against Chrome 150 / ChromeDriver 150
```

## Features

<!-- entry: sl-3q9r -->
- **Screenshot-on-failure is now a config line.** The most-written After
  hook in the industry graduates to declarative configuration:
  `:runner {:capture {:screenshot :on-failure :console :on-failure}}`
  (CLI mirror `--capture screenshot=on-failure,…`; policies `never` —
  the default, capture is always opt-in — `on-failure`, `every-step`).
  `on-failure` captures at the failing step's *instant*, before After
  hooks, across **all** live browsers — Bob's screen may be what explains
  Alice's failure. `every-step` is the film-strip debug run, one capture
  per step following the acting subject. Console capture is a
  step-grained drain: under `every-step` each artifact holds exactly that
  step's log entries (plus a tail sweep for anything after the last
  step); under `on-failure` one whole-scenario log, drained only when
  red. Kinds are adapter-contributed — the browser provides `screenshot`,
  `console` (Chrome/Edge), `page-source`; a typo'd kind gets a warning,
  never a silent no-op. Capture cost is recorded per-artifact and never
  pollutes step durations. And the evidence contract is deliberately
  harsh: if capture infrastructure fails on an otherwise-green scenario,
  the scenario goes `:error`, capture-attributed — a green run whose
  promised evidence silently vanished would be green with missing
  evidence. Hand-rolled screenshot Afters: delete the hook, set the
  config line.

<!-- entry: sl-l9nj -->
- **Attachments: hooks can now hand evidence to the report.** An After
  hook's return value goes live: return
  `{:attachments [{:attachment/kind :screenshot :attachment/path "…"} …]}`
  and the refs ride the scenario envelope into every report surface —
  inline images and excerpt blocks in the HTML report, Jenkins
  `[[ATTACHMENT|…]]` lines in JUnit system-out, plain `attachment:` lines
  under console failures. Hook payloads gain `:artifacts-dir`, a
  pre-created per-scenario directory inside the run's results dir, so
  hooks have a sanctioned place to write. The contract is strict on
  purpose: nil means no claim, anything malformed (a typo'd key, a bad
  ref) makes the scenario `:error` — and a claimed file that's missing
  renders as a visible failed capture rather than vanishing. Attachments
  are references, never inline bytes; runs that claim nothing produce
  byte-identical output everywhere. The HTML report also *joins the run
  directory*: the primary `report.html` now lives in
  `results/<stamp>/` beside `attachments/`, making each run dir a
  self-contained, zippable artifact, while the configured `--html` path
  keeps working as an end-of-run copy — written atomically, so the HTML
  copy specifically can no longer be read torn under concurrent runs
  (JUnit XML writes are unchanged). The declarative capture policy built on
  this contract shipped in the same release (see the entry above).

<!-- entry: sl-yvaz -->
- **Teardown failures now tell the truth — twice.** When a setup group's
  `:stop` throws, the run no longer buries it in a log line: the failure
  lands on the group's result, prints an stderr notice, and (under
  `--edn`) emits a small supplementary diagnostics form after the group's
  summary — while the exit code stays what the tests earned (a leaked
  resource never flips a green run red). And because the person who
  suffers is whoever runs the suite NEXT, the failure is also written to
  `.shiftlefter/dirty-teardown.edn`: the next run announces "previous run
  teardown for group X failed — environment may be dirty" and clears the
  marker (a `--dry-run` announces but leaves it). EDN consumers: stdout
  is a form *stream* — read all forms, skip shapes you don't recognize
  (documented in docs/CI.md). Also: the `:start`-threw planning error now
  teaches partial-start ownership (anything your `:start` began is yours
  to clean — wrap your own try/catch), and the resolved config map that
  `:start` receives is now spec'd (`::config`, read-only by contract).

<!-- entry: sl-6hsd -->
- **Planning failures now produce the HTML report they earned.** When a run
  exits 2 at planning (undefined or ambiguous steps, arity mismatches, a
  hooks error), `--html` no longer stays silent — worse, it no longer
  leaves a *previous* run's report sitting there lying. The report is
  written with a PLANNING FAILED header, zero scenarios, and a full
  diagnostics section matching the console: undefined steps with their
  location and their grammar hint (the s04n teaching line, rendered under
  the step), ambiguous steps with their candidate stepdefs, invalid arity
  with expected/got, and generic planning errors. The EDN data island
  carries the same machine-readable diagnostics (`:summary :status
  :planning-failed`, `:scenarios []`), so island consumers can distinguish
  "nothing ran" from "everything passed" without heuristics. Scope note:
  parse/config-stage failures (before binding) still report on
  console/stderr only.

<!-- entry: sl-lkla -->
- **The setup.clj plan is now linted before anything runs.** Three
  plan-shape checks fire at plan time — and dry-run sees the same
  verdicts, because plan-shape is static. A group whose `:features`
  match no feature files is a planning **error** (exit 2): a dead group
  would report green while testing nothing. Two groups sharing a
  `:label` is a planning **error**: labels are reporting-load-bearing —
  a group is a run-scope, and its name must be unique. The same feature
  file declared by two groups is a **warning**, deliberately not an
  error: it runs once per group, and same-feature-under-two-registries
  is a legitimate matrix pattern we won't foreclose. Warnings print one
  stderr line each; under `--edn` they ride a supplementary
  `{:diagnostics {:setup-lints [...]}}` form before the group summaries.
  If your setup.clj carried a dead group or a duplicated label, runs
  that used to "pass" will now exit 2 — that green was a lie.

<!-- entry: sl-bav1 -->
- **Description prose that opens with a step keyword now gets named for
  what it is.** Gherkin descriptions end at the first
  `Given/When/Then/And/But` (or `*`) — Cucumber-identical, and staying
  that way — so natural BDD prose like
  `When the gateway degrades, the client retries.` inside an intended
  description silently becomes a real (and usually undefined) step. The
  undefined diagnostic now recognizes the shape — no quoted literal, no
  `{...}` locator, no `Object.ref`, ending in sentence punctuation — and
  teaches the rule: move prose above the first step, or rephrase it so it
  doesn't open with a step keyword. Teaching-only: there's no did-you-mean
  because no repair makes prose match; annotated steps (`[:web] …`) never
  draw it — an annotation is step-evidence. The companion parse error for
  prose *after* an accidental step explains itself now too:
  `Unrecognized line (not a keyword or step): … — if this was description
  prose, descriptions end at the first step keyword.` EDN report
  consumers see the new `:type :grammar/prose-as-step` in the stable
  `:hint` envelope.

<!-- entry: sl-38fy -->
- **Bare words in a value slot now get a quote-the-tail did-you-mean.**
  `fills {:id "code"} with the SMS code` used to report undefined with no
  guidance; the diagnostics now recognize a near-miss frame — quoting the
  trailing words produces a step that actually matches — and teach the slot
  grammar: *Value slots take a quoted literal ('...') or a binding
  ({Name}). Did you mean: … with 'the SMS code'?* The hint is
  rematch-gated (it only fires when the repaired step really matches, so
  ordinary undefined prose stays hint-free), quotes the corrected step
  with locators untouched, and doubles any interior apostrophes per the
  0.5.4 literal grammar (`with the user's code` → `'the user''s code'`).
  Suffix tails only for now: values before `from`/`and`-style
  continuations (e.g. `selects X from …`) don't hint yet. EDN report
  consumers see the new `:type :grammar/bare-value` in the stable `:hint`
  envelope.

<!-- entry: sl-lg8v -->
- **`sl fmt` now preserves every comment.** The canonical formatter emits
  interior comments — between steps, between scenarios, between table and
  Examples rows, and trailing at end of file — by attaching each comment to
  the construct that follows it and placing it at that construct's canonical
  indent. `fmt --write` no longer skips comment-bearing files, and the
  comment-loss guard from 0.5.1 stays wired as a permanent backstop that now
  refuses a write only if a formatter regression would drop a comment.
  One visible shift in `fmt --check`: files that used to sit in the
  CI-neutral `:comments` state now report NEEDS FORMATTING when their
  comments aren't in canonical position — because the formatter can finally
  fix them; one `--write` clears it. Known attachment rule worth knowing:
  a comment binds forward, so a note after a scenario's last step belongs
  to the next scenario — write trailing notes above the step they describe.
  Comment-preservation and idempotence are fuzz-covered (comments are now
  sprinkled through the generative corpus).

<!-- entry: sl-jlqz -->
- **Apostrophes inside quoted literals: write them doubled.** `''` inside a
  nonempty literal is one literal `'` character, SQL-style — so English UI
  text is now assertable as a plain literal:
  `should see 'Don''t have an account?'`, `fills Login.code with 'don''t'`,
  and `''''` is the one-character literal `'`. The rule holds in every
  quoted slot (value, text, location, key — `presses ''''` presses the
  apostrophe key), needs no backslash semantics, and stays unambiguous with
  several quoted slots in one step because the doubled pair must be
  adjacent. The bare empty literal `''` is still refused (emptying a field
  wants `clears`, and the hint still says so). The undefined-step
  diagnostics learned the rule too: an undoubled apostrophe inside a
  literal (`'Don't stop'`) now draws a hint teaching the doubling — with
  the exact corrected step when doubling it produces a real one — and the
  unbalanced-quote hint gained doubling repairs (`'friends' page'` →
  did-you-mean `'friends'' page'`). Grammar law updated in the
  grammar-markers decision table; the `sl agent-doc grammar` topic
  documents the rule.

<!-- entry: sl-5ee5 -->
- **Third-party libraries without build tooling: drop jars in `sl/lib/`.**
  Steps, hooks, and custom adapters can now use libraries beyond the bundled
  classpath — the flagship case is a JDBC driver for a database-seeding hook.
  Every jar in the project's `sl/lib/` directory rides the classpath of every
  run: the cold path and the warm daemon alike, framework jar first, and the
  daemon restarts itself when the lib set changes, exactly as it does on a
  framework upgrade. No dependency resolution — bring resolved jars (a
  library plus its dependencies' jars); for transitive resolution from
  `deps.edn` coordinates, that remains the Clojure-CLI tier. User jars are
  user code: same in-process trust as your `load-file`'d step definitions.
  See docs/INSTALL-TIERS.md § Third-Party Libraries.

<!-- entry: sl-tnx -->
- **Playwright nested addressing is now one browser round trip per address
  segment — and live-verified for the first time.** Resolving
  `Dashboard.featured[1].title` on the Playwright backend used to cost one
  browser call per candidate per segment; the new `:fast` strategy
  (default) fuses the scoped query and the nested-instance filter into a
  single script, matching the WebDriver backend. The previous per-candidate
  path is retained as `:pruning :safe` — Playwright's auto-retrying
  Locators all the way down, stale-safe across re-renders, at the old
  O(candidates) cost. Both strategies now pass the full nested-addressing
  example suites against a real browser (neither had ever been
  DOM-verified). `:fast` results are point-in-time element snapshots —
  re-resolve after navigation; the staleness contract, the knob, and the
  new backend where-they-differ table live in docs/INSTALL-TIERS.md
  § Backend differences. The knob is Playwright-meaning only: the WebDriver
  backend is always fused, having no retrying-locator concept to trade.

<!-- entry: sl-wgnw -->
- **The Playwright backend now works without a Clojure toolchain — three
  jars in `sl/lib/` and you're wired.** Verified end to end through the
  installed launcher, cold path and warm daemon alike: drop
  `playwright`, `driver`, and `driver-bundle` (same version) into your
  project's `sl/lib/` and set `:adapter :playwright` — the driver bundle
  self-extracts its runtime from the classpath jar, and browsers auto-fetch
  once per user on first use. docs/INSTALL-TIERS.md § Using Playwright now
  carries both wiring paths with exact version-pinned download links, and
  the config-load "not bundled" error names the `sl/lib/` remedy alongside
  the `deps.edn` one. (Honest sizes while we're at it: ~200MB driver bundle
  + one-time browser downloads, vs the 43MB framework jar.)

<!-- entry: sl-gd16 -->
- **A documented home for "why": the `@because=` / `# why:` convention.**
  Scenarios and glossary entries may carry an opaque why-pointer to the
  ticket, decision, or conversation that motivated them — a
  `@because=CHK-4412` tag, or a `# why:` comment on the line above the
  step or scenario it explains (`;; why:` in EDN glossaries). Nothing
  parses, validates, or resolves the pointer; both forms round-trip
  through `sl fmt` like any tag or comment. A convention, not a schema —
  documented in the authoring topic (`sl agent-doc authoring`) so
  rationale accretes in the corpus now, with promotion to a first-class
  annotation deferred until use-case artifacts land. No parser or runner
  changes.

<!-- entry: sl-q8al -->
- **The SVO demo now teaches the real verb model — and ships the missing
  macro worked example.** `examples/svo-demo` no longer declares domain
  actions (`:login`, `:logout`, `:search`, `:filter`) as interface verbs —
  the anti-pattern the three-tier vocabulary model retired: built-in
  interface verbs / **macros** for domain actions / rare defstep-backed
  verbs. The demo's verbs glossary is deleted (built-ins cover it, which
  is the normal case), and in its place the example gains a macro registry:
  `Alice logs in +` contracts fill/fill/click through `macros/login.ini`,
  with the fixed-text limitation stated honestly (named-argument macros
  are the planned upgrade). The packaged agent-docs examples topic
  (`sl agent-doc examples`) swaps its verbs-glossary section for the
  macro-registry INI worked shape it never had, and the demo's feature and
  stepdefs move to the single-quote literal convention. No behavior
  changes — this is the shipped teaching surface catching up to the ruled
  vocabulary model.

<!-- entry: sl-fhuj -->
- **The execution lifecycle is now one page.** `docs/lifecycle.md` tells
  the whole run story in order: every run is two phases — plan, then
  execute — with planning as a compilation (typed step resolution,
  per-scenario hook firing lists, binding producer checks, plan-shape
  lints) and `--dry-run` as that phase exposed. The execution weave is
  stated once, as a timeline: groups in declared order, `:start`,
  per-scenario Before hooks → capability provisioning → steps → After
  hooks → capability cleanup, `:stop` in a finally. A failure table
  walks every stage — what a `:start` throw, a hook error, a
  capture-infrastructure failure, or a `:stop` throw each does to the
  run — plus where parallelism applies and where capture fires in the
  weave. Agents get the same model from the jar:
  `sl agent-doc lifecycle`.

<!-- entry: sl-hivf -->
- **The project-contents contract is now one page.**
  `docs/project-layout.md` states both halves of the layout contract:
  everything a project brings to ShiftLefter (how required, where it's
  discovered, what overrides — with every table row verified against the
  code the page ships with, and planned changes annotated rather than
  omitted), and everything ShiftLefter writes back (`results/` run dirs,
  configured reports and their two path-anchoring rules, the full
  `.shiftlefter/` operational inventory — with the honest git guidance:
  add `.shiftlefter/` to your `.gitignore`, because the framework only
  self-ignores `results/` and the wardrobe). The page also carries the
  user-code doctrine in public form: three named attachment points plus a
  reserved fourth, config is data-only, no orchestration DSL ever, and
  the already-locked data contracts any future reporter/observer
  mechanism must honor. Agents get the same contract from the jar:
  `sl agent-doc layout`.

## Breaking Changes

<!-- entry: sl-fcjm -->
- **Everything ShiftLefter now lives in `sl/` — config discovery narrowed
  to `sl/shiftlefter.edn` only.** `<project>/shiftlefter.edn` at the
  project root is no longer discovered (the two-location rule and its
  ambiguity diagnostic are gone); `-c FILE` remains the escape hatch for
  exotic layouts. The corpus follows the config: config-declared paths
  resolve from `sl/`, so the defaults are `sl/steps/`, `sl/glossary/`,
  and the new `sl/features/` — bare `sl run` now runs the project's
  feature corpus (`[:runner :features]`, default `["features/"]`) when no
  paths are given and no `setup.clj` owns the plan. Glossaries at the
  conventional paths (`sl/glossary/subjects.edn`,
  `sl/glossary/verbs/<type>.edn`, `sl/glossary/intents/`) are discovered
  automatically when `:glossaries` is unset; an explicit `:glossaries`
  (including `nil`) is used as written. Run results move with the config
  root to `sl/results/`. **Migration is one move:**
  `mkdir sl && git mv shiftlefter.edn setup.clj hooks.clj features glossary steps sl/`
  (move the ones you have; skip the rest).

<!-- entry: sl-1qet -->
- **Removed the REPL surfaces + session-store subsystem**: `mark-surface!`,
  `unmark-surface!`, `surface?`, `list-surfaces`, `reset-surfaces!`, and the
  EDN session-handle store. This was a pre-costume design that never worked:
  the persisted handles were written with nil fields off real browser
  records, and nothing ever read them back — a write-only subsystem whose
  persist half was a bridge to nowhere. **The workflow lives on:** a browser
  session that survives REPL reset/clear is a costume — use
  `connect-costume!` + `repl/as`, which persist across JVM restarts too
  (more than surfaces ever delivered). See docs/COSTUMES.md.

## Fixes

<!-- entry: sl-g71p -->
- **Macro `:registry-paths` now accepts directories — as the docs always
  promised.** `docs/extending-vocabulary.md` showed
  `:registry-paths ["macros/"]`, but the loader slurped every path as a
  file and a directory failed with a read error. The docs' example is now
  true: a directory entry loads every `.ini` file under it, recursively,
  in sorted path order (so duplicate-key detection is deterministic);
  non-INI files are ignored; direct file paths behave exactly as before,
  and the two forms can be mixed in one list. A nonexistent path — file
  or directory — still fails loud with `:macro/file-not-found`:
  configured macros never go silently missing.

<!-- entry: sl-tss7 -->
- **REPL `reset-ctxs!` and `clear!` now actually close ephemeral browser
  sessions — and never touch a worn costume.** Previously the close path
  silently no-oped on the record shapes real provisioning produces (the
  session id lives inside the wrapped driver), leaking Chrome/ChromeDriver
  process trees while reporting `:closed`; connected costumes survived
  cleanup only by riding that same no-op. Cleanup now unwraps the capability
  to its raw driver and issues the real close, deliberately skips
  `:persistent` (costume) capabilities — only `destroy-costume!` kills a
  costume's Chrome — and closes every `:web` capability in a context, not
  just the first. The returned actions tell the new truth: one action map
  per capability with a `:capability` key, and `:action` one of `:closed`,
  `:skipped-persistent`, `:close-failed` (with the `:error`), or `:none` —
  code pattern-matching on the old always-`:closed` reports should switch
  on these.

<!-- entry: sl-xbm -->
- **A costume worn by two targets is now refused on the default path too —
  before any browser attaches.** A costume is a device-local browser profile:
  single-wearer, single-interface. The lazy provisioning path already refused
  duplicate `:wears`; the eager (default) path silently attached two WebDriver
  sessions to one Chrome when the wearers landed on different interfaces,
  because each interface provisions in its own parallel future. A pure
  pre-pass now rejects duplicate `:wears` across all targets before
  provisioning starts, and the error says where shared identity actually
  lives: in the application (an account/context), not the browser profile —
  "the same user on web and mobile" is two costumes plus one account. A
  refusal made honest, not a new restriction.

<!-- entry: sl-yynw -->
- **A failed capture's `.err` pointer now names a real file.** When a
  capture fn threw, the attachment ref recorded the miss with a path
  ending in `.err` — but nothing wrote that file, so the one pointer the
  HTML report printed led nowhere. The engine now writes the error
  message to that path at the moment of failure: the artifacts dir holds
  the evidence the ref promises. Report rendering is unchanged — errored
  captures still lead with the failure message on every surface.

<!-- no-entry: sl-5dhn (blog scaffold in the shiftlefter.com repo; no SL shipped surface — deploy is vvxu) -->
<!-- no-entry: sl-6uvs (VPS-to-GH-Pages migration of shiftlefter.com; infra move surfaced by the 5dhn close, no SL shipped surface) -->
<!-- no-entry: sl-85ls (cross-repo doc drift sweep: wiki/runbook/process edits only; runbook and wiki are not in the jar, no shipped surface — Chair pre-ruled 08-03) -->
<!-- no-entry: sl-c76w (validation exercise: paired REPL costume deep pass against real sessions; findings filed to 0.5.5, no shipped-surface change — Tower, 08-05, closing the parallel-close guard gap) -->
<!-- no-entry: sl-wp5k (Chair sitting: 85ls D4 discrepancy-table disposition — rulings, bead filings, and doc homes only; no shipped surface) -->
<!-- no-entry: sl-tnjq (release-process bead: Herald release pass — changelog drain + drift sweep; chartered doc fixes ship under their originating beads' entries) -->
<!-- no-entry: sl-8k5m (release-process bead: cut & tag v0.5.4) -->

---

# Changelog: 0.5.3

**Release Date:** 2026-07-28

The theme of this release is **the framework tells the truth**. Most of the
fixes below share one shape: somewhere, a green run was quietly lying — a
failed browser cleanup reported `:closed`, a failed setup group emitted
nothing in `--edn` mode, a diagnostic hint suggested a repair that would
corrupt the step, the costume docs taught a flow that fails at the first
call. Each of those surfaces now says what actually happened. The rest of
the release hardens the same promise from the other side: machine-verified
doc examples, offline-deterministic examples, a bytecode-enforced Java
floor, and drift guards that make the next lie a loud test failure.

## Stats

```
2012 tests, 6939 assertions, 0 failures (./bin/kaocha — the default suite; unit-only: 2003 tests, 6930 assertions)
Cucumber compliance: 46/46 good, 11/11 bad (100%)
```

## Fixes

<!-- entry: sl-lbrc -->
- **A failed capability cleanup no longer disappears on a green run.** When
  an adapter's cleanup fails (e.g. a browser quit that leaves the process
  tree running), the run now says so: console mode prints a stderr block
  ("Capability cleanup failures (resources may have leaked):" with scenario,
  capability, adapter, and error), and `--edn` summaries carry the same
  entries under `:diagnostics :cleanup-failures`. Warn-level only — the exit
  code is unchanged (a leaked resource does not flip a green run red).
  Previously the failure was recorded on the raw result and logged, but
  nothing user-facing showed it. Scope: per-scenario ephemeral capabilities
  (the runner surface); persistent-capability lifecycle belongs to the
  REPL/daemon surfaces and is tracked separately.

<!-- entry: sl-c6wk -->
- **Capability cleanup no longer reports `:closed` when the adapter said
  otherwise.** The browser adapters never throw on a failed quit — they return
  a structured `{:error …}` — but the cleanup path only mapped *thrown*
  exceptions to `:close-failed`, so a failed browser close (including the
  wrong-shape case that leaks chromedriver + Chrome process trees) read as
  `:closed` in the scenario's `:capability-cleanup` result. The adapter's
  return value is now inspected: a returned error maps to `:close-failed`
  carrying the adapter's message, and both failure paths emit a log warning.
  Exit codes and reports are unchanged (cleanup outcome never affects scenario
  status).

<!-- entry: sl-0n6t -->
- **Exit-2 `--edn` summaries no longer omit the planning error.** Nine
  planning-failure paths (config load, intents load, feature discovery, parse,
  tag filter, step load, setup load, setup CLI-path check, and the
  programmatic `:max-parallel` boundary) produced `:planning nil` in machine
  output — `:run/status :planning-failed` with no error detail at all; only
  hooks errors and the adapter-availability gate carried theirs. All nine now
  ride `:planning :errors` with `:type` and `:message`, and the aggregate
  families (intents/parse/step-load) keep their per-file/per-entry sub-errors
  nested under `:errors` with `:path` attribution — recursively projected, so
  record-bearing keys stay out of the EDN. Human-facing stderr output is
  unchanged on every path.

<!-- entry: sl-1h03 -->
- **A setup group whose `:start` fails now speaks in `--edn` mode.** Before,
  a group whose setup.clj `:start` threw (or returned an invalid shape)
  printed a console-only stderr line — in EDN mode that group emitted
  *nothing*: the process exited 2 while stdout's only EDN form could be a
  healthy sibling group's `:run/status :passed`, so a machine consumer
  concluded the run passed. Both failure branches now emit the standard
  exit-2 planning summary, with the error under `:planning :errors` carrying
  `:type` (`:setup/start-threw` / `:setup/invalid-start-result`), a new
  `:group` key naming the failing group, and a real `:message` (the
  invalid-shape error previously had none). Console stderr output is
  unchanged; a healthy group following a failed one still emits its own run
  summary alongside.

<!-- entry: sl-4tsi -->
- **Observe-plane bus lifecycle: closed once per invocation, on every exit
  path.** The bus is created once per run but was closed inside the per-group
  execute/report stage — in multi-group setup.clj runs, group 1's close killed
  the shared bus and groups 2..N silently dropped every event (`:test-run/*`,
  `:scenario/finished`, `:step/svo`); dry-run and planning-failure exits never
  closed it at all. The close is now hoisted to a suite-level `finally` in
  `execute!` covering all exit paths, and the per-group/crash-path closes are
  removed. Also: the drop warning no longer claims "bus full" when the cause
  was a closed bus. This is the *lifecycle* half of sl-4tsi; the drop-at-close
  race half shipped with sl-q9wp. No user-facing surface changes — production
  has no bus subscribers yet (first one: sl-yia).

<!-- entry: sl-3ub4 -->
- **`--edn` output is now immune to ambient printer state.** Envelope
  serialization (the `--edn` summary, the HTML report's data island, and
  rendered error values) goes through one pinned writer seam
  (`reporter/pr-edn-str`) instead of bare `pr-str`/`prn` under whatever
  printer bindings the launch context supplies. Previously, clojure.main's
  `*print-namespace-maps*` binding (live in every CLI run) printed a map
  whose keys share a digit-leading namespace — e.g. a programmatic
  `(keyword "0a" "A")` in a step's `ex-data` — as the `#:0a{...}` literal
  that EDN readers reject, breaking the machine-readable round-trip
  guarantee; a REPL-bound `*print-length*` would have silently truncated
  output. This was also the root cause of the suite's dominant flake (the
  reporter round-trip properties, ~7.5% of runs — sl-tkrx evidence), which
  is retired by the same change.

<!-- entry: sl-y9gn -->
- **The double-quote grammar hint no longer misfires on EDN locators — and
  no longer suggests corrupted ones.** Brace-delimited `{...}` slots (EDN
  locators, `{binding}` tokens) are now opaque to the undefined-step grammar
  scanner. This kills two lies: (1) a step whose only double quotes sit
  inside a locator (e.g. `clicsk {:css "button.submit"}` — a verb typo) no
  longer gets the irrelevant "literals use single quotes" hint pointing at
  the wrong repair; (2) when prose double quotes and a locator coexist
  (`fills {:id "code"} with "1234"`), the did-you-mean previously converted
  the *locator's* quotes too — suggesting `{:id 'code'}`, which reads as a
  symbol and targets an element that doesn't exist. Repairs now edit only
  prose positions, so the suggestion preserves the locator verbatim:
  `fills {:id "code"} with '1234'`. Genuine prose-quote hints and their
  did-you-means are byte-identical to before; an unclosed `{` fails open to
  the previous scanning behavior.

<!-- entry: sl-p6en -->
- **The costume docs no longer teach a flow that fails.** `init-costume!`
  has been launch-only since the persistent-browser rework — it opens
  Chrome for you to log into and returns `{:status :launched …}` with no
  browser attached; driving steps requires `connect-costume!` first.
  `docs/COSTUMES.md`'s REPL walkthrough claimed the old connected-with-
  browser return and skipped the connect step entirely (as did every flow
  in `docs/MANUAL-TEST-CHECKLIST.md`), so following the docs verbatim
  failed at the first `repl/as` call. Both now show the real
  init → log in → connect → drive sequence with return values copied from
  the current docstrings. Also removed a stale generated API page for the
  renamed-away `subjects` namespace.

<!-- entry: sl-gcdu -->
- **Dead-end `:playwright` config now fails at config load with instructions,
  not at run.** Playwright is supported but deliberately not bundled (the
  driver alone is ~163MB); previously `:adapter :playwright` without the dep
  loaded clean and only failed per-scenario at browser provisioning. Config
  load now probes the classpath and fails as a planning error (exit 2, carried
  in the `--edn` summary as `:config/adapter-not-bundled`) naming both
  remedies: use `:etaoin` (bundled), or add
  `com.microsoft.playwright/playwright` to your deps.edn. The packaged
  builtins reference now marks `:playwright` as not bundled with the same dep
  pointer, and docs/INSTALL-TIERS.md § Using Playwright covers the full wiring
  story (browser download, skip + `:channel`, per-user caches).

<!-- entry: sl-34ec -->
- **Location literals now resolve against `:base-url` — previously crashed.**
  `opens the browser to '/login'` and `should be on exactly '/login?a=1'`
  resolve schemeless literals per RFC 3986 relative resolution against the
  interface's `:config :base-url` (`'/login'` root-relative, `'Login'` →
  `…/Login`; absolute URLs pass through untouched; under RFC 3986
  `'example.com'` is a relative path, resolving to `…/example.com`). This
  makes relative exact-URL expectations expressible without hardcoding a
  host, and captured `{token}` paths get the same treatment (captured
  absolute URLs — the magic-link flow — are unchanged). Previously a
  schemeless literal reached WebDriver verbatim and died with a raw
  "invalid argument" error. Without a `:base-url`, navigation now fails
  with the structured `:intent/missing-base-url` teaching error (same as
  bare refs — one condition, one error) and `should be on exactly` keeps
  `:not-a-full-url`; both messages name the two exits: add `:base-url` to
  the interface config, or use an absolute URL. The region assertion
  (`should be on '/secure'`) is deliberately untouched: region comparison
  discards scheme and host by design, so it never needs a base URL.

<!-- entry: sl-k7gl -->
- **Matcher patterns using `(?x)` COMMENTS mode no longer crash on
  commented-out groups.** Named-group detection now uses the JDK's own
  `Pattern.namedGroups()` (available since Java 20; the floor raise to 21
  makes it safe to require), replacing the hand-rolled pattern scanner shipped
  in 0.5.2 as a Java-11-floor shim. The shim couldn't see `(?x)` comments, so
  a pattern like `(?x)(?<n>\d+) # (?<old>y)` reported the commented-out group
  as a phantom binding and the capture then crashed with
  `IllegalArgumentException` at exec time; the real API only reports groups
  that exist. Internal API note: `shiftlefter.stepengine.bindings/named-group-names`
  is removed (nothing outside the shim's own tests consumed it).

<!-- entry: sl-2sj6 -->
- Strict/warn `:unknown-object` validation no longer false-positives on
  free-text object slots: `should see the title 'Welcome'` under
  `{:unknown-object :strict}` used to fail with "Invalid intent reference:
  Welcome" because the title text was parsed as an intent ref. The title slot
  is now `:object-kind :text` (quoted literal or `{binding}` token, captured
  with its quotes and normalized by the engine), so quoted text — even
  ref-shaped text like `'Dashboard.home'` — is literal, always, and strict
  mode stays silent. `{token}` in the title slot resolves through the data
  plane end to end; an unquoted bare word no longer matches any stepdef
  (reserved for 0.6 named-text).

<!-- entry: sl-7kct -->
- Config lint now warns on top-level `:webdriver`/`:webdriver-url` — accepted
  but ignored by `sl run`, so they get the same unknown-key warning as any
  other unread top-level key (warning only, never blocks). Rides with the
  rest of the 0.5.2 audit P3 sweep: `:intents` added to the glossaries
  config spec, an unprovisioned-capability NPE in a Before now says *why*
  (Befores run before provisioning), and hooks doc/test nits.

<!-- entry: sl-w9wp -->
- `sl orient --edn` no longer derives `:webdriver-url` into the projection's
  `:config` from a top-level `:webdriver {:host :port}` map — the vestigial
  normalization (and its silent invalid-map error) was removed; `sl run`
  already ignored both keys and config lint warns on them.

## Added

<!-- entry: sl-cdrg -->
- **Costume custody floor.** `sl costume list` now shows each costume's
  last-connected age (`connected 45d ago`) — staleness made visible, so a
  standing credential nobody has touched in weeks announces itself; costumes
  without a recorded stamp show `-`. Alongside it, the costume docs
  (`docs/COSTUMES.md` and the agent doc) gained an explicit custody section:
  a costume is as sensitive as your own browser profile, exclude the
  wardrobe from sync/backup tools, a worn costume's session is drivable by
  any local same-user process while running, and destroy costumes you stop
  using. The docs also correct the costume definition: a costume is
  brought-state — what the actor brings from outside the system under test —
  with authenticated session state as the flagship example, not the genus.

<!-- entry: sl-y3wd -->
- **Run outputs now have a standing home: `results/<stamp>/`.** Every
  executing run in a configured project creates
  `<config-root>/results/<stamp>/` (`sl/results/…` under the `sl/` layout) —
  stamp is the run's UTC start time compacted filesystem-safe
  (`20260712T153042Z`; a same-second rerun gets a short run-id suffix). The
  directory is created empty today — run outputs now have a standing,
  stamped, browsable home. The results root ignores itself (the
  framework writes `results/.gitignore` containing `*`), so nothing appears
  in `git status`. Ad-hoc runs without a `shiftlefter.edn`, dry runs, and
  planning failures create nothing. `--junit-xml`/`--html` are unchanged —
  they still write exactly where you point them.

<!-- entry: sl-v85e -->
- **Gherkin description prose now reaches reports.** Pickles carry
  `:pickle/description` (scenario) and `:pickle/feature-description` as
  optional keys, and the HTML report renders the prose under the feature
  heading and inside each scenario's expanded body. Feature files that
  narrate themselves finally look that way in the run artifact. Absent
  descriptions render nothing; cucumber-compat NDJSON output is unchanged
  (the pickle projection is unaffected); JUnit and console output are
  byte-identical to before.

<!-- entry: sl-s04n -->
- **Undefined steps now teach the grammar at the point of failure.** When a
  step matches no stepdef, the diagnostic classifies why and says so:
  double quotes (`fills X with "x"`) → "ShiftLefter literals use single
  quotes; double quotes are reserved"; an unbalanced single quote → says so;
  an empty literal (`with ''`) → points at the verb, naming your element when
  it can ("to empty a field: clears Login.code");
  quoted ref-shaped content (`clicks 'Login.code'`) → glossary-aware — if the
  unquoted name resolves, "Did you mean Login.code (unquoted)?", else the
  slot-takes-refs-not-literals law. Classification is repair-and-rematch:
  when repairing the text produces a real match, the hint quotes the exact
  corrected step. At most one hint per step; apostrophes inside words never
  trigger it; a `"` inside a single-quoted literal stays an ordinary
  character. Hints appear in the console report (`hint:` line under the
  undefined step) and in the EDN report as a machine-readable `:hint` map
  (`{:type :grammar/… :suggestion … :repaired-text … :did-you-mean …}` —
  stable envelope; the `:type` set grows as new hint families land). The
  interface-annotation suggestion ("No [:sms] stepdef matches, but [:web]
  does.") now also renders in both reports — it was previously computed but
  never shown.

<!-- entry: sl-c9qj -->
- **`sl agent-doc examples` — worked file shapes, packaged in the jar.** A new
  generated topic carrying complete, runnable examples verbatim from the
  shipped `examples/` projects: a minimal `shiftlefter.edn`, the canonical
  glossary layout (subjects + project verbs), intents from a single-elements
  shape up to parent-anchored nested collections with a semantic address
  (`Dashboard.featured[1].rating.stars`), two feature files (intent refs and
  the raw-locator fallback), and a `setup.clj`. Each snippet names its source
  file; the topic is generated from those files (`clojure -T:build
  gen-examples`, chained into `gen-agent-md`) with a drift-guard test, so the
  worked examples cannot rot. The installer breadcrumb, `sl agent-doc
  overview`'s reading list, and `sl orient`'s no-config bootstrap all point at
  it — a jar-only agent no longer has to unzip the jar to learn the EDN shapes.

<!-- entry: sl-fcw0 -->
- **`sl agent-doc grammar` — the authored grammar, fully documented.** Every
  marker in step text accounted for in one reference: the one rule (quoted =
  literal, unquoted Capitalized = glossary, `{name}` = carried value, `/…/` =
  pattern), each slot kind's admitted forms, the complete W3C key-name list,
  every reserved form (double quotes, bare words in text slots, chords) — and
  a reader's explanation of why `should be on` takes names while
  `should be on exactly` takes only URL values. Also inlined in `docs/AGENT.md`
  and pointed to from the SVO guide.

<!-- entry: sl-gwru -->
- **`should see … matching /regex/` — assert-only format assertions.**
  Order-number shapes, prices, dates: assert an element's text matches a
  pattern without inventing a throwaway binding —
  `:alice should see Order.total matching /\d+\.\d{2}/`. Same poll semantics
  as `captures … matching` (wait-then-assert, embedded `{binding}` tokens
  interpolate as literals), binds nothing. Unnamed groups are the expected
  shape here; a named group is a plan error pointing at `captures` — named
  groups produce bindings, everywhere, and an assert-only frame can't honor
  that marker.

## Breaking Changes

<!-- entry: sl-yqgv -->
- **Java floor raised: 11 → 21.** ShiftLefter now requires Java 21 or later
  (previously documented as Java 11+). Rationale: Java 11's Temurin support
  ends October 2027 and Java 17's community support ends September 2026, while
  Java 21 is the current production LTS (supported through 2028+); locking the
  floor now, while the project has no installed base, makes this a zero-impact
  change rather than a future breaking one. A standing release gate
  (`scripts/release-staging/check-jdk-floor.sh`) now runs the unit suite on a
  Temurin 21 toolchain and scans the built jar for bytecode above the floor
  before every tag, and the jar's compiled Java client is pinned to
  `--release 21`, so the floor is enforced rather than merely documented.

<!-- entry: sl-2sj6 -->
- **`presses` key names are now W3C `KeyboardEvent.key` values, validated at
  planning time** — `presses Enter`, `presses ArrowUp`, `presses 'g'` (quoted
  single character). Typos are caught at plan with did-you-mean
  (`presses Entr` → "Did you mean: Enter?"), unconditionally — key names are
  a framework-owned closed set, so there is no leniency knob. Quoted
  multi-character text (`presses 'abc'`) is a plan error pointing at `fills`.
  The old lowercase dialect no longer matches: `enter`→`Enter`, `return`→`Enter`,
  `escape`→`Escape`, `backspace`→`Backspace`, `delete`→`Delete`, `space`→`Space`,
  `tab`→`Tab`, `up`→`ArrowUp`, `down`→`ArrowDown`, `left`→`ArrowLeft`,
  `right`→`ArrowRight`, `home`→`Home`, `end`→`End`, `pageup`→`PageUp`,
  `pagedown`→`PageDown`, `f1`–`f12`→`F1`–`F12`, `shift`→`Shift`,
  `control`/`ctrl`→`Control`, `alt`→`Alt`, `command`/`cmd`/`meta`→`Meta`; bare
  single characters must now be quoted (`presses a`→`presses 'g'`-style).
  **Chord support removed pending redesign** (`shift+control+t` no longer
  matches).

## Changed

<!-- entry: sl-7md -->
- **`docs/CAPABILITIES.md` is now `docs/INSTALL-TIERS.md`.** The old name
  collided with the product's own vocabulary — a "capability" is a
  provisioned adapter session — while the page is about install tiers.
  Same content, honest name; inbound links updated.

<!-- entry: sl-builtins-frame-pattern-bqo -->
- **The generated builtins reference now pairs every verb frame with a
  quotable, machine-verified step example.** Frames (`S navigates to O`)
  are schema, not steps — but the reference rendered them code-formatted,
  and an agent quoting one authored a step that didn't bind. Each frame is
  now rendered as explicitly non-quotable schema text paired with a
  `bind with:` example (e.g. `:alice opens the browser to '/login'`) drawn
  from new per-stepdef metadata; a test binds every example against its
  own pattern with the binder's exact match semantics, so the only quoted
  step text in the reference is guaranteed to bind. The regex section is
  retitled "Step grammar" and marked not-pasteable. Affects
  `docs/AGENT.md` and `sl agent-doc builtins` (regenerated, as always,
  from the registries).

<!-- entry: sl-q9t -->
- **The svo-demo example now uses the canonical glossary layout.** It was
  the last example on the pre-convention layout
  (`config/glossaries/subjects.edn`, `verbs-web.edn`); its glossaries now
  live at `glossary/subjects.edn` and `glossary/verbs/web.edn`, matching
  examples 04–06, the docs, and the framework docstrings (which taught the
  old layout in two `runner/config.clj` examples — also corrected). Its
  README no longer claims the example is "not runnable in place" — that
  predated the jar runner; the dry-run (`sl run --dry-run features/`)
  parses, binds, and SVO-validates all four scenarios in place. The
  stepdefs remain deliberate stubs: it's a structure reference, not a
  browser demo.

<!-- entry: sl-nart -->
- **Examples 02/02b now run fully offline against the bundled fixture
  server.** Both browser examples previously drove the public
  `the-internet.herokuapp.com` demo site — so they needed internet access
  and inherited its latency flakes (the release-acceptance gate observed a
  1-in-4 timeout). Each now ships a small `setup.clj` that starts
  ShiftLefter's bundled fixture app on `127.0.0.1` (fixed ports 9094/9095)
  with seeded users and stops it after the run — the same run-level
  orchestration convention example 04 teaches, using only classes already
  in the jar. Example 02's "zero code" claim is now stated precisely: zero
  *custom step definitions*; the ready-made `setup.clj` is orchestration,
  not test code. Bonus teaching upgrade in 02b: alice and bob log in with
  their own seeded credentials and the dashboard greets each session by
  name, so session isolation shows up as page text. The examples' fixture
  servers (02/02b/04/05/06) all bind `127.0.0.1` specifically now
  (sl-7hb1 hygiene).

<!-- entry: sl-ddi6 -->
- **Multi-byte output no longer crashes the REPL: bundled nREPL 1.5.0 → 1.7.0
  (cider-nrepl 0.50.0 → 0.62.2).** Any output flushed through an nREPL
  session containing multi-byte UTF-8 — emoji, `—`, `→`, `✓`, CJK — threw
  `StringIndexOutOfBoundsException` from the transport's flush path (byte
  offsets applied to a char-indexed string), aborting the surrounding eval
  and, in the worst case, taking the server down. Upstream fixed the whole
  family (nREPL #398, #403, #432); the bump rides it. This covers every
  nREPL-fronted surface: `sl repl`, `sl repl --nrepl`, the dev REPL, and
  the warm daemon's transport. Verified end-to-end: the canonical repro
  (`println` with `✓ — → 🚀` through an eval) now runs clean on the shipped
  jar, and a 12,000-char pure-multibyte flood round-trips byte-identical
  across transport buffer boundaries.

<!-- entry: sl-7hb1 -->
- **Demo fixture server binds loopback specifically; `base-url` dials
  `127.0.0.1`.** `with-fixture-server` previously bound `0.0.0.0` on an
  auto-assigned port and handed tests `http://localhost:PORT`. On macOS a
  wildcard bind can silently land on a port another process already holds
  as a `127.0.0.1`-specific listener (a running ChromeDriver, in the
  demonstrated case), and loopback requests then reach the stranger — the
  suite's fixture-family flake (~2.3% of runs: spurious 404s, missing
  session cookies, connection EOFs). The server now binds `127.0.0.1`
  directly on port 0 (occupied ports fail loudly instead of coexisting
  silently), and `base-url` pins the same address so client resolution
  can't wander across address families. Fixture HTTP helpers also send
  `Connection: close`, so no test socket survives its server.

<!-- entry: sl-kee -->
- **WebDriver element-key unwrap centralized** in the etaoin adapter:
  `script-result->handles` is now the one documented place carrying the
  W3C web-element-identifier coupling (etaoin's copy is private; its
  `el->ref` covers only the inbound direction). `query-all-pruned` uses it
  today; future fused script-returning ops (sl-zi2) adopt it. A script
  result entry with no element key now throws a structured
  `:webdriver/not-an-element` error instead of silently producing
  `{:el nil}` — loud on an already-broken path.

<!-- entry: sl-c1u8 -->
- **`printer/fmt-check` renamed to `printer/roundtrip-check`.** Two unrelated
  functions shared the name: `api/fmt-check` (the canonical-format check
  behind `sl fmt --check`) and the printer's lossless lex→print roundtrip
  verification. The printer one is now `roundtrip-check` (a map-returning
  check, so no `?` — that convention belongs to the boolean `roundtrip-ok?`);
  both docstrings now point at each other, and the README example that
  described `api/fmt-check` as a roundtrip check now shows its real
  three-state canonical result.

<!-- entry: sl-s04n -->
- **Quoted ref-shaped location literals now warn when the name is a real
  named location.** `opens the browser to 'Login'` where `Login` declares a
  `:location` gets a non-blocking warning: "'Login' is a quoted literal, but
  Login is a named location. Did you mean Login (unquoted)?" Previously
  silent. Fires only when the unquoted name provably resolves (says nothing
  about what location literals do at runtime — that ruling is sl-34ec), and
  sits behind the `:unknown-object` knob with its location-slot siblings
  (silent at `:off`). Also: the near-name did-you-mean on location refs now
  fires for "declares no :location" errors too, not just unknown intents
  (`should be on Feod` → "… Did you mean: :Feed?" when `Feed` is located).

<!-- entry: sl-gwru -->
- **`captures … matching` with only unnamed groups is now a plan error**
  (was a notice): a capture that binds nothing has lost the verb's entire
  point, so the error points at the new assert-only frame — "did you mean
  `should see … matching`?" The two errors are a symmetric teaching pair
  for the verb split. SMS `receives … matching` is unchanged: all-unnamed
  there stays a notice — binding-free assertion is legitimate in the shared
  matcher slot.

<!-- entry: sl-0fco -->
- The `:etaoin` adapter now sets automation-hygiene Chrome prefs by default —
  the password trio (`profile.password_manager_leak_detection`,
  `credentials_enable_service`, `profile.password_manager_enabled`, all
  `false`), so the native "password found in a data breach" popup and its
  peers never interrupt a session. Your `:adapter-opts` `:prefs` win per-key;
  see docs/INSTALL-TIERS.md § Default Automation-Hygiene Prefs.

<!-- no-entry: sl-tzub (test-infra: changelog-guard bead-id regex now matches hyphenated ids; no user surface) -->
<!-- no-entry: sl-9009 (test corpus + site-sample prep: hooked scenarios for the /report regen at tag time; no shipped surface) -->
<!-- no-entry: sl-iutt (release-process bead: the 0.5.3 opener triage session; no shipped surface) -->
<!-- no-entry: sl-hq30 (build tooling: gen-agent-md now chains gen-builtins; no shipped surface) -->
<!-- no-entry: sl-8bxt (internal: twin-regex drift-guard test; no user surface) -->
<!-- no-entry: sl-vkhk (internal: deps.edn/bin/sl nrepl-pin drift-guard test; no user surface) -->
<!-- no-entry: sl-w9v4 (example README doc fix; no shipped surface) -->
<!-- no-entry: sl-tkrx (overnight flake hunt: test-side hermetic fixtures + evidence beads; no shipped surface) -->
<!-- no-entry: sl-8094 (SubMid thread archive under notes/; personal-vision material, no shipped surface) -->
<!-- no-entry: sl-wvgn (Q06/Q07 audits under notes/; process + governance, no shipped surface) -->
<!-- no-entry: sl-xbh8 (overnight Warden batch audit + Herald tail prep; release-process bead, no shipped surface) -->
<!-- no-entry: sl-rfp (sl-vision wiki glossary seeding only; no dev-repo surface) -->
<!-- no-entry: sl-0ni2 (release-process bead: cut & tag v0.5.3) -->
<!-- no-entry: sl-7rb6 (test-side: per-JVM corpus scratch dirs make concurrent suite runs safe; no shipped surface) -->
<!-- no-entry: sl-8mz (test-strengthening board pass: REPL costume flow + persistent-skip/selectivity tests, findings report; no shipped surface) -->
<!-- no-entry: sl-mft6 (internal eval redesign: cross-interface-add retargeted from custom-glue authoring to data-plane discoverability; evals/ not in the public export) -->
<!-- no-entry: sl-686 (internal doctrine: three-deployment-instantiations canon page in the sl-vision wiki + agent-prompt pointers; packaged AGENT.md untouched, no shipped surface) -->
<!-- no-entry: sl-qo7 (internal doctrine: code-verified claim-stamp convention in wiki SCHEMA + stale release-map fix; no shipped surface) -->
<!-- no-entry: sl-ybox (test-side: planning-level validators for examples 02b/03/svo-demo in the bare unit suite; guards public examples, ships nothing) -->
<!-- no-entry: sl-kh5r (internal: cleanup-seam consolidation; no user surface) -->
<!-- no-entry: sl-z9m5 (internal doctrine: W1-W9/Q1-Q8 red-team amendments + sweep addenda across sl-vision wiki and notes/; no shipped surface) -->
<!-- no-entry: sl-3i4h (Pony Test talk: prep, delivery 07-31, archive to wiki decks; no shipped surface) -->
<!-- no-entry: sl-pzec (build tooling: docs task now cleans docs/api before codox regen so deleted namespaces drop their pages; docs/api is public-export-forbidden, no shipped surface) -->
<!-- no-entry: sl-h0oj (internal: version-agreement drift-guard test + append-release.sh tag/tree version refusal; no user surface) -->
<!-- no-entry: sl-1hpy (release-planning bead: the 0.5.4/0.5.5 split ruling + 0.5.6 renumber; board state only, no shipped surface) -->
<!-- no-entry: sl-mmfy (grooming session: setup.clj promoted-surface rulings — G1-G8 dispositioned, builds spawned as sl-yvaz/sl-lkla/sl-cgxr; no shipped surface) -->
<!-- no-entry: sl-kvw8 (notes/ groom: dispositions + board tooling bin/beads-web + bin/beads-graph; dev-repo hygiene, no shipped surface) -->
<!-- no-entry: sl-hbnp (rulings session: Q07 envelope owed decisions — Twilio dated, asami conscious-keep, Chrome dated-lockstep, S3 park checklist; runbook/wiki records, no shipped surface) -->
<!-- no-entry: sl-x7ec (docs-only truth-up: hygiene parity holds by construction under Playwright's off-the-record contexts — decision comment + table row, no behavior change; the table itself shipped in the sl-tnx entry) -->
<!-- no-entry: sl-l4c (internal doctrine: Capabilities & Boundaries ledger populated in the sl-vision wiki — Holds-today rows + permanent-only Non-goals; wiki-only, z9m5 precedent, no shipped surface) -->
<!-- no-entry: sl-c3gx (internal board tooling: edge metadata + renderer styling + chart relocation to board/; no shipped surface) -->

---

# Changelog: 0.5.2

**Release Date:** 2026-07-21

---

**ShiftLefter 0.5.2 is the standard-test-features release: scenario lifecycle hooks, a scenario data plane that carries captured values across steps and interfaces with zero custom code, named locations with region-vs-exact URL assertions, and configs that warn instead of silently shrugging.**

v0.5.1 made `sl run` a CI citizen. v0.5.2 fills in the features every test suite eventually reaches for — setup/teardown, passing a value from one step to a later one, asserting where the browser landed — each built the ShiftLefter way: declared in the feature file, checked at planning time, previewable with `--dry-run`.

<!-- no-entry: sl-qzhn (internal Java-floor fix — hand-rolled named-group scanner replaces a Java 20+ API; no user-visible change) -->
<!-- no-entry: sl-22h8 (internal: dead helper deleted) -->
<!-- no-entry: sl-i9hn (research/falsifier — no shipped surface) -->
<!-- no-entry: sl-hx8j (audit bead) -->
<!-- no-entry: sl-wwuq (test hygiene: run-to-run assertion-count variance; no user surface) -->
<!-- no-entry: sl-beag (folded into the sl-esq hooks entry — docs/hooks.md) -->
<!-- no-entry: sl-lhsn, sl-zy5r, sl-asam (release-process beads: Herald pass, Warden delta-pass, cut & tag) -->
<!-- no-entry: sl-anru (internal: the changelog drift-guard test itself; no user surface) -->
<!-- The no-entry allowlist above is the sl-anru convention: every closed 0-5-2
     bead must appear either as a changelog entry (with an adjacent
     `entry:` marker comment) or here, machine-enforced by
     test/shiftlefter/changelog_guard_test.clj. -->

## What's New

<!-- entry: sl-esq -->
### Scenario lifecycle hooks

Scenarios can now name the Before/After work that runs around them — and the
feature file says so, right where you read it:

```gherkin
@hook=reset-db
Scenario: Seeded scenario
```

Registrations live in `hooks.clj`, a sibling of your `shiftlefter.edn`
(discovered exactly like `setup.clj`): an ordered vector of named maps, each
with optional `:before` and `:after` fns; `:global? true` applies a hook to
every scenario. Befores run *before* capability provisioning — a broken seed
hook fails before you pay for a browser launch. Afters run after the steps
but *before* cleanup, so a screenshot-on-failure hook still reaches the live
browser. The unwind is LIFO, try-with-resources style: Afters run in reverse
order of the Befores that succeeded, and one failing After never stops the
rest.

Hook failure is loud (see `:error` under Behavior Changes), every hook that
ran is stamped into the scenario envelope under `:hooks`, and `--dry-run`
prints each scenario's firing list — console and EDN — without running
anything. A hook can also declare `:requires-serial` (the carrying scenario
auto-serializes under `--max-parallel`) and `:provides` (binding names it
contributes, feeding the data plane's static check below).

Before writing one, read `docs/hooks.md` — *Hooks, and When Not to Use
Them*. Hooks are the lowest rung of a ladder; that page routes the classic
hook use-cases to their stronger mechanisms. Full mechanics reference:
`sl agent-doc hooks`.

<!-- entry: sl-yh7 -->
### Scenario data plane: named bindings

A scenario can carry a value from the step where it's born to the step that
needs it — across interfaces — with no custom code. Name a regex group where
the value appears; reference it as `{name}` where it's consumed:

```gherkin
And [:sms] :user/alice receives a message matching /code is: (?<code>\d{6})/
And :user/alice fills Login.code with {code}
```

Named groups in a matcher bind into the scenario's data plane
(`:sl/bindings`); `{name}` tokens in value, location, and matcher slots
resolve against it. Two rules keep it predictable:

- **Quoted is always literal.** `'{code}'` is the six-character text
  `{code}`, never a lookup — the same rule as every other slot.
- **A binding is a value, never a regex fragment.** A `{name}` consumed
  inside a matcher is regex-quoted before the pattern compiles.

The flow is checked statically at planning time: consuming a `{name}` no
earlier step or hook produces is a planning error with a did-you-mean, and a
matcher whose groups are all unnamed gets a notice (it binds nothing).
`--dry-run` previews all of it without touching an interface.
`docs/across-interfaces.md` has the worked cross-interface examples,
including the magic-link pattern — capture a URL out of a message, then
`opens the browser to {resetLink}`.

<!-- entry: sl-zgna -->
### Web capture builtin

The step that makes the data plane general rather than an SMS feature:

```gherkin
And :user/alice captures Checkout.confirmation matching /Order (?<orderNumber>[A-Z0-9-]+)/
```

Capture is assert-plus-bind with should-see semantics: it polls the element
like a `should see`, and no match is a step failure — it fails as though you
could not see that text. With it, the 2FA example's 14-line custom handoff
stepdef is deleted; `examples/04-sms-2fa` now runs on zero custom steps.

<!-- entry: sl-3jr4 -->
### Named locations

An intent may now declare its own address: `:location {:web {:path "/login"}}`
— the semantic PATH lives on the intent, the environmental HOST lives in the
interface config as `:base-url`. `opens the browser to Login` and
`should be on Login` resolve the bare intent name; quoted literal URLs keep
working. Strict SVO validation catches typo'd names with a did-you-mean.

<!-- entry: sl-q81m -->
### `should be on exactly`

A second location-assertion frame for when every part of the URL matters:
full-URL structural equality — path and fragment exact, query compared as a
multimap (cross-key parameter order is insignificant, duplicate-key value
order is significant). The expectation is a quoted literal or a captured
`{binding}` token — `should be on exactly {resetLink}` asserts the browser
landed on precisely the URL captured earlier in the scenario (the magic-link
pattern). Named-location refs stay region-only (`should be on Feed`).

<!-- entry: sl-hlkz -->
### Config lint

Config problems now make noise. An unknown top-level config key, or a known
key at the wrong nesting level, prints a warning to stderr at load time:

```
Config warning: config key :step-paths is not read at the top level and was ignored — did you mean [:runner :step-paths]? [shiftlefter.edn]
```

Warnings only, never errors — a newer config on an older version still runs,
and the exit code is never affected. `sl orient` surfaces the same lints as
`:warn` diagnostics. (An example config once carried a top-level
`:step-paths` for its entire life and nothing ever said so; that class of
silent shrug is gone.)

<!-- entry: sl-lnj1 -->
In machine mode the diagnostics ride the data instead of stderr: the
runner's `--edn` summary carries them under `[:diagnostics :config-lints]`
(under `:planning` on a planning failure) — each a map of
`:type`/`:key`/`:message`, plus `:suggested-path` when there's a better
nesting. Additive and absent on clean runs: existing consumers see
byte-identical output.

<!-- entry: sl-gh75 -->
### CI integration guide

`docs/CI.md` assembles the pipeline story in one place: worked GitLab CI and
GitHub Actions examples, image and install guidance, headless-browser setup,
pending-scenario policy, and the one rule — gate on the exit code, not the
report file.

## Breaking Changes

<!-- entry: sl-yh7 -->
- **`:sms/captures` is removed from the scenario context.** The SMS receive
  matcher no longer stores positional groups at `[:sms/captures :groups]`;
  a custom stepdef that reads that key will find it absent. Name the groups
  instead — `(?<code>\d{6})` — and consume `{code}` directly in step text,
  or read `:sl/bindings` from the stepdef. The machinery keys
  (`:sms/last-message`, `:sms/last-receive-ts`) and the poll/timeout
  behavior are unchanged.

## Behavior Changes

<!-- entry: sl-esq -->
- **New `:error` scenario status: a failing hook turns the run red as an
  infrastructure failure, distinct from a step failure.** A Before that
  throws marks the scenario `:error` and skips its steps; an After that
  throws marks it `:error` even when every step passed — broken cleanup is
  a lying suite. The exit code is 1, like any red run (never 2, which stays
  reserved for planning failures). JUnit XML renders these as `<error>` —
  not `<failure>` — with hook attribution, and console, EDN, and the HTML
  report gain an error count. Additive when absent: hook-less runs keep the
  four-key counts map and byte-identical output.
- **`should be on` is now a region assertion, not a substring test.** It
  compares the normalized path (plus fragment) of the browser URL against the
  expectation and ignores the query string and host. Path-only expectations
  like `'/secure'` behave as before; expectations that relied on substring
  matching of hosts or query strings (`'example.com/dash'`, `'?tab=home'`)
  must switch to a path form or to `should be on exactly '<url>'`.
  Percent-encoding normalization, host-case rules, and byte-exact matching
  are deliberately out of scope — write a custom step assertion for those.
<!-- entry: sl-iseq -->
- **Quoted values never classify as refs in location slots.** One rule across
  the authored surface, matching element slots: quoted = literal, always;
  a bare PascalCase token = named-location ref. (`opens the browser to Feed`
  resolves the `Feed` intent; `opens the browser to 'Feed'` navigates to the
  literal string `Feed`.)

## Bug Fixes

<!-- entry: sl-ka80 -->
- **`should be on exactly '{token}'` no longer resolves the quoted text.**
  The at-exactly pattern captured inside its quotes, so a quoted `'{myUrl}'`
  reached the engine's capture normalization already unquoted, resolved as a
  binding token (violating quoted = literal, always), and produced an
  unparseable expected URL; the static lint also mis-registered the quoted
  text as a binding consumption. The slot now captures whole like every
  other value/location slot: quoted stays literal, and the same change is
  what admits the bare `{token}` consumption described under
  `should be on exactly` above.

<!-- entry: sl-uu7x -->
- **Partial provisioning failure no longer leaks browser processes.** When
  scenario-start provisioning failed partway (Alice's browser up, Bob's
  failed), capabilities provisioned before the failure were invisible to
  scenario-end cleanup — the adapter's `:cleanup` never ran and a
  Chrome/driver process leaked per failing scenario. The failure path now
  carries the partially-provisioned context, so every impl that came up is
  closed. Side effect worth knowing: After hooks on such failures now see
  the live partially-provisioned capabilities (they run before cleanup), so
  screenshot-on-failure hooks can reach a browser that did come up.

<!-- entry: sl-ev0b -->
- **`--dry-run` in setup mode no longer executes user lifecycle code.**
  `sl run --dry-run` against a `setup.clj` project used to call each group's
  `:start` fn — fixture servers spawned, ports bound — during what should be
  a pure plan preview. Dry-run now skips `:start`/`:stop` and every
  Before/After entirely: the preview lists each group's plan and its hook
  firing lists without running any of it.

<!-- entry: sl-27uh -->
- **Report data with non-round-tripping keyword or symbol names is now
  stringified.** `edn-safe?` admitted keywords and symbols whose names don't
  survive an EDN round-trip (`(keyword "a b")`, `(symbol "-1")`), letting
  them embed raw in the `--edn` summary and the HTML report's EDN island —
  where a hostile name could break the island's readability. Such tokens are
  now scrubbed to their `pr-str` string form, and the HTML island gained an
  integrity guard that aborts loudly rather than emit an unreadable island.
  Well-formed data is untouched.

## Stats

```
1882 tests, 6271 assertions, 0 failures
Cucumber compliance: 46/46 good, 11/11 bad (100%)
```

## Installation

**One-line installer (recommended):**

```bash
curl -fsSL https://raw.githubusercontent.com/SHIFT-LEFTER/shiftlefter/main/release/install.sh | bash
export PATH="$PWD/sl:$PATH"
sl --version
```

**Manual:** download `shiftlefter-v0.5.2.zip` from releases, unzip, add to PATH. Java 11+ is the only requirement — no Clojure toolchain needed.

## Links

- [README](https://github.com/SHIFT-LEFTER/shiftlefter/blob/v0.5.2/README.md)
- [Running in CI](https://github.com/SHIFT-LEFTER/shiftlefter/blob/v0.5.2/docs/CI.md)
- [Fit check — would ShiftLefter work for my project?](https://github.com/SHIFT-LEFTER/shiftlefter/blob/v0.5.2/docs/FIT.md)

---

# Changelog: 0.5.1

**Release Date:** 2026-07-10

---

**ShiftLefter 0.5.1 makes `sl run` a first-class citizen of your CI pipeline: JUnit XML your CI ingests natively, tag-based subset selection, live per-scenario output, parallel execution, and a self-contained HTML report — one release, one theme.**

v0.5.0 locked the core surface and launched publicly. v0.5.1 is about everything *around* the run that a pipeline needs: machine-readable results, picking the subset that matters, seeing progress as it happens, and honest wall-clock speed.

---

## What's New

### JUnit XML for CI

`sl run --junit-xml PATH` (config mirror `[:runner :report :junit-xml]`; the flag wins) writes a CI-ingestible JUnit XML report alongside the console/EDN output — verified live against GitLab's `artifacts:reports:junit` ingest. Test-case identity is stable across runs, failures are attributed through macro expansion to the step that actually failed, and per-scenario and per-step durations are captured.

Two behaviors to know (full detail in [ERRATA E009](ERRATA.md)):

- The XML contains a `<failure>`/`<error>` **iff** the run's exit code is nonzero — the report never contradicts the exit code.
- A planning error (exit 2) writes **no** file at all. Gate CI on the process exit code, not on the report's presence.

### Tag-Subset Selection

`sl run --tags TAGS` / `--skip-tags TAGS` runs a tagged subset of the suite: comma-separated, repeatable, `@` optional; include is OR, exclude wins; feature/Rule/Examples-block tags inherit per the Gherkin spec.

Filtering happens at **planning time** — deselected scenarios are never bound, and counts, JUnit, and EDN output reflect only the selection. `--dry-run` with a filter previews it: the console appends `; M filtered out by tags`, and the EDN gains an additive `:filtered-out` key. No filter = behavior unchanged.

### Live Per-Scenario Output

`sl run` now prints each scenario's result as it finishes, instead of staying silent until the whole suite completes. Same lines, same order — you just see them while the run is still going.

### Parallel Scenario Execution

`sl run --max-parallel N` (config mirror `[:runner :max-parallel]`; the flag wins; default 1 = sequential) runs scenarios on a bounded pool. Report output is identical in content **and order** to a sequential run at any N.

- `@serial` marks a scenario as **exclusive**: it runs alone, after the pool drains. It is an exclusivity mechanism, not an ordering one; a feature-level `@serial` marks each scenario individually, not the feature as an atomic block.
- Scenarios that wear costumes or touch a shared-impl interface auto-serialize the same way, with a notice line saying so.

### Self-Contained HTML Report

`sl run --html PATH` (config mirror `[:runner :report :html]`; the flag wins) writes a single-file HTML run report: works from a double-click, no network requests. Failures come expanded by default, with step-by-step transcripts, durations, tag chips, and dark/light rendering.

The report embeds its own run data as a machine-readable EDN island (`<script type="application/edn">`) — agents read the data, humans read the page, one artifact. Runs with thousands of scenarios build a big DOM and will scroll sluggishly.

### CLI Polish & Fixes

- `sl --help` now lists the daemon subcommands and `repl --clj` (previously undocumented in the help text).
- `sl verify` outside a ShiftLefter framework checkout now exits 2 with a notice (was: exit 0 — a consumer CI script could silently pass). Use `sl orient` and `--dry-run` to validate a project.
- `close-browser` handed a wrong-shape capability now returns a structured error instead of silently claiming `:closed` (both browser adapters).

### Internal

- Two-plane reporting architecture: a synchronous `Reporter` protocol for user output, an observer event bus for everything else — the groundwork the features above stand on. A throwing reporter fails the run immediately.
- Run-event envelopes gain `:scenario/id` and `:seq`; the observer bus is `offer!`-based (a slow observer can never stall or crash a run; drops are counted and logged) and drains on close, so accepted events are always delivered — killing a long-standing race that dropped each run's final events.
- A generated runner-mechanics corpus (seeded generator + JUnit-vs-manifest verifier) now exercises tags × parallel acceptance, and generative round-trip properties lock the envelope purity contract.

## Behavior Changes

- `sl verify` in a directory that isn't a ShiftLefter framework checkout exits 2 (was 0). A CI step that relied on the old silent green must switch to `sl orient` / `sl run --dry-run`.
- `sl run` console output now appears per-scenario during the run (content and order unchanged).

## Stats

```
1710 tests, 5593 assertions, 0 failures
Cucumber compliance: 46/46 good, 11/11 bad (100%)
```

## Installation

**One-line installer (recommended):**

```bash
curl -fsSL https://raw.githubusercontent.com/SHIFT-LEFTER/shiftlefter/main/release/install.sh | bash
export PATH="$PWD/sl:$PATH"
sl --version
```

**Manual:** download `shiftlefter-v0.5.1.zip` from releases, unzip, add to PATH. Java 11+ is the only requirement — no Clojure toolchain needed.

## Links

- [README](https://github.com/SHIFT-LEFTER/shiftlefter/blob/v0.5.1/README.md)
- [Fit check — would ShiftLefter work for my project?](https://github.com/SHIFT-LEFTER/shiftlefter/blob/v0.5.1/docs/FIT.md)
- [Why it's built this way](https://github.com/SHIFT-LEFTER/shiftlefter/blob/v0.5.1/docs/PHILOSOPHY.md)

# Changelog: 0.5.0

**Release Date:** 2026-07-07

---

**ShiftLefter 0.5.0 is the public launch: the core surface — a typed behavioral vocabulary driving real multi-actor browser sessions — is locked and ready to build on, and the whole project now treats an AI coding agent as a first-class author.**

v0.4.5 proved the multi-interface promise (web + SMS in one scenario). v0.5.0 pins the foundation those proofs stand on: a stability contract for the core, an agent front door, deterministic project discovery, and a formatter you can trust as a CI gate. Agents write good E2E tests against this surface today; the traceability graph that maps them to requirements and use cases builds upward from here.

---

## What's New

### Agent-First Front Door

`sl orient` (replacing `sl agent-prompt`) is the one command an agent — or a human — runs first in any ShiftLefter project. It states which mode the project is in (**Shifted** with a validated vocabulary, or **Vanilla** plain Gherkin), points at the key artifacts, and suggests next steps. `sl orient --edn` dumps the full machine-readable project projection — accepted working-tree truth an agent can consume directly, including validation commands phrased for the *consumer's* environment, not ours.

The doctrine now travels with the jar: `sl agent-doc` serves topic guides (locator strategy, SIEVE doctrine, orientation) from inside the packaged release, and the built-in step vocabulary reference is *generated* from the actual registered steps, so it cannot drift from the code. A one-line installer drops a runnable `sl` into `./sl/` and prints the `AGENTS.md` breadcrumb that tells a coding agent the surface exists.

### Deterministic Project Context

Project root and config discovery is now a single, deterministic resolution used everywhere — CLI, daemon, and examples resolve paths identically. The warm-path daemon wrapper that makes repeat `sl` calls fast is now the wrapper actually packaged in the release, and config-less directories no longer suffer a 10-second stall, a cold fallback, and a leaked background daemon.

### Two Modes, Stated Plainly

**Vanilla** mode (plain Gherkin, no vocabulary) is now genuinely reachable — previously the default config injected a glossary key and made every project look Shifted. `sl orient` names the mode explicitly, and planning-time validation checks exactly what the runner will run — no more validating steps the current mode ignores.

### A Formatter You Can Gate CI On

`sl fmt --check` / `--write` is advertised as a CI gate, so 0.5.0 makes it trustworthy:

- **Formatting is idempotent** — `fmt(fmt(x)) == fmt(x)` is now a property test in the generative suite, not an assumption. Multi-line descriptions previously drifted two spaces per pass and could never satisfy `--check`; they now normalize to a fixed column while preserving intentional relative indentation.
- **Descriptions are never deleted** — Scenario, Background, and Examples descriptions are emitted in canonical output (they were previously dropped), with a preservation property test guarding all positions.
- **Comments are never silently destroyed** — canonical formatting does not yet re-emit interior comments, so `--write` now *refuses* to reformat a file where comments would be lost, names the exact lines, and leaves the file untouched. `--check` reports such files as a third state — `CONTAINS COMMENTS` — distinct from OK and NEEDS FORMATTING, exiting 0 so a CI gate never goes red on a file `--write` won't fix. Full comment preservation is on the roadmap.

### Sharper Diagnostics

- Planning diagnostics (step-definition/glossary mismatches) now appear in **both** the console and EDN reporters — previously they were invisible in both.
- `sl <unknown-command>` is now a proper CLI usage error: non-zero exit (was: exit 0 with output on stdout).
- Provisioning rejects a second wearer of the same costume up front, instead of failing mysteriously mid-run.
- Browser step retry logic recognizes more Chrome error variants and waits out post-navigation races.

### Docs for Humans and Agents

The public docs got a positioning-and-honesty pass, validated by blind cold-reads against a first-day-adopter persona:

- [Would ShiftLefter work for my project?](docs/FIT.md) — a practical fit check you can hand to your agent.
- [Why it's built this way](docs/PHILOSOPHY.md) — the design-philosophy read behind the typed-vocabulary idea.
- The locator-strategy doctrine — why intent references beat brittle selectors — published for end users, with a slim agent-facing cut in `sl agent-doc`.
- Reference pages for the glossary, SVO validation, and costumes, plus a tutorial on-ramp through the numbered `examples/`.

### Agent Evaluation Corpus

`evals/` ships two self-contained agent evaluation tasks — a cross-interface authoring task (browser + SMS) and a multi-user session-isolation repair task — each with a start state, a solution, and a verifier. The 0.5 acceptance drive ran an agent through the real dogfood loop (N=3, all green through the built jar).

### Preview: SIEVE

The SIEVE browser-inspection server — live perception of a running page, two-observation reconciliation, semantic diffing — ships in the codebase as a **dev/REPL preview**: invocable from the REPL, not yet wired to the CLI. Its doctrine (`sl agent-doc sieve`) ships now, backed by the acceptance-drive evidence.

## Breaking Changes

- `sl agent-prompt` is now `sl orient` (same front-door role, richer output).
- `sl <unknown-command>` exits non-zero (was 0).
- `sl fmt` EDN output gains per-file `:comments` and summary `:with-comments` / `:skipped-comments` keys; comment-bearing files report the new `CONTAINS COMMENTS` state instead of NEEDS FORMATTING.

## Stats

```
1595 tests, 5069 assertions, 0 failures
Cucumber compliance: 46/46 good, 11/11 bad (100%)
```

## Installation

**One-line installer (recommended):**

```bash
curl -fsSL https://raw.githubusercontent.com/SHIFT-LEFTER/shiftlefter/main/release/install.sh | bash
export PATH="$PWD/sl:$PATH"
sl --version
```

**Manual:** download `shiftlefter-v0.5.0.zip` from releases, unzip, add to PATH. Java 11+ is the only requirement — no Clojure toolchain needed.

## Links

- [README](https://github.com/SHIFT-LEFTER/shiftlefter/blob/v0.5.0/README.md)
- [Fit check — would ShiftLefter work for my project?](https://github.com/SHIFT-LEFTER/shiftlefter/blob/v0.5.0/docs/FIT.md)
- [Why it's built this way](https://github.com/SHIFT-LEFTER/shiftlefter/blob/v0.5.0/docs/PHILOSOPHY.md)

# Changelog: 0.4.5

**Release Date:** 2026-06-05

---

**ShiftLefter now drives SMS as a first-class interface — the same zero-code step definitions that ran browsers send and receive real text messages — and locks its verb vocabulary behind frame-validated glossaries.**

v0.4.0 added the intent layer and typed subjects. v0.4.5 cashes in the multi-interface promise: a 2FA password-reset scenario that spans web *and* SMS, with every capability provisioned up front and validated against the protocols each adapter claims.

---

## What's New

### SMS Interface

A second real interface alongside the browser. The `ISMS` protocol covers production sending; `ISMSInbound` adds the test-seam read path. A Twilio adapter implements `ISMS` against the live API; a MockSMS adapter implements both for deterministic tests. Built-in step definitions — `:send`, `:send-media`, `:receive`, `:see`, `:count` — need no custom code:

```gherkin
When :user/alice sends "RESET" to the service
Then :user/alice should receive a message containing "code"
And :service should see 1 message from :user/alice
```

Configure it like any other interface:

```clojure
;; shiftlefter.edn
{:interfaces {:sms {:type :sms :adapter :twilio
                    :config {:account-sid "..." :auth-token "..." :from "+1..."}}}}
```

The Twilio read path was validated against the real API.

### Multi-Interface 2FA Demo

`examples/04-sms-2fa/` drives a password-reset flow across web and SMS in a single scenario — the canonical example of two interfaces cooperating, with a `setup.clj` wiring shared state.

### `setup.clj` Test Orchestration

A convention for scenarios that need shared setup across interfaces. A `setup.clj` next to your feature files runs once, plumbing an adapter registry and any shared state into the run — see `examples/04-sms-2fa/setup.clj` for the canonical pattern.

### Subject-Aware Verb Glossaries & Frames

Verbs are now declared in glossaries (`verbs-web`, `verbs-sms`) with a frame-based valence schema — each verb states the arguments (frames) it accepts, cross-checked against step definitions at compile time. `:hover` and `:wait` returned to the web glossary; `:count`, `:upload`, `:check`, `:uncheck`, and `:submit` were removed as defaults (rationale in the decisions record). See Breaking Changes.

### Capability Gating

Adapters declare what they `:provides`; scenarios (and the stepdefs they bind) declare `:requires-protocols`. The adapter registry validates these claims at suite-load, so a scenario that needs an inbound-capable SMS adapter fails fast at load if you wired a send-only one — not mid-run.

### `:be` Verb (URL assertions)

The `:url` frame moved out of `:see` into a dedicated `:be` verb with an `:at` frame. The surface pattern is unchanged — existing URL assertions keep working — but the model is cleaner.

---

## Behavior change: scoped-eager capability provisioning is now the default

**Affects:** Multi-interface scenarios under `sl run`.

Capabilities (browsers, SMS clients, API clients) are now provisioned at
**scenario start** for every interface the scenario's bound steps will
touch — not lazily on the first step that needs them.

**Why:** Bad credentials, missing config, and adapter errors now fail
fast — before any step runs — instead of mid-scenario after a partial
prefix has already executed. Per-interface timing markers (e.g.
`:sms/scenario-start-ts`) become honest: set when the scenario starts,
not when the first step happens to touch the interface.

**Behavior change to expect:** A scenario that previously short-circuited
before reaching an SMS step (e.g., a web step failed first) now pays the
SMS bring-up cost up front. Every `:on-provision` hook fires earlier in
the scenario than it used to.

**Opt-out:**

```clojure
;; shiftlefter.edn
{:runner {:provisioning :lazy}}   ;; revert to per-step on-first-touch
```

`:provisioning :eager` is the default; the key may be omitted. Valid
values: `:eager` | `:lazy`.

**Unaffected:**

- The REPL (`shiftlefter.repl/run` and direct `execute-scenario` calls
  with no `:provisioning` opt) keeps lazy semantics — exploratory work
  doesn't pay bring-up for unused interfaces.
- The per-step `ensure-capability` primitive is unchanged. Eager is
  layered on top: the scenario-start phase calls the same primitive once
  per `(interface, subject)` target, then per-step calls no-op.
- `:shared-impl?` interfaces (e.g., SMS) still provision their impl
  exactly once per scenario — Bob's eager target reuses Alice's via
  `find-existing-shared-impl`.

**Multi-interface parallelism:** When a scenario touches more than one
interface, eager bring-up runs the per-interface groups in parallel
(futures). Within an interface, sequentially so shared-impl handoff is
deterministic.

---

## Minor Improvements

- **Did-you-mean for `[:iface]` failures** — an unknown interface annotation now suggests the closest valid one instead of a bare error.
- **ChromeDriver retry** — "Node with given id does not belong to the document" joins the retryable-error set, smoothing over a transient DOM race.
- **Logging facade** — operational `stderr`/`println` output migrated to `clojure.tools.logging`; bring your own SLF4J binding to route it.
- **Fixture server promoted** — the test fixture server moved into `src/shiftlefter/demo/fixture/`, retiring the `:demo` deps alias the 2FA demo previously needed.
- **`exec.clj` split** — the runner core was split along provisioning / step-loop / cleanup seams (internal, no surface change).

---

## Breaking Changes

- **Default web verbs removed** — `:count`, `:upload`, `:check`, `:uncheck`, and `:submit` are no longer in the default web glossary. Declare them in a project glossary if you need them.
- **`SVOI` → `SVO`** — the subject-verb-object-instrument nomenclature collapsed to subject-verb-object across event keywords and namespaces. Code that referenced `:svoi/*` event keys or `shiftlefter.svoi.*` namespaces must use `:svo/*` and `shiftlefter.svo.*`.
- **`browser.ctx` bridge removed** — the legacy `shiftlefter.browser.ctx` namespace is gone; the unified capability/ctx path is the only one.

---

## Test Results

```
1359 tests, 4160 assertions, 0 failures
Compliance: 46/46 good, 11/11 bad (100%)
```

---

# Changelog: 0.4.0

**Release Date:** 2026-04-04

---

**v0.4.0 adds an intent layer — bind a business action like `Login.submit` to a real locator per interface — plus typed subjects with isolated sessions and runtime spec enforcement (45 fdefs).**

v0.3.x made browser tests run with zero custom code. v0.4.0 adds the structural layer beneath them: a vocabulary for intent, a type system for subjects, and specs that enforce the contracts at runtime.

---

## What's New

### Intent System

Declare *what* an action means once, bind it to *how* each interface performs it. Flat intent regions hold per-interface element bindings, so `Login.submit` resolves to a real locator at run time:

```clojure
;; intent/login.edn
{:region :Login
 :intents {:submit {:web {:css "button[type=submit]"}}}}
```

```gherkin
When :alice submits Login
```

Object enforcement is configurable — `:strict` (every intent reference must resolve), `:warn`, or `:off`.

### Subject Types & Instances

Subjects are now typed. `:user/alice` names an instance `alice` of type `user`, resolved through a two-level type/instance glossary. Each instance gets an isolated session, so multi-user scenarios don't bleed state:

```gherkin
Given :user/alice is logged in
And :user/bob is logged in
Then :user/alice should see her own dashboard
```

Display format is `[:type] instance` for readable reports.

### Spec Instrumentation

45 `fdef` specs across all namespaces, active during dev and test runs — so specs are runtime enforcement, not just documentation. Boundary guards validate external input where it enters, REPL interactions get type safety, and UTF-8 output is enforced at the stream boundary.

### Test Fixture Server

A configurable Ring harness (`with-fixture-server`) ships with login, dashboard, and logout pages and real multi-user session isolation — so browser scenarios have a deterministic target to drive without standing up an external app:

```clojure
(with-fixture-server [server {:port 0}]
  ;; login / dashboard / logout pages, per-user sessions
  (run-scenarios))
```

### Agent Documentation

- **`docs/AGENT.md`** — LLM-agent instructions covering the CLI, the SVO model, step definitions, multi-user examples, intent references, and the dual browser adapters (Etaoin + Playwright).

### Public Mirror Convention

Local agent primers and role prompts are not part of the public release spine. The public mirror ships user-facing documentation only.

---

## Notes

- **Source-only retroactive release.** v0.4.0 records a drop that was published to the public mirror but never tagged or released at the time. No binary artifact was built for it — binary distribution resumes at v0.4.5.
- **Spec coverage** rather than a fresh test count: this entry reconstructs an already-public source tree, so it reports the 45 `fdef` contracts added rather than a re-run pass total.

---

# Changelog: 0.3.6

**Release Date:** 2026-02-09

---

**ShiftLefter now supports Playwright, bundles nREPL, and ships with full API docs.**

v0.3.5 made browser testing work. v0.3.6 hardens the developer experience — alternative browser backends, a bundled REPL server, 36 browser steps, CLI safety, and comprehensive documentation.

---

## What's New

### Playwright Adapter (Experimental)

Alternative browser backend alongside Etaoin. Same step definitions, different engine:

```clojure
;; shiftlefter.edn
{:interfaces {:web {:type :web :adapter :playwright :config {:headless true}}}}
```

Supports Chromium, Firefox, and WebKit. All 31 IBrowser protocol methods implemented. Auto-waiting and string-based selectors map naturally. Requires the Playwright Java dependency (not bundled) — see `docs/INSTALL-TIERS.md` for setup.

### Browser Backend Configuration

Choose your browser engine per-interface via config. Generic `:adapter-opts` passthrough for backend-specific settings:

```clojure
{:interfaces {:web {:type :web
                    :adapter :etaoin
                    :adapter-opts {:load-timeout 30000}}}}
```

### 36 Browser Step Definitions

19 new protocol methods and 22 new step definitions (36 total browser steps). Covers scrolling, keyboard chords, window/tab management, frames, dialogs, and advanced form interactions. Etaoin (default, bundled) requires ChromeDriver on your system; see `docs/INSTALL-TIERS.md` for browser setup tiers.

```gherkin
When :alice scrolls down by 500 pixels
And :alice presses 'shift+control+t'
And :alice switches to window 2
And :alice accepts the dialog
Then :alice should see 3 {:css "li.result"} elements
```

### Bundled nREPL Server

`sl repl` now works with Java-only — no Clojure CLI required. CIDER middleware included for IDE integration:

```bash
sl repl              # interactive REPL
sl repl --nrepl      # start nREPL server (default port 7888)
sl repl --nrepl --port 9000
```

### API Documentation

Generated API docs for all 51 namespaces via Codox. [Browse on GitHub](https://github.com/SHIFT-LEFTER/shiftlefter/tree/v0.3.6/docs/api).

### Installation & Capabilities Docs

New `docs/CAPABILITIES.md` with tiered capability guide (Java-only → Java+ChromeDriver → Java+Clojure CLI). New `CONTRIBUTING.md` for developers.

---

## Bug Fixes

- **Inline comments** — `#` comments inside scenario bodies no longer cause parse errors.
- **CLI flag handling** — Unknown flags now rejected with usage message instead of silently ignored. Fixed `--config-path` not reaching the runner.
- **i18n keywords** — Formatter now preserves original language keywords instead of normalizing to English.

---

## Minor Improvements

- **Browser step retry** — Configurable `*retry-timeout-ms*` dynamic var (default 3s). Element count verification now retries.
- **CLI flags** — Added `--no-color` and `--mode` flags.
- **Bundled capabilities** — 8 libraries available in uberjar stepdefs (Cheshire, babashka.fs, core.async, spec.alpha, test.check, etaoin, Java stdlib, clojure.test). Classpath extension via `lib/*.jar`.

---

## Breaking Changes

- **"I" step patterns removed** — `I click`, `I fill`, etc. no longer exist. All steps use subject-extracting patterns (`:alice clicks`, `:bob fills`).
- **`repl/free` removed** — Use `repl/as` instead (identical behavior).

---

## Test Results

```
1029 tests, 3200+ assertions, 0 failures
Compliance: 46/46 good, 11/11 bad (100%)
```

---

# Changelog: 0.3.5

**Release Date:** 2026-02-05

---

**ShiftLefter now runs browser tests with zero custom code.**

v0.3.0 added browser automation and SVO validation. v0.3.5 makes them usable — multi-actor browser testing with auto-provisioning, tutorial examples, and a distributable release zip.

---

## What's New

### Multi-Actor Browser Steps

13 new built-in steps with named-subject routing. Each subject gets its own browser session:

```gherkin
Scenario: Two users collaborate
  When :alice opens the browser to 'https://app.com'
  And :alice fills {:id "message"} with 'Hello Bob'
  And :alice clicks {:css "button.send"}
  Then :bob should see 'Hello Bob'
  And :bob should see the title 'App - Messages'
```

7 action steps (navigate, click, double-click, right-click, move, drag, fill) and 6 verification steps (see text, see element, not see element, element count, URL check, title check). All include SVO metadata for shifted-mode validation.

### Zero-Code Browser Tests

Browser sessions auto-provision from `shiftlefter.edn`. No setup steps, no custom Clojure — just a feature file and a config:

```clojure
;; shiftlefter.edn
{:interfaces {:web {:type :web :adapter :etaoin :config {:headless true}}}}
```

The framework sees `:alice` needs a `:web` capability, looks up the interface config, and provisions a browser keyed to that subject on first use.

### Auto-Retry on Browser Steps

Action and verification steps automatically retry on transient browser errors — stale element references, elements not yet in the DOM, assertion mismatches during page transitions. 3-second timeout with 100ms backoff. No configuration needed.

### Tutorial Examples

Four new worked examples in `examples/`:

| Example | What it covers |
|---------|---------------|
| `01-validate-and-format` | Parse, validate, and format feature files |
| `02-browser-zero-code` | Browser test with zero custom Clojure |
| `02b-browser-multi-actor` | Two-actor browser test with SVO |
| `03-custom-steps` | Custom step definitions with `defstep` |

Each has a README with step-by-step instructions.

### Release Distribution Zip

Ship as a single zip. Users unzip, add to PATH, done:

```bash
unzip shiftlefter-v0.3.5.zip
export PATH="$PATH:$PWD/shiftlefter-v0.3.5"
sl fmt --check myfile.feature
```

No Clojure toolchain required — just Java 11+.

### REPL Shifted Mode

Toggle SVO validation interactively:

```clojure
(shifted!)   ;; enable SVO validation against glossaries
(vanilla!)   ;; back to vanilla mode
```

---

## Bug Fixes

- **`sl fmt --check`** — Previously always reported "OK". Now correctly exits 1 when files need formatting.
- **`sl gherkin ddmin`** — No longer crashes with "no matching clause" when called without `--mode`.
- **`sl gherkin fuzz --mutation --sources corpus`** — Clear error message when run outside the project directory instead of cryptic "bound must be positive".
- **`sl verify`** — Fuzz artifact scanning removed from default mode (was slow/crashy with large artifact sets). Use `--fuzzed` to opt in.
- **CLI path resolution** — `sl` installed on PATH now resolves relative arguments against the user's working directory, not the install directory.

---

## Minor Improvements

- **Undefined step locations** — Console output includes `file:line:column` for undefined steps
- **SVO diagnostics in `--edn` output** — SVO issues include full location info; macro-expanded steps show both call site and definition location in failure messages
- **Browser stability** — PersistentBrowser reconnect handles more error types; Chrome window verified before navigation; browser session options cleaned from WebDriver capabilities
- **Spec health** — All specs in the registry can now generate sample data; spec health test catches dangling references and missing generators in CI

---

## Breaking Changes

- **ctx-first step convention** — Step functions now receive `ctx` as the first argument with flat context shape. Old: `[subject element ctx]` → New: `[ctx subject element]`. DataTable/DocString accessible via `(step/arguments ctx)`.

---

## Test Results

```
945 tests, 2869 assertions, 0 failures
Compliance: 46/46 good, 11/11 bad (100%)
```

---

# Changelog: 0.3.0

**Release Date:** 2026-01-10

---

**ShiftLefter now catches mistakes before they run.**

v0.2.0 ran tests. v0.3.0 validates them — checking that your actors and actions are known before execution begins.

---

## What's New

### SVO Validation

Define who can do what in your test suite:

```clojure
;; config/glossaries/subjects.edn
{:subjects
 {:alice {:desc "Standard customer"}
  :admin {:desc "Administrative user"}
  :guest {:desc "Unauthenticated visitor"}}}
```

Add metadata to step definitions:

```clojure
(defstep #"^(\w+) clicks the (.+)$"
  {:interface :web
   :svo {:subject :$1 :verb :click :object :$2}}
  [ctx subject element]
  ...)
```

Typos are caught at bind time with suggestions:

```
Unknown subject :alcie in step "When Alcie clicks the button"
       at features/login.feature:12
       Known subjects: :alice, :admin, :guest
       Did you mean: :alice?
```

Configure enforcement levels in `shiftlefter.edn`:

```clojure
{:glossaries
 {:subjects "config/glossaries/subjects.edn"
  :verbs {:web "config/glossaries/verbs-web.edn"}}

 :interfaces
 {:web {:type :web :adapter :etaoin :config {:headless true}}}

 :svo
 {:unknown-subject :warn    ; or :error to block execution
  :unknown-verb :warn
  :unknown-interface :error}}
```

### Browser Automation

Built-in browser support via IBrowser protocol:

```clojure
(defstep #"^(\w+) clicks the (.+)$"
  {:interface :web ...}
  [ctx subject element]
  (let [browser (get-capability ctx :web)]
    (browser/click browser element)
    ctx))
```

Capabilities are auto-provisioned — declare the interface, get a browser.

### REPL-First Development

Interactive step development with named contexts:

```clojure
(require '[shiftlefter.repl :as repl])

(repl/as :alice)                    ; create/switch to Alice's browser
(repl/step "I click the login button")
(repl/as :bob)                      ; separate browser for Bob
```

Multi-actor scenarios use separate browser sessions per subject.

### Persistent Browser Sessions

Browsers survive JVM restarts and macOS sleep/wake cycles. Subject profiles stored in `~/.shiftlefter/subjects/` enable exploratory testing without session loss.

---

## Minor Improvements

- **Auto-provisioning**: Steps declaring `:interface :web` get browsers automatically
- **Capability cleanup**: Ephemeral capabilities cleaned up after scenarios; persistent ones survive
- **Error formatting**: Clear messages with location info and suggestions
- **Example project**: See `examples/svo-demo/` for a complete working setup

---

## Documentation

- `docs/SVO.md` — Full SVO validation guide with migration steps
- `docs/GLOSSARY.md` — Updated with SVO terminology
- `examples/svo-demo/` — Working example with glossaries and shifted stepdefs

---

## Test Results

```
865 tests, 2582 assertions, 0 failures
Compliance: 46/46 good, 11/11 bad (100%)
```

---

# Changelog: 0.2.0

**Release Date:** 2026-01-07

---

**ShiftLefter now runs tests.**

v0.1.0 was a parser. v0.2.0 is a test framework.

---

## What's New

### Test Runner (`sl run`)

Execute Gherkin features against Clojure step definitions:

```bash
sl run features/ --step-paths steps/
sl run features/login.feature --dry-run    # verify binding without execution
sl run features/ --edn                      # machine-readable output for CI
```

Exit codes: 0=passed, 1=failed/pending, 2=planning-failed, 3=crash

### Step Definitions

Define steps with the `defstep` macro:

```clojure
(defstep #"I have (\d+) cukes" [ctx count]
  (assoc ctx :cukes (parse-long count)))
```

Context threads between steps with fail-fast-per-scenario semantics.

### Macro Expansion

Reusable step sequences, defined in INI files:

```ini
# macros/auth.ini
name = login as alice
steps =
  Given I visit the login page
  When I enter username "alice"
  And I enter password "secret123"
  Then I click the login button
```

```gherkin
Scenario: User sees dashboard
  Given login as alice +       # expands to 4 steps
  Then I should see the dashboard
```

Enable in `shiftlefter.edn`:
```clojure
{:runner {:macros {:enabled? true
                   :registry-paths ["macros/"]}}}
```

### Internationalization (70+ Languages)

Full i18n support using Cucumber's official language definitions:

```gherkin
# language: fr
Fonctionnalité: Connexion
  Scénario: Utilisateur valide
    Soit un utilisateur "alice"
    Quand je me connecte
    Alors je vois le tableau de bord
```

### Multi-File Formatting

`sl fmt` now supports directories:

```bash
sl fmt --check dir/               # validate recursively
sl fmt --write dir/               # reformat in place
```

### Standalone Distribution

No Clojure toolchain required to run — just Java:

```bash
./sl fmt --check myfile.feature
```

---

## Minor Improvements

- **Error diagnostics**: Standard `path:line:col: type: message` format, `--edn` flag for machine-readable output
- **Validator command**: `sl verify` for quick repo health checks, `sl verify --ci` for full suite
- **Fuzzing tools**: `sl gherkin fuzz` and `sl gherkin ddmin` for parser testing
- **Rule keyword**: Full `Rule:` block support in parser and formatter

---

## Test Results

```
591 tests, 1704 assertions, 0 failures
Compliance: 46/46 good, 11/11 bad (100%)
```

# Changelog: 0.1.0

**Release Date:** 2025-12-31

First public release of ShiftLefter's Gherkin parser.

## Highlights
- **100% Cucumber-compatible** (46/46 test files passing)
- **Lossless roundtrip guarantees** (byte-for-byte reconstruction)
- **70+ language dialect support** (official Cucumber i18n)
- **Clojure API** for framework integration
- **268 tests, 0 failures**

## Installation

**Binary (recommended):**
1. Download `shiftlefter-v0.1.0.jar` below
2. Ensure Java 11+: `java -version`
3. Run: `java -jar shiftlefter-v0.1.0.jar fmt --check your-file.feature`

**From source:** See README for Clojure setup instructions.

## Links
- [README](https://github.com/SHIFT-LEFTER/shiftlefter/blob/v0.1.0/README.md)
- [ERRATA (known edge cases)](https://github.com/SHIFT-LEFTER/shiftlefter/blob/v0.1.0/ERRATA.md)
