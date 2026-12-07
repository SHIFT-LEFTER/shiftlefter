# Costumes

A **costume** is the persona's browser-character — a named, durable browser
context (a Chrome profile) that an actor wears to act through an interface.
The concept is **durable per-actor state**; the Chrome profile is its
current — and so far only — manifestation, which is why this page teaches
the browser case throughout.
It is a jacket the persona wears: language preferences, extensions, theme,
PDF handling, accessibility settings — and (the most load-bearing case
today) an accumulated authenticated session. It survives JVM restarts,
sleep/wake, and reruns — so a logged-in session is set up once and reused.
The durability is the **profile plus relaunch**: what lasts is the
persisted profile, and wearing a costume relaunches Chrome against it with
cookies, localStorage, and auth intact when its Chrome is not running
(`launch-costume!` does the same with nothing attached, for a person to log
in). A costume's Chrome also outlives the command that opened it:
`sl costume init` and `sl costume launch` exit and leave it running for
you, and a run that relaunched it leaves it running after the run. Who
opened it is recorded (see [Custody](#custody-who-opened-it-and-who-wears-it)).
Costumes are how you drive real, already-authenticated browsers: REPL
development, long-running automation, and feature runs that need a real
account.

> **Subject vs. costume.** The *subject* is who acts (`:alice`, `:admin`); the
> *costume* is the authenticated getup the subject wears to act (`:finance` = your
> bank logins, `:x` = your Twitter). A subject can act bare (a fresh browser) or
> wearing a costume; a costume is never an actor and has no agency.

> **Costume vs. adapter config — person vs. world.** The boundary is the
> Chrome-profile boundary. Profile-resident traits belong to the PERSON and
> are costume material: language, plugins, theme, storage, auth. Launch- and
> environment-resident facts belong to the WORLD and are interface-instance
> material in `shiftlefter.edn`: the browser binary, flags, proxy, network
> path, target system. A Spanish-language preference is a property of the
> person — it rides the costume, never an interface entry, however
> declarable it is. Within a costume, prefer what can be declared (the
> recipe: language, plugins) over what must be accumulated (the residue:
> auth, cookies). See the three-axes diagram in
> [SVO.md](SVO.md#the-three-axes--one-picture).

> **Single-wearer, single-interface.** A costume is a device-local browser
> profile, so it has exactly one wearer on exactly one interface per scenario.
> What crosses interfaces is *identity* — the account, which lives in the
> application — so "the same user on web and mobile" is two costumes plus one
> account, never one costume shared. The runner rejects duplicate `:wears`
> across targets before any browser attaches.

## Declaring costumes in config

Declare each costume's interface INSTANCE in `shiftlefter.edn` — committed
config, so the single-interface doctrine holds statically instead of only at
the runtime guard:

```clojure
:costumes {:finance {:interface :storefront}
           :gmail   {:interface :webmail}}
```

The declaration binds the costume to an interface *instance*, not a type —
wrong-world wear is commonest between same-type instances (two `:web`
systems), and instance scoping catches type mismatches for free. Nothing
here names a backend: the instance's adapter decides how the costume is
worn, WebDriver or Playwright (see
[Wearing a costume on Playwright](#wearing-a-costume-on-playwright)), and
switching that adapter keeps the costume. Two interfaces sharing one costume
stays refused.

Two plan-time lints ride validation and `--dry-run` (both surface in human
output and `--edn`):

- **Wrong-interface wear** (error): a persona's `:wears` names a costume
  declared for a different instance than the one being provisioned for that
  subject in the bound scenario — with a did-you-mean over the costumes
  declared for the provisioned instance.
- **Shared wear** (error): two provisioning targets in the same scenario
  share a `:wears` — one logged-in identity cannot be two actors, and one
  Chrome profile cannot serve two drivers.

An **undeclared** costume in `:wears` is a plan-time *warning*, not an
error — existing wardrobes and REPL ad-hoc flows keep working, and the warn
text teaches the declaration to add. The runtime refusals above stay as the
belt for paths that bypass planning (sl-1206; the lint is the front door,
sl-xbm the backstop).

**What a costume is not.** It launches plain Chrome with no anti-automation
flags — ever. A costume is "bring your own authenticated session," not a
detection-evasion tool. You log in once, like a human; ShiftLefter reuses that
session.

**Costume contents are opaque — by design.** ShiftLefter holds custody of the
container — init, wear, launch, close, destroy — and never parses or interprets
what is inside it. There is no view of a costume's cookies or localStorage as
data, deliberately: cookie stores are encrypted against the OS keychain, the
formats are Chrome-internal, and the session state inside belongs to the
system under test — interpreting it would be rebuilding the SUT's session
layer one level down. What the framework shows you is its own metadata:
`sl costume list` reports each costume's status and last-connected age —
liveness truth, never contents. So for one actor's costume there is no
inspect verb, only these: `sl costume list` shows its name, status, port, pid
and last-connected age; `sl costume destroy <name>` (`--force` while its
browser is live) clears exactly that one; destroy then `init` is the reset.

## Managing costumes (CLI)

The `sl costume` commands manage the costume lifecycle — no Clojure toolchain
needed:

```bash
sl costume init <name> [--chrome-path PATH]     # launch Chrome; log in once, by hand
sl costume hand-over <name>                     # done: runs may wear it (it stays open and logged in)
sl costume close <name>                         # shut its Chrome down cleanly (the cookies are kept)
sl costume launch <name> [--chrome-path PATH]   # reopen an EXISTING costume's browser to log in again
sl costume list                                 # status, last-connected age, who opened it, who wears it
sl costume destroy <name> [--force]             # delete the costume (refuses while its browser is live)
sl run ... --take-costume <name>                # wear a costume although a person opened it (this run only)
```

A costume name is letters, digits, `.`, `_` and `-`, starting with a letter
or a digit: it is the costume's folder in the wardrobe, so it is never
empty, `.` or `..`, and never a path. Every command above refuses any other
name with exit 2 before it touches a file, and so do a subject's `:wears`
and a `:costumes` key when the project loads. Commands that act on an
existing costume (`launch`, `hand-over`, `close`, `destroy`) also need that
folder to exist as a real folder inside the wardrobe, not a link. `list`
shows only folders a command can name, and counts the rest on stderr.

The flow is **init, log in, hand-over, run**:

1. `sl costume init` opens a real Chrome window. Log into whatever the
   costume is for.
2. `sl costume hand-over` says you are done with it. The browser stays open
   and logged in; only its record changes, to "handed over to runs".
3. `sl run` wears that same browser, with no flag.

A run **refuses a costume that is open by hand** — one `init`, `launch` or
the REPL opened and nobody handed over — because a person may still be
using it, and an attach is invisible to them (where `lsof` is installed:
see [Custody](#custody-who-opened-it-and-who-wears-it)). The refusal names who opened
it and when, and the three ways out:

```
costume :finance is open by hand (sl costume launch, 2026-11-19T14:02:11Z), Chrome pid 41234; a run does not wear a costume a person may be using. Hand it over with `sl costume hand-over finance` (it stays open and logged in), close it with `sl costume close finance`, or rerun with --take-costume finance
```

- **Hand it over** when you are done: the run wears the open browser.
- **Close it** (Chrome's own `Browser.close`, never a kill, so its cookies
  are written to disk): the run launches the costume's Chrome itself.
- **`--take-costume <name>`** (repeatable) lets one run wear it anyway; the
  record still says it was opened by hand, so the next run asks again.

A costume a run opened is worn by later runs without asking.

Hand-over checks first that the browser on the costume's port is the
costume's own. It is refused when the costume is not running, when another
process holds the port, and while a live run wears it. A later
`sl costume launch` records the costume as opened by hand
again: a person has it back.

**A session cookie survives a hand-over, not a close.** A login kept in a
cookie with no expiry (a "session cookie") lives exactly as long as the
Chrome process. A hand-over keeps that process, so the run is logged in —
measured: a run wore a handed-over costume logged in on a session cookie.
A close ends it, so `init, log in, close, run` logs out an app that uses
one — measured: the session cookie was gone after a close and a launch,
while localStorage and persistent cookies were kept.

`sl costume launch` is the re-login flow for a costume whose credential
expired: it reopens the existing profile's browser with **nothing
attached**, so you can log in again by hand; hand it over when done. If the
browser is already running it succeeds without touching it — launch never
kills a live browser. While a run wears the costume, launch is refused and
names that run; nothing is written. (`launch` was called `relaunch` before 0.5.8.)

## Using a costume in feature runs (`:wears`)

Bind a subject to a costume with `:wears` on its entry in your **subjects glossary**,
and the runner provisions that subject's session by **attaching to the costume**
instead of spawning a fresh browser:

```clojure
;; glossary/subjects.edn
{:subjects {:bill-payer {:desc "Pays invoices" :wears :finance}}}
```

Now steps performed by `:bill-payer` run inside the `:finance` costume's
authenticated session.

**A costume is a layer, not a login.** For the derived-denials matrix
(`expectations.edn`, see [lifecycle.md](lifecycle.md)) a subject type
declares how it logs in under `:session`, keyed by interface, and `:wears`
only says which saved profile the browser starts from:

```clojure
{:subjects
 {:admin    {:wears :admin-sso
             :session {:web {:auth :costume}}}          ; the profile IS the login
  :reviewer {:wears :annotation-extension
             :session {:web {:auth {:macro ":reviewer/rita logs in"}}}} ; profile, then recipe
  :auditor  {:wears :auditor-profile}}}                  ; no login declared: counted, never run
```

`:auth :costume` needs a type-level `:wears` (a persona's own `:wears` does
not count — the matrix logs in as the type), and the costume's `:interface`
in `:costumes` must be the instance the session key names. Feature runs
are untouched by `:session`: `:wears` attaches as before.

### Per-persona wear (instance `:wears`)

`:wears` also binds **per persona instance** — write the instance as a persona
map instead of a bare keyword, and each persona gets its own jacket:

```clojure
{:subjects
 {:user {:desc "Standard user"
         :wears :default-jacket          ; type-level default, inherited
         :instances [{:id :alicia :desc "Spanish-first admin reviewer"
                      :wears :alicia}    ; her own jacket wins over the default
                     {:id :bob :wears :bob-jacket}
                     {:id :dana :wears nil}   ; opts OUT of the default
                     :carol]}}}               ; bare keyword — inherits :default-jacket
```

Resolution is **instance > type**: a persona's own `:wears` wins; a persona
without one inherits the type-level `:wears`; an explicit `:wears nil` opts
out. This is what lets `:user/alicia` and `:user/bob` act in one scenario
wearing different costumes — the single-wearer rule above still holds per
costume, so two personas resolving to the *same* costume in one scenario is
still rejected. The persona `:desc` is surfaced by `sl explain` and
`sl glossary subjects`, so test writers can see which persona to use when.

## Wearing a costume on Playwright

A costume is worn through its interface's adapter. On the WebDriver backend
(`:etaoin`) a WebDriver session attaches to the costume's Chrome; on the
Playwright backend (`:playwright`) Playwright connects to it over the Chrome
DevTools Protocol and works in the browser's own default context — the
profile you logged into. Ending a Playwright wear disconnects; the Chrome
and its pages keep running. One costume can be worn by WebDriver, then
Playwright, then WebDriver again, logged in each time (measured).

A Playwright costume runs on your installed Chrome, not on Playwright's own
Chromium. Playwright talks to it directly, with no driver in between, so a
version gap is never refused; `sl doctor` warns when the gap is outside the
range ShiftLefter has tested.

On macOS a costume's saved logins are encrypted with a key kept in your
keychain. ShiftLefter launches a costume with your installed Google Chrome,
which owns its own keychain entry, so no keychain prompt appears.

Two differences between the backends a test can see:

- **Color scheme.** A Playwright wear sees Playwright's default light
  color scheme; a WebDriver wear sees your system's (dark, if your Mac is
  in dark mode).
- **Settings do not carry over.** Viewport, emulated media, geolocation,
  extra headers, offline mode, init scripts, routes and a fixed clock set
  during a Playwright wear were all gone at the next wear, after a clean end
  and after a killed run (measured with Chrome 158 and Playwright 1.65; a
  live test repeats the measurement). A WebDriver window resize is the real
  window and does carry over.

One thing does stick, on either backend, in a **headless** costume (the
test suite's only): a page that asks for a permission (geolocation, say)
gets "no" at once, and Chrome stores that answer for the site in the
profile, as if you had clicked Block. It survives a restart. A visible
costume shows you the prompt instead.

## Using a costume in the REPL (Clojure dev)

For interactive development against a live session, the REPL functions in
`shiftlefter.repl` (also in `shiftlefter.costume`) mirror the CLI.
(Costumes are the *authenticated* path; for a throwaway bare browser in
the REPL, load a config whose `:interfaces` declares `:web` — `load-config!`
— and `as`/`run` provision one on demand, closed again by
`reset-ctxs!`/`clear!`.)

```clojure
(require '[shiftlefter.repl :as repl])
(require '[shiftlefter.stepdefs.browser])   ; load built-in browser steps

;; 1. Launch-only: a pristine Chrome opens for YOU to log in. No WebDriver
;;    session is attached yet, and steps cannot drive it.
(repl/init-costume! :finance)
;; => {:status :launched :costume :finance :port 51234 :pid 12345}

;; 2. After logging in, attach a WebDriver session. This is what registers
;;    the actor — `as` only works after a connect.
(repl/connect-costume! :finance)
;; => {:status :connected :costume :finance :port 51234 :pid 12345 :browser <CostumeBrowser>}

;; 3. Drive it via the actor:
(repl/as :finance "opens the browser to 'https://app.example.com'")
(repl/as :finance "clicks {:css \"button.submit\"}")
(repl/as :finance "should see {:text \"Welcome\"}")

;; ...later, after a JVM restart — cookies/localStorage/history preserved;
;; connect-costume! reattaches (and relaunches Chrome if it died):
(repl/connect-costume! :finance)

;; 4. Credential expired? Reopen the browser WITHOUT attaching, log in by
;;    hand, hand it over, then connect again:
(repl/launch-costume! :finance)
;; => {:status :launched :costume :finance :port 51234 :pid 23456}
;; ... log in in that window ...
(repl/hand-over-costume! :finance)           ; still open and logged in; runs may wear it
(repl/connect-costume! :finance)             ; attaches to the same browser
;; or (repl/close-costume! :finance): a clean shutdown, cookies on disk
;; (a session cookie is lost), and the next connect relaunches

;; Wear it through Playwright instead (the interface's adapter decides in a run):
(repl/connect-costume! :finance)             ; WebDriver, the REPL's default
(shiftlefter.costume/connect-costume! :finance {:adapter :playwright})

(repl/destroy-costume! :finance)            ; refuses while the browser is live
;; => {:error {:type :costume/browser-live ...}}   ; names the pid serving the port
(repl/destroy-costume! :finance {:force true})     ; kill the browser, delete the costume
;; => {:status :destroyed :costume :finance}
```

The REPL is a hand: what it opens is recorded as opened by hand, and it is
never refused for a hand-opened costume. **The REPL takes no worn-by lock**:
it refuses a costume a live run is wearing, but a run that starts while the
REPL is driving the same costume does not see the REPL. Don't drive one
costume from the REPL and a run at once.

`list-costumes` reports each costume as `:alive` (Chrome running), `:dead` (needs
reconnect), or `:unknown` (metadata missing/corrupt). The CLI listing also shows
each costume's last-connected age (`connected 45d ago`) — a costume nobody has
connected to in weeks is a standing credential you've stopped watching; destroy
it (see [Custody](#a-costume-holds-live-credentials)).

## What gets persisted

Costumes live in a project-scoped **wardrobe** at `.shiftlefter/wardrobe/<name>/`
(resolved against the directory you run `sl` from):

```
.shiftlefter/wardrobe/finance/
├── browser-meta.edn      # port, pid, the pid's start time, who opened it
├── worn-by.edn           # present only while a run wears it: the run, its pid
└── chrome-profile/       # Chrome user-data dir: cookies, localStorage, history, ...
```

The Chrome profile holds everything Chrome normally stores — cookies and session
data, localStorage/IndexedDB, history, cached credentials. **Not** persisted:
WebDriver session IDs (ephemeral handles that die on sleep/wake), in-memory JS
state, and unsaved form data.

## Custody: who opened it, and who wears it

- **Who opened it.** `browser-meta.edn` records the costume's Chrome pid, that
  process's start time, its port, and who opened it: by hand (`sl costume
  init`, `sl costume launch`, the REPL), by hand and then handed over to
  runs (`sl costume hand-over`), or a run. The record is trusted only
  while the browser on the port is that pid with that start time; a browser
  on the costume's profile the record does not describe counts as opened by
  hand.
- **Is it really this costume's browser?** Before anything is worn or closed,
  the process on the costume's port must be running on the costume's own
  profile folder. Anything else on that port (your own Chrome, say) is never
  worn and never closed; a run then launches the costume's Chrome on a fresh
  port and records it.
- **These checks need `lsof`.** ShiftLefter learns who owns a costume's port
  with `lsof` (then `ps` for the owner's command line). macOS has it; on
  Debian or Ubuntu install the `lsof` package, on Alpine `apk add lsof` —
  most slim CI images lack it, and `sl doctor` warns when a costume is
  declared and `lsof` is missing. **Without it the owner cannot be read**: a
  run wears whatever answers on the costume's port, with no open-by-hand
  refusal and no other-program check, and says so on stderr (`the owner of
  port N cannot be read (lsof is not installed), so custody's checks … did
  not run`); `sl costume close` and `hand-over` refuse, since neither can
  tell the costume's browser from another program's. This is the one
  exception to the promises above (sl-f42o).
- **One wearer at a time, across processes.** A run wearing a costume holds
  `worn-by.edn` (the run id, its pid and start time); a second run is
  refused, naming the holder. A lock whose run has died is taken over with a
  notice line. The run releases it when it ends.

## A costume holds live credentials

The `chrome-profile/` holds live auth state. Treat the wardrobe like a `.env`
file: **never commit it.** ShiftLefter self-protects:

- On `init`, it ensures `.shiftlefter/wardrobe/` is gitignored (idempotent).
- `init` and `connect` **refuse** (hard error `:costume/git-tracked`) if they
  detect the costume dir is git-tracked. Add `.shiftlefter/wardrobe/` to
  `.gitignore`, `git rm --cached` the tracked files, and retry.

**Warm runs keep a worn costume's browser alive inside the daemon between
invocations** — that is costume persistence working (the same design as the
dev REPL JVM), which also means consecutive warm runs share the costume's
authenticated state while cold runs never do. `sl daemon status` shows what
the daemon holds; `sl daemon stop` releases it.

Git is not the only leak path. The posture to hold:

- **A costume is as sensitive as your own browser profile** — treat the
  wardrobe like your own logged-in Chrome, because that's what it is.
- **Exclude the wardrobe from sync and backup.** The wardrobe is gitignored,
  but Dropbox, iCloud, and Time Machine happily capture project directories.
  Add `.shiftlefter/wardrobe/` to their exclusion lists.
- **A worn costume is drivable by any local process while it runs.** Attaching
  goes through Chrome's debug port, and any process running as your user can
  connect to it. This is structural, not a bug — don't wear costumes you care
  about on a machine whose local processes you don't trust.
- **Destroy costumes you stop using** (`sl costume destroy <name>`). A costume
  you no longer wear is stored credentials with no job.
- **Destroy verifies before it deletes.** The profile directory is only removed
  once the costume's browser is confirmed not running. Destroy asks who serves
  the costume's port and whether that process runs on the costume's own
  profile folder (the same check wear and close make), never the recorded pid
  alone, which can go stale. While the costume's browser is live, destroy
  **refuses** with `:costume/browser-live` and names its pid; close it with
  `sl costume close` or override with `--force` (CLI) / `{:force true}`
  (REPL), which kills **that browser only** and re-verifies before deleting.
  A process that took the port after the costume closed (the OS reuses
  ports) is not the costume's browser and is never killed. Destroy then
  **refuses** without `--force` and names that process (its own browser
  cannot be shown to be closed); with `--force` it deletes the costume and
  kills nothing. Every program listening on the port is checked, and a
  browser started with another spelling of the profile folder's path is
  still the costume's. When a listener's command line cannot be read,
  nothing is called a stranger: close, hand-over and destroy refuse (destroy
  unless forced), and a wear or a launch refuses too. While a live run wears the costume,
  destroy is refused, forced or not. A silent "destroyed" that leaves an
  authenticated browser running was exactly the custody failure this guards
  against.
- **Destroy also releases the costume's attach.** The costume owns its
  wearer — a WebDriver session with its chromedriver process, or a
  Playwright connection: every connect/reconnect **replaces** the prior one
  (ending its session and process, or disconnecting — the costume's Chrome
  is never touched) instead of accumulating one per connect, and destroy
  releases the last one. **The end of every run releases what the run
  wore**: each costume the run held is let go with its worn-by lock — the
  WebDriver session ended and its ChromeDriver stopped, or the Playwright
  connection closed — and the costume's Chrome stays open and logged in.
  Under the daemon this happens at each run's end, not when the daemon
  stops. A costume the REPL wears is untouched. No live endpoint pointed at
  an authenticated Chrome outlives the costume.

## Auto-reconnection

A costume's browser is a `CostumeBrowser` — it transparently survives session
death. When your laptop sleeps and the WebDriver session (or the Playwright
connection) dies, the next browser command detects it and attaches again
through the same backend to the still-open (or relaunched) Chrome. You
don't reconnect by hand.

**A change is never run twice.** A command that only looks (a count, a
text, a URL) attaches again and looks once more. A command that changes
something (open, click, fill, select, a key press, a window switch) attaches
again and then fails: it may already have happened, so it is not repeated.
The step says the connection dropped during it and was not retried, and
the run counts it as unobserved (exit 4): the app did nothing wrong. Only a
dead connection attaches again — the session gone, ChromeDriver or the
browser unreachable, the Playwright connection closed. Everything else the
browser says (`element click intercepted`, `element not interactable`,
`unexpected alert open`, a closed tab, a page-load timeout) is the answer,
and the step fails with it. On Playwright, a closed page reads as a closed
window, never as a closed browser. Each reconnect also releases the attach
it replaces, so a long REPL session holds exactly one live attach per
costume — a consequence: drive a costume through ONE handle at a time (two
handles used concurrently release each other's attaches alternately —
reconnect thrash, not breakage).

## Bare vs. costumed

| Aspect | Bare (default) | Costume |
|---|---|---|
| Created via | `sl run`, test runner | `sl costume init` / `:wears` / `init-costume!` |
| Profile | Temp dir, deleted on close | `.shiftlefter/wardrobe/<name>/` |
| Survives JVM restart | No | Yes (profile + relaunch) |
| Survives sleep/wake | No | Yes (auto-reconnect) |
| Use case | CI, test runs | Authenticated runs, REPL dev, exploration |
| Cleanup | Automatic | Manual (`sl costume destroy`) |

## Troubleshooting

- **"Costume already exists"** (`:costume/already-exists`) — it was created
  before. Connect to it, or `destroy` and recreate.
- **"Costume not found"** (`:costume/not-found`) — check the name (`sl costume
  list`); the error carries the path it searched.
- **"Refusing to use a git-tracked costume dir"** (`:costume/git-tracked`) — the
  costume holds live credentials and must never be committed. Gitignore the
  wardrobe, untrack it, retry.
- **"Chrome not found"** — install Chrome, pass `--chrome-path`, or set
  `:chrome-path` in `~/.shiftlefter/config.edn` (user config; only the wardrobe is
  project-scoped).
- **Port conflicts** — ShiftLefter asks the operating system for a free debug
  port when a costume is created, never Chrome's well-known 9222 (which your
  own Chrome takes when you open it for debugging), and records it for the
  costume's life. If it can't get one, look for stray Chrome processes
  (`ps aux | grep remote-debugging-port`) and close them.

## Good practice

- **Name costumes for what they are** — `:finance-prod`, `:client-acme`, not
  `:browser1`.
- **One wearer per costume at a time** — runs enforce it with the worn-by
  lock; the REPL does not take one (see above).
- **Destroy costumes you no longer need** — they hold real credentials.
