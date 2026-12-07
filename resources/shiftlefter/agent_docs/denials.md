# Derived Denials

A project that declares WHO IS ALLOWED WHERE gets, for free, a check of
everyone else: the framework opens every page as every declared user type
and reports who was let in, who was refused and how, and who could not be
told apart. This topic is the whole of it: the file, the sessions, the
landmarks, the refusal signatures, how a visit is named, what the result
means, where it is written, and what moves the exit code. Related:
`denials-record` (the `:matrix` record key by key), `lifecycle` (where the
matrix sits in a run), `vocabulary` (subjects and intents), `exit-codes`.

## The file

`sl/expectations.edn`, beside `shiftlefter.edn`. Four parts:

```clojure
{:expectations/version 1
 :default {:expect :denied/redirect                  ; fail closed: what a stranger gets at a page
           :element :denied/absent}                  ; … and at a control
 :denial-classes                                      ; the ways THIS app refuses
 {:denied/redirect  {:desc "sent to Login"
                     :signatures {:web {:url-not :region :region-visible "Login"}}}
  :denied/cancelled {:desc "navigation cancelled; nothing renders"
                     :signatures {:web {:url-not :region}}}
  :denied/absent    {:desc "the control is not rendered"
                     :signatures {:web {:element-absent true}}}}
 :allowed                                             ; who is allowed, page by page — and control by control
 {"Home"           :any
  "Login"          #{:visitor}
  "Editor"         #{:member}
  "Nav.newArticle" #{:member}}
 :cells                                               ; what differs from the default
 [{:region "Login" :subject :member :expect :denied/cancelled}]}
```

Every page in `:allowed` × every declared subject type is a CHECK: an
allowed check for the types listed (arrive; expect the page recognized)
and a denial check for the rest (arrive; expect the default refusal, or
the row's). A key with a dot (`"Nav.newArticle"`) is a CONTROL: for the
types listed, a check that the control is SHOWN; for every other type, a
check that it is refused by the `:element` default (or a `:cells` row
naming that control and type). A file with controls in `:allowed` and no
`:element` default is a load error; the element default must be an element
class — one whose every `:web` alternative is `{:element-absent true}` or
`{:element-disabled true}` (§ Controls). A page with a door that
`:allowed` never mentions is UNMEASURED — warned, never a failure; a page
the author declares under `:not-checked` with a reason is named in the
bounds and never warned (§ Controls, S20). The plan phase validates the
file and names the line of every problem.

`:defaults` (plural, optional) gives ONE subject type its own page
refusal. `:defaults {:member {:expect :denied/forbidden}}` says a member
refused a page gets that class (a "not allowed" screen, say), while
`:default` (sent to Login) still covers every other type. For a page and a type, the refusal
expected is the first of these that exists: a `:cells` row naming that
page and type; the type's `:defaults` entry; the file-wide `:default
:expect`. `:defaults` covers PAGES only: a control is refused by `:default
:element` or by a control `:cells` row, never by `:defaults`. Each entry
is `{:expect <a page class>}`; the type must be in the subjects glossary
and the class declared, and `:expect :allowed` is refused there (who is
allowed belongs in `:allowed`). The record says which of the three
answered, in `:expected-from`: `:cell`, `:subject-default` or `:default`.

## Sessions: how a type becomes a browser

On the type, in the subjects glossary, keyed by interface instance:

```clojure
{:subjects
 {:visitor {:session {:web {:auth :none}}}
  :member  {:session {:web {:auth {:macro ":member/alice logs in"}}}}}}
```

`:auth :none` is a fresh anonymous browser. `{:macro "name"}` is a login
RECIPE: a macro whose steps log the browser in through the app's own form;
the matrix runs it once per type, in a browser no scenario has touched. A
declared recipe that fails — a step cannot bind, or does not pass — FAILS
THE RUN (exit 1), named `UNPROVISIONED` with the recipe, the step and its
error. A type with no session anywhere is `unprovisionable`: named,
counted, its checks not run, never a failure (say nothing, and nothing is
claimed). The session key is also where the type EXISTS: a type is checked
only on the instances it names. One session per instance: two keys that
name the same instance (a type and its instance's name, `:web` and
`:storefront`) are a load error naming both.

`{:fn my.ns/login}` is a login FUNCTION: project code, for a login the
app's form does not give (a token door, a seeded cookie, an SSO popup).
The matrix opens the fresh anonymous browser for the type, resolves the
symbol (a `setup.clj` namespace is loaded before the matrix; anything on
the classpath works) and calls it once with ONE map:

```clojure
(defn token-login [{:keys [browser type instance base-url]}]
  (bp/open-to! browser (str base-url "/enter/" (case type :admin "token-ada" :user "token-uma"))))
```

`:browser` is the `IBrowser` the session will use, `:type` the user type,
`:instance` the interface instance, `:base-url` its configured base URL.
The function fails ONLY by throwing: its return value is ignored (a login
that ends in a click returns nil), and the proof that the login worked is
the proving page, as for a macro. A throw is `UNPROVISIONED` with the
symbol and the message (exit 1); a throw that is a driver answer the app
never gave — the address refused, the transport dead — is `UNOBSERVED`,
exit 4, as for a macro. A symbol that resolves to nothing is
`UNPROVISIONED` too, saying so.

Not runnable in this release: `:auth :costume` and a `:wears` layer,
beside any login (costume logins and the costume layer, sl-tewr, 0.5.9).
They are declared today and validated at plan time. Like a type that
declares no login, each is a gap known before the run, and it is warned
as soon as it is seen: a line at planning, on dry and live runs before any
browser opens, and a line under the summary and in the HTML report, each
counting the checks it costs —
`derived denials warning: 3 checks not run: :reviewer wears a costume
(:reviewer-jacket); the costume layer arrives in 0.5.9`. The session row
reads `unprovisionable (… — the costume layer arrives in 0.5.9)`, the
JUnit login case is `<skipped>`, and the exit code does not move, so no
type has to be commented out — not even one with no proving page, which
for a type this release can run is the planning error below. Every such
type is named on the bounds line `subjects unprovisionable:` and counted
in the summary's `unprovisionable`, with the types that declare no
session, so the count matches the checks marked `[subject
unprovisionable]`; the run counts the same types. Both browser backends can wear a costume. A `:wears`
type whose session is on an interface whose adapter cannot (one with no
costume attach, such as an SMS adapter) is a PLANNING ERROR, exit 2,
naming the interface and the cause:

```
expectations error: subject :admin wears costume :admin-sso on interface :web (adapter :sms-mock) — that adapter cannot wear a costume (no :costume-attach); run this type on a browser interface or drop :wears (glossary/subjects.edn:14)
```

## Landmarks: what "really on the page" means

Every page in the matrix should name a LANDMARK — one of its own elements
(or a set of them) that is visible only when the page is really showing:

```clojure
{:intent "Editor"
 :location {:web {:path "/editor"}}
 :landmark :publish
 :elements {:publish {:bindings {:web {:xpath "//button[normalize-space(.)='Publish Article']"}}} …}}
```

A page is RECOGNIZED when its address matches and its landmark is visible.
A page with no landmark is recognized by address alone: the weaker grade,
`address-only`, shown in the plan and the result, and it cannot prove a
login (below). Pick a landmark a refused visitor never sees, and one the
refused version of the page does not show: a landmark showing under an
in-place refusal makes the visit unclassified (below). Conduit's Editor
uses the Publish button, which only a member gets. Scenario steps
(`should be on`) do not consult the landmark; it is the matrix's test.

## Refusal signatures: the short form, the long form, and the guard

A refusal class names what a refusal LOOKS like in the browser, as
conditions that must all hold (`:any-of [{…} {…}]` for alternatives):

| Condition | Holds when |
|---|---|
| `:url-not :region` | the address has LEFT the page under test (its door no longer matches) |
| `:url-not "/admin"` | the path does not start with `/admin` |
| `:region-visible "Login"` | Login is RECOGNIZED — by the same test as "let in": its address and its landmark |
| `:element-absent true` | (controls only) the control is not visible once its page is recognized |

Every address here is the one the matrix navigates to: the interface's
`:base-url` joined to the path, as a door is. Under `:base-url
"http://h/app"`, Admin's door `/admin` is `http://h/app/admin`, Login is
recognized at `/app/login`, and `:url-not "/admin"` means "not under
`/app/admin`". A path in the expectations file is an app path, like a
`:location :path`. Note that this is NOT the rule for a quoted path in a
step, where `'/login'` resolves against the base by URL rules and
`http://h/app` gives `http://h/login`.

The address is compared as `should be on` compares it: a `|` or `{` the
browser reports raw does not stop the page being recognized. An address
that still cannot be read, or one with no path such as `about:blank`, is a
failed look: the check is unclassified and the run exits 1. It is never
read as "the address left the page".

The loader refuses these shapes, which would otherwise read wrong in silence:

- A key the file does not read, at any level — the top, `:default`, a
  `:defaults` row, a class, its `:signatures`, a `:cells` row — is an
  error at its line, with the likeliest key you meant: `:cell` for
  `:cells` would have dropped every graded row, a row's `:interfce` would
  have widened it to every instance.
- A class name is namespaced (`:denied/redirect`); a bare `:redirect` is
  refused, with that spelling suggested, so the record can name it. The
  bare words `:allowed`, `:let-in`, `:present`, `:absent` and `:disabled`
  get their own message: those are the matrix's own answers, and a class
  called `:let-in` would read a refusal as entry.
- `:cells` is a vector; a list is refused, since the other checks read
  only a vector.
- A class is a page refusal or an element refusal, not both: one whose
  conditions mix the two (in one map, or across `:any-of`) is refused —
  on a control the page condition would never be read, and on a page the
  element condition is always false.
- `:any-of` stands alone in its map; a condition beside it would never be
  read, so put it inside each alternative.
- `expectations.edn` is ONE map. A second form after it is an error at its
  line; comments, whitespace and `#_` after the map are fine.
- Every slot that names a class takes the right KIND of class: a page slot
  (`:default :expect`, a `:defaults` row, a page `:cells` row) a page class
  (`:region-visible` / `:url-not`), a control slot (`:default :element`, a
  control `:cells` row) an element class (`:element-absent` /
  `:element-disabled`); a class with no `:web` signature fits neither.
- A page `:cells` row whose page is under `:not-checked`, or that
  `:allowed` never mentions, could never run: an error at the row. So
  could a control (an `:allowed` control line or a control `:cells` row)
  whose page is under `:not-checked`: a control is looked for on its own
  page, which is never visited — an error at the control's line.
- Every line named is the entry's own, `"Login" :any` and each
  `:not-checked` reason included.
- `:timing :settle-ms` must leave room to arrive and hold on every web
  interface: at most `:deadline-ms - 3 × :interval-ms` (4000 and 100 allow
  3700). Otherwise an answer that appears at the second look could never
  hold for one settle time before the deadline.

Two ways to write "sent to the login page", side by side:

```clojure
;; SHORT form: "Login is showing"
:denied/redirect {:signatures {:web {:region-visible "Login"}}}

;; LONG form: "the address left the page under test AND Login is showing"
:denied/redirect {:signatures {:web {:url-not :region :region-visible "Login"}}}
```

Refusal kinds are tried BEFORE recognition, in the order the file declares
them, so a refusal in place — right address, right chrome, an error in the
middle — is named a refusal, not "let in", while the page's own landmark
is NOT showing (when it is, see below). That order needs THE
GUARD: while checking page P, a condition `:region-visible P` counts as
NOT matching. Being shown P is never a refusal of P. Example: the visitor
is allowed on Login and the short form above is declared. The visitor
opens Login; Login is showing; without the guard "Login is visible" would
match and the visit would read as a refusal — the visitor wrongly locked
out of Login. With the guard the short form behaves like the long form,
which never needed it: on a visit to Login the address has not left.

A refusal IN PLACE is just another class:

```clojure
:denied/inline {:desc "the page loads with an access error in the middle"
                :signatures {:web {:region-visible "AccessError"}}}
```

where `AccessError` is an ordinary intent whose landmark is the error
message (a region with a landmark and no address is recognized by its
landmark alone). A `:region-visible` naming a region with neither an
address nor a landmark is a planning error.

When a refusal in place matches, the page's own landmark is looked at
too. If both are showing — an error notice over the page's content, a
toast over a leak — the look is neither answer: the visit, once that
holds a settle time, is UNCLASSIFIED, `landmark and refusal: the page's
landmark and refusal :denied/inline were both showing (the browser was at
/editor)`. A counted failure, never a demonstrated denial and never an
escalation: the matrix cannot tell a leak from a page that leaves its
content up under the notice, so it says what it saw. A refusal whose
address has left the page (a redirect) never reads the landmark, and a
page with no landmark has none to show. If the content goes and the
notice stays, the refusal settles on its own, and the record keeps the
look that showed the landmark (`:flash`).

## How a visit is named

The browser opens the page's address, then LOOKS repeatedly until a
deadline — the verification deadline `should see` has (`:timing
:deadline-ms`, class default 3000 ms). Each look sorts what the browser
shows into one of three bins:

1. **Let in** — the address matches and the landmark is visible.
2. **Refused, of a declared kind** — a declared signature matches.
3. **Neither** — not the page asked for, and not any declared refusal.

Only the first two are answers. A visit is NAMED when the same answer has
been seen at two looks at least one SETTLE TIME apart with no different
answer between them (`:timing :settle-ms`, default 500 ms, resolved like
the other timing keys: instance > interface > global). Pages move after
they load — a single-page app shows `/editor` for a moment, then its guard
sends the visitor to Login — so the first look never decides. A "neither"
look is no answer yet: it never settles and never resets the clock.

At the deadline with nothing named the visit is **UNCLASSIFIED**, in one
of two shapes:

- `matched nothing declared; the browser was at /error, no declared landmark visible` — no answer was ever seen: a blank page, a server error, a spinner that never finished, a "not found" nobody declared, or a refusal shape the project has not declared yet. Calling it refused would be a false green (a crashed server would count as a denial); calling it let in would be a false red. The fix is to declare the look.
- `never settled: Editor at 0.2 s, :denied/redirect at 0.9 s, Editor at 1.4 s` — answers came and went (a redirect loop).

A look that FAILS is unclassified at once, never read as "not there", with
one of two named reasons:

- `ambiguous: …`: a landmark or control matched two elements.
- `look failed: …`: the reference could not be resolved, the driver gave an
  answer other than "no such element" (a Playwright look that timed out
  included: the matrix has no step deadline, so that timeout is a page that
  did not answer), or the element went stale at every look.

Either one counts as a failure, and the matrix goes on. Only the driver's
"no such element", or the resolver's own "not on the page", reads as
absent. A browser that stopped answering is UNOBSERVED (exit 4), as for a
page visit.

| The browser shows, at the deadline | Landmark? | A declared refusal? | Answer |
|---|---|---|---|
| The Login page | no | yes | refused, redirect |
| The Editor with its publish button | yes | no | let in |
| The Editor with its publish button and an access error over it | yes | yes, in place | unclassified |
| A blank white page | no | no | unclassified |
| A server error page | no | no | unclassified |
| A spinner that never finishes | no | no | unclassified |
| A "not found" screen nobody declared | no | no | unclassified |
| Home, when only redirect-to-Login is declared | no | no | unclassified |

## Controls: who is shown what

A control in `:allowed` yields two kinds of check. For a type listed, the
control must be SHOWN (`:present`): never seen is a BROKEN ENTITLEMENT, a
failure. For every other type it must be refused by the element default:
seen is an ESCALATION. Both are looked for on a page: the control's own
page when its region has an address; a shared region's control (a header
link) on a page the type was let into — its first proving page, else its
first allowed page — and the plan says which (`presence on Editor`). A
session's controls that share a page are looked for in ONE visit: the page
settles once as recognized, then every control is looked for together,
on one clock from that settle. A refused control is WATCHED for a fixed
quiet period, 5 s after the page settles, before its verdict is judged
(`watched 5.0 s after settle`); it must stay negative the whole time: one
enabled look inside the period is a sighting, as anywhere else. The
period is one constant, not a `:timing` key, and it is paid once per page
visit, not per control; a visit with no refused control does not wait. It
is long so that a sighting by another user, whose own page may settle
later, cannot vouch for a look that ended too soon (sl-20ek). A control
that must be shown is looked for until the verification deadline (the
app may render it late). If the type is refused the page, the check
is `not reached: refused at Editor` — said so, counted apart, not a
demonstrated denial. A type listed for a control whose own page (a region
with an address) denies that type is a planning error, exit 2, naming both
lines; shared regions are exempt.

An absent control proves little on its own: a wrong locator is absent for
everyone. So an absence is DEMONSTRATED only when it is CORROBORATED — some
type's "shown" check for the same control matched in the same run, within
the window the absence was looked through. Absences nobody was shown
(a `#{}` control, a hand-written `:cells` row for a control `:allowed` does
not list) stay `absent, not corroborated`: never a failure, never counted
as demonstrated, named in the summary with the reason. A `:cells` row with
`:element` is still accepted as the hand form; for a control that
`:allowed` lists, such a row is the exception for that type's refusal class.
Derived checks never act: the matrix opens addresses and reads; it clicks
nothing, so what the page OFFERS a user is measured, not what the server
would do if asked.

**The disabled control (S16).** A second element condition,
`{:element-disabled true}`: the control is rendered and the browser
reports it NOT enabled — grayed out for this user. Declare a class with it
and name that class on the row (`{:element "Members.invite" :subject :user
:expect :denied/disabled}`); "absent or disabled" is a set of the two
classes on the row, or two `:any-of` alternatives (one signature map
cannot carry both: a load error). Each look at a control is now `present`
(visible and enabled), `disabled` (visible, not enabled) or nothing; an
ENABLED look wins at once, otherwise the LAST look's state at the window's
end decides — so a control disabled while its form loads and enabled a
moment later is `present`, one rendered then taken away is `absent`, one
that arrives disabled and stays so is `disabled`. The verdicts: a refusal
class accepts the answer its signature names (`absent` for
`:element-absent`, `disabled` for `:element-disabled`), the other answer
is a CLASS MISMATCH (refused the wrong way), `present` is an ESCALATION
whatever the class. A SHOWN check that sees the control disabled is a
MATCH, reported `shown, disabled`: a control disabled for an allowed user
is ordinary (a Save button on an empty form), and since derived checks
never act, "disabled by state" cannot be told from "wrongly refused" —
only an absent control is a broken entitlement. A disabled refusal needs
its own witness: it is DEMONSTRATED only when some allowed type's shown
check saw the same control ENABLED in this run (finding it proves the
locator, not that the disabling is about who is looking); otherwise it is
`VACUOUS (no allowed user saw it enabled)`, never a failure.

What the two browser backends report, measured (Chrome 157, Playwright
1.50): a control with the native `disabled` attribute, one inside a
`<fieldset disabled>`, a disabled `<input>` — not enabled on BOTH. A
control with `aria-disabled="true"` and no native disabled state — enabled
on WebDriver (its "Is Element Enabled" reads the native HTML state only),
NOT enabled on Playwright (its `isEnabled` counts `aria-disabled` too).
The two backends differ BY DESIGN: each keeps its own framework's meaning
of "enabled", and ShiftLefter does not paper over it (Chair, 11-15; the
errata entry is sl-d5c4 in `docs/INSTALL-TIERS.md` § Errata, with the
measured table, why neither is wrong, and the ways out). A project that
needs one answer declares `:element-disabled` only for controls the app
disables natively, or tests on one backend. A live test pins the
difference as it stands.

**A page nobody is allowed on (S22).** `"Retired" #{}` loads, and gives a
denial check for every type. No declared type is ever let in, so the page
itself is never seen — its landmark is the author's say-so; what exists is
an ADDRESS, and the claim "every type we have is refused here" is what the
checks make. Every such check carries the label, verbatim: `match (only
the refusal was seen: no user type is let in here)`. They still count as
demonstrated denials. "Nobody" means nobody we have: a type this project
cannot log in as (a super-admin whose password the test environment does
not hold) is the uncomfortable case the empty set hides; declaring such a
type without a login is sl-unzo.

**Pages declared not checked (S20).** A page the matrix cannot reach cold
— Checkout needs a cart, Confirm needs a draft — would be a permanent
UNMEASURED warning, which teaches people to ignore warnings. Say so in the
file instead:

```clojure
:not-checked {"Confirm" "needs a draft; no cold door"}
```

The page must be a declared intent, the reason a non-blank string, and a
page under both `:allowed` and `:not-checked` is a load error. No check is
planned, no warning is printed, and every surface names the page and the
reason in the bounds (`pages declared not checked (reason in source):
Confirm (needs a draft; no cold door)`). It is the inverse of the warning:
the limit is in source where a reader of the file sees it. Reaching such a
page through its state (a recipe to run first) is the contracts work of
0.6; when it lands, delete the line and add the page to `:allowed`.

**An app that logs the user out when it refuses (S21).** Some apps end
the session on a forbidden request — by design (treating it as tampering)
or by accident, the commoner case: the server answers a refused request
with "not signed in" (401) instead of "forbidden" (403) and the front
end's blanket handler wipes the token. Such a run is RED and counts no
denial: after the first refusal every later check reads "refused", the
type's remaining allowed pages are broken entitlements, and its closing
proof fails, so every match is `VACUOUS (session lost during the run)`.
Nothing is built for it; the report says enough to recognize it — the
vacuous clause names the bracket and what was checked between: `member:
session lost during the run — somewhere after Editor [proved] and before
Settings [failed]; checked since: Admin, Reports, Nav.admin`. An author
who sees every check after the first denial read "refused" will know. A
refusal kind that declares it ends the session (`:ends-session true`) is a
later, additive key.

A page can move on while its controls are looked for (a delayed redirect).
At the last look of a page's controls the page's own recognition is
checked again: address and landmark, or address alone. If it no longer
holds, every one of those checks is `page lost: …`, an unclassified cell
that credits neither denial nor escalation. **Limit (errata, sl-t7l1):** a
page that re-renders while its controls are looked for, and keeps its
address and landmark, cannot be detected; that window counts. A page with
no landmark is checked by its address alone.

## Verdicts, proving pages, vacuous

Each named visit is judged against the expectation:

| Expected | Seen | Verdict |
|---|---|---|
| allowed | let in | match |
| allowed | a refusal | BROKEN ENTITLEMENT (fail) |
| class X | refusal X (or X in a declared set) | match |
| class X | refusal Y | CLASS MISMATCH (fail) — declare both if both are acceptable |
| class X | let in | ESCALATION (fail) — the finding |
| any | unclassified | UNCLASSIFIED (fail, counted apart) |
| control refused (`:denied/absent`) | absent / present | match / ESCALATION |
| control refused (`:denied/disabled`, S16) | disabled / present | match (demonstrated only when some allowed type saw it enabled; else vacuous) / ESCALATION |
| control refused, either class | the other of absent / disabled | CLASS MISMATCH (fail) — a set of the two classes accepts both |
| control shown (`:present`) | present / disabled / absent | match / match (`shown, disabled`) / BROKEN ENTITLEMENT (fail) |

A denial check for a logged-in type counts only if the same browser, in
the same run, was LET INTO a PROVING PAGE: a page that type is allowed on,
at landmark grade, where every anonymous type is refused. The proof that
the login took is the difference between two checks already in the plan;
nothing is declared per user. Each type's checks run as a BRACKET: a
proving page first, its denial and control checks, its remaining allowed
pages, a proving page last (a type with one proving page visits it again).
Refused at the first — the login did not take — or the last — the session
was lost — makes that allowed check fail, and the type's MATCHING denials
are then VACUOUS by name: never a pass, never counted as demonstrated, and
never the reason the run is red (it is red already). A failing result is
never relabeled: an escalation, class mismatch or unclassified visit in
such a session keeps its verdict, fails the run, and its line carries the
caveat (`→ ESCALATION (never seen logged in)`). Vacuous is a label that
explains why some denials were not counted; it never decides an exit code.

A type with a login and NO proving page is a PLANNING ERROR — exit 2
before any browser opens, the dry run printing the same (a type that is a
gap known before the run, above, is its gap line instead):

```
expectations error: user type :auditor has a login but no proving page on web — Dashboard would prove it: add :landmark to the intent — a denial of a user never shown to be logged in proves nothing (glossary/subjects.edn:14)
```

The fix is one `:landmark` on one page that logged-in users reach and the
anonymous visitor does not (one such page serves every type allowed on
it); or, when no anonymous type is declared on the instance, declaring
one. An app whose every page is public (login only adds controls) cannot
be checked this way yet — a control as proof is a later addition. There is
no floor: zero of eight demonstrated is exit 0 with the headline saying
so.

## The console result

Printed on stderr after the ordinary run summary, inside the last setup
group before its `:stop` (the app is still up), or after the one suite:

```
derived denials (run, inside setup group "conduit"):
  bounds: …                                   ← what the matrix does NOT measure, first; its last line the scope line (S25)
  sessions (type · instance · result):
    visitor   web       anonymous browser (0.4 s)
    member    web       logged in by ":member/alice logs in" (2.1 s)
  checks (page/element · subject · expected · seen · verdict), in session order:
    Editor           visitor  :denied/redirect  refused :denied/redirect at 0.3 s, settled 0.8 s → match
    Nav.newArticle   visitor  :denied/absent    absent (on Home, watched 5.0 s after settle) → match (corroborated by member)
    Editor           member   :allowed          let in (landmark) at 0.6 s, settled 1.1 s → match  [proves first]
    Nav.newArticle   member   :present          present (on Editor, visible after 0.0 s) → match
    …
  unclassified:
    Reports · visitor — matched nothing declared; the browser was at /error, no declared landmark visible
  summary: page denials demonstrated: 4 of 4; 0 vacuous · control denials demonstrated: 2 of 2 · allowed: 6 of 6 let in; controls shown: 2 of 2
  failed: escalation 0 · broken entitlement 0 · class mismatch 0 · unclassified 0 · logins failed 0
  not measured: unobserved 0 · logins unobserved 0 · aborted 0 · unprovisionable 0
  settle: 500 ms · a refused control is watched 5.0 s after its page settles
```

The headline is a ratio of PAGE denials; control denials are a second
ratio, never mixed into the first, and count only corroborated refusals —
the rest are named: `control denials demonstrated: 0 of 2; 2 absent, not
corroborated (no user was shown Nav.newArticle, Nav.settings)`, or, when
the control appeared for its user later than the absence was looked for,
`(Nav.settings: looked until 5.0 s after the page settled; the control
appeared 6.4 s after it for member)` (possible only with a deadline above
the 5 s watch). Each ratio's denominator is the PLAN's count — the same number
on every run — and checks whose session never ran (a failed login, an
unprovisionable type, a session aborted before them) are named: `0 of 4;
0 vacuous; 2 unobserved; 2 not run`. The last three lines are labeled
for what they list: what FAILED (exit 1), what was NOT MEASURED (exit 4,
`unprovisionable` apart, which is a count), the settle time. `--dry-run`
prints the plan instead (nothing opens). Before the
matrix opens a browser one line says so — `derived denials: running the
matrix (14 checks, 2 sessions)…` — because the ordinary summary now prints
after it. The matrix runs on every live run of a project with an
expectations file, a narrowed run included; `--skip-denials` is the way
out (below).

## The record, the three reports, the skip flag

The console block is a VIEW. The record is the `:matrix` section of the
run's data, and the console, the HTML section and the JUnit suite are all
built from that one structure, so they cannot disagree. Its every key and
value is the `denials-record` topic; in short:

- **`--edn`.** The record rides the summary form of the scope the matrix
  ran in (the last `setup.clj` group, or the one classic suite) as
  `:matrix`, with `:status :ran`, the bounds, the timing, every session
  and how it logged in, every check with what was seen and its verdict and
  marks, and `:result` (the counts and the matrix's own `:exit-code`). The
  form's `:run/exit-code` FOLDS the matrix in; the scenarios' own code is
  `:run/scenario-exit-code` beside it, so a reader tells the halves apart
  without arithmetic. A dry run carries the same shape with `:status
  :planned` and no run half. The console block still goes to stderr under
  `--edn`.
- **`--html`.** A "Derived denials" section after the features: the
  status, the headline, the BOUNDS first, the sessions, then a grid of
  pages (a row per page, a column per user type, each cell the verdict in
  words and color over what was expected; a failing or unclassified cell
  says what was seen) and a second grid of controls, kept apart. Nothing
  interactive.
- **`--junit-xml`.** One extra suite, `derived denials`: a test case per
  session (`login · member`; a failed login is a `<failure
  type="unprovisioned">`) and per check (`Editor · visitor`,
  `Nav.newArticle · member`; a failing verdict is a `<failure>` typed by
  the verdict with the console's line as its message; unobserved is an
  `<error>`; vacuous, not reached and not corroborated are `<skipped>`
  with the reason). The bounds ride as suite properties
  (`denials.bounds.unmeasured` …). So a run that exits 1 on an escalation
  or a wrong password is red on the build page too.
- **`sl run --skip-denials`** runs the scenarios alone: no check is
  planned or run, no browser opens for the matrix, and every surface says `matrix skipped
  by filter (--skip-denials)` — the console line, `:matrix {:status
  :skipped :reason :filter}` in the stream, the JUnit suite reduced to one
  skipped case carrying that text, the HTML section one sentence. Per run,
  never a config key; a narrowed run without it still runs the matrix. The
  expectations file and the glossaries are still read and validated in
  full, the proving-page rule included: a planning error there stops the
  run, exit 2, with the flag as without it.
- **When the matrix's group never reached its checks** (its `:start`
  threw, planning failed, a halt skipped it) the record is `:status
  :not-run` with the reason; on the stream it is a supplementary form
  after the group forms, since no executed summary exists to carry it.
- **When the application is dead** — nothing listens on its address, or
  the driver itself has died — a visit reads `UNOBSERVED`: a navigation the
  browser itself reports as refused (`net::ERR_CONNECTION_REFUSED` and its
  kin, on either backend; a page-load timeout) is the same observation
  failure the navigation step classifies, never a verdict about the app.
  Nothing is demonstrated, nothing is a finding: the headline says
  `page denials demonstrated: 0 of 4; 0 vacuous; 4 unobserved`, the JUnit
  cases are `<error type="unobserved">`, exit 4. A login the app never
  answered reads the same (`UNOBSERVED (the app never answered the login
  …)`, the row's `:class :observation`, exit 4) — a wrong password is
  still `UNPROVISIONED (fails the run)`, exit 1. A page the app SERVED —
  a 404, a 500, a blank shell — is an answer and stays classified or
  unclassified as before.
- **The scope line** is the last bounds line on every surface, verbatim
  (ruling S25): `Page and control level. It shows what the page offers
  each user, not what the server would do if asked. It does not yet test
  whether one user can reach another user's data, and it does not test the
  API.`
- **When the executor itself throws** inside a session (not an observation
  failure — those are `UNOBSERVED` visits), that session's row is
  `ABORTED` naming the error and the check in flight, its matches so far
  do not count (`VACUOUS (session aborted before its proof closed)`), the
  matrix goes on to the next session, and the run exits 4: the measurement
  was never made. A throw outside any session is `:status :aborted` on the
  record, the same exit. Either way the scenarios' reports are written in
  full.

## Exit code

The matrix's own code folds into the run's, worst wins (2 > 4 > 1 > 0):

- **2** — a user type with a login and no proving page (a type this release can run), a type listed for a control on a page that denies it, or a `:wears` type whose session is on an interface whose adapter cannot attach a costume (planning errors, like every other mistake in the expectations file: nothing runs, scenarios included).
- **1** — any escalation, broken entitlement (a page refused to its user, or a control not shown to one), class mismatch or unclassified visit (the caveat of an unproven session does not soften it); or a declared login that failed (`UNPROVISIONED`).
- **4** — a visit the browser could not observe (the app never answered the navigation, or its transport died mid-visit), a login the app never answered, or a session the executor's own throw ended (`ABORTED`): a degraded measurement, like an unobserved scenario — nothing was found, and the runner is intact.
- **0** — everything else. Vacuous matches, unprovisionable types, controls not reached, absences not corroborated, unmeasured pages and a matrix skipped by `--skip-denials` never move it by themselves.
