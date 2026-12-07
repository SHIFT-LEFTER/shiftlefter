# Derived denials

Declare who is allowed where, once. ShiftLefter derives every denial from
that declaration and checks each one in a real browser, as each kind of
user: the guest who should be sent to the login page, the user who should
be shown the Forbidden page (a "not allowed" page, like a 403), the control
that should not be rendered for them.
The feature file tests what the app does; the expectations file tests what
it refuses.

This example is a small three-role site served by the bundled fixture
server, and the project that declares it. It runs offline. It is also
built to be broken: every answer the matrix can give has a one-line edit
below that produces it, and the exit code and record you get when it does.

## Run it

From this directory (the release zip installs `sl`; in a checkout of this
repo substitute `bin/sl`, built once with `clojure -T:build uberjar`):

```bash
# The plan: who logs in how, every check, the bounds — no browser opens
sl run --dry-run

# The run: two scenarios, then the matrix, headless
sl run
```

`sl/setup.clj` starts the fixture server on the port in `sl/shiftlefter.edn`
(9096) and stops it when the run ends. Expect exit 0, two scenarios passed,
and the derived-denials block on stderr: every session, every check with
what was seen and the verdict, then the counts.

To watch the browsers, set `:headless false` in `sl/shiftlefter.edn`. Three
sessions open in turn — guest, user, admin — and each visits every page it
is allowed and every page it is refused.

To read the result as data instead of text:

```bash
# The whole run as one EDN form; the matrix is :matrix on it
sl run --edn > run.edn
bb -e '(-> "run.edn" slurp read-string :matrix :result clojure.pprint/pprint)'

# Or a self-contained HTML report with a "Derived denials" section
sl run --html report.html
```

The record's keys are documented in `sl agent-doc denials-record`; the
reading of a result, surface by surface, in `docs/derived-denials.md`.

## What it declares

Three user types, in `sl/glossary/subjects.edn`. The session line says how
a browser becomes each type:

| Type | Who | How it logs in |
|---|---|---|
| guest | nobody | an anonymous browser |
| user | uma / `secret` | the form, by the macro `:user/uma logs in` |
| admin | ada / `secret` | the form, by the macro `:admin/ada logs in` |

The pages, one intent file each under `sl/glossary/intents/`. The
`Allowed` column is the `:allowed` section of `sl/expectations.edn`; the
other columns are what the site does:

| Page | Address | Allowed | What the others get | It is here for |
|---|---|---|---|---|
| Home | /access | everyone | | a public page |
| Login | /access/login | everyone | | being shown it is never a refusal of it |
| Forbidden | /access/forbidden | everyone | | the same, again |
| Members | /access/members | user, admin | guest: sent to Login | the redirect; the page that proves a login took |
| Admin | /access/admin | admin | guest: sent to Login; user: the Forbidden page | a separate Forbidden page |
| Reports | /access/reports | admin | guest, user: refused in place | a refusal at the same address, the page's own heading still showing (its landmark is the table, which only the let-in page has) |
| Preview | /access/preview | user, admin | guest: shown the content, then moved to Login after 250 ms | a visit seen as one thing that settles as another |
| Late | /access/late | user, admin | guest: sent to Login | content that arrives after 1.0 s |
| Retired | /access/retired | nobody | guest: sent to Login; user, admin: Forbidden | an address shut to every type |
| Confirm | /access/confirm | user, admin with a draft | opened cold: sent to Members | a page reached only through state |
| Restless | /access/restless | everyone | | never settles |
| Stuck | /access/stuck | everyone | | never arrives |

Controls, keyed `Page.element` in the same `:allowed` section: the nav (a
shared region, on every page) shows Members and Log out to user and admin,
Admin to admin, Log in to guest. Members shows its audit link to admin
only, and its invite button to both — enabled for admin, disabled for user
(the native `disabled` attribute), so the user's line is a `:denied/disabled`
cell. Late shows its export button to admin only, 3.0 s after load. A
refused control is watched for 5 s after its page settles (sl-20ek), so
the admin's sighting, about 1.5 s after the admin's page settled, falls
inside the user's watch and vouches for the user's "absent". A sighting
later than the watch would be reported as not corroborated (`:late`):
the witness came too late to vouch.

`Confirm`, `Restless` and `Stuck` are declared `:not-checked`, each with its
reason in the file: no check is planned, no warning is printed, and every
report's bounds name them.

## How to read the block

Each session is a line: the type, the interface, and how it logged in.
Each check is a line: the page or control, the type, what was expected,
what was seen (the refusal class or the let-in, where the browser ended up
and when it settled) and the verdict. A denial of a user type nobody
proved to be logged in counts for nothing, so each logged-in type visits a
page it is allowed first and last: if the login did not take, or the
session was lost on the way, the report says where.

The last lines are the counts: page denials demonstrated out of planned,
control denials demonstrated out of planned, then what failed (escalation,
broken entitlement, class mismatch, unclassified, logins failed) and what
was not measured (unobserved, logins unobserved, aborted, unprovisionable).
Exit 0 is everything demonstrated or vacuous; exit 1 a failure; exit 2 a
planning error before any browser opened; exit 4 the application never
answered, which outranks a 1.

## Break it on purpose

One edit per row, in the file named. Each row is a case in the suite that
keeps this example honest (`test/shiftlefter/examples/derived_denials_e2e_test.clj`,
run against both browser backends), and a test holds each row's Case
and Exit cells to the case's own name and the exit it asserts, so those
two columns cannot drift from the suite. Put the file back before the
next row.

| Case | Edit | Exit | What the record names |
|---|---|---|---|
| Everything matches | none | 0 | every check `:match` or `:not-reached`; the invite button `disabled`, corroborated by the admin who saw it enabled; Late.export's absence corroborated by the admin, inside the 5 s watch; Retired's three denials marked `:nobody-let-in` |
| Escalation | `sl/expectations.edn`: `"Preview" #{:admin}` | 1 | the user is let into Preview: `:escalation` |
| Broken entitlement | `sl/expectations.edn`: `"Members" :any` and `"Members.audit" #{:user :admin}` | 1 | the guest is sent to Login at Members, and the user sees no audit link: two `:broken-entitlement` |
| Class mismatch | `sl/expectations.edn`: in the `:cells`, the user's Admin row `:expect :denied/redirect` | 1 | refused by the Forbidden page, declared a redirect: `:class-mismatch` |
| Unclassified | `sl/expectations.edn`: move `"Restless" :any` and `"Stuck" :any` from `:not-checked` into `:allowed` | 1 | Restless `:never-settled`, Stuck `:nothing-declared` — the browser was at the address and nothing declared matched |
| A wrong locator | `sl/glossary/intents/members.edn`: bind `:audit` to `{:css "#no-such-thing"}` | 1 | the admin, declared shown it, sees nothing: `:broken-entitlement`; the user's absence matches but `:not-corroborated :nobody-shown` |
| A login that fails | `sl/macros/login.ini`: uma's password `'wrong'` | 1 | the user `:unprovisioned`, the recipe and the step that failed named; its checks `:not-run`, counted against the plan's denominators |
| A session lost mid-run | `sl/setup.clj`: add `:refusal-ends-session? true` to the `:access` behaviors | 1 | the closing proof fails: `:broken-entitlement`; `:vacuous-by` says where the session was proved, where it failed and what was checked since |
| A dead application | `sl/setup.clj`: start the server on a port other than the config's | 4 | every visit `:unobserved`, both logins unobserved: nothing demonstrated, nothing found |
| A control the backends read differently | `sl/expectations.edn`: `"Members.archive" #{:admin}` in `:allowed` and a cell `{:element "Members.archive" :subject :user :expect :denied/disabled}` | 1 on WebDriver, 0 on Playwright | the archive button is `aria-disabled` with no native disabled state; WebDriver reads it enabled (`:escalation`), Playwright disabled for everyone (`:match`, vacuous: nobody saw it enabled) — see `docs/INSTALL-TIERS.md` § Errata |
| A login by function | `sl/glossary/subjects.edn`: admin's `:auth {:fn setup/token-login}`, with a `token-login` function in `sl/setup.clj` that opens `/access/enter/token-ada` | 0 | the admin's session `:login {:kind :fn …}`; it proves and checks like the macro's |
| The matrix skipped | run `sl run --skip-denials` | 0 | the scenarios run; the record is `{:status :skipped :reason :filter}` |
| No proving page | `sl/glossary/subjects.edn`: a fourth type with a login and no page of its own in `:allowed` | 2 | `:expectations/no-proving-page`, with the fix — before any browser |
| A control on a page its user is refused | `sl/expectations.edn`: `"Members.audit" #{:guest}` | 2 | `:expectations/control-on-denied-page`, both lines named |
| A broken file | `sl/expectations.edn`: an unbalanced brace | 2 | `:expectations/unreadable`, file and line |
| A costume on an adapter that cannot wear one | `sl/shiftlefter.edn`: `:adapter :sms-mock` (dropping the browser's `:headless`) and `:costumes {:admin {:interface :web}}`; `sl/glossary/subjects.edn`: admin `:wears :admin` | 2 | `:expectations/costume-not-attachable`, naming `:sms-mock`: an adapter with no browser cannot wear a saved profile (both browser backends, WebDriver and Playwright, can) |

The token door (`/access/enter/token-uma`, `/access/enter/token-ada`) signs a
browser in without the form; the server also takes `:flash-ms`, `:late-ms`,
`:late-control-ms` and `:restless-ms` under `:behaviors {:access {…}}` in
`sl/setup.clj` to change the timings the pages are built around.

## Prerequisites

- **Chrome** installed
- **ChromeDriver** matching your Chrome version, on your PATH or pointed at
  via `~/.shiftlefter/config.edn` (`:chromedriver-path`) — or the
  Playwright backend (`:adapter :playwright` in `sl/shiftlefter.edn`; see
  `docs/INSTALL-TIERS.md`)
- `bb` ([Babashka](https://babashka.org)) only for the one-line reader above

Nothing else: the site is inside the ShiftLefter jar.

## What's next?

`docs/derived-denials.md` — what the result does and does not show, the
long version; the exact rules are in `docs/derived-denials-details.md`. The
server's routes and knobs are in the docstring of
`shiftlefter.demo.fixture.access`.
