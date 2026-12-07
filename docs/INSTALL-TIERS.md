# What Can I Do with ShiftLefter?

ShiftLefter works in tiers. Each tier adds capabilities without removing any from the previous one. Most users only need Java.

## At a Glance

| You have | You can |
|---|---|
| **Java 21+** | Run features, format files, start the REPL, use built-in browser steps |
| **Java 21+ and write `.clj` files** | All of the above, plus write custom step definitions using the bundled libraries (HTTP, JSON, filesystem, browser, async, …) — and use third-party libraries by dropping their jars in `sl/lib/` |
| **Java 21+ and Clojure CLI** | All of the above, plus resolve dependencies from `deps.edn` coordinates and develop ShiftLefter itself |

---

## Tier A: Run & Format (Java only)

**Prerequisites:** Java 21 or later — nothing else for running and formatting.
Driving a real browser additionally needs Chrome and a matching **ChromeDriver**
(see the browser-steps note below).

**Platforms:** macOS and Linux — the `sl` launcher and installer are bash
scripts, so Windows is out of scope today (`java -jar` may work, but nothing
is tested there).

**Git posture:** the installer writes an `sl/.gitignore` (if absent) covering
only the binaries it lands — the jar, the `.jsa` CDS archive, and `lib/` — so
commit the rest of `sl/` (your config, features, glossary, steps) as ordinary
project files.

**What you can do:**

- `sl run features/ --step-paths steps/` — execute Gherkin scenarios against step definitions
- `sl fmt --check *.feature` — validate formatting
- `sl fmt --write *.feature` — auto-format in place
- `sl verify` — run validator checks
- `sl gherkin fuzz` — fuzz test the parser
- `sl repl` — start an interactive Clojure REPL with ShiftLefter loaded
- `sl repl --nrepl` — start an nREPL server for IDE integration (VS Code/Calva, Emacs/CIDER)

You can use the [built-in browser steps](browser-getting-started.md) to drive Chrome (or Firefox via the Playwright backend) without writing any code. This needs a matching **ChromeDriver** — found on your `PATH` or via `:chromedriver-path` in your config, so it doesn't have to be on `PATH`.

---

## Tier B: Write Custom Steps (Java only)

**Prerequisites:** Same as Tier A. No Clojure CLI needed.

**What's new:** Write `.clj` step definition files — for the cases the built-in
vocabulary doesn't cover: **test fixtures / data setup**, genuinely **niche web**
(canvas, custom JS), or a **new interface**. For ordinary web/SMS behavior you
shouldn't need this — use built-in steps and the glossary (see
[Add domain language](extending-vocabulary.md)). When you do need it, the runner
loads `.clj` files via `load-file`, giving your code access to everything bundled
in the JAR.

### Bundled Libraries

These Clojure libraries are included and available in your step definitions:

| Library | Version | What it does | Example |
|---|---|---|---|
| `cheshire` | 5.13.0 | JSON encoding/decoding | `(json/parse-string s true)` |
| `babashka/fs` | 0.5.20 | Filesystem operations | `(fs/exists? "file.txt")` |
| `etaoin` | 1.1.43 | Browser automation | `(e/go driver "https://...")` |
| `core.async` | 1.6.681 | Async channels | `(async/>!! ch val)` |
| `spec.alpha` | 0.5.238 | Data validation | `(s/valid? ::spec data)` |
| `test.check` | 1.1.2 | Property-based testing | `(gen/sample (s/gen int?))` |
| `clj-http` | 3.13.0 | HTTP client | `(http/get "https://...")` |
| `http-kit` | 2.8.0 | Async HTTP client/server | `(hk/get "https://...")` |
| `tools.logging` | 1.3.0 | Logging facade | `(log/info "...")` |
| `clojure` | 1.12.3 | Core language + `clojure.test`, `clojure.string`, etc. | `(str/split s #",")` |

> This is the subset most useful when writing steps. The released jar bundles a
> few more (e.g. `asami`, `tools.cli`, `nrepl`); anything on the jar's classpath is
> available to your step definitions via `require`.

### Java Standard Library

The full Java standard library is available via Clojure's Java interop:

| Package | Useful classes | Example use case |
|---|---|---|
| `java.time` | `LocalDate`, `Instant`, `Duration` | Date arithmetic, timestamps |
| `java.net` | `URI`, `HttpURLConnection` | URL parsing, HTTP calls |
| `java.security` | `MessageDigest` | Hashing (SHA-256, MD5) |
| `java.nio.file` | `Files`, `Path` | Modern file I/O |
| `java.util` | `UUID`, `Base64` | Unique IDs, encoding |

### Example Step Definition

```clojure
(ns my.steps
  (:require [shiftlefter.stepengine.registry :refer [defstep]]
            [cheshire.core :as json]
            [babashka.fs :as fs]))

(defstep #"I load config from \"([^\"]+)\"" [ctx path]
  (let [data (json/parse-string (slurp path) true)]
    (assoc ctx :config data)))

(defstep #"the config file should exist" [ctx]
  (when-not (fs/exists? (get-in ctx [:config :path]))
    (throw (ex-info "Config file missing" {})))
  ctx)
```

No `deps.edn`, no dependency management. Just write the file and point `sl run` at it.

### Third-Party Libraries: `sl/lib/`

When a step, hook, or custom adapter needs a library that isn't bundled — the
flagship case is a JDBC driver for a database-seeding hook — drop the
library's jar into your project's `sl/lib/` directory:

```
your-project/
  sl/
    shiftlefter.edn
    lib/
      postgresql-42.7.4.jar
```

Every jar in `sl/lib/` rides the classpath of every run — the cold path and
the warm daemon alike (the daemon restarts itself when the lib set changes,
just as it does on a framework upgrade). The framework jar always comes
first, so user jars can't shadow ShiftLefter's own code. `sl repl` (the
bundled REPL) sees the same classpath, so what you explore is what runs.

Two things to know:

- **Bring resolved jars, not coordinates.** `sl/lib/` does no dependency
  resolution: if a library has its own dependencies, drop those jars in too.
  For real transitive resolution from `deps.edn` coordinates, that's Tier C.
- **User jars are user code.** They run in-process with the same trust as
  your `load-file`'d step definitions — this is a visibility convention, not
  a sandbox.

Worked example with exact download links: [Using Playwright](#using-playwright)
wires a whole browser backend this way.

---

## Tier C: Full Development (Java + Clojure CLI)

**Prerequisites:** Java 21+ and [Clojure CLI](https://clojure.org/guides/install_clojure)

**What's new:**

- Real dependency **resolution**: declare `deps.edn` coordinates and let the
  Clojure CLI fetch a library *and its transitive dependencies* — versus
  `sl/lib/`'s bring-your-own-resolved-jars
- `sl repl --clj` — start a REPL that merges your `deps.edn`
- Develop on ShiftLefter itself (run from source, modify, test)

Use this tier when:
- A library's dependency tree is deep enough that hand-collecting jars for `sl/lib/` stops being fun
- You want to develop or contribute to ShiftLefter

---

## Browser Backend Configuration

ShiftLefter supports multiple browser automation backends via the `IBrowser` protocol.

### Available Backends

| Backend | Library | Config value | Bundled? | Best for |
|---|---|---|---|---|
| **Etaoin** | `etaoin/etaoin` | `:etaoin` (default) | Yes | Standard browser testing, Chrome/Firefox via WebDriver |
| **Playwright** | `com.microsoft.playwright/playwright` | `:playwright` | No — see [Using Playwright](#using-playwright) | Cross-browser (Chromium, Firefox, WebKit), modern sites |

### Backend differences

Both backends honor the same **step contract**: a feature file that runs on
one runs on the other, with the same step vocabulary, the same planning
errors, and the same nested-addressing semantics (both are live-verified
against the same fixture DOMs). Text assertions (`should see <text>`) read
the **rendered** text, the same way on both, so inline `<script>`/`<style>`
source and hidden nodes never satisfy one. Full behavioral parity, though, would be a
lie of the kinda-mostly class — if the backends did not act differently we
would not provide both. This table is the honest asterisk:

| Where they differ | WebDriver (`:etaoin`) | Playwright (`:playwright`) |
|---|---|---|
| Costumes (persistent authenticated sessions) | Yes — a WebDriver session attaches to the costume's running Chrome. On both backends, custody's check of who owns a costume's port needs `lsof` (macOS has it; `apt-get install lsof`, `apk add lsof`); without it a run wears what answers there and says so — see [COSTUMES.md](COSTUMES.md#custody-who-opened-it-and-who-wears-it) | Yes — Playwright connects to the costume's running Chrome over the DevTools Protocol and works in its default context. A Playwright costume runs on your installed Chrome, not on Playwright's own Chromium. Playwright talks to it directly, with no driver in between, so a version gap is never refused; `sl doctor` warns when the gap is outside the range ShiftLefter has tested. See [COSTUMES.md](COSTUMES.md#wearing-a-costume-on-playwright) |
| Color scheme a page sees | The system's (dark on a Mac in dark mode) | Playwright's default, light, on a launched browser and on a costume alike. An app attached through `:cdp-endpoint` keeps its own |
| What a nested-collection member is (`:members`) | Always the page node that was found. One script per address segment (one request) | `:current` (default): whatever is at that address now, looked up again at each use. `:found`: the page node that was found. One script per address segment either way, a fixed number of driver messages however many candidates — see below |
| Automation-hygiene Chrome prefs | On by default via profile prefs (see below) | Popups can't occur: sessions are off-the-record contexts, so the password machinery has no profile to run against (no prefs channel exists, none needed) |
| Capture kinds (`:runner {:capture …}`) | Provides `screenshot`, `console` (Chrome/Edge only), `page-source`. `console` drains the **browser's** log | Provides `screenshot`, `console`, `page-source`. `console` drains **ShiftLefter's** buffer: Playwright has no browser-side log, so a listener attached at session start keeps the newest 1000 messages per browser (drops are the file's first line); page errors and tabs the app opens are included. Levels are in [hooks.md](hooks.md). Message text is each tool's own rendering. See [Errata](#errata-where-the-backends-answer-differently-by-design), sl-lam0 |
| Element staleness posture | Point-in-time element references; a stale one is the driver's `stale element reference` | `:current` (default) = a member is never stale: it is whatever is at its address when it is used. `:found` = point-in-time handles; a stale one is `:browser/stale-member` (the steps treat the two alike) |
| "Enabled" on an `aria-disabled` control (`should see X disabled`, `:element-disabled`) | Enabled — the native HTML state only | Disabled — `aria-disabled` counts too. See [Errata](#errata-where-the-backends-answer-differently-by-design), sl-d5c4 |
| Switching into an iframe given as an element handle (a collection member, an indexed element `Page.frame[2]`, an element of an intent with a `:root` or one that owns a collection) | Refused by name | Switches. See [Errata](#errata-where-the-backends-answer-differently-by-design), sl-j4f1 |
| A CSS locator into an open shadow root, or with a Playwright-only pseudo-class (`:has-text(…)`, `:visible`) | Not found (shadow) / invalid selector (pseudo-class): W3C CSS only | Pierces the open shadow root / accepts the pseudo-class, on the flat path. See [Errata](#errata-where-the-backends-answer-differently-by-design), sl-gtqw |
| The order of the windows (`switches to the next window`, `list-windows`) | Creation order, RECONSTRUCTED: ChromeDriver reports the first window, then the others newest first; the adapter remembers handles in the order first seen | Creation order, the library's own. See [Errata](#errata-where-the-backends-answer-differently-by-design), sl-zpau |
| Switching to a window by its address (`switches to the window whose address contains '…'` / `matches /…/`) | Refused by name: reading another window's address means visiting it, which moves focus and dismisses an alert open on it | Switches, waits for the window, and finds it again by the same rule after the app closes and remakes it. See [AGENT.md § An app with several windows](AGENT.md#an-app-with-several-windows) |
| Which window's alert a step sees (`should see an alert`, `accepts the alert`) | The current window's only; while another window holds a prompt, ChromeDriver's alert read hangs until the driver request times out | Any window's: dialogs are heard per browser context. See [Errata](#errata-where-the-backends-answer-differently-by-design), sl-dopi |

**Text reads, for readers who know Playwright (sl-xdkx).** ShiftLefter's
Playwright backend reads an element's text with WebDriver's own
visible-text routine (Selenium's compiled `getVisibleText` atom, the one
WebDriver's Get Element Text runs), not with Playwright's `innerText` or
`textContent`. So `should see … with text` reads the same on both backends.
It can differ from what your own Playwright code would read. Measured
2026-11-26 on Playwright 1.65.0 with its bundled Chromium, on the bundled
`:hidden-text` fixture:

- a descendant at `opacity:0` is left out: `<p>Shown <span
  style="opacity:0">and faded</span></p>` reads `Shown`, where `innerText`
  gives `Shown and faded`;
- SVG text is read: an svg `<text>` element and its svg root read their
  text, where `innerText` does not apply to SVG elements;
- a visible child of a `visibility:hidden` parent is read, on the child
  and on the parent.

### Errata: where the backends answer differently by design

The table above lists what each backend *offers*. This section lists the
places where both backends answer the same question and the answers
differ — and stay different, because each backend keeps its own
framework's meaning and ShiftLefter does not paper over it (a project
decision, 2026-11-15). Each entry says what differs, why neither answer is wrong,
what you can do, and which live test pins the difference so it cannot
drift unnoticed. A new entry is added when a live test pins a new
difference; the guard test `shiftlefter.docs.errata-test` holds the two
lists to each other.

#### sl-d5c4 — "enabled" on an `aria-disabled` control

**What differs.** The protocol's `enabled?` reading, so the step `should
see X disabled` (and `should see X enabled`) and the derived-denials
signature `:element-disabled` with it. WebDriver's "Is Element Enabled"
reads the native HTML state only: the `disabled` attribute on a button,
input, select or textarea, or inheritance from a `<fieldset disabled>`.
Playwright's `isEnabled` also counts `aria-disabled="true"`, on the
element or an ancestor. Measured on the bundled access fixture and a
synthetic page (sl-tf6n, 2026-11-15; WebDriver: Chrome 157.0.8103.78
through ChromeDriver 156.0.8078.80; Playwright 1.50.0 with its bundled
Chromium):

| Element | WebDriver `enabled?` | Playwright `enabled?` |
|---|---|---|
| `<button disabled>`, `<input disabled>` | false | false |
| a `<button>` inside `<fieldset disabled>` | false | false |
| `<button aria-disabled="true">` | **true** | **false** |
| `<a href aria-disabled="true">` | **true** | **false** |
| `<div role="button" aria-disabled="true">` | **true** | **false** |
| a disabled button that is also hidden | false (and not visible) | false (and not visible) |

Re-measured on Playwright 1.65.0 (sl-h1gl) with its bundled Chromium 158,
2026-11-16, by the same script run on both versions: every Playwright
answer in the table is the same on 1.65.0 as on 1.50.0. The difference
stands.

**Why neither is wrong.** The native disabled state blocks interaction:
the browser will not deliver a click, focus or form submission to the
control. `aria-disabled` tells assistive technology the control is
disabled, and nothing else: the control still takes clicks, and whether
it does anything is the application's script. WebDriver answers "can the
browser act on it"; Playwright answers "is it presented as disabled". Both
are honest readings of a page that says two things at once.

**What you can do.** In order of preference:

1. Change the application: a control that is disabled should carry the
   native `disabled` attribute (or sit in a disabled fieldset) — it then
   reads the same on both backends, and it is also the accessible answer.
2. Write a custom step that reads the attribute you mean (`should see X
   with attribute 'aria-disabled' equal to 'true'` already exists for the
   aria half; a project stepdef can read either).
3. Test on one backend. Most projects do; the two answers never meet in
   one run.

For derived denials: declare `:element-disabled` only for controls the
application disables natively, and the two backends agree. The
`should see X disabled` and `should see X enabled` frames carry this note
in the generated builtins reference.

**The pin.** `test/shiftlefter/examples/derived_denials_e2e_test.clj`,
the case "A control the backends read differently" (`Members.archive`,
`aria-disabled="true"` and no native state): on WebDriver the user's
`:denied/disabled` check reads `present → ESCALATION`; on Playwright it
reads `disabled → match`, vacuous because no allowed user saw the control
enabled. Both are asserted, per backend. The page is in the shipped
example `examples/09-derived-denials` (served by
`shiftlefter.demo.fixture.access`), whose README has the edit that
reproduces it.

#### sl-j4f1 — switching into an iframe given as an element handle

**What differs.** `switch-to-frame!` given an element HANDLE rather than a
query. Any reference the resolver answers with a found element is one: an
`<iframe>` found as a member of a collection (`Page.frames[2]`) or anything
found beneath one, an indexed flat element (`Page.frame[2]`, the second
match of a plain element), any element of an intent with a `:root` (found
inside its root), and any element of an intent that owns a collection
(sl-gtqw widened this entry; the refusal is at
`src/shiftlefter/webdriver/etaoin/browser.clj`, `switch-to-frame!`, for
every `{:el}` target). WebDriver refuses by name:

```
switch-to-frame! does not support {:el} handle targets yet
```

Playwright switches (since sl-pbrc, for pruned members). It is the only
one of the seventeen element operations where the two backends differ on
a pruned member; the other sixteen do the same thing on both, checked by
effect in the same matrix.

**Why neither is wrong.** WebDriver's switch-to-frame takes a frame by
index, by name or by a located element; ShiftLefter's WebDriver backend
has not yet wired the located-element form for handles it did not locate
itself, and refuses loudly rather than switching into the wrong frame.
Playwright addresses frames through the element's own `contentFrame`, so
a handle is enough.

**What you can do.** Address the iframe by a raw locator that names ONE
iframe — `switches to frame {:css "iframe#editor"}`, or a flat, unindexed
element of an intent with no `:root` that owns no collection — which both
backends switch into; an intent element is not enough on its own, since it
may itself be a handle. Or test on Playwright. The refusal names itself, so a feature that hits it
fails at that step with this message, never silently. Not scheduled until
someone hits it (sl-j4f1).

**The pin.** `test/shiftlefter/webdriver/pruned_member_ops_e2e_test.clj`
expects the refusal on WebDriver (`etaoin-frame-refusal`) and the switch
on Playwright for a collection member;
`test/shiftlefter/webdriver/errata_selectors_e2e_test.clj` the same for an
indexed flat element (`Twins.frame[2]`), and the raw-locator way out
switching on both. When sl-j4f1 lands, those expectations become the
normal answer and this entry goes.

#### sl-gtqw — Playwright's own selector engine: open shadow roots and its pseudo-classes

**What differs.** A CSS locator (`{:css "…"}`, or a binding written in
CSS) on Playwright's flat path goes through Playwright's selector engine,
which pierces an OPEN shadow root and accepts Playwright-only
pseudo-classes such as `:has-text("…")` and `:visible`. WebDriver hands the
same CSS to the browser's W3C CSS: a control inside an open shadow root is
not found, and a Playwright-only pseudo-class is an `invalid selector`
error. Within Playwright, the nested-collection path (pruned members, found
with `querySelectorAll` from inside the page, `src/shiftlefter/browser/prune.clj`)
does not pierce either. A CLOSED shadow root is unreachable on both.

**Why neither is wrong.** Each backend keeps its framework's own selector
meaning: W3C CSS on WebDriver, Playwright's engine (CSS plus its own
extensions, shadow-piercing by design) on Playwright. Translating one into
the other would change what every existing locator means on one side.

**What you can do.** For anything that must run on both backends, write
locators in W3C CSS or XPath and keep shadow content off the shared path;
use Playwright's extensions only in a project that runs on Playwright
alone. The playground page `/playground/wild` (`shadow-open`,
`shadow-closed`) shows both shapes.

**The pin.** `test/shiftlefter/webdriver/errata_selectors_e2e_test.clj`
on `/playground/wild`: the open-shadow control is visible on Playwright
and not found on WebDriver; `button:has-text('Inside open shadow')` is
counted (1) on Playwright and an invalid-selector error on WebDriver; the
closed-shadow control is found on neither.

#### sl-lam0 — the text of a console message

**What differs.** The captured console file (`--capture console=…`). Both
backends write one entry per message, `LEVEL source where text`, and the
text is each tool's own rendering of what the page logged. Measured
2026-11-16 (WebDriver: Chrome 157 through ChromeDriver 156, Etaoin 1.1.43;
Playwright 1.65.0 with its bundled Chromium 158):

| The page ran | WebDriver file | Playwright file |
|---|---|---|
| `console.log('two', 'args', 3)` | `"two" "args" 3` | `two args 3` |
| `console.log({a: 1, b: [1, 2]})` | `Object` | `{a: 1, b: Array(2)}` |
| `console.log(new Error('an error object'))` | `Error: an error object` and its stack, over several lines | the same |
| an uncaught exception | `SEVERE javascript … Uncaught Error: uncaught boom` | `SEVERE page-error Error: uncaught boom` and its stack |

**Why neither is wrong.** WebDriver hands back the browser's own log line.
Playwright hands the listener the message's arguments and its own text for
them. ShiftLefter writes down what it was given; rewriting either into the
other would be inventing evidence.

**What you can do.** Assert on, or search for, the words you logged, not
the punctuation around them. To compare captures across backends, log one
string per call.

**The pin.** `test/shiftlefter/adapters/playwright_console_e2e_test.clj`,
`values-are-written-the-way-each-tool-writes-them`: the first three rows
are asserted per backend. The uncaught exception's Playwright line is
asserted in the same file (`page-errors-popups-and-overflow`); its
WebDriver line was measured by hand and is not pinned.

#### sl-zpau — the order of the windows

**What differs.** How each backend knows the order of the windows (tabs),
and so which window `switches to the next window` goes to when more than
two are open. Playwright's library lists a context's pages in creation
order. The WebDriver specification promises no order for "Get Window
Handles", and ChromeDriver reports the window the session was born with
first, then the others newest first. Measured 2026-11-18 on the bundled
`:timers` fixture with the first window and two popups opened in that
order (WebDriver: Chrome 157.0.8103.78 through ChromeDriver 157.0.8103.78,
Etaoin 1.1.43; Playwright 1.65.0 with its bundled Chromium):

| The windows, in the order opened | ChromeDriver reports | Playwright lists |
|---|---|---|
| Timers, Popup 1, Popup 2 | Timers, Popup 2, Popup 1 | Timers, Popup 1, Popup 2 |

**What ShiftLefter does about it.** On WebDriver the adapter RECONSTRUCTS
creation order and `list-windows` hands that back, so `switches to the
next window` lands on the same window on both backends: handles are
remembered in the order first seen; handles first seen in the same read
are appended in the reverse of the driver's order (newest first → oldest
first), so a burst of windows opened between two reads comes out in
creation order too; closed handles are dropped; the very first read puts
the current window (the session's own) first. The reconstruction rests on
ChromeDriver reporting newest first, which the specification does not
promise: the live pin asserts the same sequence on both backends and goes
red if a driver ever reports otherwise.

**What you can do.** Nothing, in the common case: the walk is the same on
both. If a driver other than ChromeDriver reports another order, the pin
says so; then say where you expect to be after each switch (`should be on
…`) — the walk wraps, so the window you want comes round. Choosing a
window by what it is (its region, a captured address) is a later bead
(sl-dfir).

**The pin.** `test/shiftlefter/stepdefs/windows_frames_e2e_test.clj`,
`windows-etaoin` / `windows-playwright`: three windows opened as two
popups before one read (the burst case), the listed order asserted to be
`Timers, Popup 1, Popup 2` on both backends, and the walk asserted against
it. The reconstruction itself:
`test/shiftlefter/webdriver/etaoin/window_order_test.clj`.

#### sl-dopi — which window's alert a step sees

**What differs.** An alert raised in a second window while the scenario
is on the first. Playwright hears dialogs for the whole browser context,
so `should see an alert` on the first window sees the second window's
alert, and `accepts the alert` answers it. WebDriver's user prompts belong
to their own window, and ChromeDriver does not answer "no alert" for the
first window either: its Get Alert Text request hangs while the other
window holds the prompt, and the step fails when ShiftLefter's request to
the driver times out ("Driver unreachable: … alert/text … request timed
out"), not at the step's deadline. Measured 2026-11-20 on the
bundled `:timers` fixture, with the first window open, a popup opened
from it, the popup's `#alert-later` clicked, and the scenario switched
back to the first window (WebDriver: Chrome 158 through ChromeDriver 158,
Etaoin 1.1.43; Playwright 1.65.0 with its bundled Chromium).

**Why neither is wrong.** Each backend keeps its framework's model. The
WebDriver specification ties a user prompt to its top-level browsing
context; how long ChromeDriver takes to say so from another window is the
driver's (sl-gwe5 looks at bounding it by the step's deadline). ShiftLefter's Playwright adapter listens once per context
(sl-zpau) so that an alert in a second window is not dismissed for want of
a listener. On both backends, an action with no alert open anywhere it
listens fails with `no such alert`, and an alert whose window has closed
is no alert (sl-dopi). And on both backends, any step but the alert steps
that finds an alert open on its own window dismisses it and fails
`unexpected alert open`, naming the alert's text (sl-hlvv).

**What you can do.** Switch to the window that raised the alert before
answering it (`switches to the next window`); that reads the same on both
backends. Or test on one backend.

**The pin.** `test/shiftlefter/stepdefs/alert_none_e2e_test.clj`:
`another-windows-alert-playwright` (in the live suite) sees the popup's
alert from the first window. `another-windows-alert-etaoin` is a
measurement, run only with `SHIFTLEFTER_MEASURE_CROSS_WINDOW_ALERT=1`:
measured 2026-11-20, the read waited 60347 ms against the step's 1500 ms
deadline, ending in the driver request's timeout, and the session left a
150 MB ChromeDriver profile behind (sl-vx92). That is why it stays out of
the routine live suite until sl-vx92 is fixed. The same file pins the shared half: no alert open, and both
actions fail at once with `no such alert` on both backends.

#### The `:members` knob (Playwright-only meaning)

Nested addressing (`Dashboard.featured[1].title`) prunes candidates that
belong to a *nested* component instance. On Playwright a member of such a
collection can be one of two things, chosen per interface in
`shiftlefter.edn`, under the interface's `:config`. Both cost one script
per address segment, a fixed number of driver messages however many
candidates; the difference is what a member is.

```edn
{:interfaces {:web {:type :web
                    :adapter :playwright
                    :config {:members :current}}}}   ; the default; the other value is :found
```

The key goes under `:config`, like every adapter setting. Written on the
interface entry itself it reaches nobody, and planning refuses it by name
(this page showed it there until 0.5.8). Planning also refuses it under
`:adapter-opts`, and refuses any value other than `:current` or `:found`
(0.5.7's `:fast` is now `:found`), before a browser starts.

- **`:current` (default)** — a member is **whatever is at that address
  now**: "the second of the feed's own posts" is looked up again, and
  pruned again, each time it is used. It is never out of date, so there is
  no stale error and no retry. If the list grows or shrinks between
  finding a member and using it, the step acts on whatever is at that
  address then, and that is always a real member of the collection, never
  a nested one. What to know:
  - **The number of members is fixed when the segment is resolved.** A
    `[*]` taken from a list of ten is ten positions. If the list grows
    afterwards, those ten are still the first ten; if it shrinks, the last
    ones are absent (the step waits its usual time, then reports an absent
    element).
  - The same locator kinds as `:found` (`:css`, `:id`, `:tag`, `:class`,
    `:name`, `:testid`, `:xpath`) and the same matches: a Playwright-only
    selector string is refused by name as a pruned collection, and open
    shadow roots are not searched. A feature resolves the same under
    either mode and on the WebDriver backend.
  - The identity read (role and accessible name) works on a `:current`
    member; on a `:found` member it answers "unverified".
  - Walking every member of a very long list costs more than under
    `:found`, because each member is looked up again when it is used. See
    the figures below.
  - How it works: ShiftLefter registers its pruning script with Playwright
    as a selector engine named `sl-prune` when it launches the browser, so
    a pruned collection is one ordinary Playwright Locator. A failure
    message therefore names the member as
    `sl-prune={…the collection and its boundaries…} >> nth=1`. The engine
    is registered for every interface under `:current`, which, as the
    default, is every Playwright launch that does not ask for `:found`; a
    `:found` interface registers nothing.
- **`:found`** — a member is **the page node that was found**, as on the
  WebDriver backend: one fused script per address segment (seven driver
  messages, however many candidates),
  and the results are point-in-time element snapshots. If that node has
  left the page by the time it is used (removed, re-rendered, or the page
  navigated), every read and every action on it is a named error,
  `:browser/stale-member`: never the old node's text, and an action is
  never delivered to it. What happens next is the step's business, and is
  the same as on the WebDriver backend (whose equivalent is the driver's
  own `stale element reference`):
  - a verification step (`should see …`, `waits for …`) looks again, finds
    the member afresh, and answers from the page as it now is;
  - an action step (`clicks`, `fills`, `drags` …) finds the member again
    and acts **once** more. The second find is by position: if the list
    really changed, the step acts on whatever is at that position now. A
    step that did this says so in its record (`:stale-retry`, see
    [REPORTS.md](REPORTS.md)); a member stale a second time fails the step.

  This is the framework's §8 point-in-time posture, and what the Etaoin
  backend always does.

`:current` suits pages that re-render or re-order their lists while a step
is working: "the second post" means the second post at the moment of use.
Choose `:found` when a step must mean the item it found, or to make the
Playwright backend answer row for row like the WebDriver one.

What each mode does when the page changes between finding
`Thread.post[2].author` and using it (pinned live in
`test/shiftlefter/webdriver/stale_member_e2e_test.clj`):

| The page change | `:current` (default) | `:found` (and WebDriver) |
|---|---|---|
| Post 2 is removed. `should see … 'Author 2'` | Fails (the second post is Author 3) | Fails (stale, looks again, finds Author 3) |
| Post 2 is removed. `clicks …` | Passes: clicks Author 3; no mark | Passes: stale, found again by position, clicks Author 3; the step is marked `:stale-retry` |
| The list is re-rendered with the same content. `should see` and `clicks` | Pass; no mark | Pass; the click is marked `:stale-retry` |
| A post is added on top. `should see … 'Author 2'` | Fails: the second post is now Author 1 | Passes: the node found is still on the page |
| A post is added on top. `clicks …` | Clicks Author 1, the second post now | Clicks Author 2, the node found |
| The last post is removed. `clicks` the last post's author | Fails: absent after the step's wait | Fails: stale, and the second find has no such position |

What it costs to find a member (median milliseconds for the lookup alone,
headless Chromium, one machine, 2026-11-16; a page of posts that each
quote a post, so half the candidates are nested and set aside;
`scripts/measure-nested-lookups.clj` re-measures it):

| Candidates | `post[5].author`, `:found` | `post[5].author`, `:current` | `post[*].author`, `:found` | `post[*].author`, `:current` |
|---|---|---|---|---|
| 20 | 5.5 | 2.7 | 15 | 9 |
| 200 | 6.8 | 3.1 | 104 | 87 |
| 2000 | 32 | 9.7 | 977 | 1689 |

One member is cheaper under `:current` at every size. Every member of a
thousand-member list is where `:current` costs more: each member's own
elements are counted through a Locator that Playwright resolves from the
top of the address.

The knob exists only on Playwright. On the WebDriver backend a member is
always the node that was found (`:found`), and a `:members` key on a
WebDriver interface is refused at planning: the Etaoin adapter does not
read it.

### Selecting a Backend

In your `shiftlefter.edn`:

```edn
{:interfaces
 {:web {:type :web
        :adapter :playwright
        :config {:headless true}}}}
```

The default is `:etaoin` — with no `:interfaces` key in your config, the
builtin `:web` instance is used and nothing needs declaring. Once you write
`:interfaces`, your map is the complete set and each entry is a complete
definition — declare the `:type` (see
[SVO.md § `:interfaces`](SVO.md#interfaces)).

### Interface keys are checked

An interface entry takes `:type`, `:adapter`, `:config`, `:shared-impl?` and
`:timing`, and nothing else. Inside `:config`, each bundled adapter reads a
fixed set of keys, and the framework reads `:base-url` for every adapter:

| Adapter | `:config` keys it reads |
|---|---|
| `:etaoin` | `:headless`, `:adapter-opts`, `:page-load-timeout-ms` |
| `:playwright` | `:headless`, `:adapter-opts`, `:members`, `:cdp-endpoint` |
| `:sms-mock` | `:from-number` |
| `:sms-twilio` | `:account-sid`, `:auth-token`, `:from-number` |

Any other key, on the entry or in `:config`, is a planning error (exit 2,
`:config/unknown-interface-key`) before any browser starts: a misspelled or
misplaced key is a setting that would otherwise be silently not applied.
The message names the interface, the key and the adapter, and says where the
key belongs or which key you probably meant. Values are checked too:
`:headless` takes `true` or `false` (the string `"false"` is refused, not
read as true), `:page-load-timeout-ms` a positive integer, `:adapter-opts` a
map, and `:config` itself must be a map. The keys inside `:adapter-opts`
are checked the same way (next section). Neither check covers an adapter
your project supplies through `setup.clj`: an adapter name a setup group
declares in `:adapters` is not checked, a built-in it replaces included. A
group that replaces a built-in without declaring it is checked against the
built-in's keys, so declare it.

`:cdp-endpoint` (Playwright only) attaches to a Chromium or an Electron app
that is already running instead of launching a browser; `:headless` and the
`:adapter-opts` launch keys are refused beside it. With several windows
open, an attached app must be told which one. See
[AGENT.md § Attaching to a running app](AGENT.md#attaching-to-a-running-app).

### Passing Backend-Specific Options

Use `:adapter-opts` in your interface config to pass options to the backend library. Each bundled adapter reads a fixed set of them:

| Adapter | `:adapter-opts` keys it reads |
|---|---|
| `:etaoin` | Etaoin's own driver options, passed to it without translation: `:args`, `:args-driver`, `:capabilities`, `:dev`, `:download-dir`, `:driver-log-level`, `:env`, `:headless`, `:host`, `:load-strategy`, `:locator`, `:log-level`, `:log-stderr`, `:log-stdout`, `:path-browser`, `:path-driver`, `:port`, `:post-stop-fns`, `:prefs`, `:profile`, `:proxy`, `:size`, `:url`, `:user-agent`, `:webdriver-failed-launch-retries`, `:webdriver-url` (the list is read from the source of the Etaoin version ShiftLefter pins) |
| `:playwright` | `:browser-type` (`:chromium`, `:firefox` or `:webkit`), `:channel` (a string, Chromium only), `:headless` |

Any other key there is a planning error (exit 2, `:config/unknown-adapter-opt`) before any browser starts, naming the keys the adapter reads, the other adapter when it is that one's key, or the key you probably meant; Playwright does not pass the rest of the map on, so a key outside its three would otherwise be dropped without a word. A value of the wrong shape (`:browser-type :chrome`, `:args "--no-sandbox"`) is `:config/invalid-adapter-opts`. Etaoin's keys take Etaoin's own shapes — its `:size` is a `[width height]` vector, and a `{:width W :height H}` map there is a config error at planning (exit 2), not a failed run.

One first-class key sits beside it on the Etaoin adapter: `:page-load-timeout-ms` sets the WebDriver page-load timeout at session creation (absent = Chrome's default, five minutes). A server that accepts and never answers makes the navigation step fail with the driver's `timeout` answer, which the framework classifies as the observation channel going dark (exit 4, not 1) — with this key set, that verdict arrives in seconds:

```clojure
{:interfaces
 {:web {:type :web
        :adapter :etaoin
        :config {:headless true
                 :page-load-timeout-ms 10000}}}}
```

**Etaoin examples:**

```edn
{:interfaces
 {:web {:type :web
        :adapter :etaoin
        :config {:headless true
                 :adapter-opts {:size [1280 720]
                                :prefs {"download.default_directory" "/tmp"}}}}}}
```

**Playwright examples:**

```edn
{:interfaces
 {:web {:type :web
        :adapter :playwright
        :config {:headless false
                 :adapter-opts {:browser-type :firefox}}}}}
```

### Default Automation-Hygiene Prefs (Etaoin)

The `:etaoin` adapter sets three Chrome profile prefs by default so native
password popups never interrupt an automation session — they're invisible
to WebDriver (native UI, not DOM) but noisy in demos and headed runs:

| Pref | Default | Suppresses |
|------|---------|------------|
| `"profile.password_manager_leak_detection"` | `false` | "Password found in a data breach" popup (fires on any test credential in public breach lists) |
| `"credentials_enable_service"` | `false` | "Save password?" bubble |
| `"profile.password_manager_enabled"` | `false` | Password-manager autofill offers |

These merge **under** your `:adapter-opts` `:prefs`, key by key — anything
you set wins, and setting one key back does not lose the other defaults:

```edn
{:interfaces
 {:web {:type :web
        :adapter :etaoin
        :config {:adapter-opts
                 ;; opt back in to leak detection; the other two defaults stay
                 {:prefs {"profile.password_manager_leak_detection" true}}}}}}
```

Only these password-popup prefs are defaulted — nothing that changes page
feature behavior (notifications, autofill of forms, translate) is touched.

**Playwright needs none of this — same outcome, different mechanism.** Every
Playwright session runs in an isolated off-the-record browser context, and
the password machinery (save bubble, leak detection, autofill offers) has no
profile to run against — on the bundled Chromium and on `:channel`-driven
system Chrome/Edge alike. There is no prefs channel under Playwright and no
`:prefs` adapter-opt. A Playwright **costume** is the exception: it works in
a *real* Chrome profile, the costume's, and inherits whatever that profile
has — the same as a WebDriver costume, since neither backend applies prefs
to a browser it attaches to (sl-x7ec recorded the decision; sl-3j7c built
the attach).

### Using Playwright

Playwright is supported but not bundled with ShiftLefter — the driver
bundle jar alone is ~230MB, several times the size of the whole ShiftLefter
jar. A config that selects `:adapter :playwright` without the dependency on
the classpath fails at config load with instructions (it does not get as
far as running scenarios). There are two ways to wire it up; both end with
setting `:adapter :playwright` in your `shiftlefter.edn` (see above).

**Tier A/B — drop three jars in `sl/lib/`** (no Clojure CLI needed):

Download these three jars — exact links, version-pinned, no inference
needed — and put them in your project's `sl/lib/` directory (see
[Third-Party Libraries](#third-party-libraries-sllib)):

- [playwright-1.65.0.jar](https://repo1.maven.org/maven2/com/microsoft/playwright/playwright/1.65.0/playwright-1.65.0.jar) (~700KB)
- [driver-1.65.0.jar](https://repo1.maven.org/maven2/com/microsoft/playwright/driver/1.65.0/driver-1.65.0.jar) (~3MB)
- [driver-bundle-1.65.0.jar](https://repo1.maven.org/maven2/com/microsoft/playwright/driver-bundle/1.65.0/driver-bundle-1.65.0.jar) (~230MB)

All three must be the same version. Nothing to restart: the next `sl run`
picks them up (the warm daemon restarts itself when `sl/lib/` changes).
This path is verified end to end — the driver bundle self-extracts its
runtime from the classpath jar on both the cold and warm execution paths
(sl-wgnw).

**Tier C — one `deps.edn` coordinate** (Clojure CLI resolves the rest):

```edn
{:deps {com.microsoft.playwright/playwright {:mvn/version "1.65.0"}}}
```

The jar covers all platforms automatically — there are no platform-specific
coordinates or instructions. Like any Maven dependency it is cached per-user
in `~/.m2`, so multiple ShiftLefter projects share one copy.

**Browsers.** Playwright drives its own patched browser builds, which are
never inside the jar: on first use it downloads Chromium, Firefox, and
WebKit (hundreds of MB) from Microsoft's CDN. Two things keep that cost
small in practice:

- **The download happens once per user, not per project.** Browsers live in
  a single per-user cache — macOS `~/Library/Caches/ms-playwright`, Linux
  `~/.cache/ms-playwright`, Windows `%USERPROFILE%\AppData\Local\ms-playwright` —
  shared across all your projects *and* across Playwright language bindings
  (Node, Python, Java, .NET use the same cache and build numbering). A
  prior Playwright project's browsers are reused only when it wants the
  same build numbers — in practice the same Playwright version, since each
  version pins its own builds; otherwise the missing builds download.
- **You can skip the download entirely.** Set the
  `PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD` environment variable and pass a
  `:channel` in `:adapter-opts` to drive your system-installed Chrome or
  Edge with zero download: `:adapter-opts {:channel "chrome"}` drives your
  installed Google Chrome, `"msedge"` Edge. You need both: the channel alone
  still downloads Playwright's own builds on the first run, and the
  variable alone leaves Playwright nothing to launch. A channel is a
  Chromium build, so it works only with the default `:browser-type
  :chromium`; anything else is refused before a browser starts.

Two honest caveats: each Playwright version drives its own browser builds,
so the first run after a version change (and the first run ever) downloads
again, unprompted: roughly 1.2 GB on disk, about 25 seconds on a fast
connection when measured moving 1.50.0 → 1.65.0. Before it happens `sl run`
prints one line on stderr — `Playwright is downloading its browsers (about
1.2 GB, once per Playwright version) into <cache> …` — and nothing more
while it runs (no progress bars; a JVM you start yourself shows Playwright's
own). The line prints only when a build is really missing: the check asks
Playwright's own installer where the builds go and whether each is marked
complete. `sl doctor` checks that the jars are present, not that the browsers
are. Playwright's
own cache cleanup then removes the builds the previous version used. Two
projects pinned to different versions on one machine therefore take turns
re-downloading; keep them on one version, or give each its own
`PLAYWRIGHT_BROWSERS_PATH`. And for CI or corporate layouts
that need the cache somewhere specific, `PLAYWRIGHT_BROWSERS_PATH` is the
explicit relocate/share lever.

---

## REPL at Each Tier

| Command | Tier | What it does |
|---|---|---|
| `sl repl` | A/B | Interactive Clojure REPL with ShiftLefter loaded. Java only. |
| `sl repl --nrepl` | A/B | nREPL server with CIDER middleware. Connect from VS Code, Emacs, IntelliJ. Java only. |
| `sl repl --clj` | C | REPL using Clojure CLI. Merges your `deps.edn` for custom libraries. |

---

## Decision Guide

| You want to... | Start with |
|---|---|
| Run existing feature files | Tier A — download the release zip |
| Validate and format `.feature` files in CI | Tier A |
| Use built-in browser steps (no code) | Tier A + ChromeDriver |
| Write custom step definitions | Tier B — same install, start writing `.clj` files |
| Use a Clojure library not in the bundled list | Tier B — drop its jar (and its dependencies' jars) in `sl/lib/` |
| Resolve a deep dependency tree from coordinates | Tier C — install Clojure CLI |
| Connect your IDE to a REPL | Tier A/B (`sl repl --nrepl`) or Tier C (`sl repl --clj`) |
| Contribute to ShiftLefter | Tier C — see [CONTRIBUTING.md](../CONTRIBUTING.md) |

---

## Troubleshooting

### Missing library in step definition

If your step definition requires a library that isn't bundled:

```
Could not locate some/library/name__init.class, some/library/name.clj
or some/library/name.cljc on classpath.
```

Check the bundled list above. If the library isn't there, drop its jar (plus
its dependencies' jars) into your project's `sl/lib/` directory — see
[Third-Party Libraries](#third-party-libraries-sllib) under Tier B. For
transitive resolution from coordinates, use Tier C (`deps.edn`).

### Step definition loading order

Files are loaded in sorted path order. If `b_steps.clj` needs something from `a_steps.clj`, it works because `a` sorts before `b`. For explicit control, use `require`.
